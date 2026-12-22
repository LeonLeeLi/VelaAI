import adapterFor from './registry.js'
import searchContext, { clip } from './context.js'

var SEARCH_TIMEOUT = 20000
var RESPONSE_LIMIT = 256 * 1024
var NO_RESULTS = '没有可用的搜索结果，请调整问题或关闭联网后重试'

function count(value) {
  return typeof value === 'number' && value >= 1 && value <= 10 && Math.floor(value) === value ? value : 5
}

function normalizeService(item, clearKeys) {
  if (!item || typeof item !== 'object') return
  var adapter = adapterFor(item.id)
  if (!adapter) return
  var endpoint = typeof item.baseUrl === 'string' ? item.baseUrl.trim() : ''
  var match = /^https:\/\/(\[[0-9a-f:.]+\]|[a-z0-9.-]+)(?::(\d{1,5}))?(\/[^?#\s\\]*)$/i.exec(endpoint)
  if (!match || /[\u0000-\u001f\u007f]/.test(endpoint) || endpoint.length > 2048 ||
      (match[2] && (Number(match[2]) === 0 || Number(match[2]) > 65535))) return
  var key = !clearKeys && typeof item.key === 'string' ? item.key.trim() : ''
  if (!key || /[^\x21-\x7e]/.test(key)) return
  return { id: adapter.id, baseUrl: endpoint, key: key, name: adapter.name }
}

function normalize(settings, clearKeys) {
  var source = settings && typeof settings === 'object' ? settings : {}
  var providers = []
  var seen = Object.create(null)
  if (Array.isArray(source.providers)) {
    source.providers.forEach(function (item) {
      var service = normalizeService(item, clearKeys)
      if (!service || seen[service.id]) return
      seen[service.id] = true
      providers.push(service)
    })
  }
  var fallback = providers.length ? providers[0].id : ''
  var selected = typeof source.defaultProvider === 'string' && seen[source.defaultProvider] ? source.defaultProvider : fallback
  return {
    defaultProvider: selected,
    maxResults: count(source.maxResults),
    providers: providers
  }
}

function statusError(code) {
  if (code === 401 || code === 403) return '搜索服务拒绝访问，请检查手机端的搜索密钥'
  if (code === 402 || code === 429) return '搜索额度不足或请求过于频繁'
  if (code === 408 || code === 504 || code === 28) return '联网搜索超时，请重试'
  if (code === 404) return '搜索接口不存在，请检查手机端的搜索地址'
  if (code >= 400 && code < 500) return '搜索服务拒绝了请求（' + code + '）'
  return '无法访问搜索服务，请检查网络后重试'
}

function request(fetch, service, query, maxResults, finish) {
  var selected = normalizeService(service, false)
  if (!selected) {
    finish('请在手机上配置并同步联网搜索服务')
    return function () {}
  }
  if (!fetch || typeof fetch.fetch !== 'function') {
    finish('当前设备无法发送搜索请求')
    return function () {}
  }
  var searchQuery = clip(query, 10000)
  if (!searchQuery) {
    finish('输入问题后再搜索')
    return function () {}
  }
  var limit = count(maxResults)
  var adapter = adapterFor(selected.id)
  var pending = true
  var timer = setTimeout(function () { complete('联网搜索超时，请重试') }, SEARCH_TIMEOUT)
  function cancel() {
    pending = false
    clearTimeout(timer)
  }
  function complete(error, context) {
    if (!pending) return
    cancel()
    finish(error, context)
  }

  try {
    var spec = adapter.buildRequest(selected, searchQuery, limit)
    spec.header['Content-Type'] = 'application/json'
    spec.header.Accept = 'application/json'
    fetch.fetch({
      url: selected.baseUrl,
      method: 'POST',
      header: spec.header,
      data: JSON.stringify(spec.data),
      responseType: 'text',
      success: function (response) {
        if (!pending) return
        var code = Number(response && response.code)
        if (!(code >= 200 && code < 300)) {
          complete(statusError(code))
          return
        }
        var context
        try {
          var data = response.data
          if (typeof data === 'string' && data.length > RESPONSE_LIMIT) {
            complete('搜索结果过大，请减少结果数量后重试')
            return
          }
          var result = typeof data === 'string' ? JSON.parse(data) : data
          context = searchContext(adapter.parseResults(result), limit)
        } catch (error) {
          complete('无法读取搜索结果，请重试')
          return
        }
        if (context) complete('', context)
        else complete(NO_RESULTS)
      },
      fail: function (data, code) { complete(statusError(Number(code))) }
    })
  } catch (error) {
    complete('无法访问搜索服务，请检查网络后重试')
  }
  return cancel
}

export default { request: request, normalize: normalize, noResults: NO_RESULTS }
