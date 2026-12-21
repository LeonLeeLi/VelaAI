function buildRequest(config, query, limit) {
  return {
    header: { Authorization: 'Bearer ' + config.key },
    data: {
      query: query, max_results: limit, search_depth: 'basic',
      include_answer: false, include_raw_content: false
    }
  }
}

function parseResults(response) {
  if (!response || !Array.isArray(response.results)) return []
  return response.results.filter(Boolean).map(function (item) {
    return { title: item.title, url: item.url, snippet: item.content, publishedAt: item.published_date }
  })
}

export default { id: 'tavily', name: 'Tavily', buildRequest: buildRequest, parseResults: parseResults }
