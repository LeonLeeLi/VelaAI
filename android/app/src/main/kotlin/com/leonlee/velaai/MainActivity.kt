package com.leonlee.velaai

import android.app.Application
import android.content.ActivityNotFoundException
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class VelaApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val repository by lazy { CompanionRepository(this) }
    val bridge by lazy { WearBridge(this, repository, scope) }
}

class MainActivity : ComponentActivity() {
    private val vela by lazy { application as VelaApplication }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VelaTheme {
                CompanionApp(vela.repository, vela.bridge) {
                    val launch = vela.bridge.managerIntent() ?: return@CompanionApp false
                    try {
                        startActivity(launch)
                        true
                    } catch (_: ActivityNotFoundException) {
                        false
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vela.bridge.foreground(true)
    }

    override fun onStop() {
        vela.bridge.foreground(false)
        super.onStop()
    }
}

internal enum class Page(val title: String, val icon: Glyph) {
    DEVICE("设备", Glyph.WATCH),
    PROVIDERS("提供方", Glyph.SLIDERS),
    HISTORY("历史", Glyph.HISTORY),
}

@Composable
private fun CompanionApp(
    repository: CompanionRepository,
    bridge: WearBridge,
    openManager: () -> Boolean,
) {
    val state by repository.state.collectAsStateWithLifecycle()
    val device by bridge.state.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf(Page.DEVICE) }
    var providerId by rememberSaveable { mutableStateOf<String?>(null) }
    var historyId by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbars = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val activeProvider = state.providers.firstOrNull { it.id == providerId }
    val activeChat = state.conversations.firstOrNull { it.id == historyId }
    val editing = providerId != null
    val inDetail = editing || activeChat != null
    fun notify(message: String) { scope.launch { snackbars.showSnackbar(message) } }
    fun perform(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                notify("保存失败，请重试。")
            }
        }
    }
    BackHandler(inDetail) {
        providerId = null
        historyId = null
    }
    androidx.compose.runtime.LaunchedEffect(repository) {
        try {
            repository.load()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            notify("无法读取手机上的配置和历史记录。")
        }
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbars) },
        bottomBar = {
            if (!inDetail) NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
            ) {
                for (tab in Page.entries) {
                    NavigationBarItem(
                        selected = page == tab,
                        onClick = { page = tab; historyId = null },
                        icon = { VelaGlyph(tab.icon) },
                        label = { Text(tab.title, fontWeight = FontWeight.Medium) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when {
                editing -> ProviderEditor(
                    provider = activeProvider,
                    repository = repository,
                    preferences = state.preferences,
                    onBack = { providerId = null },
                    notify = ::notify,
                )
                activeChat != null -> ConversationPage(
                    conversation = activeChat,
                    back = { historyId = null },
                    rename = { title -> perform { repository.renameChat(activeChat.id, title) } },
                    delete = { perform { repository.removeChat(activeChat.id); historyId = null } },
                    notify = ::notify,
                )
                else -> {
                    Row(
                        modifier = Modifier.padding(start = 24.dp, top = 14.dp, end = 24.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Image(painterResource(R.drawable.velaai_logo), null, Modifier.size(23.dp))
                        Text("VelaAI", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    when (page) {
                        Page.DEVICE -> DevicePage(
                            device = device,
                            state = state,
                            retry = bridge::retry,
                            select = bridge::selectDevice,
                            synchronize = { bridge.requestSync() },
                            openManager = { if (!openManager()) notify("请在手机上安装并打开小米运动健康。") },
                            setGrant = { id, granted -> perform { repository.grantDevice(id, granted) } },
                        )
                        Page.PROVIDERS -> ProvidersPage(
                            state = state,
                            repository = repository,
                            editProvider = { providerId = it },
                            updatePreferences = { update -> perform { repository.updatePreferences(update) } },
                        )
                        Page.HISTORY -> HistoryPage(state.conversations) { historyId = it }
                    }
                }
            }
        }
    }
}
