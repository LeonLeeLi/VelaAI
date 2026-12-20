package com.leonlee.velaai

import java.util.Locale

private val thinkingTag = Regex(
    "<\\s*(/\\s*)?(reasoning_content|reasoning_details|thinking|reasoning|analysis|thoughts?|think)(?=[\\s/>]|$)",
    RegexOption.IGNORE_CASE,
)

internal fun finalAnswer(text: String): String {
    if ('<' !in text) return text
    var tag = thinkingTag.find(text) ?: return text
    val result = StringBuilder()
    val openTags = mutableListOf<String>()
    var start = 0
    while (true) {
        if (openTags.isEmpty()) result.append(text, start, tag.range.first)
        val name = tag.groupValues[2].lowercase(Locale.ROOT)
        val closing = tag.groupValues[1].isNotEmpty()
        if (closing && openTags.isEmpty()) result.setLength(0)

        val end = tagEnd(text, tag.range.last + 1)
        if (end == text.length) return result.toString()

        if (closing) {
            if (openTags.lastOrNull() == name) openTags.removeAt(openTags.lastIndex)
        } else if (end > 0 && text[end - 1] != '/') {
            openTags += name
        }
        start = if (text[end] == '>') end + 1 else end
        tag = thinkingTag.find(text, start) ?: break
    }
    if (openTags.isEmpty()) result.append(text, start, text.length)
    return result.toString()
}

private fun tagEnd(text: String, start: Int): Int {
    var quote: Char? = null
    for (position in start until text.length) {
        val character = text[position]
        if (quote != null) {
            if (character == quote) quote = null
        } else when (character) {
            '\'', '"' -> quote = character
            '<', '>' -> return position
        }
    }
    return text.length
}

internal fun Conversation.visibleMessages(): List<Message> = messages.mapNotNull { message ->
    if (message.role != "assistant") message
    else finalAnswer(message.content).takeIf(String::isNotBlank)?.let { message.copy(content = it) }
}
