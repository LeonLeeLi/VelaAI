package com.leonlee.velaai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingTest {
    @Test
    fun thinkingSettingsAreOptionalAndOnlySyncForAuthorizedModels() {
        val settings = mapOf(
            "deepseek-flash" to ThinkingSetting(ThinkingType.DEEPSEEK, ThinkingEffort.HIGH),
            "removed" to ThinkingSetting(ThinkingType.OPENAI, ThinkingEffort.LOW),
            "other" to ThinkingSetting(),
        )
        val provider = Provider(
            "deepseek", "深度求索", "https://api.deepseek.com/v1",
            listOf("deepseek-flash", "other"), thinking = settings,
        )
        val phone = CompanionState(
            providers = listOf(provider),
            preferences = Preferences(thinkingMaxTokens = 2048),
            deviceGrants = setOf("watch"),
        )
        val config = configurationPayload(phone, "watch") { "" }.getJSONObject("config")
        val providerJson = config.getJSONArray("providers").getJSONObject(0)
        val wire = providerJson.getJSONObject("thinking")
        assertEquals(2048, config.getInt("thinkingMaxTokens"))
        assertEquals(1, wire.length())
        assertEquals("deepseek", wire.getJSONObject("deepseek-flash").getString("type"))
        assertEquals("high", wire.getJSONObject("deepseek-flash").getString("effort"))
        assertEquals(mapOf("deepseek-flash" to settings.getValue("deepseek-flash")), wire.toThinkingSettings(provider.models))
        val denied = configurationPayload(phone, "other") { error("未授权设备不能读取密钥") }
        assertEquals(0, denied.getJSONObject("config").getJSONArray("providers").length())
        assertEquals(emptyMap<String, ThinkingSetting>(), JSONObject().optJSONObject("thinking").toThinkingSettings(provider.models))
        assertEquals(4096, JSONObject().toPreferences().thinkingMaxTokens)
        assertEquals(2048, Preferences(thinkingMaxTokens = 2048).toJson().toPreferences().thinkingMaxTokens)
        for (invalid in listOf(32, 1_000_001, 512.5, "512")) {
            assertEquals(4096, JSONObject().put("thinkingMaxTokens", invalid).toPreferences().thinkingMaxTokens)
        }
    }

    @Test
    fun modelCapabilitiesRecognizeOnlyKnownHostsAndAllowManualCompatibility() {
        fun capabilities(endpoint: String, model: String, type: ThinkingType = ThinkingType.AUTO) =
            thinkingCapabilities(endpoint, model, type)
        val openAi = capabilities("https://api.openai.com/v1", "gpt-5.2-2025-12-11")
        assertEquals(ThinkingType.OPENAI, openAi.type)
        assertEquals(
            listOf(ThinkingEffort.AUTO, ThinkingEffort.NONE, ThinkingEffort.LOW, ThinkingEffort.MEDIUM, ThinkingEffort.HIGH, ThinkingEffort.XHIGH),
            openAi.efforts,
        )
        val custom = "https://api.openai.com.example.test/v1"
        assertEquals(ThinkingType.DISABLED, capabilities(custom, "gpt-5.2").type)
        assertEquals(ThinkingType.BUDGET, capabilities(custom, "custom", ThinkingType.BUDGET).type)
        assertEquals(ThinkingType.DISABLED, capabilities("https://api.deepseek.com/v1", "deepseek-chat").type)
        assertEquals(ThinkingType.DEEPSEEK, capabilities("https://api.deepseek.com/v1", "deepseek-flash").type)
        assertEquals(ThinkingType.BUDGET, capabilities("https://dashscope-intl.aliyuncs.com/compatible-mode/v1", "qwen-plus").type)
        assertEquals(ThinkingType.SILICONFLOW, capabilities("https://api.siliconflow.cn/v1", "Pro/deepseek-ai/DeepSeek-V4").type)
        assertEquals(ThinkingType.SILICONFLOW, capabilities("https://API.SILICONFLOW.CN/v1", "PRO/DEEPSEEK-AI/DEEPSEEK-V4").type)
        val disabled = capabilities("https://api.openai.com/v1", "gpt-5.2", ThinkingType.DISABLED)
        val payload = JSONObject()
        disabled.applyTo(payload, ThinkingEffort.AUTO, 16, 2048)
        assertEquals(listOf(ThinkingEffort.AUTO), disabled.efforts)
        assertFalse(payload.has("reasoning_effort"))
        assertEquals(16, payload.getInt("max_completion_tokens"))
    }

    @Test
    fun sendsProviderNativeParametersWithoutFakingUnsupportedLevels() {
        fun request(type: ThinkingType, effort: ThinkingEffort, model: String = "custom"): JSONObject {
            val payload = JSONObject()
            thinkingCapabilities("https://provider.example.test/v1", model, type).applyTo(payload, effort, 16, 1024)
            return payload
        }
        val openAi = request(ThinkingType.OPENAI, ThinkingEffort.HIGH)
        assertEquals("high", openAi.getString("reasoning_effort"))
        assertEquals(1024, openAi.getInt("max_completion_tokens"))
        assertFalse(openAi.has("max_tokens"))
        val auto = request(ThinkingType.OPENAI, ThinkingEffort.NONE, model = "gpt-5")
        assertFalse(auto.has("reasoning_effort"))
        assertEquals(16, auto.getInt("max_completion_tokens"))

        val deepSeek = request(ThinkingType.DEEPSEEK, ThinkingEffort.NONE)
        assertEquals("disabled", deepSeek.getJSONObject("thinking").getString("type"))
        assertFalse(deepSeek.has("reasoning_effort"))
        assertEquals(16, deepSeek.getInt("max_tokens"))
        val budget = request(ThinkingType.BUDGET, ThinkingEffort.XHIGH)
        assertTrue(budget.getBoolean("enable_thinking"))
        assertEquals(1024, budget.getInt("thinking_budget"))
        assertEquals(16, budget.getInt("max_tokens"))
        val toggle = request(ThinkingType.TOGGLE, ThinkingEffort.ENABLED)
        assertTrue(toggle.getBoolean("enable_thinking"))
        assertEquals(1024, toggle.getInt("max_tokens"))
        val siliconFlow = request(ThinkingType.SILICONFLOW, ThinkingEffort.MAX)
        assertTrue(siliconFlow.getBoolean("enable_thinking"))
        assertEquals("max", siliconFlow.getString("reasoning_effort"))
        assertEquals(16, siliconFlow.getInt("max_tokens"))
    }

    @Test
    fun stripsThoughtTagsWithoutChangingNormalAnswers() {
        val plain = "步骤一：先计算 2 < 4。\n\n```html\n<div>你好</div>\n```"
        assertEquals(plain, finalAnswer(plain))
        assertEquals(plain, finalAnswer("<THINK id='a>b'>甲 <analysis>乙</analysis> 丙</ThInK><thoughts>丁</thoughts>" + plain))
        assertEquals("前后", finalAnswer("前<reasoning_details>丢弃</reasoning_details>后"))
        assertEquals("最终答案", finalAnswer("丢弃没有开始标签的思考</reasoning_content>最终答案"))
        assertEquals("前", finalAnswer("前<thinking id=\"未闭合"))
        assertEquals("前", finalAnswer("前<think>丢弃至末尾"))
        assertEquals("", finalAnswer("<thought>只有思考</thought>"))
    }

    @Test
    fun filtersAssistantHistoryDuringViewingCopyingAndReceiving() {
        val raw = Conversation(
            "chat", "标题", 2, listOf(
                Message("user", "<think>用户原文</think>"),
                Message("assistant", "<think>隐藏</think>答案"),
                Message("user", "另一题"),
                Message("assistant", "<reasoning>仍无答案"),
            ),
        )
        val cleaned = listOf(
            Message("user", "<think>用户原文</think>"), Message("assistant", "答案"), Message("user", "另一题"),
        )
        assertEquals(cleaned, raw.visibleMessages())
        assertEquals("我\n<think>用户原文</think>\n\n助手\n答案\n\n我\n另一题", raw.asText())
        assertTrue(raw.toJson().toString().contains("隐藏"))
        val merged = mergeHistory(CompanionState(), listOf(raw), emptyList()).conversations.single()
        assertEquals(raw.copy(messages = cleaned), merged)
        assertFalse(merged.toJson().toString().contains("隐藏"))
    }
}
