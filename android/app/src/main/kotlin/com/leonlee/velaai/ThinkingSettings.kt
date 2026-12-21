package com.leonlee.velaai

import com.leonlee.velaai.ThinkingEffort.ENABLED
import com.leonlee.velaai.ThinkingEffort.HIGH
import com.leonlee.velaai.ThinkingEffort.LOW
import com.leonlee.velaai.ThinkingEffort.MAX
import com.leonlee.velaai.ThinkingEffort.MEDIUM
import com.leonlee.velaai.ThinkingEffort.MINIMAL
import com.leonlee.velaai.ThinkingEffort.NONE
import com.leonlee.velaai.ThinkingEffort.XHIGH
import org.json.JSONObject
import java.net.URI
import java.util.Locale

internal const val DEFAULT_THINKING_MAX_TOKENS = 4096
internal const val MIN_THINKING_MAX_TOKENS = 128
internal const val MAX_THINKING_MAX_TOKENS = 1_000_000

enum class ThinkingType(val id: String, val label: String) {
    AUTO("auto", "自动识别"),
    DISABLED("disabled", "不发送思考参数"),
    OPENAI("openai", "OpenAI 思考强度"),
    DEEPSEEK("deepseek", "DeepSeek 思考强度"),
    BUDGET("budget", "兼容思考预算"),
    TOGGLE("toggle", "兼容思考开关"),
    SILICONFLOW("siliconflow", "硅基流动思考强度"),
}

enum class ThinkingEffort(val id: String, val label: String) {
    AUTO("auto", "自动"),
    NONE("none", "关闭"),
    ENABLED("enabled", "开启"),
    MINIMAL("minimal", "极低"),
    LOW("low", "低"),
    MEDIUM("medium", "中"),
    HIGH("high", "高"),
    XHIGH("xhigh", "极高"),
    MAX("max", "最高");

    internal val isEnabled get() = this != AUTO && this != NONE

    internal fun budget(limit: Int): Int? = when (this) {
        LOW -> 512
        MEDIUM -> 1024
        HIGH -> 2048
        XHIGH -> 4096
        else -> null
    }?.coerceAtMost(limit)
}

data class ThinkingSetting(
    val type: ThinkingType = ThinkingType.AUTO,
    val effort: ThinkingEffort = ThinkingEffort.AUTO,
)

private val defaultThinkingSetting = ThinkingSetting()

internal fun JSONObject?.toThinkingSettings(models: List<String>): Map<String, ThinkingSetting> =
    models.mapNotNull { model ->
        val setting = this?.optJSONObject(model) ?: return@mapNotNull null
        val type = ThinkingType.entries.firstOrNull { it.id == setting.opt("type") } ?: ThinkingType.AUTO
        val effort = ThinkingEffort.entries.firstOrNull { it.id == setting.opt("effort") } ?: ThinkingEffort.AUTO
        val value = ThinkingSetting(type, effort)
        if (value == defaultThinkingSetting) null else model to value
    }.toMap()

internal fun JSONObject.withThinking(settings: Map<String, ThinkingSetting>, models: List<String>): JSONObject {
    val thinking = JSONObject()
    for (model in models) {
        val setting = settings[model] ?: continue
        if (setting != defaultThinkingSetting) {
            thinking.put(model, JSONObject().put("type", setting.type.id).put("effort", setting.effort.id))
        }
    }
    if (thinking.length() > 0) put("thinking", thinking)
    return this
}

internal data class ThinkingCapabilities(
    val type: ThinkingType,
    val efforts: List<ThinkingEffort>,
    val usesCompletionTokens: Boolean,
) {
    fun validEffort(value: ThinkingEffort) = if (value in efforts) value else ThinkingEffort.AUTO
}

