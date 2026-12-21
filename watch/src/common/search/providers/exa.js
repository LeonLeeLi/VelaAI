function buildRequest(config, query, limit) {
  return {
    header: { 'x-api-key': config.key },
    data: { query: query, type: 'auto', numResults: limit, contents: { highlights: { maxCharacters: 800 } } }
  }
}

function parseResults(response) {
  if (!response || !Array.isArray(response.results)) return []
  return response.results.filter(Boolean).map(function (item) {
    var highlights = Array.isArray(item.highlights) ? item.highlights.filter(function (value) {
      return typeof value === 'string' && value.trim()
    }) : []
    return { title: item.title, url: item.url, snippet: highlights.join('\n') || item.text, publishedAt: item.publishedDate }
  })
}

export default { id: 'exa', name: 'Exa', buildRequest: buildRequest, parseResults: parseResults }
