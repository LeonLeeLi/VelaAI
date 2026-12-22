import smartSearch from '../search/agent.js'
import search from '../search/index.js'
import client from './client.js'
import state from './state.js'
import thinking from './thinking.js'
import createTransport from './transport.js'

var HELLO_TIMEOUT = 15000
var HELLO_RETRIES = 2
var DELETION_BATCH_SIZE = 100

function validId(id) {
  return typeof id === 'string' && id.length > 0 && id.length <= 128
}

function titleFor(text) {
  var title = text.replace(/\s+/g, ' ').trim()
  if (title.length <= 26) return title
  var last = title.charCodeAt(25)
  return title.slice(0, last >= 0xd800 && last <= 0xdbff ? 25 : 26) + '…'
}

function sorted(chats) {
  return chats.sort(function (a, b) {
    return b.updated - a.updated || (a.id < b.id ? 1 : -1)
  })
}

function cleanChat(chat) {
  if (!chat || !validId(chat.id) || !Array.isArray(chat.messages)) return null
  var messages = chat.messages.filter(function (message) {
    return message && (message.role === 'user' || message.role === 'assistant') &&
      typeof message.content === 'string'
  }).map(function (message) {
    var item = { role: message.role, content: message.content }
    if (message.role === 'assistant' && message.truncated === true) item.truncated = true
    return item
  })
  return {
    id: chat.id,
    title: typeof chat.title === 'string' && chat.title.trim() ? chat.title : '新会话',
    updated: typeof chat.updated === 'number' && isFinite(chat.updated) ? chat.updated : 0,
    messages: messages
  }
}

// 旧记录只在使用时过滤，保留本机原文件和原来的会话时间戳。
function answerText(message) {
  return message && message.role === 'assistant' ? thinking.clean(message.content) : ''
}

function outgoingChat(chat) {
  var messages = []
  chat.messages.forEach(function (message) {
    if (message.role === 'user') messages.push(message)
    else {
      var content = answerText(message)
      if (content.trim()) messages.push({ role: 'assistant', content: content })
    }
  })
  return { id: chat.id, title: chat.title, updated: chat.updated, messages: messages }
}

