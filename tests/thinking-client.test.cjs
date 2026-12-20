const assert = require('node:assert/strict')
const { test } = require('node:test')

const modules = Promise.all([
  import('../watch/src/common/core/thinking.js'),
  import('../watch/src/common/core/client.js')
]).then(results => results.map(result => result.default))

function provider(host, thinking) {
  return { baseUrl: `https://${host}/v1`, key: 'test-key', thinking }
}

function start(client, service, settings, messages = [{ role: 'user', content: '你好' }]) {
  const calls = []
  const results = []
  const cancel = client.request({ fetch: call => calls.push(call) }, service, {
    rounds: 1, temperature: 0.7, maxTokens: 512, ...settings
  }, messages, (...result) => results.push(result))
  const entry = calls[0]
  return {
    calls,
    entry,
    results,
    cancel,
    body: JSON.parse(entry.data),
    answer(message) {
      entry.success({ code: 200, data: { choices: [{ message }] } })
    }
  }
}

function bodyFor(client, service, settings) {
  const request = start(client, service, settings)
  request.cancel()
  return request.body
}

test('只按官方主机名与已知模型应用默认能力，自定义服务可显式选择', async () => {
  const [thinking] = await modules
  assert.deepEqual(thinking.profile(provider('api.openai.com:443'), 'gpt-5-2025-08-07'), {
    type: 'openai', efforts: ['auto', 'minimal', 'low', 'medium', 'high'], effort: 'auto'
  })
  assert.deepEqual(thinking.profile(provider('api.openai.com.example.invalid'), 'gpt-5'), {
    type: 'disabled', efforts: ['auto'], effort: 'auto'
  })
  assert.equal(thinking.profile(provider('api.deepseek.com'), 'deepseek-reasoner').type, 'disabled')
  assert.equal(thinking.profile(provider('dashscope-intl.aliyuncs.com'), 'qwen-plus-latest').type, 'budget')
  assert.equal(thinking.profile(provider('api.siliconflow.com'), 'Qwen/Qwen3-8B').type, 'budget')
  assert.equal(thinking.profile(provider('api.siliconflow.cn'), 'Pro/zai-org/GLM-5.2').type, 'siliconflow')
  const configured = provider('example.invalid', { custom: { type: 'openai', effort: 'high' } })
  assert.equal(thinking.profile(configured, 'custom').effort, 'high')
  assert.equal(thinking.profile(configured, 'custom').efforts.at(-1), 'max')
  const badConfig = provider('example.invalid', { custom: { type: 'toggle', effort: 'max' } })
  assert.deepEqual(thinking.profile(badConfig, 'custom'), { type: 'toggle', efforts: ['auto', 'none', 'enabled'], effort: 'auto' })
})

test('OpenAI 发送有效档位，自动和关闭保持普通限额，显式开启使用思考限额', async () => {
  const [, client] = await modules
  const service = provider('api.openai.com', { 'gpt-5.2': { type: 'auto', effort: 'high' } })
  const body = bodyFor(client, service, { model: 'gpt-5.2' })
  assert.equal(body.max_completion_tokens, 4096)
  assert.equal(body.reasoning_effort, 'high')
  assert.equal(body.messages[0].role, 'developer')
  assert.match(body.messages[0].content, /最终答案/)
  assert.equal('max_tokens' in body, false)
  assert.equal('temperature' in body, false)
  const automatic = bodyFor(client, service, { model: 'gpt-5.2', effort: 'auto' })
  assert.equal(automatic.max_completion_tokens, 512)
  assert.equal('reasoning_effort' in automatic, false)
  const off = bodyFor(client, service, { model: 'gpt-5.2', effort: 'none' })
  assert.equal(off.reasoning_effort, 'none')
  assert.equal(off.max_completion_tokens, 512)
  const normal = bodyFor(client, service, { model: 'gpt-4.1-mini', effort: 'high' })
  assert.equal(normal.max_tokens, 512)
  assert.equal(normal.temperature, 0.7)
  assert.equal(normal.messages[0].role, 'system')
  assert.equal('reasoning_effort' in normal, false)
  const disabled = bodyFor(client, provider('api.openai.com', { 'o3-mini': { type: 'disabled' } }), {
    model: 'o3-mini', effort: 'high'
  })
  assert.equal(disabled.max_completion_tokens, 512)
  assert.equal(disabled.messages[0].role, 'developer')
  assert.equal('max_tokens' in disabled || 'temperature' in disabled || 'reasoning_effort' in disabled, false)
})

