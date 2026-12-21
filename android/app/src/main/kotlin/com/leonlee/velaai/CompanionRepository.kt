package com.leonlee.velaai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class CompanionRepository(context: Context) {
    private data class StoredState(
        val state: CompanionState = CompanionState(),
        val encryptedKeys: Map<String, String> = emptyMap(),
        val encryptedSearchKeys: Map<SearchService, String> = emptyMap(),
    )

    private val file = AtomicFile(File(context.filesDir, "companion.json"))
    private val vault = ApiKeyVault()
    private val lock = Mutex()
    private var stored: StoredState? = null
    private val mutableState = MutableStateFlow(CompanionState())
    private val mutableConfigChanges = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val state = mutableState.asStateFlow()
    val configChanges = mutableConfigChanges.asSharedFlow()

    suspend fun load() = access { }

    suspend fun saveProvider(provider: Provider, newKey: String, clearKey: Boolean, limits: Map<String, Int>? = null) =
        mutate(configChanged = true) { current ->
            val keys = current.encryptedKeys.toMutableMap()
            when {
                newKey.isNotBlank() -> keys[provider.id] = vault.encrypt(provider.id, newKey.trim())
                clearKey -> keys.remove(provider.id)
            }
            val saved = provider.copy(
                hasKey = keys.containsKey(provider.id),
                thinking = provider.thinking.filterKeys { it in provider.models },
            )
            val providers = current.state.providers.toMutableList()
            val previous = providers.indexOfFirst { it.id == saved.id }
            if (previous == -1) providers.add(saved) else providers[previous] = saved
            val preferences = current.state.preferences.let {
                if (limits == null) it else it.copy(modelOutputLimits = it.modelOutputLimits + (provider.id to limits))
            }
            current.copy(
                state = current.state.copy(
                    providers = providers,
                    preferences = preferences.keepValidSelection(providers),
                ),
                encryptedKeys = keys,
            )
        }

    suspend fun removeProvider(id: String) = mutate(configChanged = true) { current ->
        val providers = current.state.providers.filterNot { it.id == id }
        current.copy(
            state = current.state.copy(
                providers = providers,
                preferences = current.state.preferences.keepValidSelection(providers),
            ),
            encryptedKeys = current.encryptedKeys - id,
        )
    }

    suspend fun apiKey(id: String): String = access { current ->
        current.encryptedKeys[id]?.let { vault.decrypt(id, it) }.orEmpty()
    }

    suspend fun saveSearchProvider(provider: SearchProvider, newKey: String, clearKey: Boolean) =
        mutate(configChanged = true) { current ->
            val endpoint = normalizeSearchEndpoint(provider.baseUrl)
            val previous = current.state.searchProviders.firstOrNull { it.service == provider.service }
            val keys = current.encryptedSearchKeys.toMutableMap()
            val reuse = provider.reuseProviderId.isNotEmpty()
            if (reuse) {
                require(provider.copy(baseUrl = endpoint).credentialId(current.state.providers) != null) {
                    "只能在官方 DeepSeek 搜索地址复用已启用的官方 DeepSeek 密钥。"
                }
            }
            require(previous == null || previous.baseUrl == endpoint || previous.service !in keys ||
                newKey.isNotBlank() || clearKey
            ) { "搜索地址已变化，请重新输入密钥或清除旧密钥。" }

            val trimmed = newKey.trim()
            require(trimmed.all { it.code in 0x21..0x7e }) { "API 密钥含有无效字符。" }
            when {
                reuse -> keys.remove(provider.service)
                trimmed.isNotEmpty() -> keys[provider.service] = vault.encrypt(provider.service.keyId, trimmed)
                clearKey -> keys.remove(provider.service)
            }
            val saved = provider.copy(baseUrl = endpoint, hasKey = provider.service in keys)
            val providers = (current.state.searchProviders.filterNot { it.service == provider.service } + saved)
                .sortedBy { it.service.ordinal }
            current.copy(state = current.state.copy(searchProviders = providers), encryptedSearchKeys = keys)
        }

    suspend fun searchKey(provider: SearchProvider): String = access { current ->
        val storedProvider = current.state.searchProviders.firstOrNull { it.service == provider.service }
        val credential = provider.credentialId(current.state.providers)
        if (credential == provider.service.keyId) {
            require(storedProvider?.baseUrl == provider.baseUrl) { "搜索地址已变化，请重新输入密钥。" }
        }
        credential?.let { credentialKey(current, it) }.orEmpty()
    }

    private fun credentialKey(current: StoredState, id: String): String {
        val service = SearchService.entries.firstOrNull { it.keyId == id }
        val encrypted = if (service == null) current.encryptedKeys[id] else current.encryptedSearchKeys[service]
        return encrypted?.let { vault.decrypt(id, it) }.orEmpty()
    }

    suspend fun updatePreferences(update: (Preferences) -> Preferences) =
        mutate(configChanged = true) { current ->
            val next = update(current.state.preferences).keepValidSelection(current.state.providers)
            current.copy(state = current.state.copy(preferences = next))
        }

    suspend fun grantDevice(deviceId: String, granted: Boolean) = mutate(configChanged = true) { current ->
        val grants = if (granted) current.state.deviceGrants + deviceId else current.state.deviceGrants - deviceId
        current.copy(state = current.state.copy(deviceGrants = grants))
    }

    suspend fun renameChat(id: String, title: String) = mutate(configChanged = true) { current ->
        val state = current.state
        if (state.edits[id]?.deleted == true || state.conversations.none { it.id == id }) return@mutate current
        current.copy(state = state.copy(
            conversations = state.conversations.map { if (it.id == id) it.copy(title = title) else it },
            edits = state.edits + (id to HistoryEdit(title = title)),
        ))
    }

    suspend fun removeChat(id: String) = mutate(configChanged = true) { current ->
        val state = current.state
        current.copy(state = state.copy(
            conversations = state.conversations.filterNot { it.id == id },
            edits = state.edits + (id to HistoryEdit(deleted = true)),
        ))
    }

    suspend fun applyHistory(payload: JSONObject) = mutate { current ->
        val chats = payload.objectArray("chats").mapNotNull { runCatching { it.toConversation() }.getOrNull() }
        current.copy(state = mergeHistory(current.state, chats, payload.stringArray("deleted")))
    }

    suspend fun recordSync(deviceId: String) = mutate { current ->
        current.copy(state = current.state.copy(lastSync = current.state.lastSync + (deviceId to System.currentTimeMillis())))
    }

    suspend fun configuration(deviceId: String): JSONObject = access { current ->
        configurationPayload(current.state, deviceId) { credentialKey(current, it) }
    }

    private suspend fun <T> access(read: (StoredState) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            val current = stored ?: readFile().also {
                stored = it
                mutableState.value = it.state
            }
            read(current)
        }
    }

    private suspend fun mutate(configChanged: Boolean = false, update: (StoredState) -> StoredState) =
        access { current ->
            val next = update(current)
            if (next != current) {
                writeFile(next)
                stored = next
                mutableState.value = next.state
                if (configChanged) mutableConfigChanges.tryEmit(Unit)
            }
        }

    private fun readFile(): StoredState {
        val json = try {
            JSONObject(file.readFully().toString(Charsets.UTF_8))
        } catch (_: FileNotFoundException) {
            return StoredState()
        }
        val keys = mutableMapOf<String, String>()
        val providers = json.objectArray("providers").map {
            val id = it.getString("id")
            val encryptedKey = it.optString("encryptedKey")
            if (encryptedKey.isNotEmpty()) keys[id] = encryptedKey
            val models = it.stringArray("models")
            Provider(
                id, it.getString("name"), it.getString("baseUrl"), models,
                it.optBoolean("enabled", true), encryptedKey.isNotEmpty(),
                it.optJSONObject("thinking").toThinkingSettings(models),
            )
        }
        val searchKeys = mutableMapOf<SearchService, String>()
        val searchProviders = json.objectArray("searchProviders").mapNotNull {
            val service = searchService(it.optString("id")) ?: return@mapNotNull null
            val endpoint = runCatching { normalizeSearchEndpoint(it.optString("baseUrl")) }.getOrNull()
                ?: return@mapNotNull null
            val encrypted = it.optString("encryptedKey")
            if (encrypted.isNotEmpty()) searchKeys[service] = encrypted
            SearchProvider(service, endpoint, it.optBoolean("enabled"), encrypted.isNotEmpty(), it.optString("reuseProviderId"))
        }
        val edits = json.objectArray("edits").associate {
            it.getString("id") to HistoryEdit(it.opt("title") as? String, it.optBoolean("deleted"))
        }
        val sync = json.optJSONObject("lastSync") ?: JSONObject()
        return StoredState(
            state = CompanionState(
                providers = providers,
                preferences = json.optJSONObject("preferences")?.toPreferences()?.keepValidSelection(providers) ?: Preferences(),
                conversations = json.objectArray("conversations").map { it.toConversation() },
                edits = edits,
                deviceGrants = json.stringArray("deviceGrants").toSet(),
                lastSync = sync.keys().asSequence().associateWith { sync.getLong(it) },
                searchProviders = searchProviders,
            ),
            encryptedKeys = keys,
            encryptedSearchKeys = searchKeys,
        )
    }

    private fun writeFile(current: StoredState) {
        val state = current.state
        val json = JSONObject()
            .put("providers", JSONArray(state.providers.map {
                JSONObject().put("id", it.id).put("name", it.name).put("baseUrl", it.baseUrl)
                    .put("models", JSONArray(it.models)).put("enabled", it.enabled)
                    .put("encryptedKey", current.encryptedKeys[it.id])
                    .withThinking(it.thinking, it.models)
            }))
            .put("searchProviders", JSONArray(state.searchProviders.map {
                JSONObject().put("id", it.service.id).put("baseUrl", it.baseUrl)
                    .put("enabled", it.enabled).put("reuseProviderId", it.reuseProviderId)
                    .put("encryptedKey", current.encryptedSearchKeys[it.service])
            }))
            .put("preferences", state.preferences.toJson())
            .put("conversations", JSONArray(state.conversations.map { it.toJson() }))
            .put("edits", JSONArray(state.edits.map { (id, edit) ->
                JSONObject().put("id", id).put("title", edit.title).put("deleted", edit.deleted)
            }))
            .put("deviceGrants", JSONArray(state.deviceGrants.toList()))
            .put("lastSync", JSONObject(state.lastSync))
        val stream = file.startWrite()
        try {
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }
}


private class ApiKeyVault {
    private val alias = "velaai-provider-key-v1"

    fun encrypt(id: String, value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(create = true))
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(cipher.iv + encrypted)
    }

    fun decrypt(id: String, value: String): String = try {
        val data = Base64.getDecoder().decode(value)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(create = false), GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        cipher.doFinal(data, 12, data.size - 12).toString(Charsets.UTF_8)
    } catch (_: Exception) {
        throw IllegalStateException("无法读取已保存的 API 密钥，请重新输入。")
    }

    private fun secretKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            init(spec)
            generateKey()
        }
    }
}
