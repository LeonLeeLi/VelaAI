import dictionary from './dictionary.js'
import pinyinIndex from './pinyin-index.js'

const LETTERS = {
  2: 'abc', 3: 'def', 4: 'ghi', 5: 'jkl',
  6: 'mno', 7: 'pqrs', 8: 'tuv', 9: 'wxyz',
}
const DIGITS = '123456789'
const PINYIN_PAGE_SIZE = 4
const CANDIDATE_PAGE_SIZE = 5
const EMPTY = []
const SYMBOLS = {
  zh: ['，。？！、：；（）', '「」《》【】…—·', '@#%&+-=/*', '．～＿｜￥“”‘’'],
  en: ['.,?!:;()"', "@#%&+-=*/", "[]{}<>_'`", '\\|~^$€£¥…'],
}

function isHighSurrogate(code) {
  return code >= 0xd800 && code <= 0xdbff
}

function isLowSurrogate(code) {
  return code >= 0xdc00 && code <= 0xdfff
}

function nextCharacter(text, offset) {
  const pair = isHighSurrogate(text.charCodeAt(offset)) && isLowSurrogate(text.charCodeAt(offset + 1))
  return offset + (pair ? 2 : 1)
}

function previousCharacter(text, offset) {
  const pair = isLowSurrogate(text.charCodeAt(offset - 1)) && isHighSurrogate(text.charCodeAt(offset - 2))
  return Math.max(0, offset - (pair ? 2 : 1))
}

function shorten(text, limit) {
  let start = text.length
  for (let i = 0; i < limit && start > 0; i += 1) {
    start = previousCharacter(text, start)
  }
  return start > 0 ? '…' + text.slice(nextCharacter(text, start)) : text
}

export default class Keyboard {
  constructor(draft) {
    this.text = draft || ''
    this.language = 'zh'
    this.mode = 'zh'
    this.uppercase = false
    this.symbolPage = 0
    this.resetComposition()
  }

  resetComposition() {
    this.digits = ''
    this.selectedPinyin = ''
    this.pinyinPage = 0
    this.candidatePage = 0
    this.letterKey = ''
    this.letterIndex = 0
  }

  get pinyinOptions() {
    return pinyinIndex[this.digits] || EMPTY
  }

  get englishLetters() {
    const letters = LETTERS[this.letterKey] || ''
    return this.uppercase ? letters.toUpperCase() : letters
  }

  get candidateSource() {
    return this.mode === 'en' ? this.englishLetters : dictionary[this.selectedPinyin] || ''
  }

  get candidateCache() {
    const source = this.candidateSource
    if (!this._candidateCache || this._candidateCache.source !== source) {
      this._candidateCache = { source, offsets: [0], page: -1, chars: EMPTY }
    }
    return this._candidateCache
  }

  get composition() {
    return this.digits || (this.mode === 'en' ? this.englishLetters.charAt(this.letterIndex) : '')
  }

  get draftPreview() {
    const limit = this.digits || this.letterKey ? 9 : 12
    if (this._previewText !== this.text || this._previewLimit !== limit) {
      this._previewText = this.text
      this._previewLimit = limit
      this._preview = shorten(this.text, limit)
    }
    return this._preview
  }

  get hint() {
    if (this.mode === 'en') return this.uppercase ? '英文大写' : '英文小写'
    if (this.mode === 'number') return '数字'
    if (this.mode === 'symbol') return '符号 ' + (this.symbolPage + 1) + '/' + SYMBOLS[this.language].length
    return this.digits ? '无匹配拼音' : '中文九键'
  }

  get footerLabel() {
    if (this.mode === 'en') return this.uppercase ? '小写' : '大写'
    if (this.mode === 'number') return '0'
    if (this.mode === 'symbol') return '下页'
    return '。'
  }

  get pinyinNext() {
    return (this.pinyinPage + 1) * PINYIN_PAGE_SIZE < this.pinyinOptions.length
  }

  get candidateNext() {
    const cache = this.candidateCache
    return this.candidateOffset(cache, this.candidatePage + 1) < cache.source.length
  }

  candidateOffset(cache, page) {
    const { offsets, source } = cache
    let offset = offsets[offsets.length - 1]
    // 为已访问的候选页记录边界，普通翻页只需扫描一个新页。
    while (offsets.length <= page && offset < source.length) {
      for (let i = 0; i < CANDIDATE_PAGE_SIZE && offset < source.length; i += 1) {
        offset = nextCharacter(source, offset)
      }
      offsets.push(offset)
    }
    return page < offsets.length ? offsets[page] : source.length
  }

  get candidatePageChars() {
    const cache = this.candidateCache
    if (cache.page !== this.candidatePage) {
      const start = this.candidateOffset(cache, this.candidatePage)
      const end = this.candidateOffset(cache, this.candidatePage + 1)
      cache.chars = start < end ? Array.from(cache.source.slice(start, end)) : EMPTY
      cache.page = this.candidatePage
    }
    return cache.chars
  }

  pinyinAt(slot) {
    if (slot < 0 || slot >= PINYIN_PAGE_SIZE) return ''
    return this.pinyinOptions[this.pinyinPage * PINYIN_PAGE_SIZE + slot] || ''
  }

  candidateAt(slot) {
    return this.candidatePageChars[slot] || ''
  }

  selectPinyin(pinyin) {
    if (!this.pinyinOptions.includes(pinyin)) return
    this.selectedPinyin = pinyin
    this.candidatePage = 0
  }

