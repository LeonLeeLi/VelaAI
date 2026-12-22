package com.leonlee.velaai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SearchPanel(
    state: CompanionState,
    repository: CompanionRepository,
    updatePreferences: ((Preferences) -> Preferences) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<SearchService?>(null) }
    var editingCount by rememberSaveable { mutableStateOf(false) }
    val configured = state.searchProviders.filter { it.enabled && it.credentialId(state.providers) != null }
    val currentDefault = configured.firstOrNull { it.service.id == state.preferences.searchDefaultProvider }
        ?: configured.firstOrNull()
    Panel {
        SectionTitle("联网搜索")
        for (service in SearchService.entries) {
            val existing = state.searchProviders.firstOrNull { it.service == service }
            val detail = when {
                existing?.credentialId(state.providers) == null -> "未配置"
                !existing.enabled -> "已停用"
                currentDefault?.service == service -> "默认搜索服务"
                else -> "可在手表切换"
            }
            Row(
                Modifier.fillMaxWidth().clickable { editing = service }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(service.title, style = MaterialTheme.typography.bodyLarge)
                    Caption(detail)
                }
                VelaGlyph(Glyph.CHEVRON)
            }
        }
        TextButton(onClick = { editingCount = true }) { Text("搜索结果数量 · ${state.preferences.searchMaxResults} 条") }
    }

    editing?.let { service ->
        val existing = state.searchProviders.firstOrNull { it.service == service } ?: SearchProvider(service)
        SearchProviderDialog(existing, state.providers, repository, { editing = null }) { setDefault ->
            if (setDefault) updatePreferences { it.copy(searchDefaultProvider = service.id) }
            editing = null
        }
    }
    if (editingCount) {
        var count by rememberSaveable { mutableStateOf(state.preferences.searchMaxResults.toString()) }
        val value = count.toIntOrNull()?.takeIf { it in 1..10 }
        AlertDialog(
            onDismissRequest = { editingCount = false },
            title = { Text("搜索结果数量") },
            text = {
                OutlinedTextField(count, { count = it }, label = { Text("每次返回 1–10 条") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            },
            confirmButton = { Button(enabled = value != null, onClick = {
                value?.let { selected -> updatePreferences { it.copy(searchMaxResults = selected) } }
                editingCount = false
            }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { editingCount = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun SearchProviderDialog(
    existing: SearchProvider,
    providers: List<Provider>,
    repository: CompanionRepository,
    dismiss: () -> Unit,
    saved: (Boolean) -> Unit,
) {
    val service = existing.service
    var endpoint by rememberSaveable(service) { mutableStateOf(existing.baseUrl) }
    var enabled by rememberSaveable(service) { mutableStateOf(existing.enabled) }
    var reuseId by rememberSaveable(service) { mutableStateOf(existing.reuseProviderId) }
    var setDefault by rememberSaveable(service) { mutableStateOf(false) }
    var clear by rememberSaveable(service) { mutableStateOf(false) }
    var key by remember(service) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val reuseAvailable = service == SearchService.DEEPSEEK &&
        runCatching { normalizeSearchEndpoint(endpoint) }.getOrNull() == service.endpoint
    val reusable = if (reuseAvailable) providers.filter { it.canReuseForSearch() } else emptyList()
    val selected = reusable.firstOrNull { it.id == reuseId }
    val scope = rememberCoroutineScope()

    fun operation(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = ""
        failed = false
        scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failed = true
                status = providerError(error)
            } finally {
                busy = false
            }
        }
    }

    fun draft(): SearchProvider {
        val normalized = normalizeSearchEndpoint(endpoint)
        require(reuseId.isEmpty() || selected != null) { "请选择可复用的 DeepSeek 提供方，或切换到独立密钥。" }
        val useStoredKey = !clear && existing.hasKey
        require(!useStoredKey || existing.baseUrl == normalized || key.isNotBlank()) {
            "搜索地址已变化，请重新输入密钥或清除旧密钥。"
        }
        return existing.copy(baseUrl = normalized, enabled = enabled, hasKey = useStoredKey, reuseProviderId = reuseId)
    }

    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text("${service.title} 搜索") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(endpoint, { endpoint = it; if (runCatching { normalizeSearchEndpoint(it) }.getOrNull() != service.endpoint) reuseId = "" },
                    label = { Text("HTTPS 搜索接口") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                if (reusable.isNotEmpty()) {
                    val choices = listOf("" to "独立密钥") + reusable.map { it.id to it.name }
                    ThinkingDropdown("密钥来源", choices.firstOrNull { it.first == reuseId } ?: choices.first(),
                        choices, { it.second }) { reuseId = it.first }
                } else if (reuseId.isNotEmpty()) {
                    TextButton(enabled = !busy, onClick = { reuseId = "" }) { Text("已失去复用配置，切换到独立密钥") }
                }
                if (reuseId.isEmpty()) {
                    OutlinedTextField(key, { key = it; clear = false }, label = { Text("API 密钥") },
                        placeholder = { if (existing.hasKey && !clear) Text("已保存，留空沿用") },
                        modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                        visualTransformation = PasswordVisualTransformation())
                    if (existing.hasKey) TextButton(enabled = !busy, onClick = { key = ""; clear = !clear }) {
                        Text(if (clear) "保留原密钥" else "清除已保存密钥")
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("启用搜索服务")
                    Switch(enabled, { enabled = it }, enabled = !busy)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("设为默认服务")
                    Switch(setDefault, { setDefault = it }, enabled = enabled && !busy)
                }
                OutlinedButton(enabled = !busy, onClick = { operation {
                    val draft = draft()
                    val effectiveKey = if (reuseId.isNotEmpty() || key.isBlank()) repository.searchKey(draft) else key.trim()
                    ProviderApi.testSearch(service, draft.baseUrl, effectiveKey)
                    status = "搜索接口连接成功。"
                } }) { Text("测试连接") }
                if (busy) Caption("正在处理…")
                if (status.isNotEmpty()) {
                    if (failed) Text(status, color = MaterialTheme.colorScheme.error) else Caption(status)
                }
                Caption("已启用服务的密钥会同步到已授权手表。智能模式按需发送关键词，可能包含上文主题。原文模式发送当前问题。")
            }
        },
        confirmButton = { Button(enabled = !busy, onClick = { operation {
            val draft = draft()
            repository.saveSearchProvider(draft, key, clear)
            val hasKey = selected != null || key.isNotBlank() || draft.hasKey
            saved(setDefault && draft.enabled && hasKey)
        } }) { Text("保存") } },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text("取消") } },
    )
}
