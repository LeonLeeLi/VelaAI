package com.leonlee.velaai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object ProviderApi {
    suspend fun models(baseUrl: String, key: String): List<String> {
        val response = request(baseUrl, "/models", key)
        return response.getJSONArray("data").objects()
            .mapNotNull { it.opt("id") as? String }.filter(String::isNotBlank).distinct().sorted()
    }

    suspend fun test(baseUrl: String, key: String, model: String, thinking: ThinkingSetting, thinkingMaxTokens: Int) {
        if (model.isBlank()) {
            models(baseUrl, key)
            return
        }
        val message = JSONObject().put("role", "user").put("content", "请只回复 OK。")
        val payload = JSONObject()
            .put("model", model)
            .put("messages", JSONArray(listOf(message)))
            .put("stream", false)
        val capabilities = thinkingCapabilities(baseUrl, model, thinking.type)
        val effort = capabilities.applyTo(payload, thinking.effort, 16, thinkingMaxTokens)
        val response = request(
            baseUrl, "/chat/completions", key, payload,
            readTimeout = if (effort.isEnabled) 120_000 else 18_000,
            explicitEffort = effort != ThinkingEffort.AUTO,
        )
        check(response.optJSONArray("choices")?.length() ?: 0 > 0) { "服务返回了空的模型响应。" }
    }

    internal suspend fun testSearch(service: SearchService, endpoint: String, key: String) {
        require(key.isNotBlank()) { "请输入 API 密钥。" }
        val payload = searchTestPayload(service)
        val response = request(normalizeSearchEndpoint(endpoint), "", key, payload, readTimeout = 20_000, search = service)
        check(response.optJSONArray("results") != null) { "服务未返回有效的搜索结果结构。" }
    }

    private suspend fun request(
        baseUrl: String,
        path: String,
        key: String,
        body: JSONObject? = null,
        readTimeout: Int = 18_000,
        explicitEffort: Boolean = false,
        search: SearchService? = null,
    ): JSONObject =
        withContext(Dispatchers.IO) {
            val endpoint = normalizeBaseUrl(baseUrl) + path
            require(key.all { it.code in 0x21..0x7e }) { "API 密钥含有无效字符。" }
            val connection = URL(endpoint).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 12_000
                connection.readTimeout = readTimeout
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("Accept", "application/json")
                if (search == SearchService.EXA) connection.setRequestProperty("x-api-key", key)
                else if (key.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer $key")
                if (body != null) {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    val data = body.toString().toByteArray(Charsets.UTF_8)
                    connection.setFixedLengthStreamingMode(data.size)
                    connection.outputStream.use { it.write(data) }
                }
                val code = connection.responseCode
                check(code in 200..299) {
                    when (code) {
                        401, 403 -> "访问被拒绝（HTTP $code）。请检查 API 密钥和模型权限。"
                        404 -> "找不到接口（HTTP 404）。请检查服务地址中的 API 路径。"
                        400, 422 -> if (explicitEffort) "服务拒绝了请求，请尝试切换到自动思考档后重试。"
                            else "服务返回 HTTP $code。"
                        else -> "服务返回 HTTP $code。"
                    }
                }
                val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(4096)
                    val content = StringBuilder()
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        check(content.length + count <= 2_000_000) { "服务返回的内容过大。" }
                        content.append(buffer, 0, count)
                    }
                    content.toString()
                }
                JSONObject(response)
            } finally {
                connection.disconnect()
            }
        }
}

internal fun searchTestPayload(service: SearchService): JSONObject {
    val payload = JSONObject().put("query", "Xiaomi Vela 官方文档")
    return when (service) {
        SearchService.TAVILY -> payload.put("max_results", 1).put("search_depth", "basic")
            .put("include_raw_content", false).put("include_answer", false)
        SearchService.DEEPSEEK -> payload.put("count", 1).put("need_content", false)
        SearchService.EXA -> payload.put("numResults", 1).put("type", "auto")
            .put("contents", JSONObject().put("highlights", JSONObject().put("maxCharacters", 800)))
    }
}
