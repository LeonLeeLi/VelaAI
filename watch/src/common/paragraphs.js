function readable(text) {
  return text.replace(/^\s*```[^\n]*$/gm, '').replace(/^#{1,6}\s+/gm, '')
    .replace(/\*\*([^*]+)\*\*/g, '$1').replace(/`([^`\n]+)`/g, '$1')
    .replace(/\[([^\]]+)\]\(https?:\/\/[^)]+\)/g, '$1').replace(/\n{3,}/g, '\n\n').trim()
}

// 限制单个文本控件的高度，优先在标点处换段，并保留原始会话供上下文和同步使用。
export default function paragraphs(text) {
  const content = readable(text)
  const parts = []
  let start = 0
  while (start < content.length) {
    let end = Math.min(content.length, start + 300)
    if (end < content.length) {
      let stop = end
      while (stop > start + 200 && '。！？；.!?\n '.indexOf(content[stop - 1]) === -1) stop--
      if (stop > start + 200) end = stop
      if (content.charCodeAt(end - 1) >= 0xd800 && content.charCodeAt(end - 1) <= 0xdbff) end--
    }
    parts.push(content.slice(start, end))
    start = end
  }
  return parts
}

const PAGE_SIZE = 520

// 每次只读取当前页。分页位置使用原文的 UTF-16 偏移，避免拆开代理对。
export function answerPage(text, start) {
  let end = Math.min(start + PAGE_SIZE, text.length)
  if (end < text.length) {
    let stop = end
    while (stop > end - 100 && '。！？；.!?\n '.indexOf(text[stop - 1]) === -1) stop--
    if (stop > end - 100) end = stop
    const unit = text.charCodeAt(end - 1)
    if (unit >= 0xd800 && unit <= 0xdbff) end--
  }
  return { end, parts: paragraphs(text.slice(start, end)) }
}
