// 按官方服务主机名匹配已核对的输出上限，避免误用到自定义网关。
function hostname(provider) {
  var match = /^https:\/\/([a-z0-9.-]+)(?::[0-9]+)?(?:\/|$)/i.exec(String(provider.baseUrl || '').trim())
  return match ? match[1].toLowerCase() : ''
}

function knownLimit(provider, model) {
  var host = hostname(provider)
  var name = String(model || '').toLowerCase()
  if (host === 'api.deepseek.com') {
    if (/^(deepseek-flash|deepseek-v4-flash|deepseek-v4-pro)$/.test(name)) return 393216
    if (name === 'deepseek-reasoner') return 65536
    if (name === 'deepseek-chat') return 8192
  }
  if (host === 'api.openai.com') {
    name = name.replace(/-\d{4}-\d{2}-\d{2}$/, '')
    if (/^gpt-5(?:\.(?:1|2|4|5|6))?(?:-mini|-nano)?$/.test(name)) return 128000
    if (/^gpt-4\.1(?:-mini|-nano)?$/.test(name)) return 32768
    if (/^gpt-4o(?:-mini)?$/.test(name)) return 16384
    if (/^(o1|o3|o3-mini|o4-mini)$/.test(name)) return 100000
  }
  if (/^dashscope(?:-intl|-us)?\.aliyuncs\.com$/.test(host)) {
    if (/^qwen-(plus|flash)(-latest)?$/.test(name)) return 32768
    if (/^qwen-turbo(-latest)?$/.test(name)) return 16384
    if (/^qwen-max(-latest)?$/.test(name)) return 8192
  }
}

function number(value, minimum) {
  return typeof value === 'number' && value >= minimum && value <= 1000000 && Math.floor(value) === value
}

function own(object, key) {
  return object && Object.prototype.hasOwnProperty.call(object, key) ? object[key] : undefined
}

function resolve(provider, config, sharedThinking) {
  var known = knownLimit(provider, config.model)
  var modelLimit = own(own(config.modelOutputLimits, provider.id), config.model)
  var selected
  if (number(modelLimit, 1)) selected = modelLimit
  else if (sharedThinking && config.thinkingOutputMode !== 'auto') {
    if (number(config.thinkingMaxTokens, 128)) selected = config.thinkingMaxTokens
    else if (config.thinkingOutputMode !== 'manual') selected = 4096
  }
  if (selected === undefined && config.outputMode !== 'auto' && number(config.maxTokens, 1)) selected = config.maxTokens
  if (selected === undefined) return known
  if (config.outputMode === undefined && config.thinkingOutputMode === undefined && !number(modelLimit, 1)) {
    return selected
  }
  return known ? Math.min(known, selected) : selected
}

export default { knownLimit: knownLimit, resolve: resolve }
