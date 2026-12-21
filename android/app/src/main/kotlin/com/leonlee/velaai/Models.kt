package com.leonlee.velaai

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

data class Provider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val models: List<String>,
    val enabled: Boolean = true,
    val hasKey: Boolean = false,
    val thinking: Map<String, ThinkingSetting> = emptyMap(),
)

data class Preferences(
    val providerId: String = "",
    val model: String = "",
    val temperature: Double = 0.7,
    val maxTokens: Int = 512,
    val rounds: Int = 6,
    val phrases: List<String> = listOf("帮我总结", "翻译成中文", "帮我解释"),
    val thinkingMaxTokens: Int = DEFAULT_THINKING_MAX_TOKENS,
    val outputMode: OutputMode = OutputMode.AUTO,
    val thinkingOutputMode: OutputMode = OutputMode.AUTO,
    val modelOutputLimits: Map<String, Map<String, Int>> = emptyMap(),
    val searchDefaultProvider: String = "",
    val searchMaxResults: Int = 5,
)

data class Message(val role: String, val content: String)

data class Conversation(
    val id: String,
    val title: String,
    val updated: Long,
    val messages: List<Message>,
) {
    fun asText(): String = visibleMessages().joinToString("\n\n") {
        val speaker = if (it.role == "user") "我" else "助手"
        "$speaker\n${it.content}"
    }
}

data class HistoryEdit(val title: String? = null, val deleted: Boolean = false)

data class CompanionState(
    val providers: List<Provider> = emptyList(),
    val preferences: Preferences = Preferences(),
    val conversations: List<Conversation> = emptyList(),
    val edits: Map<String, HistoryEdit> = emptyMap(),
    val deviceGrants: Set<String> = emptySet(),
    val lastSync: Map<String, Long> = emptyMap(),
    val searchProviders: List<SearchProvider> = emptyList(),
)

internal fun normalizeBaseUrl(value: String): String {
    val uri = runCatching { URI(value.trim()) }.getOrNull()
    require(uri != null && uri.scheme.equals("https", ignoreCase = true) && uri.host != null &&
        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
        (uri.port == -1 || uri.port in 1..65535)
    ) { "请输入完整的 HTTPS 服务地址，例如 https://api.openai.com/v1。" }
    return "https://" + uri.rawAuthority + uri.rawPath.orEmpty().trimEnd('/')
}

internal fun JSONArray.objects(): List<JSONObject> =
    List(length()) { optJSONObject(it) }.filterNotNull()

internal fun JSONArray.strings(): List<String> =
    List(length()) { opt(it) as? String }.filterNotNull()

internal fun JSONObject.stringArray(name: String): List<String> =
    optJSONArray(name)?.strings().orEmpty()

internal fun JSONObject.objectArray(name: String): List<JSONObject> =
    optJSONArray(name)?.objects().orEmpty()

internal fun Conversation.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("title", title)
    .put("updated", updated)
    .put("messages", JSONArray(messages.map {
        JSONObject().put("role", it.role).put("content", it.content)
    }))

internal fun JSONObject.toConversation() = Conversation(
    id = getString("id"),
    title = optString("title").ifBlank { "未命名对话" },
    updated = optLong("updated"),
    messages = objectArray("messages").mapNotNull {
        val role = it.optString("role")
        val content = it.opt("content") as? String
        if (role in setOf("user", "assistant") && content != null) Message(role, content) else null
    },
)

internal fun Preferences.toJson() = JSONObject()
    .put("providerId", providerId)
    .put("model", model)
    .put("temperature", temperature)
    .put("maxTokens", maxTokens)
    .put("rounds", rounds)
    .put("phrases", JSONArray(phrases))
    .put("thinkingMaxTokens", thinkingMaxTokens)
    .put("outputMode", outputMode.id)
    .put("thinkingOutputMode", thinkingOutputMode.id)
    .put("modelOutputLimits", JSONObject(modelOutputLimits))
    .put("searchDefaultProvider", searchDefaultProvider)
    .put("searchMaxResults", searchMaxResults)

