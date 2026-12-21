package com.leonlee.velaai

import org.json.JSONObject
import java.net.URI
import java.util.Locale

enum class OutputMode(val id: String, val label: String) {
    AUTO("auto", "根据模型匹配"),
    MANUAL("manual", "手动指定"),
}

internal fun readOutputMode(value: String, savedLimit: Int, oldDefault: Int) =
    OutputMode.entries.firstOrNull { it.id == value }
        ?: if (savedLimit == oldDefault) OutputMode.AUTO else OutputMode.MANUAL

internal fun readOutputLimit(value: Any?, minimum: Int = 1): Int? =
    (value as? Number)?.let { number ->
        number.toInt().takeIf { it in minimum..1_000_000 && it.toDouble() == number.toDouble() }
    }

internal fun JSONObject?.toModelLimits(): Map<String, Int> {
    if (this == null) return emptyMap()
    return keys().asSequence().mapNotNull { model ->
        readOutputLimit(opt(model))?.let { model to it }
    }.toMap()
}

internal fun modelOutputCapacity(baseUrl: String, model: String): Int? {
    val host = runCatching { URI(normalizeBaseUrl(baseUrl)).host.lowercase(Locale.ROOT) }.getOrNull()
    val id = model.lowercase(Locale.ROOT)
    val stableId = id.replace(Regex("-\\d{4}-\\d{2}-\\d{2}$"), "")
    return when (host) {
        "api.deepseek.com" -> when (id) {
            "deepseek-flash", "deepseek-v4-flash", "deepseek-v4-pro" -> 393216
            "deepseek-reasoner" -> 65536
            "deepseek-chat" -> 8192
            else -> null
        }
        "api.openai.com" -> when {
            stableId.matches(Regex("gpt-5(?:\\.[12456])?(?:-(?:mini|nano))?")) -> 128000
            stableId.matches(Regex("gpt-4\\.1(?:-(?:mini|nano))?")) -> 32768
            stableId in setOf("gpt-4o", "gpt-4o-mini") -> 16384
            stableId in setOf("o1", "o3", "o3-mini", "o4-mini") -> 100000
            else -> null
        }
        "dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com", "dashscope-us.aliyuncs.com" -> when (id.removeSuffix("-latest")) {
            "qwen-plus", "qwen-flash" -> 32768
            "qwen-turbo" -> 16384
            "qwen-max" -> 8192
            else -> null
        }
        else -> null
    }
}

internal fun Preferences.effectiveOutput(provider: Provider, modelId: String, sharedThinking: Boolean = false): Int? {
    val capacity = modelOutputCapacity(provider.baseUrl, modelId)
    val configured = modelOutputLimits[provider.id]?.get(modelId) ?: when {
        sharedThinking && thinkingOutputMode == OutputMode.MANUAL -> thinkingMaxTokens
        outputMode == OutputMode.MANUAL -> maxTokens
        else -> capacity
    }
    return if (configured != null && capacity != null) minOf(configured, capacity) else configured
}

internal fun outputLabel(limit: Int?) = when (limit) {
    393216 -> "393216 个令牌（384K）"
    null -> "由服务决定"
    else -> "$limit 个令牌"
}