function createCore(options) {
  var started = false
  var disposed = false
  var notifying = false
  var deleted = Object.create(null)
  var dirty = Object.create(null)
  var changeSequence = 0
  var chatSequence = 0
  var pendingRequest = null
  var phoneProviderId = ''
  var phoneModel = ''
  var effortOverrides = []
  var keysCleared = false
  var waitingConfig = false
  var helloTimer = null
  var configPending = false
  var fullPending = false
  var followup = false
  var manualPending = false
  var syncTimer = null
  var syncRun = null

  var core = {
    ready: false,
    config: state.normalizeConfig(),
    chats: [],
    activeId: '',
    busy: false,
    pendingId: '',
    progress: '',
    searchEnabled: false,
    searchMode: 'smart',
    selectSearchMode: selectSearchMode,
    searchId: '',
    toggleSearch: toggleSearch,
    selectSearch: selectSearch,
    regenerate: regenerate,
    cancel: cancel,
    error: '',
    status: '等待手机连接',
    networkType: 'unknown',
    init: init,
    sync: sync,
    newChat: newChat,
    openChat: openChat,
    send: send,
    retry: retry,
    removeChat: removeChat,
    selectModel: selectModel,
    thinkingOptions: thinkingOptions,
    selectEffort: selectEffort,
    answerText: answerText,
    clearKeys: clearKeys,
    forgetError: forgetError,
    destroy: destroy
  }

  var store = state.createStore(options.storage, options.file, function () {
    setStatus('手表存储读取或保存失败')
  })
  var transport = createTransport({
    interconnect: options.interconnect,
    onConnection: onConnection,
    onPayload: onPayload,
    onPing: function (full) {
      fullPending = fullPending || full
      requestSync()
    }
  })

  function notify() {
    if (disposed || notifying || typeof options.notify !== 'function') return
    notifying = true
    try {
      options.notify()
    } finally {
      notifying = false
    }
  }

  function setStatus(status) {
    if (disposed || core.status === status) return
    core.status = status
    notify()
  }

  function setError(error) {
    if (disposed || core.error === error) return
    core.error = error
    notify()
  }

  function setNetwork(event) {
    if (disposed || !event || typeof event.type !== 'string' || event.type === core.networkType) return
    core.networkType = event.type
    notify()
  }

  function init() {
    if (started || disposed) return
    started = true
    var network = options.network
    var receivedNetworkChange = false
    if (network && typeof network.getType === 'function') {
      network.getType({
        success: function (event) {
          if (!receivedNetworkChange) setNetwork(event)
        }
      })
    }
    if (network && typeof network.subscribe === 'function') {
      network.subscribe({
        callback: function (event) {
          receivedNetworkChange = true
          setNetwork(event)
        }
      })
    }

    store.load(function (configRecord, historyRecord) {
      if (disposed) return
      if (configRecord) {
        keysCleared = configRecord.keysCleared === true
        core.config = state.normalizeConfig(configRecord.config, keysCleared)
        var saved = serviceFor(core.config, configRecord.searchId)
        core.searchId = saved ? saved.id : core.config.search.defaultProvider
        core.searchEnabled = Boolean(saved && configRecord.searchEnabled === true)
        // 升级前已开启原文搜索时，保留既有的对外发送范围。
        if (configRecord.searchMode === 'direct' || (!configRecord.searchMode && core.searchEnabled)) {
          core.searchMode = 'direct'
        }
        if (Array.isArray(configRecord.effortOverrides)) {
          effortOverrides = validOverrides(configRecord.effortOverrides, core.config)
        }
        phoneProviderId = typeof configRecord.phoneProviderId === 'string' ? configRecord.phoneProviderId : ''
        phoneModel = typeof configRecord.phoneModel === 'string' ? configRecord.phoneModel : ''
      }
      if (historyRecord) {
        if (Array.isArray(historyRecord.deleted)) {
          historyRecord.deleted.forEach(function (id) { if (validId(id)) deleted[id] = true })
        }
        var seen = Object.create(null)
        if (Array.isArray(historyRecord.chats)) {
          core.chats = sorted(historyRecord.chats.map(cleanChat).filter(function (chat) {
            if (!chat || deleted[chat.id] || seen[chat.id]) return false
            seen[chat.id] = true
            return true
          }))
        }
        if (Array.isArray(historyRecord.dirty)) {
          historyRecord.dirty.forEach(function (id) {
            if (seen[id] || deleted[id]) markChanged(id)
          })
        }
      }
      core.ready = true
      notify()
      if (!disposed) transport.refreshConnection()
    })
  }

  function saveConfig() {
    store.saveConfig({
      config: core.config,
      searchId: core.searchId,
      searchEnabled: core.searchEnabled,
      searchMode: core.searchMode,
      effortOverrides: effortOverrides,
      keysCleared: keysCleared,
      phoneProviderId: phoneProviderId,
      phoneModel: phoneModel
    })
  }

  function saveHistory() {
    store.saveHistory({
      chats: core.chats,
      deleted: Object.keys(deleted),
      dirty: Object.keys(dirty)
    })
  }

  function chatFor(id) {
    for (var i = 0; i < core.chats.length; i++) {
      if (core.chats[i].id === id) return core.chats[i]
    }
    return null
  }

  function markChanged(id) {
    changeSequence++
    dirty[id] = changeSequence
  }

  function replaceChat(chat) {
    var chats = core.chats.filter(function (previous) { return previous.id !== chat.id })
    chats.push(chat)
    core.chats = sorted(chats)
    markChanged(chat.id)
  }

  function deleteChat(id) {
    if (deleted[id]) return false
    deleted[id] = true
    core.chats = core.chats.filter(function (chat) { return chat.id !== id })
    markChanged(id)
    if (pendingRequest && pendingRequest.id === id) cancelRequest()
    if (core.activeId === id) {
      core.activeId = ''
      core.error = ''
    }
    return true
  }

  function applyEdits(edits) {
    var changed = false
    if (!Array.isArray(edits)) return changed
    edits.forEach(function (edit) {
      if (edit && validId(edit.id) && edit.deleted === true) {
        changed = deleteChat(edit.id) || changed
      }
    })
    edits.forEach(function (edit) {
      if (!edit || !validId(edit.id) || deleted[edit.id] ||
          typeof edit.title !== 'string' || !edit.title.trim()) return
      var original = chatFor(edit.id)
      var title = edit.title.trim()
      if (!original || original.title === title) return
      replaceChat({
        id: original.id,
        title: title,
        updated: Math.max(Date.now(), original.updated + 1),
        messages: original.messages
      })
      changed = true
    })
    return changed
  }

  function serviceFor(config, id) {
    var services = config.search.providers
    for (var i = 0; i < services.length; i++) {
      if (services[i].id === id) return services[i]
    }
    return null
  }

  function toggleSearch() {
    if (!core.ready || disposed) return
    if (!serviceFor(core.config, core.searchId)) {
      setError('请在手机上配置并同步联网搜索服务')
      return
    }
    core.searchEnabled = !core.searchEnabled
    saveConfig()
    notify()
  }

  function selectSearchMode(mode) {
    if (!core.ready || disposed || (mode !== 'smart' && mode !== 'direct')) return
    core.searchMode = mode
    saveConfig()
    notify()
  }

  function selectSearch(id) {
    if (!core.ready || disposed || !serviceFor(core.config, id)) return
    core.searchId = id
    saveConfig()
    notify()
  }

  function applyConfig(incoming) {
    var next = state.normalizeConfig(incoming, keysCleared)
    var samePhoneDefault = phoneProviderId === next.providerId && phoneModel === next.model
    phoneProviderId = next.providerId
    phoneModel = next.model
    if (samePhoneDefault && state.canSelect(next, core.config.providerId, core.config.model)) {
      next.providerId = core.config.providerId
      next.model = core.config.model
    }
    if (samePhoneDefault && JSON.stringify(core.config) === JSON.stringify(next)) return
    var selected = serviceFor(next, core.searchId)
    var previous = serviceFor(core.config, core.searchId)
    if (!selected || !previous || selected.baseUrl !== previous.baseUrl) core.searchEnabled = false
    if (!selected || core.config.search.defaultProvider !== next.search.defaultProvider) {
      core.searchId = next.search.defaultProvider
    }
    if (pendingRequest) {
      var provider = state.providerFor(next, pendingRequest.provider.id)
      var service = pendingRequest.service
      var updated = service && serviceFor(next, service.id)
      if (!provider || provider.models.indexOf(pendingRequest.model) === -1 ||
          provider.key !== pendingRequest.provider.key || provider.baseUrl !== pendingRequest.provider.baseUrl ||
          (service && (!updated || updated.key !== service.key || updated.baseUrl !== service.baseUrl))) cancelRequest()
    }
    effortOverrides = validOverrides(effortOverrides, next)
    core.config = next
    saveConfig()
  }

  function newChat() {
    if (!core.ready || disposed) return
    core.activeId = ''
    core.error = ''
    notify()
  }

  function openChat(id) {
    if (!core.ready || disposed || !chatFor(id)) return
    core.activeId = id
    core.error = ''
    notify()
  }

  function forgetError() {
    setError('')
  }

  function removeChat(id) {
    if (!core.ready || disposed || !chatFor(id) || !deleteChat(id)) return
    saveHistory()
    notify()
    pushChanges()
  }

  function selectModel(providerId, model) {
    if (!core.ready || disposed || !state.canSelect(core.config, providerId, model)) return
    var config = state.normalizeConfig(core.config, keysCleared)
    config.providerId = providerId
    config.model = model
    core.config = config
    saveConfig()
    notify()
  }

  // 只在对应模型的手机默认值、接口或服务地址改变时撤销本地选择。
  function validOverrides(overrides, next) {
    return overrides.filter(function (item) {
      if (!item || !state.canSelect(next, item.id, item.model)) return false
      var before = state.providerFor(core.config, item.id)
      var after = state.providerFor(next, item.id)
      if (!before || before.baseUrl !== after.baseUrl) return false
      var previous = thinking.profile(before, item.model)
      var profile = thinking.profile(after, item.model)
      return previous.type === profile.type && previous.effort === profile.effort &&
        profile.efforts.indexOf(item.effort) !== -1 && item.effort !== profile.effort
    })
  }

  function thinkingOptions() {
    var config = core.config
    var provider = state.providerFor(config, config.providerId)
    if (!provider || !config.model) return { efforts: [], effort: 'auto' }
    var profile = thinking.profile(provider, config.model)
    var effort = profile.effort
    effortOverrides.forEach(function (item) {
      if (item.id === provider.id && item.model === config.model) effort = item.effort
    })
    return { efforts: profile.efforts, effort: effort, phoneEffort: profile.effort }
  }

  function selectEffort(effort) {
    if (!core.ready || disposed) return
    var options = thinkingOptions()
    if (options.efforts.indexOf(effort) === -1 || options.effort === effort) return
    var id = core.config.providerId
    var model = core.config.model
    effortOverrides = effortOverrides.filter(function (item) {
      return item.id !== id || item.model !== model
    })
    if (effort !== options.phoneEffort) effortOverrides.push({ id: id, model: model, effort: effort })
    saveConfig()
    notify()
  }

  function clearKeys() {
    if (!core.ready || disposed) return
    cancelRequest()
    core.searchEnabled = false
    core.searchId = ''
    keysCleared = true
    core.config = state.normalizeConfig(core.config, true)
    saveConfig()
    notify()
  }

  function providerForRequest() {
    var provider = state.providerFor(core.config, core.config.providerId)
    if (!provider || !core.config.model) {
      setError('请先在手机端配置模型，再到手表设置页同步')
      return null
    }
    if (!provider.key || /[\r\n]/.test(provider.key)) {
      setError('请到手表设置页同步手机端的 API 密钥')
      return null
    }
    if (!client.endpoint(provider.baseUrl)) {
      setError('请在手机端配置有效的 HTTPS 服务地址')
      return null
    }
    return provider
  }

  function send(text) {
    if (!core.ready || disposed || core.busy || typeof text !== 'string' || !text.trim()) return
    var provider = providerForRequest()
    if (!provider) return
    var content = text.trim()
    var original = chatFor(core.activeId)
    var now = Date.now()
    chatSequence++
    var id = original ? original.id :
      'w-' + now.toString(36) + '-' + Math.random().toString(36).slice(2, 10) + '-' + chatSequence.toString(36)
    var chat = {
      id: id,
      title: original ? original.title : titleFor(content),
      updated: original ? Math.max(now, original.updated + 1) : now,
      messages: (original ? original.messages : []).concat([{ role: 'user', content: content }])
    }
    core.activeId = id
    replaceChat(chat)
    startRequest(provider, chat, true)
  }

  function retry() {
    if (!core.ready || disposed || core.busy) return
    var chat = chatFor(core.activeId)
    if (!chat || !chat.messages.length || chat.messages[chat.messages.length - 1].role !== 'user') return
    var provider = providerForRequest()
    if (provider) startRequest(provider, chat, false)
  }

  function regenerate() {
    if (!core.ready || disposed || core.busy) return
    var chat = chatFor(core.activeId)
    if (!chat) return
    var n = chat.messages.length
    if (n < 2 || chat.messages[n - 2].role !== 'user' || chat.messages[n - 1].role !== 'assistant') return
    var provider = providerForRequest()
    if (provider) startRequest(provider, chat, false, true)
  }

  function startRequest(provider, chat, saveBeforeRequest, replacing) {
    var config = core.config
    var messages = replacing ? chat.messages.slice(0, -1) : chat.messages
    var service = core.searchEnabled ? serviceFor(config, core.searchId) : null
    var smart = service && core.searchMode === 'smart'
    var requestConfig = {
      providerId: provider.id, model: config.model, rounds: config.rounds, temperature: config.temperature,
      maxTokens: config.maxTokens, thinkingMaxTokens: config.thinkingMaxTokens,
      outputMode: config.outputMode, thinkingOutputMode: config.thinkingOutputMode,
      modelOutputLimits: config.modelOutputLimits, effort: thinkingOptions().effort
    }
    var job = { id: chat.id, model: config.model, provider: provider, service: service, cancel: null }
    pendingRequest = job
    core.pendingId = job.id
    core.busy = true
    core.progress = smart ? '正在判断是否需要搜索…' : service ? '正在联网搜索…' : '正在思考…'
    core.error = ''
    if (saveBeforeRequest) saveHistory()
    notify()

    function complete(error, content, truncated) {
      if (disposed || pendingRequest !== job) return
      cancelRequest()
      if (error) {
        if (core.activeId === job.id) core.error = error
      } else {
        var current = chatFor(job.id)
        if (current) {
          var answer = { role: 'assistant', content: content }
          if (truncated) answer.truncated = true
          replaceChat({
            id: current.id,
            title: current.title,
            updated: Math.max(Date.now(), current.updated + 1),
            messages: messages.concat([answer])
          })
          saveHistory()
        }
      }
      notify()
      pushChanges()
    }

    function askModel(error, context) {
      if (disposed || pendingRequest !== job) return
      if (error) return complete(error)
      if (service) {
        requestConfig.searchContext = context
        core.progress = '正在思考…'
        notify()
      }
      if (pendingRequest === job) job.cancel = client.request(options.fetch, provider, requestConfig, messages, complete)
    }

    if (disposed || pendingRequest !== job) return
    if (core.networkType === 'none') return complete('手表没有网络连接，请连接后重试')
    if (!service) return askModel()
    if (smart) {
      var abort = smartSearch(options.fetch, provider, requestConfig, messages, service, config.search.maxResults,
        function (progress) {
          if (disposed || pendingRequest !== job || core.progress === progress) return
          core.progress = progress
          notify()
        }, complete)
      if (pendingRequest === job) job.cancel = abort
      else abort()
      return
    }
    var stop = search.request(options.fetch, service, messages[messages.length - 1].content,
      config.search.maxResults, askModel)
    // 同步返回搜索结果时，模型请求可能已接管取消操作。
    if (pendingRequest === job && !job.cancel) job.cancel = stop
  }

  function cancelRequest() {
    if (!pendingRequest) return
    var job = pendingRequest
    pendingRequest = null
    core.busy = false
    core.pendingId = ''
    core.progress = ''
    if (job.cancel) job.cancel()
  }

  function cancel() {
    if (!pendingRequest || disposed) return
    cancelRequest()
    notify()
    pushChanges()
  }

  function stopHelloTimer() {
    waitingConfig = false
    if (helloTimer !== null) clearTimeout(helloTimer)
    helloTimer = null
  }

  function requestSync(attempt) {
    if (disposed || !core.ready) return
    if (!transport.isConnected()) {
      setStatus('等待手机连接')
      return
    }
    stopHelloTimer()
    waitingConfig = true
    setStatus('正在同步')
    var retry = attempt || 0
    var timer = setTimeout(function () {
      if (helloTimer !== timer) return
      stopHelloTimer()
      if (syncRun || configPending) return
      if (retry < HELLO_RETRIES) requestSync(retry + 1)
      else setStatus('手机未响应，请重试')
    }, HELLO_TIMEOUT)
    helloTimer = timer
    transport.hello(function () {
      if (helloTimer !== timer) return
      stopHelloTimer()
      if (!syncRun) setStatus('无法联系手机，请重试')
    })
  }

  function sync() {
    if (!core.ready || disposed) return
    if (keysCleared) {
      keysCleared = false
      saveConfig()
    }
    if (!transport.isConnected()) transport.refreshConnection()
    else if (syncRun || configPending) manualPending = true
    else requestSync()
  }

  function pushChanges() {
    if (disposed || !transport.isConnected()) return
    if (syncRun) followup = true
    else if (!waitingConfig && !configPending) requestSync()
  }

  function onConnection(connected) {
    if (disposed) return
    if (connected) {
      manualPending = false
      requestSync()
      return
    }
    stopHelloTimer()
    configPending = false
    if (syncTimer !== null) clearTimeout(syncTimer)
    syncTimer = null
    if (syncRun) finishRound('手机连接已断开')
    setStatus('等待手机连接')
  }

  function onPayload(payload) {
    if (disposed || payload.kind !== 'config' || !payload.config ||
        !Array.isArray(payload.config.providers)) return
    stopHelloTimer()
    applyConfig(payload.config)
    if (applyEdits(payload.edits)) saveHistory()
    configPending = true
    setStatus('正在同步')
    notify()
    scheduleRound()
  }

  function scheduleRound() {
    if (syncRun || !configPending || syncTimer !== null || !transport.isConnected()) return
    // 先让手机收到配置的最后一片回执，再开始回传历史。
    syncTimer = setTimeout(function () {
      syncTimer = null
      if (!disposed && configPending && transport.isConnected()) startRound()
    }, 0)
  }

  function startRound() {
    var full = fullPending
    fullPending = false
    configPending = false
    followup = false
    var captured = Object.create(null)
    Object.keys(dirty).forEach(function (id) { captured[id] = dirty[id] })
    syncRun = {
      full: full,
      captured: captured,
      chats: core.chats.filter(function (chat) { return full || captured[chat.id] }),
      deleted: Object.keys(deleted).filter(function (id) { return full || captured[id] }),
      chatIndex: 0,
      deletionIndex: 0
    }
    sendRoundPart(syncRun)
  }

  function sendRoundPart(round) {
    if (disposed || syncRun !== round) return
    var payload
    if (round.deletionIndex < round.deleted.length) {
      var first = round.deletionIndex
      round.deletionIndex += DELETION_BATCH_SIZE
      payload = { kind: 'history', chats: [], deleted: round.deleted.slice(first, round.deletionIndex) }
    } else if (round.chatIndex < round.chats.length) {
      payload = { kind: 'history', chats: [outgoingChat(round.chats[round.chatIndex++])], deleted: [] }
    } else {
      transport.sendPayload({ kind: 'done' }, finishRound)
      return
    }
    transport.sendPayload(payload, function (error, oversized) {
      if (disposed || syncRun !== round) return
      if (oversized && payload.chats.length) {
        var id = payload.chats[0].id
        delete round.captured[id]
        if (!dirty[id]) markChanged(id)
        round.skipped = true
      } else if (error) {
        return finishRound(error)
      }
      syncTimer = setTimeout(function () {
        syncTimer = null
        sendRoundPart(round)
      }, 0)
    })
  }

  function finishRound(error) {
    if (!syncRun) return
    var round = syncRun
    syncRun = null
    if (disposed) return
    if (error) {
      fullPending = fullPending || round.full
      if (transport.isConnected()) setStatus(error)
    } else {
      var cleared = false
      Object.keys(round.captured).forEach(function (id) {
        if (dirty[id] === round.captured[id]) {
          delete dirty[id]
          cleared = true
        }
      })
      if (cleared || round.skipped) saveHistory()
      if (!waitingConfig && !configPending) setStatus(round.skipped ? '部分会话太长，未同步' : '已同步')
    }
    if (configPending) scheduleRound()
    else if (manualPending && transport.isConnected()) {
      manualPending = false
      requestSync()
    } else if (!error && followup && !waitingConfig) requestSync()
  }

  function destroy() {
    if (disposed) return
    disposed = true
    stopHelloTimer()
    if (syncTimer !== null) clearTimeout(syncTimer)
    syncTimer = null
    cancelRequest()
    transport.destroy()
    var network = options.network
    if (started && network && typeof network.unsubscribe === 'function') network.unsubscribe()
  }

  return core
}

export default createCore
