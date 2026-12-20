package com.leonlee.velaai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionTest {
    @Test
    fun normalizesHttpsApiPrefix() {
        assertEquals("https://api.example.test:8443/openai/v1", normalizeBaseUrl(" HTTPS://api.example.test:8443/openai/v1// "))
        assertEquals("https://api.example.test", normalizeBaseUrl("https://api.example.test/"))
        for (invalid in listOf("http://api.example.test", "https://", "https://user@api.example.test/v1",
            "https://api.example.test/v1?key=some", "https://api.example.test/v1#settings")) {
            assertThrows(IllegalArgumentException::class.java) { normalizeBaseUrl(invalid) }
        }
    }

    @Test
    fun roundTripsUnicodeAndDeduplicatesAcknowledgedParts() {
        val payload = JSONObject().put("kind", "history").put("example", "中文 🧭 ".repeat(300))
        val frames = WireProtocol.parts(payload)
        assertTrue(frames.size > 2)
        val receiver = MultipartReceiver()
        for (index in 0 until frames.lastIndex) {
            val frame = frames[index]
            assertEquals(PART_SIZE, frame.getString("d").length)
            assertNull(receiver.accept(frame)?.payload)
            assertNull(receiver.accept(frame)?.payload)
        }
        val last = frames.last()
        val decoded = receiver.accept(last)
        assertEquals(frames.lastIndex, decoded?.index)
        assertEquals(payload.getString("example"), decoded?.payload?.getString("example"))
        val id = last.getString("id")
        assertNotNull(receiver.accept(last)?.payload)
        receiver.commit(id)
        assertNull(receiver.accept(last)?.payload)
        assertEquals(id, receiver.accept(last)?.id)
    }

    @Test
    fun acceptsWrappedJsonAndRejectsMalformedOrUnsupportedFrames() {
        val frame = WireProtocol.frame("hello").toString()
        assertEquals("hello", WireProtocol.decode(frame.toByteArray())?.optString("t"))
        assertEquals("hello", WireProtocol.decode(JSONObject.quote(frame).toByteArray())?.optString("t"))
        assertNull(WireProtocol.decode("unsupported".toByteArray()))
        assertNull(WireProtocol.decode("{\"v\":2,\"t\":\"hello\"}".toByteArray()))
        assertNull(MultipartReceiver().accept(WireProtocol.frame("part").put("i", -1)))
    }

    @Test
    fun mergesIncrementalHistoryAndPreservesLocalEdits() {
        val local = CompanionState(
            conversations = listOf(chat("rename", 3), chat("retain", 5), chat("remove", 4)),
            edits = mapOf(
                "rename" to HistoryEdit(title = "手机标题"),
                "tombstone" to HistoryEdit(deleted = true),
            ),
        )
        val update = mergeHistory(
            local,
            incoming = listOf(chat("rename", 7), chat("tombstone", 9), chat("new", 6), chat("retain", 1)),
            deleted = listOf("remove", "unknown"),
        )
        assertEquals(listOf("rename", "new", "retain"), update.conversations.map { it.id })
        assertEquals("手机标题", update.conversations.first().title)
        assertEquals(5L, update.conversations.last().updated)
        assertTrue(update.edits.getValue("unknown").deleted)
        assertTrue(update.edits.getValue("remove").deleted)
        assertFalse(update.edits.getValue("rename").deleted)
        val deleted = mergeHistory(update, incoming = listOf(chat("rename", 8)), deleted = listOf("rename"))
        assertTrue(deleted.edits.getValue("rename").deleted)
        assertFalse(deleted.conversations.any { it.id == "rename" })
    }

    @Test
    fun onlyReadsEnabledProviderKeysForTrustedDevice() {
        val trusted = "trusted"
        val providers = listOf(
            Provider("first", "第一个服务", "https://example.test/v1", listOf("alpha")),
            Provider("second", "另一个服务", "https://example.test/v2", listOf("beta"), enabled = false),
        )
        val state = CompanionState(
            providers = providers,
            preferences = Preferences(providerId = "first", model = "alpha"),
            deviceGrants = setOf(trusted),
            edits = mapOf("removed" to HistoryEdit(deleted = true)),
        )
        val denied = configurationPayload(state, "other") { error("未授权设备不应读取密钥") }
        assertEquals(0, denied.getJSONObject("config").getJSONArray("providers").length())
        assertEquals("", denied.getJSONObject("config").getString("model"))
        assertTrue(denied.getJSONArray("edits").getJSONObject(0).getBoolean("deleted"))
        val granted = configurationPayload(state, trusted) {
            assertEquals("first", it)
            "本地测试值"
        }.getJSONObject("config")
        assertEquals("alpha", granted.getString("model"))
        assertEquals(1, granted.getJSONArray("providers").length())
        assertEquals("本地测试值", granted.getJSONArray("providers").getJSONObject(0).getString("key"))
    }

    private fun chat(id: String, updated: Long) = Conversation(
        id,
        "手表标题",
        updated,
        listOf(Message("user", "测试")),
    )
}
