function buildRequest(config, query, limit) {
  return {
    header: { Authorization: 'Bearer ' + config.key },
    data: { query: query, count: limit, need_content: false }
  }
}

function parseResults(response) {
  if (!response || !Array.isArray(response.results)) return []
  return response.results.filter(Boolean).map(function (item) {
    var summary = typeof item.summary === 'string' ? item.summary.trim() : ''
    return { title: item.title, url: item.url, snippet: summary || item.snippet, publishedAt: item.date }
  })
}

export default { id: 'deepseek', name: 'DeepSeek', buildRequest: buildRequest, parseResults: parseResults }