internal fun JSONObject.toPreferences(): Preferences {
    val ordinaryLimit = readOutputLimit(opt("maxTokens")) ?: 512
    val thinkingLimit = readOutputLimit(opt("thinkingMaxTokens"), MIN_THINKING_MAX_TOKENS) ?: DEFAULT_THINKING_MAX_TOKENS
    val modelLimits = optJSONObject("modelOutputLimits")
    return Preferences(
        providerId = optString("providerId"),
        model = optString("model"),
        temperature = optDouble("temperature", 0.7),
        maxTokens = ordinaryLimit,
        rounds = optInt("rounds", 6),
        phrases = if (has("phrases")) stringArray("phrases") else Preferences().phrases,
        thinkingMaxTokens = thinkingLimit,
        outputMode = readOutputMode(optString("outputMode"), ordinaryLimit, 512),
        thinkingOutputMode = readOutputMode(optString("thinkingOutputMode"), thinkingLimit, DEFAULT_THINKING_MAX_TOKENS),
        modelOutputLimits = modelLimits?.keys()?.asSequence()?.associateWith { modelLimits.optJSONObject(it).toModelLimits() }.orEmpty(),
        searchDefaultProvider = searchService(optString("searchDefaultProvider"))?.id.orEmpty(),
        searchMaxResults = (opt("searchMaxResults") as? Number)?.let { it.toInt().takeIf { value -> value in 1..10 && value.toDouble() == it.toDouble() } } ?: 5,
    )
}

internal fun mergeHistory(
    state: CompanionState,
    incoming: List<Conversation>,
    deleted: List<String>,
): CompanionState {
    val edits = state.edits.toMutableMap()
    deleted.filter { it.isNotBlank() }.forEach { id -> edits[id] = HistoryEdit(deleted = true) }
    val conversations = state.conversations.associateBy { it.id }.toMutableMap()
    for (conversation in incoming) {
        if (conversation.id.isBlank()) continue
        val known = conversations[conversation.id]
        if (known == null || conversation.updated >= known.updated) {
            conversations[conversation.id] = conversation.copy(messages = conversation.visibleMessages())
        }
    }
    return state.copy(
        conversations = conversations.values.mapNotNull { conversation ->
            val edit = edits[conversation.id]
            if (edit?.deleted == true) null else conversation.copy(title = edit?.title ?: conversation.title)
        }.sortedWith(compareByDescending<Conversation> { it.updated }.thenBy { it.id }),
        edits = edits,
    )
}

internal fun configurationPayload(state: CompanionState, deviceId: String, keyFor: (String) -> String): JSONObject {
    val authorized = deviceId in state.deviceGrants
    val providers = if (authorized) state.providers.filter { it.enabled } else emptyList()
    val config = state.preferences.keepValidSelection(providers).toJson()
        .put("providers", JSONArray(providers.map { provider ->
            JSONObject()
                .put("id", provider.id)
                .put("name", provider.name)
                .put("baseUrl", provider.baseUrl)
                .put("key", keyFor(provider.id))
                .put("models", JSONArray(provider.models))
                .withThinking(provider.thinking, provider.models)
        }))
    config.remove("searchDefaultProvider")
    config.remove("searchMaxResults")
    config.put("search", state.searchPayload(authorized, keyFor))
    val edits = state.edits.map { (id, edit) ->
        JSONObject().put("id", id).apply {
            edit.title?.let { put("title", it) }
            if (edit.deleted) put("deleted", true)
        }
    }
    return JSONObject().put("kind", "config").put("config", config).put("edits", JSONArray(edits))
}

internal fun Preferences.keepValidSelection(providers: List<Provider>): Preferences {
    val enabled = providers.filter { it.enabled && it.models.isNotEmpty() }
    val chosen = enabled.firstOrNull { it.id == providerId } ?: enabled.firstOrNull()
    return copy(
        providerId = chosen?.id.orEmpty(),
        model = chosen?.models?.firstOrNull { it == model } ?: chosen?.models?.firstOrNull().orEmpty(),
        modelOutputLimits = providers.mapNotNull { provider ->
            val limits = modelOutputLimits[provider.id]?.filterKeys { it in provider.models }.orEmpty()
            if (limits.isEmpty()) null else provider.id to limits
        }.toMap(),
    )
}
