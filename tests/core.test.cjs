const assert = require('node:assert/strict')
const { test } = require('node:test')
const { setTimeout: delay } = require('node:timers/promises')

const modules = Promise.all([
  import('../watch/src/common/core/index.js'),
  import('../watch/src/common/core/codec.js'),
  import('../watch/src/common/core/transport.js')
]).then(results => results.map(result => result.default))

const config = {
  providers: [{
    id: 'service',
    name: '示例',
    baseUrl: 'https://models.example.invalid/v1/',
    key: 'fixture-credential',
    models: ['small', 'large']
  }],
  providerId: 'service',
  model: 'small',
  temperature: 0.3,
  maxTokens: 768,
  rounds: 1,
  phrases: ['今天做什么？']
}

function memory(initialConfig) {
  const values = new Map()
  const files = new Map()
  if (initialConfig) {
    values.set('velaai.config.v1', JSON.stringify({
      v: 1, config: initialConfig, phoneProviderId: initialConfig.providerId, phoneModel: initialConfig.model
    }))
  }
  return {
    values,
    files,
    storage: {
      get({ key, success }) { success(values.get(key) || '') },
      set({ key, value, success }) { values.set(key, value); success() }
    },
    file: {
      readText({ uri, success, fail }) {
        if (files.has(uri)) success({ text: files.get(uri) })
        else fail('', 301)
      },
      writeText({ uri, text, success }) { files.set(uri, text); success() }
    }
  }
}

function split(payload, id) {
  const encoded = Buffer.from(JSON.stringify(payload), 'utf8').toString('base64')
  return encoded.match(/.{1,640}/g).map((d, i, parts) => ({
    v: 1, t: 'part', id, i, n: parts.length, d
  }))
}

function phone(connected = true) {
  let sequence = 0
  const outgoing = []
  const payloads = []
  const buffers = new Map()
  const link = {
    getReadyState({ success }) { success({ status: connected ? 1 : 2 }) },
    send({ data }) {
      assert.equal(connected, true)
      outgoing.push(data)
      if (data.t !== 'part' || (control.skipAck && control.skipAck(data))) return
      const received = buffers.get(data.id) || []
      received[data.i] = data.d
      buffers.set(data.id, received)
      if (data.i === data.n - 1) {
        const json = Buffer.from(received.join(''), 'base64').toString('utf8')
        payloads.push(JSON.parse(json))
      }
      link.onmessage({ data: JSON.stringify({ v: 1, t: 'ack', id: data.id, i: data.i }) })
    }
  }

  const control = {
    outgoing,
    payloads,
    link,
    interconnect: { instance: () => link },
    configure(config, edits = []) {
      const frames = split({ kind: 'config', config, edits }, 'p-' + ++sequence)
      for (const frame of frames) link.onmessage({ data: JSON.stringify(JSON.stringify(frame)) })
      return frames
    },
    ping(full = false) { link.onmessage({ data: JSON.stringify({ v: 1, t: 'ping', full }) }) },
    disconnect() { connected = false; link.onclose({}) },
    reconnect() { connected = true; link.onopen({ isReconnected: true }) }
  }
  return control
}

async function until(predicate) {
  for (let count = 0; count < 300; count++) {
    if (predicate()) return
    await delay(5)
  }
  assert.fail('未等到预期状态')
}

function answer(request, content) {
  request.success({ code: 200, data: JSON.stringify({ choices: [{ message: { content } }] }) })
}

test('同步编码与标准 Base64 兼容并保留中文、表情和未配对代理字符', async () => {
  const [, codec] = await modules
  const payload = { kind: 'history', title: '中文 🌇', content: '一%\n二\t\ud800\u0000' }
  const encoded = codec.encode(payload)
  assert.equal(encoded, Buffer.from(JSON.stringify(payload), 'utf8').toString('base64'))
  assert.deepEqual(codec.decode(encoded), payload)
  assert.throws(() => codec.decode('形态无效'))
  assert.throws(() => codec.decode('////'))
})

