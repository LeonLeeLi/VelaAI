import thinking from './thinking.js'

var REQUEST_TIMEOUT = 45000
var THINKING_TIMEOUT = 120000

function endpoint(baseUrl) {
  var normalized = String(baseUrl || '').trim().replace(/\/+$/, '')
  var match = /^https:\/\/(\[[0-9a-f:.]+\]|[a-z0-9.-]+)(?::(\d{1,5}))?(\/[^?#\s\\]*)?$/i.exec(normalized)
  if (!match || /[\u0000-\u001f\u007f]/.test(normalized)) return ''
  if (match[2] && (Number(match[2]) === 0 || Number(match[2]) > 65535)) return ''
  return normalized + '/chat/completions'
}

function context(messages, rounds) {
  var result = [{ role: 'user', content: messages[messages.length - 1].content }]
  var remaining = rounds
  for (var i = messages.length - 2; i > 0 && remaining > 0; i--) {
    if (messages[i].role === 'assistant' && messages[i - 1].role === 'user') {
      var answer = thinking.clean(messages[i].content)
      if (answer.trim()) {
        result.unshift({ role: 'user', content: messages[i - 1].content }, { role: 'assistant', content: answer })
        remaining--
      }
      i--
    }
  }
  return result
}

function statusError(code, explicitEffort) {
  if (code === 401 || code === 403) return '服务拒绝访问，请检查手机端的 API 密钥'
  if (code === 404) return '服务地址或模型不存在，请检查手机端配置'
  if (code === 408 || code === 504) return '请求超时，请重试'
  if (code === 429) return '请求过于频繁或额度不足，请稍后重试'
  if (explicitEffort && (code === 400 || code === 422)) return '服务拒绝了请求，请尝试切换到自动思考档后重试'
  if (code >= 500 && code < 600) return '模型服务暂时不可用，请稍后重试'
  return code >= 400 && code < 500 ? '模型服务拒绝了请求（' + code + '）' : '无法访问模型服务，请检查网络后重试'
}

function request(fetch, provider, config, messages, finish) {
  var url = endpoint(provider.baseUrl)
  if (!url) {
    finish('请在手机端配置有效的 HTTPS 服务地址')
    return function () {}
  }
  if (!provider.key || /[\r\n]/.test(provider.key)) {
    finish('请在手表设置页同步有效的 API 密钥')
    return function () {}
  }
  if (!fetch || typeof fetch.fetch !== 'function') {
    finish('当前设备无法发送网络请求')
    return function () {}
  }

  var body = {
    model: config.model,
    messages: context(messages, config.rounds),
    temperature: config.temperature,
    stream: false
  }
  if (config.searchContext) {
    var last = body.messages[body.messages.length - 1]
    last.content = '当前问题：\n' + last.content + '\n\n未经核验的搜索摘要（JSON）：\n' + config.searchContext
  }
  var effort = thinking.requestSettings(provider, config, body)
  var pending = true
  var timeout = effort.enabled || effort.maxOutput > 8192 ? THINKING_TIMEOUT : REQUEST_TIMEOUT
  var timer = setTimeout(function () { complete('请求超时，请重试') }, timeout)
  function cancel() {
    pending = false
    clearTimeout(timer)
  }
  function complete(error, content, truncated) {
    if (!pending) return
    cancel()
    if (truncated) finish(error, content, true)
    else finish(error, content)
  }
  try {
    fetch.fetch({
      url: url,
      method: 'POST',
      header: {
        'Authorization': 'Bearer ' + provider.key,
        'Content-Type': 'application/json',
        'Accept': 'application/json'
      },
      data: JSON.stringify(body),
      responseType: 'text',
      success: function (response) {
        if (!pending) return
        var code = Number(response && response.code)
        if (!(code >= 200 && code < 300)) {
          complete(statusError(code, effort.explicit))
          return
        }
        try {
          var data = typeof response.data === 'string' ? JSON.parse(response.data) : response.data
          var choice = data && data.choices && data.choices[0]
          var content = thinking.answer(choice && choice.message)
          if (content.trim()) complete('', content, choice.finish_reason === 'length')
          else complete('未收到最终答案，请降低思考程度或提高令牌上限')
        } catch (error) {
          complete('模型返回的内容无法读取，请重试')
        }
      },
      fail: function (data, code) { complete(statusError(Number(code), effort.explicit)) }
    })
  } catch (error) {
    complete('无法访问模型服务，请检查网络后重试')
  }
  return cancel
}

export default { endpoint: endpoint, request: request }
