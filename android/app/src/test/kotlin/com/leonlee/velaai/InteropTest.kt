package com.leonlee.velaai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/** 用进程管道替代无线通道，检验手机下发与手表回传的协议兼容性。 */
class InteropTest {
    @Test(timeout = 15000)
    fun exchangesConfigAndHistoryWithWatch() = exchange(false)

    @Test(timeout = 15000)
    fun passesEffortAndReturnsOnlyTheFinalAnswer() = exchange(true)

    @Test(timeout = 15000)
    fun searchesWithAuthorizedKeyAndModelLimit() = exchange(true, true)

    private fun exchange(thinking: Boolean, search: Boolean = false) {
        val harness = File("../../tests/watch-peer.mjs").canonicalFile
        val process = ProcessBuilder("node", harness.path, if (search) "search" else if (thinking) "thinking" else "legacy")
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val reader = process.inputStream.bufferedReader(Charsets.UTF_8)
        val writer = process.outputStream.bufferedWriter(Charsets.UTF_8)
        fun write(value: Any) {
            writer.write(value.toString())
            writer.newLine()
            writer.flush()
        }
        fun receive(): JSONObject {
            val bytes = checkNotNull(reader.readLine()) { "手表测试进程意外退出" }.toByteArray()
            return checkNotNull(WireProtocol.decode(bytes))
        }
        val settings = if (thinking) mapOf("demo" to ThinkingSetting(ThinkingType.DEEPSEEK, ThinkingEffort.HIGH))
            else emptyMap()
        val phone = CompanionState(
            providers = listOf(Provider("test", "示例", "https://models.example.invalid/v1", listOf("demo"),
                thinking = settings)),
            preferences = Preferences(phrases = List(80) { "快捷短语 $it" }, thinkingMaxTokens = 3072,
                thinkingOutputMode = OutputMode.MANUAL,
                modelOutputLimits = if (search) mapOf("test" to mapOf("demo" to 393216)) else emptyMap()),
            searchProviders = if (search) listOf(SearchProvider(SearchService.TAVILY, hasKey = true)) else emptyList(),
            deviceGrants = setOf("watch"),
        )
        val parts = WireProtocol.parts(configurationPayload(phone, "watch") { UUID.randomUUID().toString() })
        val receiver = MultipartReceiver()
        var state = phone
        try {
            assertTrue(parts.size > 1)
            for (round in 1..2) {
                assertEquals("hello", receive().getString("t"))
                for (part in parts) {
                    part.put("id", "config-$round")
                    write(part)
                    val ack = receive()
                    assertEquals("ack", ack.getString("t"))
                    assertEquals(part.getInt("i"), ack.getInt("i"))
                    assertEquals("config-$round", ack.getString("id"))
                }
                while (true) {
                    val frame = receive()
                    assertEquals("part", frame.getString("t"))
                    val part = checkNotNull(receiver.accept(frame))
                    val payload = part.payload
                    if (payload != null) {
                        if (payload.getString("kind") == "history") {
                            assertTrue(frame.getInt("n") > 1)
                            assertTrue(!payload.toString().contains("模拟推理"))
                            assertTrue(!payload.toString().contains("测试摘要"))
                            assertTrue(!payload.toString().contains("reasoning_content"))
                            val chats = payload.objectArray("chats").map { it.toConversation() }
                            state = mergeHistory(state, chats, payload.stringArray("deleted"))
                        }
                        receiver.commit(part.id)
                    }
                    write(WireProtocol.frame("ack").put("id", part.id).put("i", part.index))
                    if (payload?.getString("kind") == "done") break
                }
                if (round == 1) write("ask")
            }
            val messages = state.conversations.single().messages
            assertEquals(listOf(Message("user", "腕上问答 · 你好"), Message("assistant", "早上好 👋 ".repeat(75))), messages)
            write("quit")
            writer.close()
            assertEquals(0, process.waitFor())
        } finally {
            process.destroyForcibly()
        }
    }
}
