import router from '@system.router'

// 仅在前台页面刷新可见数据，密钥和完整历史不进入视图模型。
function show(page) {
  const app = page.$app.$def
  const update = () => page.renderState(app.core)
  app.refresh = update
  page._update = update
  update()
}

function hide(page) {
  const app = page.$app.$def
  if (app.refresh === page._update) app.refresh = null
}

function open(name) { router.push({ uri: '/pages/' + name }) }
function back() { router.back() }

function chat(page, id) {
  const app = page.$app.$def
  if (!app.core.ready) return
  if (id) app.core.openChat(id)
  else app.core.newChat()
  app.beginDraft(app.core.activeId)
  open('chat')
}

function modelTitle(name) {
  return name ? name.split('/').pop() : '选择模型'
}

function effortLabel(value) {
  const labels = { auto: '自动', none: '关闭', enabled: '开启', minimal: '极低', low: '低',
    medium: '中', high: '高', xhigh: '极高', max: '最高' }
  return labels[value] || '自动'
}

function networkLabel(name) {
  const types = { unknown: '状态未知', bluetooth: '蓝牙网络', wifi: '无线局域网', none: '当前无网络', others: '其他网络' }
  return types[name] || (name ? name.toUpperCase() : '网络状态未知')
}

export default { show, hide, open, back, chat, modelTitle, effortLabel, networkLabel }
