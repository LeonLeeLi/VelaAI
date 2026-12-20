const assert = require('node:assert/strict')
const { test } = require('node:test')
const { default: dictionary } = require('../watch/src/common/ime/dictionary.js')
const { default: pinyinIndex } = require('../watch/src/common/ime/pinyin-index.js')
const { default: Keyboard } = require('../watch/src/common/ime/keyboard.js')

const DIGIT_BY_LETTER = '22233344455566677778889999'

function digitsOf(pinyin) {
  return Array.from(pinyin, letter => DIGIT_BY_LETTER[letter.charCodeAt(0) - 97]).join('')
}

function enter(keyboard, digits) {
  for (const digit of digits) keyboard.pressKey(digit)
}

test('预生成索引与原词库的 425 个拼音及补全顺序一致', () => {
  const readings = Object.keys(dictionary)
  assert.equal(readings.length, 425)
  const mapped = readings.map(pinyin => [pinyin, digitsOf(pinyin)])
  const prefixes = new Set()
  for (const [, digits] of mapped) {
    for (let i = 1; i <= digits.length; i += 1) prefixes.add(digits.slice(0, i))
  }
  assert.equal(prefixes.size, 250)
  assert.equal(Object.keys(pinyinIndex).length, prefixes.size)
  for (const prefix of prefixes) {
    const exact = mapped.filter(([, digits]) => digits === prefix)
    const completions = mapped.filter(([, digits]) => digits !== prefix && digits.startsWith(prefix)).slice(0, 12)
    assert.deepEqual(pinyinIndex[prefix], exact.concat(completions).map(([pinyin]) => pinyin), prefix)
  }
})

test('候选字分页保持原词库顺序，支持补充平面汉字及向前翻页', () => {
  for (const [pinyin, chars] of Object.entries(dictionary)) {
    const keyboard = new Keyboard('')
    enter(keyboard, digitsOf(pinyin))
    keyboard.selectPinyin(pinyin)
    const expected = Array.from(chars)
    function checkPage(page) {
      assert.equal(keyboard.candidatePage, page, pinyin)
      for (let slot = 0; slot < 5; slot += 1) {
        assert.equal(keyboard.candidateAt(slot), expected[page * 5 + slot] || '', pinyin)
      }
      assert.equal(keyboard.candidateNext, (page + 1) * 5 < expected.length, pinyin)
    }
    const last = Math.floor((expected.length - 1) / 5)
    for (let page = 0; page <= last; page += 1) {
      checkPage(page)
      keyboard.moveCandidates(1)
    }
    for (let page = last; page >= 0; page -= 1) {
      checkPage(page)
      keyboard.moveCandidates(-1)
    }
    keyboard.moveCandidates(last)
    assert.equal(keyboard.finishComposition(), expected[last * 5], pinyin)
  }
})

test('短拼音、同键连点和连续删除按调用顺序更新，不重建中文键帽', () => {
  const keyboard = new Keyboard('')
  const layout = keyboard.keyRows
  for (const digits of ['426', '222']) {
    for (let round = 0; round < 30; round += 1) {
      enter(keyboard, digits)
      assert.equal(keyboard.composition, digits)
      assert.equal(keyboard.pinyinAt(0), pinyinIndex[digits]?.[0] || '')
      assert.equal(keyboard.keyRows, layout)
      const firstPage = keyboard.candidatePageChars
      assert.equal(keyboard.candidatePageChars, firstPage)
      for (let remaining = digits.length - 1; remaining >= 0; remaining -= 1) {
        keyboard.backspace()
        assert.equal(keyboard.composition, digits.slice(0, remaining))
      }
    }
  }
  keyboard.toggleNumbers()
  assert.notEqual(keyboard.keyRows, layout)
  assert.equal(keyboard.keyFace('2').label, '2')
})

test('千字草稿只读取有限的末尾码点，预览和删除保留代理对', () => {
  let calls = 0
  class MeasuredDraft extends String {
    charCodeAt(index) {
      calls += 1
      return super.charCodeAt(index)
    }
  }
  const tail = '🌙乙𠮷🙂'
  const text = '甲'.repeat(1000) + tail
  const keyboard = new Keyboard(new MeasuredDraft(text))
  assert.equal(keyboard.draftPreview, '…' + '甲'.repeat(7) + tail)
  assert.ok(calls > 0 && calls <= 26)
  const firstRead = calls
  assert.equal(keyboard.draftPreview, '…' + '甲'.repeat(7) + tail)
  assert.equal(calls, firstRead)
  enter(keyboard, '426')
  assert.equal(keyboard.draftPreview, '…' + '甲'.repeat(4) + tail)
  assert.ok(calls - firstRead <= 20)
  keyboard.finishComposition()
  assert.equal(keyboard.text, text + '好')
  keyboard.backspace()
  keyboard.text = new MeasuredDraft(keyboard.text)
  calls = 0
  keyboard.backspace()
  assert.equal(keyboard.text, text.slice(0, -2))
  assert.equal(calls, 2)
})
