const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const { runInNewContext } = require('node:vm')
const { default: Keyboard } = require('../watch/src/common/ime/keyboard.js')

const file = join(__dirname, '../watch/src/pages/ime/index.ux')
const source = readFileSync(file, 'utf8').match(/<script>([\s\S]+)<\/script>/)[1]
const script = source.replace(/^import .+$/gm, '').replace('export default', 'page =')

function setup(draft = '') {
  const queue = new Map()
  let id = 0
  const session = { draft }
  const context = {
    Keyboard, router: { back() {} },
    setTimeout(fn) { queue.set(++id, fn); return id },
    clearTimeout(token) { queue.delete(token) }
  }
  runInNewContext(script, context, { filename: file })
  const page = { ...context.page, ...context.page.private, $app: { $def: { session } } }
  page.onInit()
  page.onShow()
  function flush() {
    for (const [token, fn] of queue) { queue.delete(token); fn() }
  }
  return { page, session, queue, flush }
}

function touch(key, identifier = 0) {
  const [clientX, clientY] = {
    2: [188, 248], 4: [99, 302], 6: [277, 302], delete: [366, 248], footer: [320, 406]
  }[key]
  return { changedTouches: [{ clientX, clientY, identifier }] }
}

function tap(page, key) {
  page.beginKey(key, touch(key))
  page.endKey(touch(key))
}

test('快速抬手逐键生效，候选只排队刷新一次，键帽保持原引用', () => {
  const { page, queue, flush } = setup()
  const labels = page.labels
  for (const keys of ['426', '222']) {
    for (let i = 0; i < 30; i++) {
      for (const key of keys) tap(page, key)
      assert.equal(page.composition, keys)
      assert.equal(queue.size, 1)
      assert.equal(page.c0, '')
      flush()
      assert.equal(page.c0, page.keyboard.candidateAt(0))
      for (let remaining = 2; remaining >= 0; remaining--) {
        tap(page, 'delete')
        assert.equal(page.composition, keys.slice(0, remaining))
      }
      flush()
      assert.equal(page.labels, labels)
      assert.equal(page.c0, '')
    }
  }
})

test('重复抬手、滑出后滑回、取消、跨键抬手均不额外输入', () => {
  const { page } = setup()
  tap(page, '4')
  page.endKey(touch('4'))
  page.beginKey('6', touch('6'))
  page.moveKey(touch('2'))
  page.endKey(touch('6'))
  page.beginKey('2', touch('2'))
  page.cancelKey(touch('2'))
  page.endKey(touch('2'))
  page.beginKey('2', touch('2'))
  page.endKey(touch('6'))
  assert.equal(page.composition, '4')
  page.beginKey('2', touch('2', 8))
  page.beginKey('6', touch('6', 9))
  page.endKey(touch('2', 8))
  page.endKey(touch('6', 9))
  assert.equal(page.composition, '426')
})

test('候选刷新前选字、完成和切换模式读取最新输入', () => {
  const { page, flush, queue, session } = setup()
  tap(page, '4')
  flush()
  tap(page, '2')
  tap(page, '6')
  page.tapCandidateLine({ clientX: 110 })
  assert.equal(page.draft, '好')
  assert.equal(queue.size, 0)
  page.toggleNumbers()
  assert.equal(page.labels.k2, '2')
  tap(page, '2')
  tap(page, 'footer')
  page.toggleNumbers()
  tap(page, '6')
  tap(page, '4')
  page.confirm()
  assert.equal(session.draft, '好20你')
  assert.equal(queue.size, 0)
})

test('按最新一页的槽位选字，短页居中，左右翻页不提交文字', () => {
  const { page, flush } = setup()
  tap(page, '6')
  tap(page, '4')
  flush()
  assert.equal(page.c0, '你')
  page.tapCandidateLine({ clientX: 412 })
  assert.equal(page.candidatePrevious, true)
  page.tapCandidateLine({ clientX: 55 })
  assert.equal(page.c0, '你')
  assert.equal(page.draft, '')
  page.tapCandidateLine({ clientX: 110 })
  page.switchLanguage()
  tap(page, '2')
  page.tapCandidateLine({ clientX: 110 })
  assert.equal(page.draft, '你')
  page.tapCandidateLine({ clientX: 233 })
  assert.equal(page.draft, '你b')
})

test('候选翻页仅写入变化的字段，保持草稿和拼音行原样', () => {
  const { page, flush } = setup('草稿')
  tap(page, '6')
  tap(page, '4')
  flush()
  const writes = []
  const watched = new Proxy(page, {
    set(target, field, value) {
      writes.push(field)
      target[field] = value
      return true
    }
  })
  watched.nextCandidates()
  assert.ok(writes.includes('c0'))
  assert.ok(writes.every(name => /^(pending|candidateNext|candidatePrevious|c[0-4])$/.test(name)))
})

test('页面隐藏或退出时清除候选任务与未抬起的触点', () => {
  for (const action of ['cancel', 'onHide', 'onDestroy']) {
    const { page, queue, flush, session } = setup('原稿')
    tap(page, '6')
    page.beginKey('4', touch('4'))
    page[action]()
    assert.equal(queue.size, 0)
    flush()
    page.endKey(touch('4'))
    assert.equal(page.composition, '6')
    assert.equal(session.draft, '原稿')
    assert.equal(page.c0, '')
  }
})
