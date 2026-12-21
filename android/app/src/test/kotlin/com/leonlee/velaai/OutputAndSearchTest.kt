package com.leonlee.velaai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class OutputAndSearchTest {
    @Test
    fun migratesLegacyDefaultsAndPreservesExplicitLimits() {
        val defaults = JSONObject().put("maxTokens", 512).put("thinkingMaxTokens", 4096).toPreferences()
        assertEquals(OutputMode.AUTO, defaults.outputMode)
        assertEquals(OutputMode.AUTO, defaults.thinkingOutputMode)
        val custom = JSONObject().put("maxTokens", 1500).put("thinkingMaxTokens", 7680).toPreferences()
        assertEquals(OutputMode.MANUAL, custom.outputMode)
        assertEquals(OutputMode.MANUAL, custom.thinkingOutputMode)
        assertEquals(1500, custom.maxTokens)
        assertEquals(7680, custom.thinkingMaxTokens)
        val explicit = defaults.copy(outputMode = OutputMode.MANUAL, thinkingOutputMode = OutputMode.MANUAL)
        assertEquals(explicit, explicit.toJson().toPreferences())
    }

    @Test
    fun usesModelCapacityAndAppliesOverridesWithinKnownLimits() {
        val deepSeek = Provider("deep", "DeepSeek", "https://api.deepseek.com/v1", listOf("deepseek-v4-pro"))
        val openAi = Provider("open", "OpenAI", "https://api.openai.com/v1", listOf("gpt-5.2-2025-12-11"))
        val unknown = deepSeek.copy(baseUrl = "https://api.deepseek.com.example.test/v1")
        val preferences = Preferences()
        assertEquals(393216, preferences.effectiveOutput(deepSeek, deepSeek.models.single()))
        assertEquals(393216, preferences.effectiveOutput(deepSeek, deepSeek.models.single(), sharedThinking = true))
        assertEquals(128000, preferences.effectiveOutput(openAi, openAi.models.single()))
        assertNull(preferences.effectiveOutput(unknown, deepSeek.models.single()))

        val overrides = preferences.copy(
            maxTokens = 2100, outputMode = OutputMode.MANUAL,
            thinkingMaxTokens = 4200, thinkingOutputMode = OutputMode.MANUAL,
            modelOutputLimits = mapOf(deepSeek.id to mapOf("deepseek-v4-pro" to 8192, "removed" to 1024)),
        )
        assertEquals(8192, overrides.effectiveOutput(deepSeek, deepSeek.models.single(), sharedThinking = true))
        assertEquals(4200, overrides.effectiveOutput(openAi, openAi.models.single(), sharedThinking = true))
        assertEquals(2100, overrides.effectiveOutput(openAi, openAi.models.single()))
        assertEquals(mapOf("deepseek-v4-pro" to 8192), overrides.keepValidSelection(listOf(deepSeek)).modelOutputLimits["deep"])
        assertEquals(128000, preferences.copy(outputMode = OutputMode.MANUAL, maxTokens = 390000)
            .effectiveOutput(openAi, openAi.models.single()))
    }

    @Test
    fun syncsOnlyConfiguredServicesAndNeverReadsKeysForUnauthorizedDevices() {
        val phone = CompanionState(
            searchProviders = listOf(
                SearchProvider(SearchService.TAVILY, hasKey = true),
                SearchProvider(SearchService.DEEPSEEK, reuseProviderId = "deep"),
                SearchProvider(SearchService.EXA, enabled = false, hasKey = true),
            ),
            providers = listOf(Provider("deep", "DeepSeek", "https://api.deepseek.com/v1", listOf("deepseek-flash"), hasKey = true)),
            preferences = Preferences(searchDefaultProvider = "deepseek", searchMaxResults = 8),
            deviceGrants = setOf("watch"),
        )
        val authorized = configurationPayload(phone, "watch") { id ->
            when (id) {
                "search:tavily" -> "tavily-test-key"
                "deep" -> "deep-test-key"
                else -> error("不应读取停用服务的密钥")
            }
        }.getJSONObject("config").getJSONObject("search")
        assertEquals("deepseek", authorized.getString("defaultProvider"))
        assertEquals(8, authorized.getInt("maxResults"))
        val searchProviders = authorized.objectArray("providers")
        assertEquals(listOf("tavily", "deepseek"), searchProviders.map { it.optString("id") })
        assertEquals(listOf("tavily-test-key", "deep-test-key"), searchProviders.map { it.optString("key") })
        val denied = configurationPayload(phone, "untrusted") { error("未授权不得读取密钥") }.getJSONObject("config")
        assertEquals(0, denied.getJSONObject("search").objectArray("providers").size)
        assertEquals("", denied.getJSONObject("search").optString("defaultProvider"))
        assertFalse(denied.toString().contains("api.deepseek.com"))
    }

    @Test
    fun disallowsReusingDeepSeekCredentialsAtCustomOrDisabledAddresses() {
        val provider = Provider("deep", "DeepSeek", "https://api.deepseek.com/v1", listOf("deepseek-flash"), hasKey = true)
        val search = SearchProvider(SearchService.DEEPSEEK, reuseProviderId = provider.id)
        assertEquals(provider.id, search.credentialId(listOf(provider)))
        assertNull(search.credentialId(listOf(provider.copy(enabled = false))))
        assertNull(search.credentialId(listOf(provider.copy(baseUrl = "https://other.example.test/v1"))))
        assertNull(search.copy(baseUrl = SearchService.EXA.endpoint).credentialId(listOf(provider)))
        assertNull(search.copy(service = SearchService.TAVILY).credentialId(listOf(provider)))
        for (url in listOf("http://exa.ai/search", "https://exa.ai", "https://x@y.example.test/search", "https://exa.ai/search?key=x")) {
            assertThrows(IllegalArgumentException::class.java) { normalizeSearchEndpoint(url) }
        }
    }

    @Test
    fun testsSearchUsingEachServicesStandardRequestShape() {
        val tavily = searchTestPayload(SearchService.TAVILY)
        assertEquals(1, tavily.getInt("max_results"))
        assertFalse(tavily.getBoolean("include_raw_content"))
        val deepSeek = searchTestPayload(SearchService.DEEPSEEK)
        assertEquals(1, deepSeek.getInt("count"))
        assertFalse(deepSeek.getBoolean("need_content"))
        val exa = searchTestPayload(SearchService.EXA)
        assertEquals(1, exa.getInt("numResults"))
        assertEquals(800, exa.getJSONObject("contents").getJSONObject("highlights").getInt("maxCharacters"))
    }
}
