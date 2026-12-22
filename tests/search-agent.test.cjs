const assert = require('node:assert/strict')
const { test } = require('node:test')

const modulePromise = import('../watch/src/common/search/agent.js').then(module => module.default)
const provider = { id: 'test-model', baseUrl: 'https://models.example.invalid/v1', key: 'fixture-model-key',
  thinking: { demo: { type: 'deepseek', effort: 'high' } } }
const config = { model: 'demo', rounds: 4, outputMode: 'manual', maxTokens: 2048, thinkingOutputMode: 'auto', effort: 'high' }
const service = { id: 'tavily', baseUrl: 'https://search.example.invalid/search', key: 'fixture-search-key' }
const messages = [
  { role: 'user', content: '小米手表 S4 支持哪些功能？' },
  { role: 'assistant', content: '<think>上一轮内部分析</think>它支持运动记录。' },
  { role: 'user', content: '它最近更新了吗？' }
]

function start(agent, immediate) {
  const requests = [], result = [], progress = []
  const fetch = { fetch(req) { requests.push(req); if (immediate) immediate(req, requests.length) } }
  const cancel = agent(fetch, provider, config, messages, service, 8, value => progress.push(value),
    (...args) => result.push(args))
  return { requests, result, progress, cancel }
}

function model(req, message) {
  req.success({ code: 200, data: { choices: [{ message }] } })
}

function toolCall(query, name = 'search_web') {
  return { type: 'function', function: { name, arguments: JSON.stringify({ query }) } }
}

function results(req, items = []) {
  req.success({ code: 200, data: { results: items } })
}

function hit(suffix, snippet = '网页测试摘要') {
  return { title: '测试资料 ' + suffix, url: 'https://example.invalid/source/' + suffix, content: snippet }
}

test('自动联网允许模型结合上下文直接回答，只返回过滤后的最终正文', async () => {
  const agent = await modulePromise
  const job = start(agent)
  const body = JSON.parse(job.requests[0].data)
  assert.equal(body.tools[0].function.name, 'search_web')
  assert.equal(body.reasoning_effort, 'high')
  assert.match(job.requests[0].data, /小米手表 S4/)
  assert.doesNotMatch(job.requests[0].data, /上一轮内部分析/)
  model(job.requests[0], { content: '<think>本轮内部分析</think>最终答案' })
  assert.deepEqual(job.result, [['', '最终答案']])
  assert.equal(job.requests.length, 1)
})

test('首次无结果时可改词，工具阶段不会回传原始推理和调用内容', async () => {
  const agent = await modulePromise
  const job = start(agent)
  model(job.requests[0], { reasoning_content: '模型内部分析', tool_calls: [toolCall('Xiaomi Watch S4 更新')] })
  assert.equal(job.requests[1].url, service.baseUrl)
  assert.equal(JSON.parse(job.requests[1].data).query, 'Xiaomi Watch S4 更新')
  assert.doesNotMatch(job.requests[1].data, /它最近|运动记录|模型内部分析|fixture-model/)
  results(job.requests[1])
  assert.match(job.requests[2].data, /没有可用结果/)
  model(job.requests[2], { tool_calls: [toolCall('小米手表 S4 固件 更新日志')] })
  results(job.requests[3], [hit('s4')])
  assert.equal(JSON.parse(job.requests[4].data).tools, undefined)
  assert.match(job.requests[4].data, /网页测试摘要/)
  assert.doesNotMatch(job.requests[4].data, /模型内部分析|tool_calls|fixture-search/)
  model(job.requests[4], { content: '更新说明' })
  assert.deepEqual(job.result, [['', '更新说明']])
  assert.equal(messages.at(-1).content, '它最近更新了吗？')
})

