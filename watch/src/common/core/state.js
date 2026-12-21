import search from '../search/index.js'

var VERSION = 1
var CONFIG_KEY = 'velaai.config.v1'
var HISTORY_KEY = 'velaai.history.v1'
var SLOTS = ['internal://files/velaai-history-0.json', 'internal://files/velaai-history-1.json']

function stringList(list) {
  return Array.isArray(list) ? list.filter(function (item) {
    return typeof item === 'string' && item.length > 0
  }) : []
}

function numberOr(value, fallback, min, max, integer) {
  return typeof value === 'number' && isFinite(value) && value >= min && value <= max &&
    (!integer || value === Math.floor(value)) ? value : fallback
}

function providerFor(config, providerId) {
  for (var i = 0; i < config.providers.length; i++) {
    if (config.providers[i].id === providerId) return config.providers[i]
  }
  return null
}

function canSelect(config, providerId, model) {
  var provider = providerFor(config, providerId)
  return Boolean(provider && provider.models.indexOf(model) !== -1)
}

// 模型名由服务方提供，只复制仍在模型列表内的配置，不把外部属性带入原型。
function thinkingSettings(models, source) {
  var settings = Object.create(null)
  if (!source || typeof source !== 'object') return settings
  models.forEach(function (model) {
    if (!Object.prototype.hasOwnProperty.call(source, model)) return
    var value = source[model]
    if (!value || typeof value !== 'object') return
    settings[model] = {
      type: typeof value.type === 'string' ? value.type : 'auto',
      effort: typeof value.effort === 'string' ? value.effort : 'auto'
    }
  })
  return settings
}

function outputMode(mode, value, oldDefault) {
  if (mode === 'manual' || mode === 'auto') return mode
  return value === oldDefault ? 'auto' : 'manual'
}

function normalizeConfig(data, clearKeys) {
  var source = data || {}
  var config = {
    providers: [],
    search: search.normalize(source.search, clearKeys),
    modelOutputLimits: Object.create(null),
    providerId: typeof source.providerId === 'string' ? source.providerId : '',
    model: typeof source.model === 'string' ? source.model : '',
    temperature: numberOr(source.temperature, 0.7, 0, 2, false),
    maxTokens: numberOr(source.maxTokens, 512, 1, 1000000, true),
    thinkingMaxTokens: numberOr(source.thinkingMaxTokens, 4096, 128, 1000000, true),
    rounds: numberOr(source.rounds, 6, 0, 1000, true),
    phrases: stringList(source.phrases)
  }
  config.outputMode = outputMode(source.outputMode, config.maxTokens, 512)
  config.thinkingOutputMode = outputMode(source.thinkingOutputMode, config.thinkingMaxTokens, 4096)
  if (Array.isArray(source.providers)) {
    source.providers.forEach(function (provider) {
      if (!provider || typeof provider.id !== 'string' || !provider.id || providerFor(config, provider.id)) return
      var models = stringList(provider.models)
      var limits = source.modelOutputLimits
      if (limits && Object.prototype.hasOwnProperty.call(limits, provider.id)) {
        var entries = limits[provider.id]
        var selectedLimits = Object.create(null)
        models.forEach(function (model) {
          if (!entries || !Object.prototype.hasOwnProperty.call(entries, model)) return
          var limit = numberOr(entries[model], 0, 1, 1000000, true)
          if (limit) selectedLimits[model] = limit
        })
        if (Object.keys(selectedLimits).length) config.modelOutputLimits[provider.id] = selectedLimits
      }
      config.providers.push({
        id: provider.id,
        name: typeof provider.name === 'string' ? provider.name : provider.id,
        baseUrl: typeof provider.baseUrl === 'string' ? provider.baseUrl.trim().replace(/\/+$/, '') : '',
        key: !clearKeys && typeof provider.key === 'string' ? provider.key.trim() : '',
        models: models,
        thinking: thinkingSettings(models, provider.thinking)
      })
    })
  }
  if (!canSelect(config, config.providerId, config.model)) {
    var selected = providerFor(config, config.providerId)
    if (!selected || !selected.models.length) {
      selected = null
      for (var i = 0; i < config.providers.length; i++) {
        if (config.providers[i].models.length) {
          selected = config.providers[i]
          break
        }
      }
    }
    config.providerId = selected ? selected.id : ''
    config.model = selected ? selected.models[0] : ''
  }
  return config
}

function parse(text) {
  if (typeof text !== 'string' || !text) return null
  try {
    var result = JSON.parse(text)
    return result && result.v === VERSION ? result : null
  } catch (error) {
    return null
  }
}

function createStore(storage, file, onError) {
  var fileAvailable = file && typeof file.readText === 'function' && typeof file.writeText === 'function'
  var currentSlot = 1
  var revision = 0

  function readStorage(key, done) {
    if (!storage || typeof storage.get !== 'function') {
      onError()
      done(null)
      return
    }
    storage.get({
      key: key,
      success: function (value) {
        var record = parse(value)
        if (value && !record) onError()
        done(record)
      },
      fail: function () {
        onError()
        done(null)
      }
    })
  }

  function load(done) {
    var configRecord = null
    var historyRecord = null
    var remaining = fileAvailable ? 3 : 2
    function loaded() {
      remaining--
      if (remaining === 0) done(configRecord, historyRecord)
    }
    readStorage(CONFIG_KEY, function (record) {
      configRecord = record
      loaded()
    })
    if (!fileAvailable) {
      readStorage(HISTORY_KEY, function (record) {
        historyRecord = record
        loaded()
      })
      return
    }
    SLOTS.forEach(function (uri, slot) {
      file.readText({
        uri: uri,
        success: function (data) {
          var record = parse(data && data.text)
          if (!record || !Array.isArray(record.chats) || typeof record.revision !== 'number') {
            onError()
          } else if (!historyRecord || record.revision > revision) {
            historyRecord = record
            revision = record.revision
            currentSlot = slot
          }
          loaded()
        },
        fail: function (data, code) {
          if (Number(code) !== 301) onError()
          loaded()
        }
      })
    })
  }

  function writeStorage(key, value, done) {
    if (!storage || typeof storage.set !== 'function') {
      done(false)
      return
    }
    storage.set({
      key: key,
      value: value,
      success: function () { done(true) },
      fail: function () { done(false) }
    })
  }

  function writeHistory(data, done) {
    if (!fileAvailable) {
      writeStorage(HISTORY_KEY, JSON.stringify(data), done)
      return
    }
    var slot = 1 - currentSlot
    var nextRevision = revision + 1
    data.revision = nextRevision
    file.writeText({
      uri: SLOTS[slot],
      text: JSON.stringify(data),
      append: false,
      success: function () {
        currentSlot = slot
        revision = nextRevision
        done(true)
      },
      fail: function () { done(false) }
    })
  }

  function serialQueue(write) {
    var pending = null
    var writing = false
    function drain() {
      if (!pending || writing) return
      var data = pending
      pending = null
      writing = true
      function finish(success) {
        writing = false
        if (!success) onError()
        drain()
      }
      try {
        write(data, finish)
      } catch (error) {
        finish(false)
      }
    }
    return function (data) {
      data.v = VERSION
      pending = data
      drain()
    }
  }

  return {
    load: load,
    saveConfig: serialQueue(function (data, done) {
      writeStorage(CONFIG_KEY, JSON.stringify(data), done)
    }),
    saveHistory: serialQueue(writeHistory)
  }
}

export default {
  canSelect: canSelect,
  createStore: createStore,
  normalizeConfig: normalizeConfig,
  providerFor: providerFor
}