test('分片逐片等待回执，在 2 秒后最多重试 3 次', async () => {
  const [, , createTransport] = await modules
  const scheduled = new Map()
  const frames = []
  const inbound = []
  const timings = []
  let sequence = 0
  const link = {
    getReadyState({ success }) { success({ status: 1 }) },
    send({ data }) { frames.push(data) }
  }
  const transport = createTransport({
    interconnect: { instance: () => link },
    onConnection() {},
    onPayload(payload) { inbound.push(payload) },
    onPing() {},
    schedule(fn, ms) { timings.push(ms); scheduled.set(++sequence, fn); return sequence },
    unschedule(id) { scheduled.delete(id) }
  })
  const runTimer = () => {
    assert.equal(scheduled.size, 1)
    const [[id, fn]] = scheduled
    scheduled.delete(id)
    fn()
  }
  const ack = frame => link.onmessage({ data: { v: 1, t: 'ack', id: frame.id, i: frame.i } })

  transport.refreshConnection()
  let outcome = null
  transport.sendPayload({ kind: 'history', text: '长消息'.repeat(180) }, error => { outcome = error })
  assert.equal(frames.length, 1)
  assert.equal(frames[0].d.length, 640)
  runTimer()
  assert.deepEqual(frames[0], frames[1])
  ack({ ...frames[1], i: 1 })
  assert.equal(frames.length, 2)
  ack(frames[1])
  runTimer()
  assert.equal(frames[2].i, 1)
  assert.equal(frames[2].id, frames[1].id)
  const current = frames[2]
  for (let i = 0; i < 4; i++) runTimer()
  assert.equal(outcome, '同步超时，请重试')
  assert.deepEqual(frames.slice(2), Array(4).fill(current))
  assert.deepEqual(timings, [2000, 2000, 0, 2000, 2000, 2000, 2000])

  frames.length = 0
  const payload = { kind: 'config', long: '妡'.repeat(190) }
  const [first, second] = split(payload, 'from-phone')
  link.onmessage(second)
  assert.equal(frames.length, 0)
  link.onmessage(first)
  link.onmessage(first)
  link.onmessage(second)
  link.onmessage(second)
  assert.deepEqual(frames.map(frame => frame.i), [0, 0, 1, 1])
  assert.deepEqual(inbound, [payload])
  transport.destroy()
})

test('发送符合接口约定，失败后可重试，并仅将设定轮数送入请求', async (t) => {
  const [createCore] = await modules
  const storage = memory(config)
  const requests = []
  let core = createCore({
    ...storage,
    fetch: { fetch: request => requests.push(request) },
    network: { getType: ({ success }) => success({ type: 'wifi' }) }
  })
  t.after(() => core.destroy())
  core.init()
  assert.equal(core.ready, true)
  assert.equal(core.networkType, 'wifi')
  core.newChat()
  assert.equal(core.chats.length, 0)

  core.send('第一问')
  core.send('忽略重复点击')
  assert.equal(requests.length, 1)
  const first = requests[0]
  assert.equal(first.url, 'https://models.example.invalid/v1/chat/completions')
  assert.equal(first.header.Authorization, 'Bearer ' + config.providers[0].key)
  assert.equal(first.method, 'POST')
  assert.deepEqual(JSON.parse(first.data), {
    model: 'small', messages: [{ role: 'user', content: '第一问' }],
    temperature: 0.3, max_tokens: 768, stream: false
  })
  first.success({ code: 401, data: '敏感响应正文 fixture-credential' })
  assert.match(core.error, /密钥/)
  assert.doesNotMatch(core.error, /fixture-credential|敏感响应/)
  assert.equal(core.busy, false)
  core.retry()
  assert.equal(requests.length, 2)
  assert.equal(requests[1].data, first.data)
  answer(requests[1], '第一答')
  core.send('第二问')
  answer(requests[2], '第二答')
  core.send('第三问')
  const messages = JSON.parse(requests[3].data).messages
  assert.deepEqual(messages.map(message => message.content), ['第二问', '第二答', '第三问'])
  answer(requests[3], '第三答')
  const chatId = core.activeId
  core.destroy()

  core = createCore(storage)
  core.init()
  core.openChat(chatId)
  assert.equal(core.activeId, chatId)
  assert.equal(core.chats[0].messages.length, 6)
})

