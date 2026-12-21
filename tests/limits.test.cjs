const assert = require('node:assert/strict')
const { test } = require('node:test')

const client = import('../watch/src/common/core/client.js').then(module => module.default)

function start(api, host, model, settings = {}) {
  const sent = []
  const received = []
  const config = {
    rounds: 1, temperature: 0.7, maxTokens: 512, thinkingMaxTokens: 4096,
    outputMode: 'auto', thinkingOutputMode: 'auto', ...settings, model
  }
  const cancel = api.request({ fetch: request => sent.push(request) }, {
    id: 'my-service', baseUrl: 'https://' + host + '/v1', key: 'test-key'
  }, config, [{ role: 'user', content: '问题' }], (...args) => received.push(args))
  return { sent, received, cancel, body: JSON.parse(sent[0].data) }
}

test('DeepSeek 请求使用完整 384K，显式开启思考也遵循自动上限', async () => {
  const api = await client
  for (const model of ['deepseek-flash', 'deepseek-v4-flash', 'deepseek-v4-pro']) {
    const normal = start(api, 'api.deepseek.com', model)
    const thinking = start(api, 'api.deepseek.com', model, { effort: 'high' })
    normal.cancel()
    thinking.cancel()
    assert.equal(normal.body.max_tokens, 393216)
    assert.equal(thinking.body.max_tokens, 393216)
    assert.deepEqual(thinking.body.thinking, { type: 'enabled' })
  }
})

test('常用模型匹配官方主机，未知模型让服务端决定输出上限', async () => {
  const api = await client
  const cases = [
    ['api.openai.com', 'gpt-5.2-2025-12-11', 'max_completion_tokens', 128000],
    ['api.openai.com', 'gpt-5.4-mini', 'max_completion_tokens', 128000],
    ['api.openai.com', 'gpt-5.6', 'max_completion_tokens', 128000],
    ['api.openai.com', 'gpt-4.1-mini', 'max_tokens', 32768],
    ['api.openai.com', 'gpt-4o-mini', 'max_tokens', 16384],
    ['api.openai.com', 'o3-2025-04-16', 'max_completion_tokens', 100000],
    ['dashscope.aliyuncs.com', 'qwen-plus', 'max_tokens', 32768],
    ['dashscope-intl.aliyuncs.com', 'qwen-max-latest', 'max_tokens', 8192],
    ['api.openai.com.example.invalid', 'gpt-5.2', 'max_tokens', undefined],
    ['api.openai.com', 'unknown-model', 'max_tokens', undefined],
    ['api.deepseek.com', 'deepseek-reasoner', 'max_tokens', 65536]
  ]
  for (const [host, model, field, value] of cases) {
    const request = start(api, host, model)
    request.cancel()
    assert.equal(request.body[field], value, model)
  }
})

test('逐模型、共享思考和普通手动设置按优先级生效并受模型上限约束', async () => {
  const api = await client
  const host = 'api.openai.com'
  const model = 'gpt-5.2'
  const settings = { outputMode: 'manual', maxTokens: 1200, thinkingOutputMode: 'manual', thinkingMaxTokens: 2600 }
  for (const [extra, expected] of [
    [{ effort: 'none' }, 1200],
    [{ effort: 'high' }, 2600],
    [{ effort: 'high', thinkingOutputMode: 'auto' }, 1200],
    [{ effort: 'high', modelOutputLimits: { 'my-service': { [model]: 800 } } }, 800],
    [{ effort: 'high', modelOutputLimits: { 'my-service': { [model]: 999999 } } }, 128000],
    [{ effort: 'high', modelOutputLimits: { 'other-service': { [model]: 500 } } }, 2600]
  ]) {
    const request = start(api, host, model, { ...settings, ...extra })
    request.cancel()
    assert.equal(request.body.max_completion_tokens, expected)
  }
  const separate = start(api, 'dashscope.aliyuncs.com', 'qwen-plus', { effort: 'xhigh' })
  separate.cancel()
  assert.equal(separate.body.max_tokens, 32768)
  assert.equal(separate.body.thinking_budget, 4096)
})

test('长输出请求延长应用等待时间，截断仍返回已有最终答案', async t => {
  const api = await client
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const request = start(api, 'api.deepseek.com', 'deepseek-v4-pro')
  t.mock.timers.tick(45000)
  assert.equal(request.received.length, 0)
  request.sent[0].success({
    code: 200,
    data: { choices: [{ finish_reason: 'length', message: { content: '<think>内部分析</think>截断前的正文' } }] }
  })
  t.mock.timers.tick(75000)
  assert.deepEqual(request.received, [['', '截断前的正文', true]])
})
