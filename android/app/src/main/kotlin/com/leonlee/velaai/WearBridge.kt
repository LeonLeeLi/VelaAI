package com.leonlee.velaai

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.exception.AppNotInstalledException
import com.xiaomi.xms.wearable.exception.DeviceDisconnectedException
import com.xiaomi.xms.wearable.exception.PermissionDeniedException
import com.xiaomi.xms.wearable.exception.SignatureVerifyFailedException
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener
import com.xiaomi.xms.wearable.tasks.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class WearDevice(val id: String, val name: String)

enum class DevicePhase {
    CHECKING, MANAGER_MISSING, DISCONNECTED, UNAUTHORIZED, WATCH_APP_MISSING, CONNECTED, ERROR,
}

enum class SyncPhase { IDLE, WAITING, TRANSFERRING, COMPLETE, FAILED }

data class DeviceState(
    val phase: DevicePhase = DevicePhase.CHECKING,
    val devices: List<WearDevice> = emptyList(),
    val selected: WearDevice? = null,
    val syncPhase: SyncPhase = SyncPhase.IDLE,
    val error: String? = null,
    val syncError: String? = null,
)

class WearBridge(
    private val context: Context,
    private val repository: CompanionRepository,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(DeviceState())
    val state = mutableState.asStateFlow()

    private val nodes by lazy { Wearable.getNodeApi(context) }
    private val auth by lazy { Wearable.getAuthApi(context) }
    private val messages by lazy { Wearable.getMessageApi(context) }
    private val refreshLock = Mutex()
    private val incoming = Channel<Pair<String, ByteArray>>(capacity = 64)
    private val receiver = MultipartReceiver()
    private val listener = OnMessageReceivedListener { deviceId, data ->
        if (data.size <= 4096) incoming.trySend(deviceId to data)
    }
    private var preferredDevice: String? = null
    private var listenerDevice: String? = null
    private var poll: Job? = null
    private var configJob: Job? = null
    private var pingJob: Job? = null
    private var timeout: Job? = null
    private var wakeRequested = false
    private var fullRequested = false
    private var foreground = false
    private var sessionEpoch = 0
    private var sessionActive = false
    private var waitingHello = false
    private var pendingAck: PendingAck? = null

    private data class PendingAck(val id: String, val index: Int, val waiter: CompletableDeferred<Unit>)

    init {
        scope.launch {
            for ((device, data) in incoming) {
                if (!foreground || listenerDevice != device) continue
                val frame = WireProtocol.decode(data) ?: continue
                val epoch = sessionEpoch
                try {
                    processFrame(device, frame)
                } catch (error: Exception) {
                    if (error is CancellationException && error !is TimeoutCancellationException) throw error
                    if (sessionActive && sessionEpoch == epoch) failSync(syncMessage(error))
                }
            }
        }
        scope.launch {
            repository.configChanges.collect { requestSync(full = false) }
        }
    }

    fun foreground(active: Boolean) {
        if (foreground == active) return
        foreground = active
        if (active) {
            poll = scope.launch {
                refresh()
                if (!waitingHello && !sessionActive) requestSync(full = false)
                while (isActive) {
                    delay(8_000)
                    refresh()
                }
            }
        } else {
            poll?.cancel()
            resetSession()
        }
    }

    fun retry(requestPermission: Boolean = false) {
        scope.launch {
            refresh(manual = true, requestPermission = requestPermission, fullSync = true)
        }
    }

    fun selectDevice(id: String) {
        scope.launch {
            preferredDevice = id
            refresh(manual = true)
        }
    }

    fun requestSync(full: Boolean = true) {
        wakeRequested = true
        fullRequested = fullRequested || full
        drainWake()
    }

    fun managerIntent(): Intent? = managerPackage()?.let(context.packageManager::getLaunchIntentForPackage)

    private suspend fun refresh(
        manual: Boolean = false,
        requestPermission: Boolean = false,
        fullSync: Boolean = false,
    ) = refreshLock.withLock {
        if (!foreground) return@withLock
        val wasConnected = mutableState.value.phase == DevicePhase.CONNECTED
        if (manual) mutableState.value = mutableState.value.copy(phase = DevicePhase.CHECKING, error = null)
        if (managerPackage() == null) {
            detach()
            mutableState.value = DeviceState(phase = DevicePhase.MANAGER_MISSING)
            return@withLock
        }
        try {
            val connected = withTimeout(5_000) { nodes.connectedNodes.await().orEmpty() }
                .mapNotNull { node ->
                    node.id?.takeIf { it.isNotBlank() }?.let { WearDevice(it, node.name.orEmpty().ifBlank { "小米穿戴设备" }) }
                }
            val selected = connected.firstOrNull { it.id == preferredDevice } ?: connected.firstOrNull()
            if (selected == null) {
                detach()
                mutableState.value = DeviceState(phase = DevicePhase.DISCONNECTED)
                return@withLock
            }
            preferredDevice = selected.id
            val id = selected.id
            val unchanged = listenerDevice == id && wasConnected
            if (listenerDevice != id) {
                detach()
                mutableState.value = DeviceState(devices = connected, selected = selected)
            }
            val permission = Permission.DEVICE_MANAGER
            var authorized = try {
                withTimeout(5_000) { auth.checkPermission(id, permission).await() == true }
            } catch (_: PermissionDeniedException) {
                false
            }
            if (!authorized && requestPermission) {
                val grants = withTimeout(50_000) { auth.requestPermission(id, permission).await().orEmpty() }
                authorized = grants.any { it.name == permission.name }
            }
            if (!authorized) {
                detach()
                mutableState.value = DeviceState(DevicePhase.UNAUTHORIZED, connected, selected)
                return@withLock
            }
            val installed = withTimeout(5_000) { nodes.isWearAppInstalled(id).await() == true }
            if (!installed) {
                detach()
                mutableState.value = DeviceState(DevicePhase.WATCH_APP_MISSING, connected, selected)
                return@withLock
            }
            if (listenerDevice != id) {
                withTimeout(5_000) { messages.addListener(id, listener).await() }
                listenerDevice = id
            }
            if (!foreground) return@withLock
            mutableState.value = mutableState.value.copy(
                phase = DevicePhase.CONNECTED,
                devices = connected,
                selected = selected,
                error = null,
            )
            if (!unchanged || fullSync) {
                repository.load()
                requestSync(full = fullSync || id !in repository.state.value.lastSync)
            }
        } catch (error: Exception) {
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            val selected = mutableState.value.selected
            val devices = mutableState.value.devices
            detach()
            mutableState.value = DeviceState(
                phase = when (error) {
                    is PermissionDeniedException -> DevicePhase.UNAUTHORIZED
                    is DeviceDisconnectedException -> DevicePhase.DISCONNECTED
                    else -> DevicePhase.ERROR
                },
                devices = devices,
                selected = selected,
                error = connectionMessage(error),
            )
        }
    }

    private fun managerPackage(): String? = listOf("com.mi.health", "com.xiaomi.wearable").firstOrNull { name ->
        try {
            context.packageManager.getPackageInfo(name, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    private suspend fun detach() {
        resetSession()
        val device = listenerDevice ?: return
        listenerDevice = null
        withTimeoutOrNull(1_000) {
            try {
                messages.removeListener(device).await()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
            }
        }
    }

    private fun resetSession() {
        configJob?.cancel()
        pingJob?.cancel()
        timeout?.cancel()
        pendingAck?.waiter?.cancel()
        pendingAck = null
        receiver.clear()
        sessionEpoch++
        sessionActive = false
        waitingHello = false
        wakeRequested = false
        fullRequested = false
        mutableState.value = mutableState.value.copy(syncPhase = SyncPhase.IDLE, syncError = null)
    }

    private fun drainWake() {
        val device = listenerDevice ?: return
        if (!foreground || !wakeRequested || sessionActive || waitingHello) return
        wakeRequested = false
        val full = fullRequested
        fullRequested = false
        waitingHello = true
        mutableState.value = mutableState.value.copy(syncPhase = SyncPhase.WAITING, syncError = null)
        pingJob = scope.launch {
            try {
                withTimeout(5_000) { send(device, WireProtocol.frame("ping").put("full", full)) }
                if (waitingHello) armTimeout()
            } catch (error: Exception) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (waitingHello) failSync(syncMessage(error))
            }
        }
    }

    private suspend fun processFrame(device: String, frame: JSONObject) {
        when (frame.optString("t")) {
            "hello" -> startTransfer(device)
            "ack" -> {
                val ack = pendingAck ?: return
                if (ack.id == frame.optString("id") && ack.index == frame.optInt("i", -1)) {
                    ack.waiter.complete(Unit)
                    armTimeout()
                }
            }
            "part" -> {
                if (!sessionActive && mutableState.value.syncPhase != SyncPhase.COMPLETE) return
                val part = receiver.accept(frame) ?: return
                val payload = part.payload
                if (payload != null) {
                    val epoch = sessionEpoch
                    when (payload.optString("kind")) {
                        "history" -> repository.applyHistory(payload)
                        "done" -> repository.recordSync(device)
                        else -> return
                    }
                    if (!foreground || sessionEpoch != epoch || listenerDevice != device) return
                    receiver.commit(part.id)
                }
                val done = payload?.optString("kind") == "done"
                if (done) {
                    timeout?.cancel()
                    sessionActive = false
                    mutableState.value = mutableState.value.copy(syncPhase = SyncPhase.COMPLETE, syncError = null)
                } else if (sessionActive) {
                    armTimeout()
                }
                try {
                    withTimeout(3_000) {
                        send(device, WireProtocol.frame("ack").put("id", part.id).put("i", part.index))
                    }
                } catch (error: Exception) {
                    if (error is CancellationException && error !is TimeoutCancellationException) throw error
                } finally {
                    if (done) drainWake()
                }
            }
        }
    }

    private fun startTransfer(device: String) {
        if (sessionActive) return
        waitingHello = false
        sessionEpoch++
        sessionActive = true
        mutableState.value = mutableState.value.copy(syncPhase = SyncPhase.TRANSFERRING, syncError = null)
        armTimeout()
        configJob = scope.launch {
            try {
                val config = repository.configuration(device)
                for (frame in WireProtocol.parts(config)) {
                    val waiter = PendingAck(frame.getString("id"), frame.getInt("i"), CompletableDeferred())
                    pendingAck = waiter
                    try {
                        var acknowledged = false
                        for (attempt in 0..3) {
                            acknowledged = withTimeoutOrNull(2_000) {
                                send(device, frame)
                                waiter.waiter.await()
                                true
                            } ?: false
                            if (acknowledged) break
                        }
                        check(acknowledged) { "手表未确认同步数据，请重试。" }
                    } finally {
                        if (pendingAck == waiter) pendingAck = null
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                failSync(syncMessage(error))
            }
        }
    }

    private fun armTimeout() {
        timeout?.cancel()
        timeout = scope.launch {
            delay(20_000)
            if (waitingHello || sessionActive) failSync("未收到手表回应，请打开手表上的 VelaAI 后重试。")
        }
    }

    private fun failSync(message: String) {
        configJob?.cancel()
        pingJob?.cancel()
        timeout?.cancel()
        sessionEpoch++
        sessionActive = false
        waitingHello = false
        mutableState.value = mutableState.value.copy(syncPhase = SyncPhase.FAILED, syncError = message)
        drainWake()
    }

    private suspend fun send(device: String, frame: JSONObject) {
        messages.sendMessage(device, frame.toString().toByteArray(Charsets.UTF_8)).await()
    }
}

private suspend fun <T> Task<T>.await(): T? = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
    addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
}

private fun connectionMessage(error: Exception): String = when (error) {
    is AppNotInstalledException -> "请更新或打开小米运动健康，然后重试。"
    is DeviceDisconnectedException -> "请先打开蓝牙，并在小米运动健康中连接手表。"
    is PermissionDeniedException -> "请保持手表蓝牙连接，并在小米运动健康中授权 VelaAI。"
    is SignatureVerifyFailedException -> "小米互联未通过应用签名校验，请确认手机与手表安装的是同一套开发签名版本。"
    is TimeoutCancellationException -> "小米运动健康响应超时，请打开小米运动健康后重试。"
    else -> "无法连接小米运动健康，请打开应用后重试。"
}

private fun syncMessage(error: Exception): String = when (error) {
    is TimeoutCancellationException -> "同步超时，请打开手表上的 VelaAI 后重试。"
    is IllegalStateException, is IllegalArgumentException -> error.message ?: "同步失败，请重试。"
    else -> connectionMessage(error)
}