test('缺少配置及 HTTP 地址时拦截请求，有效配置离线失败时保留用户消息', async (t) => {
  const [createCore] = await modules
  const storage = memory()
  const remote = phone()
  const requests = []
  const core = createCore({
    ...storage,
    interconnect: remote.interconnect,
    fetch: { fetch: request => requests.push(request) },
    network: {
      getType: ({ success }) => success({ type: 'none' })
    }
  })
  t.after(() => core.destroy())
  core.init()
  core.send('缺少配置')
  assert.match(core.error, /配置模型/)
  assert.equal(core.chats.length, 0)

  remote.configure({ ...config, providers: [{ ...config.providers[0], baseUrl: 'http://models.example.invalid/v1' }] })
  core.send('地址无效')
  assert.match(core.error, /HTTPS/)
  assert.equal(core.chats.length, 0)
  remote.configure(config)
  core.send('尚无网络')
  assert.match(core.error, /没有网络/)
  assert.equal(core.chats[0].messages[0].content, '尚无网络')
  assert.equal(requests.length, 0)
})

test('手动同步重新查询连接，忽略新查询、连接事件和销毁之前的结果', async (t) => {
  const [createCore] = await modules
  const queries = []
  const frames = []
  let available = false
  const link = {
    getReadyState(callbacks) { queries.push(callbacks) },
    send({ data }) { frames.push(data) }
  }
  const core = createCore({
    ...memory(),
    interconnect: { instance: () => available ? link : null }
  })
  t.after(() => core.destroy())
  core.init()
  assert.equal(core.status, '等待手机连接')
  assert.equal(queries.length, 0)

  available = true
  core.sync()
  queries[0].fail()
  core.sync()
  core.sync()
  queries[1].success({ status: 1 })
  assert.equal(frames.length, 0)
  queries[2].success({ status: 1 })
  link.onopen()
  assert.deepEqual(frames, [{ v: 1, t: 'hello' }])

  link.onclose()
  core.sync()
  link.onopen()
  queries[3].success({ status: 2 })
  assert.equal(core.status, '正在同步')
  assert.equal(frames.length, 2)

  link.onclose()
  core.sync()
  link.onclose()
  queries[4].success({ status: 1 })
  assert.equal(core.status, '等待手机连接')
  assert.equal(frames.length, 2)

  core.sync()
  const staleOpen = link.onopen
  core.destroy()
  queries[5].success({ status: 1 })
  staleOpen()
  assert.equal(frames.length, 2)
})

test('蓝牙网络可独立请求模型，断网重连后需手动重试', async (t) => {
  const [createCore] = await modules
  const remote = phone(false)
  const requests = []
  let changeNetwork
  const core = createCore({
    ...memory(config),
    interconnect: remote.interconnect,
    fetch: { fetch: request => requests.push(request) },
    network: {
      getType: ({ success }) => success({ type: 'bluetooth' }),
      subscribe: ({ callback }) => { changeNetwork = callback }
    }
  })
  t.after(() => core.destroy())
  core.init()
  assert.equal(core.status, '等待手机连接')
  assert.equal(core.networkType, 'bluetooth')
  core.send('蓝牙联网')
  assert.equal(requests.length, 1)
  answer(requests[0], '收到')

  changeNetwork({ type: 'none' })
  core.send('断网时提问')
  assert.match(core.error, /没有网络/)
  assert.equal(requests.length, 1)

  changeNetwork({ type: 'bluetooth' })
  remote.reconnect()
  remote.configure(config)
  await until(() => core.status === '已同步')
  assert.equal(requests.length, 1)
  core.retry()
  assert.equal(requests.length, 2)
  assert.equal(JSON.parse(requests[1].data).messages.at(-1).content, '断网时提问')
  answer(requests[1], '重试成功')
  assert.deepEqual(core.chats[0].messages.map(message => message.content), [
    '蓝牙联网', '收到', '断网时提问', '重试成功'
  ])
})

