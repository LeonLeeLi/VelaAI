var ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

function encode(payload, maxBytes) {
  // 旧版 JavaScript 引擎可能在 JSON 字符串中留下未配对的代理字符。
  var json = JSON.stringify(payload).replace(/[\ud800-\udfff]/g, function (unit, index, text) {
    var code = unit.charCodeAt(0)
    var previous = text.charCodeAt(index - 1)
    var next = text.charCodeAt(index + 1)
    if (code <= 0xdbff && next >= 0xdc00 && next <= 0xdfff) return unit
    if (code >= 0xdc00 && previous >= 0xd800 && previous <= 0xdbff) return unit
    return '\\u' + code.toString(16)
  })
  // Base64 分片有固定上限，先计数字节，避免为超大记录生成多倍长的中间字符串。
  if (maxBytes && json.length > maxBytes / 3) {
    var bytes = 0
    for (var j = 0; j < json.length; j++) {
      var code = json.charCodeAt(j)
      bytes += code < 128 ? 1 : code < 2048 ? 2 : code >= 0xd800 && code <= 0xdfff ? 2 : 3
      if (bytes > maxBytes) return null
    }
  }
  var uri = encodeURIComponent(json)
  var result = ''
  var block = 0
  var size = 0
  for (var i = 0; i < uri.length; i++) {
    var byte = uri.charCodeAt(i)
    if (byte === 37) {
      byte = parseInt(uri.slice(i + 1, i + 3), 16)
      i += 2
    }
    block = (block << 8) | byte
    size++
    if (size === 3) {
      result += ALPHABET[(block >> 18) & 63] + ALPHABET[(block >> 12) & 63] +
        ALPHABET[(block >> 6) & 63] + ALPHABET[block & 63]
      block = 0
      size = 0
    }
  }
  if (size === 1) result += ALPHABET[block >> 2] + ALPHABET[(block & 3) << 4] + '=='
  if (size === 2) result += ALPHABET[block >> 10] + ALPHABET[(block >> 4) & 63] +
    ALPHABET[(block & 15) << 2] + '='
  return result
}

function escapeByte(byte) {
  var hex = byte.toString(16)
  return '%' + (hex.length === 1 ? '0' + hex : hex)
}

function decode(base64) {
  if (!base64 || base64.length % 4 !== 0 || !/^[A-Za-z0-9+/]+={0,2}$/.test(base64)) {
    throw new Error('Base64 格式无效')
  }
  var uri = ''
  for (var i = 0; i < base64.length; i += 4) {
    var a = ALPHABET.indexOf(base64[i])
    var b = ALPHABET.indexOf(base64[i + 1])
    var c = ALPHABET.indexOf(base64[i + 2])
    var d = ALPHABET.indexOf(base64[i + 3])
    uri += escapeByte((a << 2) | (b >> 4))
    if (c !== -1) uri += escapeByte(((b & 15) << 4) | (c >> 2))
    if (d !== -1) uri += escapeByte(((c & 3) << 6) | d)
  }
  return JSON.parse(decodeURIComponent(uri))
}

export default { encode: encode, decode: decode }
