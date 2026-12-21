package com.leonlee.velaai

import org.json.JSONArray
import org.json.JSONObject

enum class SearchService(val id: String, val title: String, val endpoint: String) {
    TAVILY("tavily", "Tavily", "https://api.tavily.com/search"),
    DEEPSEEK("deepseek", "DeepSeek", "https://api.deepseek.com/v1/tools/search"),
    EXA("exa", "Exa", "https://api.exa.ai/search");

    internal val keyId get() = "search:$id"
}

data class SearchProvider(
    val service: SearchService,
    val baseUrl: String = service.endpoint,
    val enabled: Boolean = true,
    val hasKey: Boolean = false,
    val reuseProviderId: String = "",
)

internal fun searchService(value: String) = SearchService.entries.firstOrNull { it.id == value }

internal fun normalizeSearchEndpoint(value: String): String {
    val normalized = normalizeBaseUrl(value)
    require(java.net.URI(normalized).rawPath.orEmpty().isNotEmpty() && normalized.length <= 2048) {
        "请输入包含搜索路径的完整 HTTPS 接口地址。"
    }
    return normalized
}

internal fun Provider.canReuseForSearch() = enabled && hasKey && baseUrl in setOf(
    "https://api.deepseek.com",
    "https://api.deepseek.com/v1",
)

internal fun SearchProvider.credentialId(providers: List<Provider>): String? {
    if (reuseProviderId.isEmpty()) return service.keyId.takeIf { hasKey }
    if (service != SearchService.DEEPSEEK || baseUrl != SearchService.DEEPSEEK.endpoint) return null
    return providers.firstOrNull { it.id == reuseProviderId && it.canReuseForSearch() }?.id
}

internal fun SearchProvider.searchPayload(providers: List<Provider>, keyFor: (String) -> String): JSONObject? {
    if (!enabled || runCatching { normalizeSearchEndpoint(baseUrl) }.getOrNull() != baseUrl) return null
    val key = credentialId(providers)?.let(keyFor)?.trim().orEmpty()
    if (key.isEmpty() || key.any { it.code !in 0x21..0x7e }) return null
    return JSONObject().put("id", service.id).put("baseUrl", baseUrl).put("key", key)
}

internal fun CompanionState.searchPayload(authorized: Boolean, keyFor: (String) -> String): JSONObject {
    val usable = if (authorized) searchProviders.mapNotNull { it.searchPayload(providers, keyFor) } else emptyList()
    val selected = usable.firstOrNull { it.optString("id") == preferences.searchDefaultProvider } ?: usable.firstOrNull()
    return JSONObject()
        .put("defaultProvider", selected?.optString("id").orEmpty())
        .put("maxResults", if (authorized) preferences.searchMaxResults else 5)
        .put("providers", JSONArray(usable))
}