test('清除密钥后自动同步继续保持清除，手表主动同步恢复，同时保留有效的模型选择', async (t) => {
  const [createCore] = await modules
  const storage = memory()
  const remote = phone()
  let core = createCore({ ...storage, interconnect: remote.interconnect })
  t.after(() => core.destroy())
  core.init()
  assert.deepEqual(remote.outgoing[0], { v: 1, t: 'hello' })
  remote.configure(config)
  await until(() => core.status === '已同步')
  core.selectModel('service', 'large')
  core.clearKeys()
  assert.equal(core.config.providers[0].key, '')
  assert.doesNotMatch(storage.values.get('velaai.config.v1'), /fixture-credential/)
  core.destroy()

  core = createCore({ ...storage, interconnect: remote.interconnect })
  core.init()
  remote.configure(config)
  await until(() => core.status === '已同步')
  assert.equal(core.config.providers[0].key, '')
  assert.equal(core.config.model, 'large')
  core.sync()
  remote.configure(config)
  await until(() => core.status === '已同步')
  assert.equal(core.config.providers[0].key, config.providers[0].key)
  assert.equal(core.config.model, 'large')
})

test('历史支持增量、断线重传、全量、改名与删除优先', async (t) => {
  const [createCore] = await modules
  const storage = memory()
  const remote = phone()
  const requests = []
  const core = createCore({
    ...storage,
    interconnect: remote.interconnect,
    fetch: { fetch: request => requests.push(request) }
  })
  t.after(() => core.destroy())
  core.init()
  remote.configure(config)
  await until(() => core.status === '已同步')
  assert.deepEqual(remote.payloads, [{ kind: 'done' }])

  core.send('离线可见的问题')
  answer(requests[0], '长回复😊'.repeat(100))
  const firstId = core.activeId
  remote.skipAck = frame => frame.n > 1
  remote.configure(config)
  await until(() => remote.outgoing.some(frame => frame.t === 'part' && frame.n > 1))
  remote.disconnect()
  assert.equal(core.status, '等待手机连接')
  remote.skipAck = null
  remote.reconnect()
  remote.configure(config)
  await until(() => core.status === '已同步')
  const synced = remote.payloads.find(payload => payload.kind === 'history')
  assert.equal(synced.chats[0].id, firstId)
  assert.equal(synced.chats[0].messages[1].content, '长回复😊'.repeat(100))

  const settledCount = remote.payloads.length
  remote.ping()
  remote.configure(config)
  await until(() => core.status === '已同步')
  assert.deepEqual(remote.payloads.slice(settledCount), [{ kind: 'done' }])

  remote.ping(true)
  remote.configure(config, [{ id: firstId, title: '手机改名' }])
  await until(() => core.status === '已同步')
  assert.equal(remote.payloads.at(-2).chats[0].title, '手机改名')
  assert.equal(core.chats[0].title, '手机改名')

  core.send('等待完成时删除')
  remote.ping()
  remote.configure(config, [{ id: firstId, title: '重命名' }, { id: firstId, deleted: true }])
  answer(requests[1], '已经过时的回答')
  await until(() => core.status === '已同步')
  assert.equal(core.chats.length, 0)
  assert.deepEqual(remote.payloads.at(-2), { kind: 'history', chats: [], deleted: [firstId] })

  remote.ping(true)
  remote.configure(config, [{ id: firstId, title: '尝试恢复' }])
  await until(() => core.status === '已同步')
  assert.equal(core.chats.length, 0)
  assert.deepEqual(remote.payloads.at(-2).deleted, [firstId])
})

