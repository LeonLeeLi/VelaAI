import client from '../core/client.js'
import search from './index.js'
import { clip } from './context.js'

var MAX_QUERIES = 2
var QUERY_LIMIT = 240
var CONTEXT_LIMIT = 4000
var TOOL_NAME = 'search_web'
var tool = {
  type: 'function',
  function: {
    name: TOOL_NAME,
    description: '用简短、明确的关键词搜索互联网。适合查找实时信息、核实变化中的事实和查询官方资料。',
    parameters: {
      type: 'object',
      properties: { query: { type: 'string', description: '独立的检索关键词，不超过 240 个字符' } },
      required: ['query'],
      additionalProperties: false
    }
  }
}

function keywords(call) {
  if (!call || call.type !== 'function' || !call.function || call.function.name !== TOOL_NAME) return ''
  var args = call.function.arguments
  if (typeof args !== 'string' || args.length > 2048) return ''
  try {
    var data = JSON.parse(args)
    if (!data || typeof data.query !== 'string') return ''
    var query = data.query.replace(/\s+/g, ' ').trim()
    if (/\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b|(?:sk-|tvly-)[a-z0-9_-]{12,}|-----BEGIN|[?&](?:key|token|password)=/i.test(query)) return ''
    return clip(query, QUERY_LIMIT)
  } catch (error) {
    return ''
  }
}

function request(fetch, provider, config, messages, service, maxResults, onProgress, finish) {
  var active = true
  var current = null
  var sent = Object.create(null)
  var attempted = []
  var seenResults = Object.create(null)
  var results = []
  var remaining = CONTEXT_LIMIT
  var attempts = 0

  function cancel() {
    active = false
    if (current && current.cancel) current.cancel()
    current = null
  }

  function complete(error, content, truncated) {
    if (!active) return
    cancel()
    if (truncated) finish(error, content, true)
    else finish(error, content)
  }

  // 有些桥接层会同步回调，避免旧请求覆盖新阶段的取消函数。
  function run(progress, start) {
    if (!active) return
    var stage = {}
    current = stage
    onProgress(progress)
    if (!active) return
    var stop = start()
    if (active && current === stage) stage.cancel = stop
  }

  function addResults(context) {
    JSON.parse(context).forEach(function (item) {
      var key = item.title + '\n' + item.snippet
      if (!remaining || seenResults[key]) return
      var snippet = clip(item.snippet, remaining)
      if (!snippet) return
      seenResults[key] = true
      var result = { title: item.title, snippet: snippet }
      if (item.publishedAt) result.publishedAt = item.publishedAt
      results.push(result)
      remaining -= snippet.length
    })
  }

  function decide(allowSearch) {
    var settings = {}
    Object.keys(config).forEach(function (key) { settings[key] = config[key] })
    var searchTool = null
    if (results.length) settings.searchContext = JSON.stringify(results)
    if (allowSearch) {
      var date = new Date()
      var today = date.getFullYear() + '-' + (date.getMonth() + 1) + '-' + date.getDate()
      var instruction = '今天的日期是 ' + today + '。根据完整对话判断是否需要搜索。用户明确要求联网、查询最新信息或核实未知事实时请搜索。常识、改写和一般推理直接回答。' +
        '根据上下文补全问题中的指代，使用相关主题、地区或日期等必要关键词。删除无关细节，不要向搜索服务发送个人资料、账号、密码、密钥或整个对话。' +
        '已有资料足够时直接作答。资料不足时可根据问题使用同义词、其他语言或不同角度补搜，避免重复检索。最多还可以搜索 ' + (MAX_QUERIES - attempts) + ' 次。'
      if (attempted.length) settings.searchQueries = attempted.slice()
      if (attempts && !results.length) {
        instruction += '上一次检索没有可用结果。请换用不同的关键词再检索一次。'
      }
      searchTool = { definition: tool, instruction: instruction }
    }
    run(attempts ? '正在整理搜索结果…' : '正在判断是否需要搜索…', function () {
      return client.request(fetch, provider, settings, messages, function (error, content, truncated, calls) {
        if (!active) return
        if (error) return complete(error)
        if (!calls) {
          if (attempts && !results.length) return complete(search.noResults)
          return complete('', content, truncated)
        }
        var queries = []
        for (var i = 0; i < Math.min(calls.length, 12) && attempts + queries.length < MAX_QUERIES; i++) {
          var query = keywords(calls[i])
          var key = query.toLowerCase()
          if (!query || sent[key]) continue
          sent[key] = true
          queries.push(query)
        }
        if (queries.length) return retrieve(queries, 0)
        if (results.length) return decide(false)
        complete(attempts ? search.noResults : '模型未返回有效的搜索关键词，请重试或切换为原文模式')
      }, searchTool)
    })
  }

  function retrieve(queries, index) {
    if (index === queries.length || remaining === 0) {
      if (!results.length && attempts >= MAX_QUERIES) return complete(search.noResults)
      return decide(attempts < MAX_QUERIES && remaining > 0)
    }
    attempts++
    attempted.push(queries[index])
    run('正在联网搜索…', function () {
      return search.request(fetch, service, queries[index], maxResults, function (error, context) {
        if (!active) return
        if (error && error !== search.noResults) return complete(error)
        if (context) addResults(context)
        retrieve(queries, index + 1)
      })
    })
  }

  decide(true)
  return cancel
}

export default request