test('DeepSeek、独立预算、开关和硅基流动分别使用服务原生思考参数', async () => {
  const [, client] = await modules
  const deepseek = provider('api.deepseek.com')
  const deep = bodyFor(client, deepseek, { model: 'deepseek-flash', effort: 'max', thinkingMaxTokens: 6400 })
  assert.deepEqual(deep.thinking, { type: 'enabled' })
  assert.equal(deep.reasoning_effort, 'max')
  assert.equal(deep.max_tokens, 6400)
  const off = bodyFor(client, deepseek, { model: 'deepseek-v4-pro', effort: 'none' })
  assert.deepEqual(off.thinking, { type: 'disabled' })
  assert.equal('reasoning_effort' in off, false)
  const qwen = bodyFor(client, provider('dashscope.aliyuncs.com'), {
    model: 'qwen-plus', effort: 'high', thinkingMaxTokens: 1000
  })
  assert.equal(qwen.enable_thinking, true)
  assert.equal(qwen.thinking_budget, 1000)
  assert.equal(qwen.max_tokens, 512)
  const disabledQwen = bodyFor(client, provider('dashscope.aliyuncs.com', { 'qwen-plus': { type: 'disabled' } }), { model: 'qwen-plus' })
  assert.equal(disabledQwen.messages[0].role, 'system')
  assert.equal('thinking_budget' in disabledQwen || 'enable_thinking' in disabledQwen, false)
  const toggle = bodyFor(client, provider('example.invalid', { custom: { type: 'toggle', effort: 'enabled' } }), { model: 'custom' })
  assert.equal(toggle.enable_thinking, true)
  assert.equal(toggle.max_tokens, 4096)
  assert.equal('thinking_budget' in toggle, false)
  const siliconflow = bodyFor(client, provider('api.siliconflow.cn'), { model: 'deepseek-ai/DeepSeek-V4-Flash', effort: 'high' })
  assert.equal(siliconflow.enable_thinking, true)
  assert.equal(siliconflow.reasoning_effort, 'high')
  assert.equal(siliconflow.max_tokens, 512)
  const unknown = bodyFor(client, provider('example.invalid'), { model: 'custom', effort: 'high' })
  assert.deepEqual(unknown, {
    model: 'custom', messages: [{ role: 'user', content: '你好' }], temperature: 0.7, max_tokens: 512, stream: false
  })
})

test('过滤多段、嵌套、残缺和省略起始标签的思考内容，保留代码与数学步骤', async () => {
  const [thinking] = await modules
  const visible = '  结果是 3。\n\n```js\nif (x < 2) return `<button>${x}</button>`\n```\n'
  assert.equal(thinking.clean('未标明的前缀</think><analysis>推理</analysis>' + visible), visible)
  assert.equal(thinking.clean('<Thinking source="test">甲<analysis>乙</analysis>丙</THINKING>甲<thought>丁</thought>乙'), '甲乙')
  assert.equal(thinking.clean('< think source="<analysis>"\n label=\'a > b\'>甲\n乙< /think >最终答案'), '最终答案')
  assert.equal(thinking.clean('答案<reasoning_content>截断内容'), '答案')
  assert.equal(thinking.clean('答案<reasoning_details'), '答案')
  assert.equal(thinking.clean('<thinking>甲<analysis>乙</thinking>丙</analysis>丁'), '')
  assert.equal(thinking.clean('<think/>答案'), '答案')
  assert.equal(thinking.clean(visible), visible)
})

test('正文仅投影普通文本块，跨块过滤且不以推理字段补空答案', async () => {
  const [, client] = await modules
  const request = start(client, provider('example.invalid'), { model: 'custom' })
  request.answer({
    reasoning_content: '保密甲',
    reasoning_details: [{ text: '保密乙' }],
    thinking: '保密丙',
    content: [
      { type: 'text', text: '<thi' },
      { type: 'thinking', text: '保密丁' },
      { type: 'output_text', text: 'nk>保密戊</think>第一句。' },
      { type: 'reasoning', text: '保密己' },
      { type: 'unknown', text: '保密庚' },
      { type: 'text', thought: true, text: '保密辛' },
      { type: 'output_text', channel: 'analysis', text: '保密壬' },
      { type: 'text', text: '\n第二句。' }
    ]
  })
  assert.deepEqual(request.results, [['', '第一句。\n第二句。']])
  const unfinished = start(client, provider('example.invalid'), { model: 'custom' })
  unfinished.answer({ reasoning_content: '保密', content: '<think>截断' })
  assert.match(unfinished.results[0][0], /未收到最终答案/)
  assert.equal(unfinished.results[0][1], undefined)
})

test('仅用带最终答案的历史拼接上下文，用户文本按原样发送', async () => {
  const [, client] = await modules
  const messages = [
    { role: 'user', content: '正常提问' },
    { role: 'assistant', content: '<think>敏感甲</think>有效答案', reasoning_content: '敏感乙' },
    { role: 'user', content: '上一次没有最终答案' },
    { role: 'assistant', content: '<think>敏感丙</think>' },
    { role: 'user', content: '请解释 <think> 的用法' }
  ]
  const request = start(client, provider('example.invalid'), { model: 'custom' }, messages)
  request.cancel()
  assert.deepEqual(request.body.messages, [messages[0], { role: 'assistant', content: '有效答案' }, messages[4]])
  assert.match(messages[1].content, /敏感甲/)
})

test('显式思考最多等待 120 秒，普通请求沿用 45 秒，拒绝请求时不自动重发', async t => {
  const [, client] = await modules
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const service = provider('api.openai.com')
  const normal = start(client, service, { model: 'gpt-5.2', effort: 'auto' })
  const deep = start(client, service, { model: 'gpt-5.2', effort: 'high' })
  t.mock.timers.tick(45000)
  assert.match(normal.results[0][0], /超时/)
  assert.deepEqual(deep.results, [])
  t.mock.timers.tick(75000)
  assert.match(deep.results[0][0], /超时/)
  deep.answer({ content: '过期回复' })
  assert.equal(deep.results.length, 1)
  const rejected = start(client, service, { model: 'gpt-5.2', effort: 'high' })
  rejected.entry.success({ code: 400, data: '{"error":"推理内容或服务日志"}' })
  t.mock.timers.tick(120000)
  assert.equal(rejected.calls.length, 1)
  assert.equal(rejected.results.length, 1)
  assert.match(rejected.results[0][0], /自动思考档/)
  assert.doesNotMatch(rejected.results[0][0], /服务日志/)
})