function thinkingConfig(effort = 'low') {
  const thinking = { small: { type: 'openai', effort }, large: { type: 'toggle', effort: 'none' } }
  const service = { ...config.providers[0], thinking }
  return { ...config, providers: [service, { ...service, id: 'other' }], thinkingMaxTokens: 3072 }
}

test('每个提供方和模型记忆各自档位，重启及普通同步保留，手机改默认只重置对应模型', async t => {
  const [createCore] = await modules
  const storage = memory()
  const remote = phone()
  const options = { ...storage, interconnect: remote.interconnect }
  let core = createCore(options)
  t.after(() => core.destroy())
  core.init()
  remote.configure(thinkingConfig())
  await until(() => core.status === '已同步')
  assert.equal(core.thinkingOptions().effort, 'low')
  core.selectEffort('high')
  core.selectModel('service', 'large')
  core.selectEffort('high')
  assert.equal(core.thinkingOptions().effort, 'none')
  core.selectEffort('enabled')
  core.selectModel('other', 'small')
  assert.equal(core.thinkingOptions().effort, 'low')
  core.selectEffort('auto')
  core.destroy()
  core = createCore(options)
  core.init()
  assert.equal(core.thinkingOptions().effort, 'auto')
  remote.configure({ ...thinkingConfig(), thinkingMaxTokens: 5120 })
  await until(() => core.status === '已同步')
  assert.equal(core.thinkingOptions().effort, 'auto')
  core.selectModel('service', 'small')
  assert.equal(core.thinkingOptions().effort, 'high')
  const next = thinkingConfig()
  next.providers[0] = thinkingConfig('medium').providers[0]
  remote.configure(next)
  await until(() => core.status === '已同步')
  assert.equal(core.thinkingOptions().effort, 'medium')
  core.selectModel('other', 'small')
  assert.equal(core.thinkingOptions().effort, 'auto')
  core.selectModel('service', 'large')
  assert.equal(core.thinkingOptions().effort, 'enabled')
  next.providers[0].models = ['small']
  remote.configure(next)
  await until(() => core.status === '已同步')
  remote.configure(thinkingConfig())
  await until(() => core.status === '已同步')
  core.selectModel('service', 'large')
  assert.equal(core.thinkingOptions().effort, 'none')
})

test('发送时固定档位，空答案不落盘，手动重试采用新档位且只保留最终正文', async t => {
  const [createCore] = await modules
  const storage = memory(thinkingConfig())
  const requests = []
  const core = createCore({ ...storage, fetch: { fetch: r => requests.push(r) } })
  t.after(() => core.destroy())
  core.init()
  core.send('请解释 <think> 的用途')
  core.selectEffort('none')
  const first = JSON.parse(requests[0].data)
  assert.equal(first.reasoning_effort, 'low')
  assert.equal(first.max_completion_tokens, 3072)
  answer(requests[0], '<think>不可外发甲')
  assert.match(core.error, /未收到最终答案/)
  assert.equal(core.busy, false)
  assert.equal(core.chats[0].messages.length, 1)
  assert.equal(requests.length, 1)
  core.retry()
  const second = JSON.parse(requests[1].data)
  assert.equal(second.reasoning_effort, 'none')
  assert.equal(second.max_completion_tokens, config.maxTokens)
  requests[1].success({ code: 200, data: { choices: [{ message: {
    reasoning_content: '不可外发乙', content: '<think>不可外发丙</think>可见答案'
  } }] } })
  assert.deepEqual(core.chats[0].messages.map(m => m.content), ['请解释 <think> 的用途', '可见答案'])
  core.send('继续')
  for (const data of [...storage.files.values(), ...storage.values.values(), requests[2].data]) {
    assert.doesNotMatch(data, /不可外发|reasoning_content/)
  }
})