private val snapshotSuffix = Regex("-\\d{4}-\\d{2}-\\d{2}$")
private val openAiEfforts = run {
    val standard = listOf(LOW, MEDIUM, HIGH)
    mapOf(
        "gpt-5" to listOf(MINIMAL) + standard,
        "gpt-5-mini" to listOf(MINIMAL) + standard,
        "gpt-5-nano" to listOf(MINIMAL) + standard,
        "gpt-5.1" to listOf(NONE) + standard,
        "gpt-5.2" to listOf(NONE) + standard + XHIGH,
        "gpt-5.4" to listOf(NONE) + standard + XHIGH,
        "gpt-5.4-mini" to listOf(NONE) + standard + XHIGH,
        "gpt-5.4-nano" to listOf(NONE) + standard + XHIGH,
        "gpt-5.5" to listOf(NONE) + standard + XHIGH,
        "gpt-5.6" to listOf(NONE) + standard + listOf(XHIGH, MAX),
        "o1" to standard,
        "o3" to standard,
        "o3-mini" to standard,
        "o4-mini" to standard,
    )
}
private val deepSeekModels = setOf("deepseek-flash", "deepseek-v4-flash", "deepseek-v4-pro")
private val qwenHosts = setOf("dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com", "dashscope-us.aliyuncs.com")
private val qwenModels = setOf("qwen-plus", "qwen-plus-latest", "qwen-flash", "qwen-flash-latest")
private val siliconFlowHosts = setOf("api.siliconflow.cn", "api.siliconflow.com")
private val siliconFlowEffortModels = setOf(
    "deepseek-ai/deepseek-v4-flash", "pro/deepseek-ai/deepseek-v4", "pro/zai-org/glm-5.2",
)
private val siliconFlowBudgetModels = setOf("qwen/qwen3-8b", "qwen/qwen3-14b", "qwen/qwen3-32b")

internal fun thinkingCapabilities(baseUrl: String, model: String, configured: ThinkingType): ThinkingCapabilities {
    val host = runCatching { URI(normalizeBaseUrl(baseUrl)).host.lowercase(Locale.ROOT) }.getOrNull()
    val modelId = model.lowercase(Locale.ROOT)
    val baseModel = modelId.replace(snapshotSuffix, "")
    val nativeOpenAi = host == "api.openai.com" && baseModel in openAiEfforts
    val type = if (configured != ThinkingType.AUTO) configured else when {
        nativeOpenAi -> ThinkingType.OPENAI
        host == "api.deepseek.com" && modelId in deepSeekModels -> ThinkingType.DEEPSEEK
        host in qwenHosts && modelId in qwenModels -> ThinkingType.BUDGET
        host in siliconFlowHosts && modelId in siliconFlowBudgetModels -> ThinkingType.BUDGET
        host in siliconFlowHosts && modelId in siliconFlowEffortModels -> ThinkingType.SILICONFLOW
        else -> ThinkingType.DISABLED
    }
    val available = when (type) {
        ThinkingType.OPENAI -> openAiEfforts[baseModel] ?: listOf(NONE, MINIMAL, LOW, MEDIUM, HIGH, XHIGH, MAX)
        ThinkingType.DEEPSEEK -> listOf(NONE, LOW, HIGH, MAX)
        ThinkingType.BUDGET -> listOf(NONE, LOW, MEDIUM, HIGH, XHIGH)
        ThinkingType.TOGGLE -> listOf(NONE, ENABLED)
        ThinkingType.SILICONFLOW -> listOf(NONE, HIGH, MAX)
        ThinkingType.AUTO, ThinkingType.DISABLED -> emptyList()
    }
    val usesCompletionTokens = type == ThinkingType.OPENAI || (type == ThinkingType.DISABLED && nativeOpenAi)
    return ThinkingCapabilities(type, listOf(ThinkingEffort.AUTO) + available, usesCompletionTokens)
}

internal fun ThinkingCapabilities.applyTo(
    payload: JSONObject,
    configuredEffort: ThinkingEffort,
    maxTokens: Int,
    thinkingMaxTokens: Int,
): ThinkingEffort {
    val effort = validEffort(configuredEffort)
    val totalLimit = if (effort.isEnabled) thinkingMaxTokens else maxTokens
    when {
        usesCompletionTokens -> {
            payload.put("max_completion_tokens", totalLimit)
            if (effort != ThinkingEffort.AUTO) payload.put("reasoning_effort", effort.id)
        }
        type == ThinkingType.DEEPSEEK -> {
            payload.put("max_tokens", totalLimit)
            if (effort != ThinkingEffort.AUTO) {
                payload.put("thinking", JSONObject().put("type", if (effort.isEnabled) "enabled" else "disabled"))
                if (effort.isEnabled) payload.put("reasoning_effort", effort.id)
            }
        }
        else -> {
            payload.put("max_tokens", if (type == ThinkingType.TOGGLE) totalLimit else maxTokens)
            if (effort != ThinkingEffort.AUTO) {
                payload.put("enable_thinking", effort.isEnabled)
                when (type) {
                    ThinkingType.BUDGET -> effort.budget(thinkingMaxTokens)?.let { payload.put("thinking_budget", it) }
                    ThinkingType.SILICONFLOW -> if (effort.isEnabled) payload.put("reasoning_effort", effort.id)
                    else -> Unit
                }
            }
        }
    }
    return effort
}
