package com.leonlee.velaai

import org.json.JSONObject
import org.json.JSONTokener
import java.util.Base64
import java.util.UUID

internal const val PART_SIZE = 640
private const val MAX_PARTS = 4096

internal object WireProtocol {
    fun frame(type: String): JSONObject = JSONObject().put("v", 1).put("t", type)

    fun decode(bytes: ByteArray): JSONObject? {
        if (bytes.size > 4096) return null
        return runCatching {
            val decoded = JSONTokener(bytes.toString(Charsets.UTF_8)).nextValue()
            val frame = when (decoded) {
                is JSONObject -> decoded
                is String -> JSONObject(decoded)
                else -> return null
            }
            frame.takeIf { it.optInt("v") == 1 }
        }.getOrNull()
    }

    fun parts(payload: JSONObject): List<JSONObject> {
        val id = UUID.randomUUID().toString()
        val encoded = Base64.getEncoder().encodeToString(payload.toString().toByteArray(Charsets.UTF_8))
        val chunks = encoded.chunked(PART_SIZE)
        require(chunks.size <= MAX_PARTS) { "同步内容过大。" }
        return chunks.mapIndexed { index, data ->
            frame("part").put("id", id).put("i", index).put("n", chunks.size).put("d", data)
        }
    }
}

internal data class ReceivedPart(val id: String, val index: Int, val payload: JSONObject? = null)

internal class MultipartReceiver {
    private class Transfer(val parts: Array<String?>, var size: Int = 0)

    private val pending = LinkedHashMap<String, Transfer>()
    private val completed = LinkedHashMap<String, Int>()

    fun accept(frame: JSONObject): ReceivedPart? {
        val id = frame.opt("id") as? String ?: return null
        val index = frame.optInt("i", -1)
        val total = frame.optInt("n", 0)
        val data = frame.opt("d") as? String ?: return null
        if (id.isBlank() || id.length > 128 || total !in 1..MAX_PARTS || index !in 0 until total ||
            data.isEmpty() || data.length > PART_SIZE || (index < total - 1 && data.length != PART_SIZE)
        ) return null
        if (completed[id] == total) return ReceivedPart(id, index)
        val transfer = pending[id] ?: Transfer(arrayOfNulls(total)).also {
            if (pending.size >= 8) pending.keys.firstOrNull()?.let(pending::remove)
            pending[id] = it
        }
        if (transfer.parts.size != total || transfer.parts[index]?.let { it != data } == true) return null
        if (transfer.parts[index] == null) {
            transfer.parts[index] = data
            transfer.size++
        }
        if (transfer.size < total) return ReceivedPart(id, index)
        val payload = runCatching {
            val combined = transfer.parts.joinToString("")
            val bytes = Base64.getDecoder().decode(combined)
            JSONObject(bytes.toString(Charsets.UTF_8))
        }.getOrNull() ?: return null
        return ReceivedPart(id, index, payload)
    }

    fun commit(id: String) {
        val transfer = pending.remove(id) ?: return
        if (completed.size >= 128) completed.keys.firstOrNull()?.let(completed::remove)
        completed[id] = transfer.parts.size
    }

    fun clear() {
        pending.clear()
        completed.clear()
    }
}