test('旧记录的原文不批量改写，手表阅读及全量同步都过滤旧助手消息', async t => {
  const [createCore] = await modules
  const storage = memory(config)
  const remote = phone()
  const messages = [
    { role: 'user', content: '<think>问题</think>' },
    { role: 'assistant', content: '<think>历史推理甲</think>已过滤' },
    { role: 'user', content: '下一问' },
    { role: 'assistant', content: '<analysis>历史推理乙' }
  ]
  const history = JSON.stringify({ v: 1, revision: 1, chats: [{ id: 'old', updated: 12, title: '旧会话', messages }] })
  storage.files.set('internal://files/velaai-history-0.json', history)
  const core = createCore({ ...storage, interconnect: remote.interconnect })
  t.after(() => core.destroy())
  core.init()
  assert.equal(core.config.thinkingMaxTokens, 4096)
  assert.equal(core.answerText(core.chats[0].messages[1]), '已过滤')
  assert.equal(core.answerText(core.chats[0].messages[3]), '')
  remote.ping(true)
  remote.configure(config)
  await until(() => core.status === '已同步')
  const synced = remote.payloads.find(p => p.kind === 'history').chats[0]
  assert.deepEqual(synced.messages.map(m => m.content), ['<think>问题</think>', '已过滤', '下一问'])
  assert.equal(synced.updated, 12)
  assert.deepEqual([...storage.files.values()], [history])
})

test('长回答按标点分段，不截断表情，简化标记时保留正文', async () => {
  const { default: paragraphs } = await import('../watch/src/common/paragraphs.js')
  const content = '测'.repeat(299) + '🧭示例' + '回答'.repeat(400)
  const parts = paragraphs(content)
  assert.equal(parts.join(''), content)
  assert.ok(parts.every(part => part.length <= 300 && !/[\ud800-\udbff]$/.test(part)))
  assert.equal(paragraphs('## 标题\n**重点**和`代码`').join(''), '标题\n重点和代码')
})

const withSearch = {
  ...config,
  search: {
    defaultProvider: 'tavily', maxResults: 4,
    providers: ['tavily', 'exa', 'deepseek'].map(id => ({
      id, baseUrl: 'https://example.invalid/' + id, key: 'fixture-' + id
    }))
  }
}

function searchHit(req) {
  req.success({ code: 200, data: { results: [{ url: 'https://example.invalid/doc', content: '当次检索摘要' }] } })
}

test('旧版默认上限自动迁移，按模型过滤覆盖值及未知属性', async () => {
  const [createCore] = await modules
  const core = createCore(memory({ ...config, maxTokens: 512, thinkingMaxTokens: 4096,
    modelOutputLimits: { service: { small: 393216, large: 0, invalid: 1024 }, unknown: { small: 25 } } }))
  core.init()
  assert.equal(core.config.outputMode, 'auto')
  assert.equal(core.config.thinkingOutputMode, 'auto')
  assert.deepEqual(JSON.parse(JSON.stringify(core.config.modelOutputLimits)), { service: { small: 393216 } })
  core.destroy()
  const manual = createCore(memory({ ...config, thinkingMaxTokens: 8192 }))
  manual.init()
  assert.equal(manual.config.outputMode, 'manual')
  assert.equal(manual.config.thinkingOutputMode, 'manual')
  manual.destroy()
})