  movePinyin(delta) {
    const nextPage = this.pinyinPage + delta
    const firstPinyin = this.pinyinOptions[nextPage * PINYIN_PAGE_SIZE]
    if (nextPage < 0 || !firstPinyin) return
    this.pinyinPage = nextPage
    this.selectPinyin(firstPinyin)
  }

  moveCandidates(delta) {
    const nextPage = this.candidatePage + delta
    const cache = this.candidateCache
    if (nextPage >= 0 && this.candidateOffset(cache, nextPage) < cache.source.length) {
      this.candidatePage = nextPage
    }
  }

  chooseCandidate(char) {
    if (typeof char !== 'string' || !char || nextCharacter(char, 0) !== char.length) return
    if (char.length === 1 && (isHighSurrogate(char.charCodeAt(0)) || isLowSurrogate(char.charCodeAt(0)))) return
    if (!this.candidateSource.includes(char)) return
    this.text += char
    this.resetComposition()
  }

  updatePinyin() {
    this.pinyinPage = 0
    this.candidatePage = 0
    this.selectedPinyin = this.pinyinOptions[0] || ''
  }

  finishComposition() {
    if (this.mode === 'zh' && this.digits) {
      const cache = this.candidateCache
      const offset = this.candidateOffset(cache, this.candidatePage)
      this.text += cache.source.slice(offset, nextCharacter(cache.source, offset)) || this.digits
    } else if (this.mode === 'en' && this.letterKey) {
      this.text += this.composition
    }
    this.resetComposition()
    return this.text
  }

  pressKey(key) {
    if (this.mode === 'number') {
      this.text += key
    } else if (this.mode === 'symbol') {
      this.text += SYMBOLS[this.language][this.symbolPage].charAt(DIGITS.indexOf(key))
    } else if (key === '1') {
      this.toggleSymbols()
    } else if (this.mode === 'zh') {
      if (this.digits.length < 6) {
        this.digits += key
        this.updatePinyin()
      }
    } else if (this.letterKey === key) {
      this.letterIndex = (this.letterIndex + 1) % LETTERS[key].length
    } else {
      this.finishComposition()
      this.letterKey = key
    }
  }

  backspace() {
    if (this.digits) {
      this.digits = this.digits.slice(0, -1)
      this.updatePinyin()
    } else if (this.letterKey) {
      this.resetComposition()
    } else if (this.text) {
      this.text = this.text.slice(0, previousCharacter(this.text, this.text.length))
    }
  }

  space() {
    const acceptChinese = this.mode === 'zh' && this.digits
    this.finishComposition()
    if (!acceptChinese) this.text += ' '
  }

  switchLanguage() {
    this.finishComposition()
    this.language = this.language === 'zh' ? 'en' : 'zh'
    this.mode = this.language
  }

  toggleNumbers() {
    this.finishComposition()
    this.mode = this.mode === 'number' ? this.language : 'number'
  }

  toggleSymbols() {
    this.finishComposition()
    if (this.mode === 'symbol') {
      this.mode = this.modeBeforeSymbols
      return
    }
    this.modeBeforeSymbols = this.mode
    this.mode = 'symbol'
    this.symbolPage = 0
  }

  pressFooter() {
    if (this.mode === 'number') {
      this.text += '0'
    } else if (this.mode === 'symbol') {
      this.symbolPage = (this.symbolPage + 1) % SYMBOLS[this.language].length
    } else if (this.mode === 'en') {
      this.finishComposition()
      this.uppercase = !this.uppercase
    } else {
      this.finishComposition()
      this.text += '。'
    }
  }

  keyFace(key) {
    if (this.mode === 'number') return { key, label: key, digit: '' }
    if (this.mode === 'symbol') {
      return { key, label: SYMBOLS[this.language][this.symbolPage].charAt(DIGITS.indexOf(key)), digit: '' }
    }
    const letters = LETTERS[key] || '符号'
    const label = this.mode === 'en' && !this.uppercase ? letters : letters.toUpperCase()
    return { key, label, digit: key }
  }

  get keyRows() {
    const layout = this.mode === 'symbol' ? this.language + this.symbolPage : this.mode + this.uppercase
    if (this._keyLayout !== layout) {
      const keys = DIGITS.split('').map(key => this.keyFace(key))
      this._keyRows = [keys.slice(0, 3), keys.slice(3, 6), keys.slice(6, 9)]
      this._keyLayout = layout
    }
    return this._keyRows
  }

  view() {
    const [firstKeys, secondKeys, thirdKeys] = this.keyRows
    const pinyinOffset = this.pinyinPage * PINYIN_PAGE_SIZE
    const activeLetter = this.mode === 'en' ? this.composition : ''
    return {
      draft: this.draftPreview,
      composition: this.composition,
      hint: this.hint,
      pinyins: this.pinyinOptions.slice(pinyinOffset, pinyinOffset + PINYIN_PAGE_SIZE).map(pinyin => ({
        pinyin,
        label: pinyin.replace(/v/g, 'ü'),
        active: pinyin === this.selectedPinyin,
      })),
      candidates: this.candidatePageChars.map(char => ({
        char,
        active: char === activeLetter,
      })),
      pinyinPrevious: this.pinyinPage > 0,
      pinyinNext: this.pinyinNext,
      candidatePrevious: this.candidatePage > 0,
      candidateNext: this.candidateNext,
      firstKeys,
      secondKeys,
      thirdKeys,
      languageLabel: this.language === 'zh' ? '英文' : '中文',
      numberLabel: this.mode === 'number' ? '返回' : '123',
      symbolsLabel: this.mode === 'symbol' ? '返回' : '符号',
      footerLabel: this.footerLabel,
    }
  }
}
