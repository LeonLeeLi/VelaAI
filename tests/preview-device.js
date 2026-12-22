// 仅供独立预览包使用。用模拟手机走真实分片协议，用固定回答检查圆屏排版。
import codec from './common/core/codec.js'

let serial = 0
const phone = {
  getReadyState({ success }) { success({ status: 1 }) },
  send({ data }) {
    const deliver = frame => setTimeout(() => {
      if (phone.onmessage) phone.onmessage({ data: JSON.stringify(frame) })
    }, 40)
    if (data.t === 'hello') {
      const id = 'demo-' + (++serial)
      const config = {
        providers: [
          { id: 'a', name: '演示提供方', baseUrl: 'https://example.invalid/v1', key: 'demo',
            models: ['gpt-5.2', 'deepseek-flash'],
            thinking: {
              'gpt-5.2': { type: 'openai', effort: 'low' },
              'deepseek-flash': { type: 'deepseek', effort: 'auto' }
            } },
          { id: 'b', name: '自定义服务', baseUrl: 'https://example.invalid/v1', key: 'demo',
            models: ['example/long-model-name-for-display-validation', 'qwen-plus'],
            thinking: { 'qwen-plus': { type: 'budget', effort: 'auto' } } }
        ],
        providerId: 'a', model: 'gpt-5.2', rounds: 6, maxTokens: 512, thinkingMaxTokens: 4096, temperature: 0.7,
        search: { defaultProvider: 'tavily', maxResults: 5,
          providers: ['tavily', 'deepseek', 'exa'].map(service => ({
            id: service, baseUrl: 'https://example.invalid/' + service, key: 'demo'
          })) },
        phrases: ['为什么天空是蓝色的？', '请举一个例子', '没有结果', '搜索失败', '分页演示', '仅返回思考', '测试连接失败', '你好', '翻译成英文：']
      }
      const encoded = codec.encode({ kind: 'config', config, edits: [] })
      const n = Math.ceil(encoded.length / 640)
      for (let i = 0; i < n; i++) {
        deliver({ v: 1, t: 'part', id, i, n, d: encoded.slice(i * 640, i * 640 + 640) })
      }
    } else if (data.t === 'part') {
      deliver({ v: 1, t: 'ack', id: data.id, i: data.i })
    }
  }
}

let count = 0
let failed = false
const fetch = {
  fetch(request) {
    const body = JSON.parse(request.data)
    if (body.query) {
      const snippet = '蓝光更容易散射。'
      const hit = { title: '模拟资料', url: 'https://example.invalid/article',
        content: snippet, highlights: [snippet], summary: snippet }
      setTimeout(() => request.success({ code: body.query === '搜索失败' ? 429 : 200,
        data: { results: body.query === '没有结果' ? [] : [hit] } }), 1300)
      return
    }
    const questions = body.messages
    const last = questions[questions.length - 1].content
    if (body.tools && !request.data.includes('蓝光更容易散射。') &&
        (last === '为什么天空是蓝色的？' || last === '搜索失败' || last === '没有结果')) {
      const query = last === '为什么天空是蓝色的？' ? '蓝天 瑞利散射' : last
      setTimeout(() => request.success({ code: 200, data: { choices: [{
        finish_reason: 'tool_calls', message: { role: 'assistant', content: null, tool_calls: [{
          id: 'lookup', type: 'function', function: { name: 'search_web', arguments: JSON.stringify({ query }) }
        }] }
      }] } }), 800)
      return
    }
    let content = '你好！有什么想了解的？'
    if (last.indexOf('天空') !== -1) {
      content = '阳光穿过大气时，空气分子更容易把波长较短的蓝光散射到各个方向。\n\n所以，即使没有直视太阳，我们也能从四面八方看到蓝光。这个现象叫**瑞利散射**。\n\n日落时，阳光穿过更厚的大气，蓝光大多已经散射掉，剩下的红光和橙光就格外显眼。'
    } else if (last.indexOf('例子') !== -1) {
      content = '傍晚的晚霞就是一个例子。阳光斜着穿过大气，抵达你眼睛的光偏向红色。'
    }
    if (last.indexOf('分页演示') !== -1) content = Array(33).join('这是用于检查圆屏长答案分页的模拟文字。🌇')
    content += '（演示 ' + (++count) + '）'
    setTimeout(() => {
      if (!failed && last.indexOf('连接失败') !== -1) {
        failed = true
        request.success({ code: 429, data: '' })
      } else {
        const finalText = last.indexOf('仅返回思考') === -1 ? content : ''
        request.success({ code: 200, data: { choices: [{ message: {
          reasoning_content: '模拟推理字段', content: '<think>模拟标签内容</think>' + finalText
        } }] } })
      }
    }, 1900)
  }
}

export default { fetch, interconnect: { instance() { return phone } } }