test('搜索选择重启后保留，默认值改变时更新，服务撤销时停止请求并关闭联网', async () => {
  const [createCore] = await modules
  const store = memory(withSearch)
  const first = createCore(store)
  first.init()
  assert.equal(first.searchEnabled, false)
  first.toggleSearch()
  first.selectSearch('exa')
  first.destroy()
  const remote = phone()
  const sent = []
  const core = createCore({ ...store, interconnect: remote.interconnect, fetch: { fetch(req) { sent.push(req) } } })
  core.init()
  remote.configure(withSearch)
  assert.equal(core.searchId, 'exa')
  assert.equal(core.searchEnabled, true)
  remote.configure({ ...config, search: { ...withSearch.search, defaultProvider: 'deepseek' } })
  assert.equal(core.searchId, 'deepseek')
  core.send('天气')
  remote.configure({ ...config, search: { ...withSearch.search, providers: withSearch.search.providers.slice(0, 2) } })
  assert.equal(core.busy, false)
  assert.equal(core.searchEnabled, false)
  searchHit(sent[0])
  assert.equal(sent.length, 1)
  core.toggleSearch()
  core.retry()
  core.clearKeys()
  assert.equal(core.busy, false)
  assert.equal(core.searchEnabled, false)
  remote.configure(withSearch)
  assert.equal(core.config.search.providers.length, 0)
  assert.doesNotMatch(store.values.get('velaai.config.v1'), /fixture-/)
  core.destroy()
})

test('重新生成使用新选择和同一问题，失败或取消保留旧答案，成功仅替换末条', async () => {
  const [createCore] = await modules
  const store = memory(withSearch)
  const sent = []
  const core = createCore({ ...store, fetch: { fetch(req) { sent.push(req) } } })
  core.init()
  core.send('前一轮')
  answer(sent.shift(), '上下文')
  core.send('当前问题')
  answer(sent.shift(), '原答')
  const before = core.chats[0]
  core.selectSearchMode('direct')
  core.toggleSearch()
  core.regenerate()
  assert.equal(core.pendingId, before.id)
  assert.match(core.progress, /搜索/)
  const canceled = sent.shift()
  core.cancel()
  searchHit(canceled)
  assert.equal(sent.length, 0)
  assert.equal(core.chats[0], before)
  core.regenerate()
  sent.shift().success({ code: 200, data: { results: [] } })
  assert.match(core.error, /搜索/)
  assert.equal(core.chats[0], before)
  core.selectModel('service', 'large')
  core.regenerate()
  core.selectModel('service', 'small')
  const req = sent.shift()
  assert.equal(JSON.parse(req.data).query, '当前问题')
  assert.doesNotMatch(req.data, /前一轮|原答|上下文/)
  searchHit(req)
  assert.match(core.progress, /思考/)
  const model = sent.shift()
  assert.equal(JSON.parse(model.data).model, 'large')
  assert.match(model.data, /当次检索摘要/)
  assert.match(model.data, /上下文/)
  assert.doesNotMatch(model.data, /原答/)
  model.success({ code: 500 })
  assert.equal(core.chats[0], before)
  core.regenerate()
  searchHit(sent.shift())
  model.success({ code: 200, data: {} })
  sent.shift().success({ code: 200, data: { choices: [{ finish_reason: 'length', message: { content: '<think>推理</think>新答' } }] } })
  assert.equal(core.pendingId, '')
  assert.deepEqual(core.chats[0].messages.map(m => m.content), ['前一轮', '上下文', '当前问题', '新答'])
  assert.ok(core.chats[0].updated > before.updated)
  assert.doesNotMatch([...store.files.values()].join(''), /当次检索摘要|推理/)
  core.destroy()
  const restored = createCore(store)
  restored.init()
  assert.equal(restored.chats[0].messages.at(-1).truncated, true)
  restored.destroy()
})

test('搜索失败时停止，关闭联网重试复用问题，模型迟到回调不得覆盖答案', async () => {
  const [createCore] = await modules
  const sent = []
  const core = createCore({ ...memory(withSearch), fetch: { fetch(req) { sent.push(req) } } })
  core.init()
  core.selectSearchMode('direct')
  core.toggleSearch()
  core.send('查询')
  sent.shift().success({ code: 429 })
  assert.equal(sent.length, 0)
  assert.equal(core.busy, false)
  core.toggleSearch()
  core.retry()
  const stale = sent.shift()
  core.cancel()
  core.retry()
  answer(stale, '迟到')
  assert.equal(core.busy, true)
  answer(sent.shift(), '回答')
  assert.deepEqual(core.chats[0].messages.map(m => m.content), ['查询', '回答'])
  core.destroy()
})

