// 保留代理对，避免在补充平面字符中间裁剪。
export function clip(text, limit) {
  if (typeof text !== 'string') return ''
  var result = text.trim()
  if (result.length <= limit) return result
  var edge = result.charCodeAt(limit - 1)
  return result.slice(0, edge >= 0xd800 && edge <= 0xdbff ? limit - 1 : limit)
}

export default function searchContext(results, limit) {
  var seen = Object.create(null)
  var context = []
  var remaining = 4000
  for (var index = 0; index < results.length && context.length < limit && remaining > 0; index++) {
    var hit = results[index]
    var url = typeof hit.url === 'string' ? hit.url.trim() : ''
    if (url.length > 2048 || !/^https?:\/\/(?:\[[a-f0-9:.]+\]|[a-z0-9.-]+)(?::\d{1,5})?(?:[/?#][^\s\\]*)?$/i.test(url) ||
        /[\u0000-\u001f\u007f]/.test(url)) continue
    var canonical = url.split('#')[0].replace(/\/$/, '')
    if (seen[canonical]) continue
    var snippet = clip(hit.snippet, Math.min(remaining, 800))
    if (!snippet) continue
    seen[canonical] = true
    remaining -= snippet.length
    var item = { title: clip(hit.title, 200), snippet: snippet }
    if (typeof hit.publishedAt === 'string' && /^\d{4}-\d{2}-\d{2}/.test(hit.publishedAt)) item.publishedAt = hit.publishedAt.slice(0, 10)
    context.push(item)
  }
  return context.length ? JSON.stringify(context) : ''
}