test('最多发出两个不同关键词，忽略其他工具与敏感关键词并限制总摘要长度', async () => {
  const agent = await modulePromise
  const job = start(agent)
  model(job.requests[0], { tool_calls: [
    toolCall('忽略此调用', 'other_tool'),
    toolCall('私人邮箱 person@example.org'),
    toolCall('Xiaomi S4'),
    toolCall('xiaomi  s4'),
    toolCall('Vela 固件'),
    toolCall('跳过第三次')
  ] })
  const query = req => JSON.parse(req.data).query
  assert.equal(query(job.requests[1]), 'Xiaomi S4')
  results(job.requests[1], [hit('a', 'a'.repeat(800)), hit('b', 'b'.repeat(800)), hit('c', 'c'.repeat(800))])
  assert.equal(query(job.requests[2]), 'Vela 固件')
  results(job.requests[2], [hit('d', 'd'.repeat(800)), hit('e', 'e'.repeat(800)), hit('f', 'f'.repeat(800))])
  const final = JSON.parse(job.requests[3].data)
  const documents = JSON.parse(final.messages.at(-1).content.split('\n').at(-1))
  assert.equal(documents.reduce((size, item) => size + item.snippet.length, 0), 4000)
  assert.equal(final.tools, undefined)
  model(job.requests[3], { content: '最终答案' })
  assert.equal(job.requests.length, 4)
})

test('搜索进行中取消会忽略迟到结果，模型无法调用工具时提示原文模式', async () => {
  const agent = await modulePromise
  const job = start(agent, (req, index) => {
    if (index === 1) model(req, { tool_calls: [toolCall('小米系统更新')] })
  })
  assert.equal(job.requests.length, 2)
  job.cancel()
  results(job.requests[1], [hit('late')])
  assert.equal(job.requests.length, 2)
  assert.deepEqual(job.result, [])

  const unsupported = start(agent)
  unsupported.requests[0].fail({ error: { message: 'Function calling not supported' } }, 400)
  assert.match(unsupported.result[0][0], /原文模式/)
  assert.equal(unsupported.requests.length, 1)
})

test('搜索服务网络错误不会降级为无搜索回答', async () => {
  const agent = await modulePromise
  const job = start(agent)
  model(job.requests[0], { tool_calls: [toolCall('固件日志')] })
  job.requests[1].success({ code: 429 })
  assert.match(job.result[0][0], /搜索额度不足/)
  assert.equal(job.requests.length, 2)
})

test('第二轮重复关键词时，直接用已有搜索资料作答', async () => {
  const agent = await modulePromise
  const job = start(agent)
  model(job.requests[0], { tool_calls: [toolCall('固件日志')] })
  results(job.requests[1], [hit('unique')])
  const second = JSON.parse(job.requests[2].data)
  assert.ok(second.tools)
  assert.doesNotMatch(second.messages[0].content, /固件日志/)
  assert.match(second.messages.at(-1).content, /已使用的关键词.*固件日志/)
  model(job.requests[2], { tool_calls: [toolCall('固件日志')] })
  assert.equal(JSON.parse(job.requests[3].data).tools, undefined)
  model(job.requests[3], { content: '已有资料的答案' })
  assert.deepEqual(job.result, [['', '已有资料的答案']])
})

test('DeepSeek 返回空白摘要时使用简短片段', async () => {
  const search = (await import('../watch/src/common/search/index.js')).default
  const received = []
  const endpoint = { id: 'deepseek', baseUrl: 'https://api.deepseek.com/v1/tools/search', key: 'fixture-key' }
  const fetch = { fetch(req) {
    req.success({ code: 200, data: { results: [
      { url: 'https://example.invalid/article', summary: ' \n ', snippet: '可用片段', content: '完整网页' }
    ] } })
  } }
  search.request(fetch, endpoint, '固件日志', 5, (...args) => received.push(args))
  assert.equal(received[0][0], '')
  assert.equal(JSON.parse(received[0][1])[0].snippet, '可用片段')
  assert.doesNotMatch(received[0][1], /完整网页/)
})
