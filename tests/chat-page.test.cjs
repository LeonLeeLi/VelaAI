const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const { test } = require('node:test')
const { runInNewContext } = require('node:vm')
const { answerPage } = require('../watch/src/common/paragraphs.js')

function setup(name = 'chat') {
  const opened = []
  const calls = []
  const services = [
    { id: 'exa', name: 'Exa', key: '模拟密钥' },
    { id: 'tavily', name: 'Tavily', key: '另一项模拟密钥' }
  ]
  const core = {
    activeId: 'first', pendingId: '', busy: false, progress: '', error: '',
    searchEnabled: false, searchId: 'exa', searchMode: 'smart',
    selectSearchMode(mode) { this.searchMode = mode },
    config: { model: '模型', providers: [], search: { providers: services } },
    chats: [{ id: 'first', messages: [{ role: 'user', content: '问题' }] }],
    thinkingOptions: () => ({ efforts: [] }),
    answerText: message => message.content,
    regenerate() { calls.push('重新生成') },
    retry() { calls.push('重试') },
    cancel() { calls.push('取消') },
    selectSearch(id) { calls.push(id) },
    toggleSearch() { this.searchEnabled = !this.searchEnabled }
  }
  const app = { core, session: { draft: '' } }
  const ui = {
    modelTitle: value => value, effortLabel: value => value,
    open: value => opened.push(value),
    show: page => page.renderState(core)
  }
  const file = join(__dirname, '../watch/src/pages', name, 'index.ux')
  const script = readFileSync(file, 'utf8').match(/<script>([\s\S]*?)<\/script>/)[1]
    .replace(/^import .+$/gm, '').replace('export default', 'view =')
  const context = { answerPage, ui }
  runInNewContext(script, context, { filename: file })
  const page = { ...context.view, ...context.view.private, $app: { $def: app }, $element: () => null }
  return { page, core, app, calls, opened }
}

test('长回答逐页显示，遵循代理对边界并保留原文', () => {
  const { page, core } = setup()
  const content = '字'.repeat(519) + '𠮷😀' + '界'.repeat(1600)
  const assistant = { role: 'assistant', content, truncated: true }
  core.chats[0].messages.push(assistant)
  page.renderState(core)
  assert.equal(page.answer.join(''), content.slice(0, 519))
  assert.equal(page._answerOffsets.length, 1)
  assert.equal(page.answerForward, '下页')
  page.nextAnswer()
  assert.match(page.answer.join(''), /^𠮷😀/)
  page.previousAnswer()
  let actual = page.answer.join('')
  while (page.answerForward) {
    page.nextAnswer()
    assert.ok(page.answer.length <= 2)
    actual += page.answer.join('')
  }
  assert.equal(actual, content)
  assert.equal(page.truncated, true)
  assert.equal(assistant.content, content)
})

test('重新生成只对应最后一轮，忙时保留旧回答并允许取消', () => {
  const { page, core, calls } = setup()
  core.chats[0].messages.push(
    { role: 'assistant', content: '第一轮答案' },
    { role: 'user', content: '下一问' },
    { role: 'assistant', content: '原答案' }
  )
  page.renderState(core)
  page.previous()
  page.regenerate()
  assert.deepEqual(calls, [])
  page.next()
  page.regenerate()
  assert.deepEqual(calls, ['重新生成'])
  core.busy = true
  core.pendingId = 'first'
  core.progress = '正在联网搜索…'
  page.renderState(core)
  assert.equal(page.busy, true)
  assert.equal(page.progress, '正在联网搜索…')
  assert.equal(page.answer.join(''), '原答案')
  assert.equal(page.canRegenerate, false)
  page.cancelRequest()
  assert.deepEqual(calls, ['重新生成', '取消'])
  core.error = '搜索超时'
  core.busy = false
  page.renderState(core)
  page.recover()
  assert.equal(calls.at(-1), '重新生成')
})

test('其他会话正在请求时可打开键盘且可切换联网模式', () => {
  const { page, core, opened, app, calls } = setup()
  core.busy = true
  core.pendingId = 'another-chat'
  page.renderState(core)
  assert.equal(page.busy, false)
  page.cancelRequest()
  assert.deepEqual(calls, [])
  page.edit()
  page.toggleSearch()
  assert.equal(core.searchEnabled, true)
  assert.deepEqual(opened, ['ime'])
  core.searchEnabled = false
  core.config.search.providers = []
  page.toggleSearch()
  assert.equal(app.openSearchSettings, true)
  assert.deepEqual(opened, ['ime', 'models'])
})

test('模型页面允许切换搜索服务，展示状态时不读取密钥', () => {
  const { page, app, core, calls } = setup('models')
  app.openSearchSettings = true
  page.onShow()
  assert.equal(page.choosingSearch, true)
  assert.equal(app.openSearchSettings, false)
  assert.equal(page.searchRows.find(row => row.chosen).name, 'Exa')
  assert.doesNotMatch(JSON.stringify(page.searchRows), /key|密钥/)
  page.directMode()
  page.renderState(core)
  assert.match(page.modeHint, /原文/)
  page.smartMode()
  page.renderState(core)
  assert.match(page.modeHint, /上文/)
  page.chooseSearch(1)
  assert.deepEqual(calls, ['tavily'])
  page.toggleSearch()
  assert.equal(core.searchEnabled, true)
})
