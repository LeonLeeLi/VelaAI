const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const assert = require('node:assert/strict')
const { test } = require('node:test')
const { runInNewContext } = require('node:vm')
const { default: Keyboard } = require('../watch/src/common/ime/keyboard.js')

function tap(keyboard, keys) {
  for (const key of keys) keyboard.pressKey(key)
}

test('九键拼音可选读音、候选字，并用空格提交当前候选', () => {
  const keyboard = new Keyboard('')
  tap(keyboard, '64')
  assert.equal(keyboard.view().pinyins[0].label, 'ni')
  assert.equal(keyboard.view().candidates[0].char, '你')
  keyboard.selectPinyin('mi')
  assert.equal(keyboard.view().pinyins.find(option => option.active).label, 'mi')
  assert.notEqual(keyboard.view().candidates[0].char, '你')
  keyboard.selectPinyin('ni')
  keyboard.chooseCandidate('你')

  tap(keyboard, '426')
  keyboard.space()
  assert.equal(keyboard.text, '你好')
  keyboard.space()
  assert.equal(keyboard.text, '你好 ')

  tap(keyboard, '58')
  assert.ok(keyboard.view().pinyins.some(option => option.label === 'lü'))
})

test('拼音与候选分别翻页，换拼音后回到候选第一页', () => {
  const keyboard = new Keyboard('')
  tap(keyboard, '64')
  const first = keyboard.view()
  assert.ok(first.pinyinNext)
  assert.ok(first.candidateNext)
  keyboard.moveCandidates(1)
  const second = keyboard.view()
  assert.deepEqual(second.pinyins, first.pinyins)
  assert.ok(second.candidatePrevious)
  assert.notDeepEqual(second.candidates, first.candidates)

  keyboard.movePinyin(1)
  const pinyinPage = keyboard.view()
  assert.notDeepEqual(pinyinPage.pinyins, first.pinyins)
  assert.equal(pinyinPage.pinyins[0].active, true)
  assert.equal(pinyinPage.candidatePrevious, false)
  keyboard.movePinyin(-1)
  keyboard.movePinyin(-1)
  assert.deepEqual(keyboard.view().pinyins, first.pinyins)
  assert.deepEqual(keyboard.view().candidates, first.candidates)
})

test('英文连点、直接选字母、切换大小写和输入空格', () => {
  const keyboard = new Keyboard('')
  keyboard.switchLanguage()
  tap(keyboard, '22')
  assert.equal(keyboard.view().composition, 'b')
  keyboard.chooseCandidate('b')
  tap(keyboard, '23')
  keyboard.chooseCandidate('f')
  keyboard.pressFooter()
  tap(keyboard, '9')
  keyboard.chooseCandidate('Z')
  tap(keyboard, '2')
  keyboard.space()
  assert.equal(keyboard.text, 'bafZA ')
})

test('数字可输入零，中文及英文符号均可翻页', () => {
  const keyboard = new Keyboard('草稿')
  keyboard.toggleNumbers()
  tap(keyboard, '123')
  keyboard.toggleSymbols()
  keyboard.toggleSymbols()
  assert.equal(keyboard.view().hint, '数字')
  keyboard.pressFooter()
  keyboard.toggleNumbers()
  tap(keyboard, '1')
  tap(keyboard, '1')
  keyboard.pressFooter()
  tap(keyboard, '2')
  keyboard.toggleSymbols()
  keyboard.switchLanguage()
  keyboard.toggleSymbols()
  tap(keyboard, '1')
  keyboard.pressFooter()
  tap(keyboard, '1')
  assert.equal(keyboard.finishComposition(), '草稿1230，」.@')
})

test('删除先处理未提交输入，逐个删除已提交的 Unicode 码点', () => {
  const keyboard = new Keyboard('甲🙂𠮷')
  tap(keyboard, '64')
  keyboard.backspace()
  assert.equal(keyboard.view().composition, '6')
  keyboard.backspace()
  assert.equal(keyboard.text, '甲🙂𠮷')
  keyboard.backspace()
  assert.equal(keyboard.text, '甲🙂')
  keyboard.backspace()
  assert.equal(keyboard.text, '甲')
})

test('页面取消时保留原草稿，完成时提交选中的候选及确认状态', () => {
  const filename = join(__dirname, '../watch/src/pages/ime/index.ux')
  const source = readFileSync(filename, 'utf8').match(/<script>([\s\S]+)<\/script>/)[1]
  const script = source.replace(/^import .+$/gm, '').replace('export default', 'page =')
  const session = { draft: '原稿', inputConfirmed: false }
  let backCount = 0
  const context = { Keyboard, setTimeout, clearTimeout, router: { back: () => { backCount += 1 } } }
  runInNewContext(script, context, { filename })

  const cancelled = { ...context.page, $app: { $def: { session } } }
  cancelled.onInit()
  cancelled.backspace()
  cancelled.cancel()
  assert.equal(session.draft, '原稿')
  assert.equal(session.inputConfirmed, false)

  const confirmed = { ...context.page, $app: { $def: { session } } }
  confirmed.onInit()
  confirmed.pressKey('6')
  confirmed.pressKey('4')
  confirmed.confirm()
  assert.equal(session.draft, '原稿你')
  assert.equal(session.inputConfirmed, true)
  assert.equal(backCount, 2)
})