test('超出蓝牙单次载荷的会话保留待同步标记，其他会话继续传输', async () => {
  const [createCore, codec] = await modules
  const data = { text: '中文🌇' }
  const bytes = Buffer.byteLength(JSON.stringify(data))
  assert.equal(codec.encode(data, bytes - 1), null)
  assert.equal(codec.encode(data, bytes), codec.encode(data))
  const store = memory(config)
  const remote = phone()
  const chats = ['big', 'normal'].map((id, i) => ({ id, title: id, updated: 3 - i,
    messages: [{ role: 'user', content: i ? '普通' : '大'.repeat(660000) }] }))
  store.files.set('internal://files/velaai-history-0.json', JSON.stringify({ v: 1, revision: 1, chats, dirty: ['big', 'normal'] }))
  const core = createCore({ ...store, interconnect: remote.interconnect })
  core.init()
  remote.configure(config)
  await until(() => core.status.includes('太长'))
  assert.deepEqual(remote.payloads.map(p => p.kind), ['history', 'done'])
  assert.equal(remote.payloads[0].chats[0].id, 'normal')
  assert.deepEqual(JSON.parse(store.files.get('internal://files/velaai-history-1.json')).dirty, ['big'])
  core.destroy()
})

test('智能搜索的追问按启动时的选择执行，关键词、摘要和推理不写入历史', async () => {
  const [createCore] = await modules
  const store = memory(withSearch)
  const sent = []
  const core = createCore({ ...store, fetch: { fetch(req) { sent.push(req) } } })
  core.init()
  core.toggleSearch()
  core.send('杭州天气怎么样')
  assert.equal(JSON.parse(sent[0].data).tools[0].function.name, 'search_web')
  answer(sent.shift(), '晴')
  core.send('明天呢')
  const first = sent.shift()
  assert.match(first.data, /杭州/)
  core.selectSearch('exa')
  core.selectSearchMode('direct')
  first.success({ code: 200, data: { choices: [{ message: { reasoning_content: '不保存的分析', tool_calls: [
    { type: 'function', function: { name: 'search_web', arguments: JSON.stringify({ query: '杭州 明日天气' }) } }
  ] } }] } })
  const lookup = sent.shift()
  assert.match(lookup.url, /tavily/)
  assert.equal(JSON.parse(lookup.data).query, '杭州 明日天气')
  searchHit(lookup)
  const final = sent.shift()
  assert.match(final.data, /当次检索摘要/)
  assert.doesNotMatch(final.data, /不保存的分析/)
  answer(final, '有雨')
  assert.deepEqual(core.chats[0].messages.map(m => m.content), ['杭州天气怎么样', '晴', '明天呢', '有雨'])
  assert.doesNotMatch([...store.files.values()].join(''), /杭州 明日天气|当次检索摘要|不保存的分析/)
  core.destroy()
  const next = createCore(store)
  next.init()
  assert.equal(next.searchMode, 'direct')
  next.destroy()
})

test('旧版已开启联网的用户保留原文模式，手动选择智能后重启生效', async () => {
  const [createCore] = await modules
  const store = memory(withSearch)
  const key = 'velaai.config.v1'
  store.values.set(key, JSON.stringify({ ...JSON.parse(store.values.get(key)), searchId: 'exa', searchEnabled: true }))
  const old = createCore(store)
  old.init()
  assert.equal(old.searchMode, 'direct')
  old.selectSearchMode('smart')
  old.destroy()
  const next = createCore(store)
  next.init()
  assert.equal(next.searchMode, 'smart')
  assert.equal(next.searchEnabled, true)
  next.destroy()
})
