package com.leonlee.velaai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import javax.net.ssl.SSLException

internal const val NEW_PROVIDER = "new"

private data class ProviderTemplate(val name: String, val baseUrl: String, val model: String)

private val templates = listOf(
    ProviderTemplate("OpenAI", "https://api.openai.com/v1", "gpt-4.1-mini"),
    ProviderTemplate("DeepSeek", "https://api.deepseek.com/v1", "deepseek-flash"),
    ProviderTemplate("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
    ProviderTemplate("硅基流动", "https://api.siliconflow.cn/v1", ""),
)

@Composable
internal fun ProvidersPage(
    state: CompanionState,
    repository: CompanionRepository,
    editProvider: (String) -> Unit,
    updatePreferences: ((Preferences) -> Preferences) -> Unit,
) {
    val preferences = state.preferences
    val selected = state.providers.firstOrNull { it.id == preferences.providerId }
    var choosingModel by remember { mutableStateOf(false) }
    var editingParameters by remember { mutableStateOf(false) }
    var phraseIndex by remember { mutableStateOf<Int?>(null) }
    var deletingPhrase by remember { mutableStateOf<Int?>(null) }

    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 15.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { PageTitle("提供方", "配置手表可使用的模型与参数") }
        item {
            Panel {
                val canSelect = state.providers.any { it.enabled && it.models.isNotEmpty() }
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = canSelect) { choosingModel = true },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphBox(Glyph.SLIDERS)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("默认模型", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Caption(selected?.let { "${it.name} · ${preferences.model}" } ?: "添加启用的提供方和模型后选择")
                    }
                    if (canSelect) VelaGlyph(Glyph.CHEVRON)
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("服务列表")
                TextButton(onClick = { editProvider(NEW_PROVIDER) }) {
                    VelaGlyph(Glyph.PLUS, Modifier.padding(end = 5.dp))
                    Text("添加")
                }
            }
        }
        if (state.providers.isEmpty()) {
            item {
                Panel {
                    Text("添加 OpenAI 兼容服务", style = MaterialTheme.typography.titleMedium)
                    Caption("从常用模板开始，也可填写自己的 HTTPS 服务地址。")
                    OutlinedButton(onClick = { editProvider(NEW_PROVIDER) }) { Text("添加提供方") }
                }
            }
        }
        items(state.providers, key = { it.id }) { provider ->
            Panel {
                Row(
                    Modifier.fillMaxWidth().clickable { editProvider(provider.id) },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphBox(Glyph.LINK)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(provider.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            provider.baseUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Caption(if (provider.enabled) "${provider.models.size} 个模型" else "已停用")
                    }
                    VelaGlyph(Glyph.CHEVRON)
                }
            }
        }
        item {
            Panel {
                Row(
                    Modifier.fillMaxWidth().clickable { editingParameters = true },
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("生成参数", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Caption("温度 ${preferences.temperature} · ${preferences.rounds} 轮上下文")
                        val limit = selected?.let { preferences.effectiveOutput(it, preferences.model) }
                        Caption("当前模型输出上限 · ${outputLabel(limit)}")
                    }
                    VelaGlyph(Glyph.CHEVRON)
                }
            }
        }
        item { SearchPanel(state, repository, updatePreferences) }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("快捷短语", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { phraseIndex = preferences.phrases.size }) { Text("新增") }
                }
                if (preferences.phrases.isEmpty()) Caption("添加后可在手表上快速发送。")
                preferences.phrases.forEachIndexed { index, phrase ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            phrase,
                            Modifier.weight(1f).clickable { phraseIndex = index }.padding(vertical = 10.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        TextButton(onClick = { deletingPhrase = index }) { Text("删除") }
                    }
                }
            }
        }
    }

    if (choosingModel) SelectDefaultDialog(
        providers = state.providers.filter { it.enabled && it.models.isNotEmpty() },
        preferences = preferences,
        dismiss = { choosingModel = false },
        choose = { provider, model ->
            updatePreferences { it.copy(providerId = provider, model = model) }
            choosingModel = false
        },
    )
    if (editingParameters) ParametersDialog(
        preferences = preferences,
        dismiss = { editingParameters = false },
        save = { updated ->
            updatePreferences { it.copy(
                temperature = updated.temperature,
                maxTokens = updated.maxTokens,
                rounds = updated.rounds,
                thinkingMaxTokens = updated.thinkingMaxTokens,
                outputMode = updated.outputMode,
                thinkingOutputMode = updated.thinkingOutputMode,
            ) }
            editingParameters = false
        },
    )
    phraseIndex?.let { index ->
        TextEditDialog(
            title = if (index in preferences.phrases.indices) "编辑快捷短语" else "新增快捷短语",
            label = "短语",
            initial = preferences.phrases.getOrNull(index).orEmpty(),
            dismiss = { phraseIndex = null },
            save = { phrase ->
                updatePreferences { current ->
                    current.copy(phrases = current.phrases.toMutableList().apply {
                        if (index in indices) set(index, phrase) else add(phrase)
                    })
                }
                phraseIndex = null
            },
        )
    }
    deletingPhrase?.let { index ->
        ConfirmDelete("删除快捷短语？", preferences.phrases.getOrNull(index).orEmpty(), { deletingPhrase = null }) {
            updatePreferences { current -> current.copy(phrases = current.phrases.filterIndexed { i, _ -> i != index }) }
            deletingPhrase = null
        }
    }
}

@Composable
internal fun ProviderEditor(
    provider: Provider?,
    repository: CompanionRepository,
    preferences: Preferences,
    onBack: () -> Unit,
    notify: (String) -> Unit,
) {
    val id = rememberSaveable(provider?.id) { provider?.id ?: UUID.randomUUID().toString() }
    var name by rememberSaveable(id) { mutableStateOf(provider?.name.orEmpty()) }
    var baseUrl by rememberSaveable(id) { mutableStateOf(provider?.baseUrl.orEmpty()) }
    var enabled by rememberSaveable(id) { mutableStateOf(provider?.enabled ?: true) }
    var models by rememberSaveable(id) { mutableStateOf(provider?.models.orEmpty()) }
    var thinkingJson by rememberSaveable(id) {
        mutableStateOf(JSONObject().withThinking(provider?.thinking.orEmpty(), provider?.models.orEmpty()).toString())
    }
    var editingThinkingModel by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var editingOutputModel by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var modelLimitsJson by rememberSaveable(id) { mutableStateOf(JSONObject(preferences.modelOutputLimits[id].orEmpty()).toString()) }
    val modelLimits = remember(modelLimitsJson) { JSONObject(modelLimitsJson).toModelLimits() }
    val thinking = remember(thinkingJson, models) { JSONObject(thinkingJson).optJSONObject("thinking").toThinkingSettings(models) }
    fun storeThinking(settings: Map<String, ThinkingSetting>) {
        thinkingJson = JSONObject().withThinking(settings, models).toString()
    }
    var key by remember(id) { mutableStateOf("") }
    var clearKey by rememberSaveable(id) { mutableStateOf(false) }
    var modelDraft by rememberSaveable(id) { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var list by remember { mutableStateOf<List<String>?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    fun perform(label: String, operation: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        error = null
        focus.clearFocus()
        scope.launch {
            try {
                operation()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = providerError(failure)
            } finally {
                busy = null
            }
        }
    }

    fun validateDestination() {
        require(provider == null || !provider.hasKey || key.isNotBlank() || clearKey ||
            normalizeBaseUrl(baseUrl) == provider.baseUrl
        ) { "服务地址已变化，请重新输入密钥或选择清空已保存密钥。" }
    }

    suspend fun effectiveKey(): String {
        validateDestination()
        return if (key.isNotBlank() || clearKey) key.trim() else repository.apiKey(id)
    }

    fun addModel() {
        val added = modelDraft.trim()
        if (added.isBlank() || added.length > 256) {
            error = "请输入有效的模型 ID。"
            return
        }
        if (added !in models) models = models + added
        modelDraft = ""
        error = null
    }

    DetailTitle(if (provider == null) "添加提供方" else "编辑提供方", onBack)
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (provider == null) {
            item {
                Panel {
                    SectionTitle("常用模板")
                    templates.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (template in row) FilterChip(
                                selected = baseUrl == template.baseUrl,
                                enabled = busy == null,
                                onClick = {
                                    if (baseUrl != template.baseUrl) key = ""
                                    name = template.name
                                    baseUrl = template.baseUrl
                                    models = listOf(template.model).filter(String::isNotEmpty)
                                    thinkingJson = "{}"
                                    modelLimitsJson = "{}"
                                    modelDraft = ""
                                },
                                label = { Text(template.name) },
                            )
                        }
                    }
                }
            }
        }
        item {
            Panel {
                SectionTitle("服务设置")
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("服务名称") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = busy == null,
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("HTTPS 服务地址") },
                    supportingText = { Text("含 API 路径，例如 https://api.openai.com/v1") },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    singleLine = true,
                    enabled = busy == null,
                )
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it; if (it.isNotBlank()) clearKey = false },
                    label = { Text("API 密钥") },
                    placeholder = { if (provider?.hasKey == true && !clearKey) Text("已加密保存") },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    enabled = busy == null,
                )
                if (provider?.hasKey == true) {
                    TextButton(enabled = busy == null, onClick = { clearKey = !clearKey; key = "" }) {
                        Text(if (clearKey) "保留已保存密钥" else "清空已保存密钥")
                    }
                    if (clearKey) Caption("保存后会移除原有密钥。")
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("启用提供方")
                    Switch(checked = enabled, enabled = busy == null, onCheckedChange = { enabled = it })
                }
            }
        }
        item {
            Panel {
                SectionTitle("模型")
                OutlinedTextField(
                    value = modelDraft,
                    onValueChange = { modelDraft = it },
                    label = { Text("手动输入模型 ID") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = busy == null,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = busy == null && modelDraft.isNotBlank(), onClick = ::addModel) { Text("添加模型") }
                    OutlinedButton(enabled = busy == null, onClick = {
                        perform("正在获取模型") {
                            val choices = ProviderApi.models(baseUrl, effectiveKey())
                            if (choices.isEmpty()) notify("服务未返回模型，可手动添加。") else list = choices
                        }
                    }) { Text("获取模型") }
                }
                models.forEach { model ->
                    val setting = thinking[model] ?: ThinkingSetting()
                    val capability = remember(baseUrl, model, setting.type) {
                        thinkingCapabilities(baseUrl, model, setting.type)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            Modifier.weight(1f).padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(model, style = MaterialTheme.typography.bodyMedium)
                            val effort = capability.validEffort(setting.effort)
                            TextButton(enabled = busy == null, onClick = { editingThinkingModel = model }) {
                                Text("思考程度 · ${effort.label}")
                            }
                            TextButton(enabled = busy == null, onClick = { editingOutputModel = model }) {
                                val display = modelLimits[model]?.let { outputLabel(it) } ?: "跟随全局"
                                Text("输出长度 · $display")
                            }
                        }
                        TextButton(enabled = busy == null, onClick = {
                            models = models - model
                            storeThinking(thinking - model)
                            modelLimitsJson = JSONObject(modelLimits - model).toString()
                        }) { Text("移除") }
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                busy?.let { Caption(it) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        enabled = busy == null,
                        onClick = {
                            perform("正在测试连接") {
                                val model = modelDraft.trim().ifEmpty { models.firstOrNull().orEmpty() }
                                ProviderApi.test(baseUrl, effectiveKey(), model, thinking[model] ?: ThinkingSetting(), preferences.thinkingMaxTokens)
                                notify(if (model.isBlank()) "模型列表接口连接成功。" else "模型 ${model} 连接成功。")
                            }
                        },
                    ) { Text("测试连接") }
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = busy == null,
                        onClick = {
                            perform("正在保存") {
                                validateDestination()
                                require(name.isNotBlank()) { "请输入服务名称。" }
                                val savedModels = (models + listOf(modelDraft.trim()).filter(String::isNotEmpty)).distinct()
                                require(savedModels.all { it.length <= 256 }) { "模型 ID 过长。" }
                                val saved = Provider(
                                    id, name.trim(), normalizeBaseUrl(baseUrl), savedModels, enabled,
                                    thinking = thinking.filterKeys { it in savedModels },
                                )
                                repository.saveProvider(saved, key, clearKey, modelLimits.filterKeys { it in savedModels })
                                notify("提供方已保存。")
                                onBack()
                            }
                        },
                    ) { Text("保存") }
                }
                if (provider != null) TextButton(enabled = busy == null, onClick = { deleting = true }) {
                    Text("删除提供方", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    editingThinkingModel?.let { model ->
        ThinkingDialog(
            baseUrl = baseUrl,
            model = model,
            thinkingMaxTokens = preferences.thinkingMaxTokens,
            sharedLimit = { preferences.copy(modelOutputLimits = preferences.modelOutputLimits + (id to modelLimits))
                .effectiveOutput(Provider(id, name, baseUrl, models), model, sharedThinking = true) },
            initial = thinking[model] ?: ThinkingSetting(),
            dismiss = { editingThinkingModel = null },
            save = { chosen ->
                storeThinking(thinking + (model to chosen))
                editingThinkingModel = null
            },
        )
    }
    editingOutputModel?.let { model ->
        OutputLimitDialog(
            model = model,
            initial = modelLimits[model],
            inherited = preferences.copy(modelOutputLimits = emptyMap())
                .effectiveOutput(Provider(id, name, baseUrl, models), model),
            capacity = modelOutputCapacity(baseUrl, model),
            dismiss = { editingOutputModel = null },
            save = { limit ->
                val updated = if (limit == null) modelLimits - model else modelLimits + (model to limit)
                modelLimitsJson = JSONObject(updated).toString()
                editingOutputModel = null
            },
        )
    }
    list?.let { choices ->
        RetrievedModelsDialog(
            choices = choices,
            existing = models,
            dismiss = { list = null },
            save = { chosen -> models = (models + chosen).distinct(); list = null },
        )
    }
    if (deleting && provider != null) ConfirmDelete("删除提供方？", provider.name, { deleting = false }) {
        deleting = false
        perform("正在删除") {
            repository.removeProvider(provider.id)
            notify("提供方已删除。")
            onBack()
        }
    }
}

internal fun providerError(error: Exception): String = when (error) {
    is SocketTimeoutException -> "连接超时，请检查网络后重试。"
    is UnknownHostException -> "无法解析服务域名，请检查服务地址。"
    is SSLException -> "无法建立 HTTPS 连接，请检查地址和服务器证书。"
    is JSONException -> "服务返回的内容与 OpenAI 兼容接口格式不符。"
    is IllegalStateException, is IllegalArgumentException -> error.message ?: "操作失败，请检查配置后重试。"
    else -> "操作失败，请检查网络或配置后重试。"
}

@Composable
private fun RetrievedModelsDialog(
    choices: List<String>,
    existing: List<String>,
    dismiss: () -> Unit,
    save: (Set<String>) -> Unit,
) {
    var filter by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val available = remember(choices, filter) { choices.filter { it.contains(filter.trim(), ignoreCase = true) } }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("选择模型") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = filter, onValueChange = { filter = it }, label = { Text("搜索模型") }, singleLine = true)
                if (available.isEmpty()) Caption("未找到匹配的模型。")
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(available, key = { it }) { model ->
                        val alreadyAdded = model in existing
                        val checked = model in selected
                        val toggle = { selected = if (checked) selected - model else selected + model }
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !alreadyAdded, onClick = toggle).padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = alreadyAdded || checked, enabled = !alreadyAdded, onCheckedChange = null)
                            Text(model, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { save(selected) }, enabled = selected.isNotEmpty()) { Text("添加所选（${selected.size}）") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@Composable
private fun SelectDefaultDialog(
    providers: List<Provider>,
    preferences: Preferences,
    dismiss: () -> Unit,
    choose: (String, String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("选择默认模型") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                for (provider in providers) {
                    item { Text(provider.name, Modifier.padding(vertical = 9.dp), fontWeight = FontWeight.SemiBold) }
                    items(provider.models) { model ->
                        val selected = provider.id == preferences.providerId && model == preferences.model
                        Row(
                            Modifier.fillMaxWidth().clickable { choose(provider.id, model) }.padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(model, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } },
    )
}

@Composable
private fun ParametersDialog(
    preferences: Preferences,
    dismiss: () -> Unit,
    save: (Preferences) -> Unit,
) {
    var temperature by remember { mutableStateOf(preferences.temperature.toString()) }
    var maxTokens by remember { mutableStateOf(preferences.maxTokens.toString()) }
    var rounds by remember { mutableStateOf(preferences.rounds.toString()) }
    var thinkingMaxTokens by remember { mutableStateOf(preferences.thinkingMaxTokens.toString()) }
    var outputMode by rememberSaveable { mutableStateOf(preferences.outputMode) }
    var thinkingOutputMode by rememberSaveable { mutableStateOf(preferences.thinkingOutputMode) }
    val tempValue = temperature.toDoubleOrNull()
    val tokensValue = if (outputMode == OutputMode.AUTO) preferences.maxTokens else maxTokens.toIntOrNull()
    val roundsValue = rounds.toIntOrNull()
    val thinkingValue = thinkingMaxTokens.toIntOrNull()
    val valid = tempValue != null && tempValue in 0.0..2.0 &&
        tokensValue != null && tokensValue in 1..1_000_000 && roundsValue != null && roundsValue in 0..1000 &&
        thinkingValue != null && thinkingValue in MIN_THINKING_MAX_TOKENS..MAX_THINKING_MAX_TOKENS
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("生成参数") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(temperature, { temperature = it }, label = { Text("温度（0–2）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                ThinkingDropdown("输出长度", outputMode, OutputMode.entries, { it.label }) { outputMode = it }
                if (outputMode == OutputMode.MANUAL) {
                    OutlinedTextField(maxTokens, { maxTokens = it }, label = { Text("最大输出令牌数") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                ThinkingDropdown("思考和答案的共用上限", thinkingOutputMode, OutputMode.entries,
                    { if (it == OutputMode.AUTO) "跟随输出长度" else it.label }) { thinkingOutputMode = it }
                OutlinedTextField(
                    thinkingMaxTokens, { thinkingMaxTokens = it },
                    label = { Text(if (thinkingOutputMode == OutputMode.MANUAL) "思考上限（共享或独立）" else "独立思考预算上限") },
                    supportingText = { Text("范围 128–1000000。独立预算仍受档位限制。") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(rounds, { rounds = it }, label = { Text("上下文轮数（0–1000）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        },
        confirmButton = { Button(enabled = valid, onClick = {
            if (tempValue != null && tokensValue != null && roundsValue != null && thinkingValue != null) {
                save(preferences.copy(
                    temperature = tempValue, maxTokens = tokensValue, rounds = roundsValue, thinkingMaxTokens = thinkingValue,
                    outputMode = outputMode, thinkingOutputMode = thinkingOutputMode,
                ))
            }
        }) { Text("保存") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@Composable
private fun OutputLimitDialog(
    model: String,
    initial: Int?,
    inherited: Int?,
    capacity: Int?,
    dismiss: () -> Unit,
    save: (Int?) -> Unit,
) {
    var input by rememberSaveable(model) { mutableStateOf(initial?.toString().orEmpty()) }
    val value = input.toIntOrNull()?.takeIf { it in 1..1_000_000 }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("模型输出长度") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Caption(model)
                Caption("跟随全局时使用 ${outputLabel(inherited)}。")
                if (capacity != null) Caption("模型上限 · ${outputLabel(capacity)}")
                OutlinedTextField(input, { input = it }, label = { Text("手动上限（留空跟随全局）") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        },
        confirmButton = { Button(enabled = input.isBlank() || value != null, onClick = { save(value) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@Composable
private fun ThinkingDialog(
    baseUrl: String,
    model: String,
    thinkingMaxTokens: Int,
    sharedLimit: () -> Int?,
    initial: ThinkingSetting,
    dismiss: () -> Unit,
    save: (ThinkingSetting) -> Unit,
) {
    var type by rememberSaveable(model) { mutableStateOf(initial.type) }
    var effort by rememberSaveable(model) { mutableStateOf(initial.effort) }
    val capabilities = remember(baseUrl, model, type) { thinkingCapabilities(baseUrl, model, type) }
    val chosen = capabilities.validEffort(effort)
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("思考设置") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(model, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                ThinkingDropdown("思考接口", type, ThinkingType.entries, { it.label }) {
                    type = it
                    effort = thinkingCapabilities(baseUrl, model, it).validEffort(effort)
                }
                if (capabilities.type == ThinkingType.DISABLED) {
                    if (type == ThinkingType.AUTO) Caption("未识别到可调档位。如服务支持思考参数，可手选兼容接口。")
                    Caption("按服务默认设置请求，只保留最终答案。")
                } else {
                    if (type == ThinkingType.AUTO) Caption(capabilities.type.label)
                    ThinkingDropdown("默认思考程度", chosen, capabilities.efforts, { it.label }) { effort = it }
                    val usage = when {
                        chosen == ThinkingEffort.AUTO -> "由服务决定是否思考，使用普通输出上限。"
                        chosen == ThinkingEffort.NONE -> "请求关闭思考，使用普通输出上限。"
                        capabilities.type == ThinkingType.BUDGET ->
                            "思考最多 ${chosen.budget(thinkingMaxTokens)} 个令牌，答案使用普通输出上限。"
                        capabilities.type == ThinkingType.SILICONFLOW ->
                            "思考用量由服务决定，答案使用普通输出上限。"
                        else -> "思考和答案的共同上限 · ${outputLabel(sharedLimit())}。"
                    }
                    Caption(usage)
                    Caption("只保留最终答案。较高档位可能增加等待时间和费用。")
                }
            }
        },
        confirmButton = { Button(onClick = { save(ThinkingSetting(type, chosen)) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@Composable
internal fun <T> ThinkingDropdown(
    title: String,
    chosen: T,
    options: List<T>,
    label: (T) -> String,
    choose: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(title, style = MaterialTheme.typography.labelMedium)
        Box {
            OutlinedButton(onClick = { expanded = true }, enabled = options.size > 1, modifier = Modifier.fillMaxWidth()) {
                Text(label(chosen))
                VelaGlyph(Glyph.CHEVRON, Modifier.padding(start = 6.dp))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 320.dp)) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(label(option)) },
                        onClick = { choose(option); expanded = false },
                    )
                }
            }
        }
    }
}

@Composable
internal fun TextEditDialog(
    title: String,
    label: String,
    initial: String,
    dismiss: () -> Unit,
    save: (String) -> Unit,
) {
    var value by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value, { value = it }, label = { Text(label) }, maxLines = 4) },
        confirmButton = { Button(enabled = value.isNotBlank(), onClick = { save(value.trim()) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@Composable
internal fun ConfirmDelete(title: String, text: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = confirm) { Text("删除", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}
