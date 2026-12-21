import codec from './codec.js'

var PART_SIZE = 640
var MAX_PARTS = 4096
var MAX_RECEIVED_IDS = 64
var ACK_TIMEOUT = 2000
var ACK_RETRIES = 3

function transferIdFactory() {
  var sequence = 0
  var prefix = 'w-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 10) + '-'
  return function () {
    sequence++
    return prefix + sequence.toString(36)
  }
}

function integer(value, min, max) {
  return typeof value === 'number' && value === Math.floor(value) && value >= min && value <= max
}

function parseFrame(event) {
  var frame = event && typeof event.v === 'number' ? event : event && event.data
  if (typeof event === 'string') frame = event
  try {
    for (var i = 0; i < 2 && typeof frame === 'string'; i++) frame = JSON.parse(frame)
  } catch (error) {
    return null
  }
  return frame && frame.v === 1 ? frame : null
}

function partIsValid(frame) {
  return typeof frame.id === 'string' && frame.id.length > 0 && frame.id.length <= 128 &&
    integer(frame.n, 1, MAX_PARTS) && integer(frame.i, 0, frame.n - 1) &&
    typeof frame.d === 'string' && frame.d.length >= 4 && frame.d.length <= PART_SIZE &&
    (frame.i === frame.n - 1
      ? frame.d.length % 4 === 0 && /^[A-Za-z0-9+/]+={0,2}$/.test(frame.d)
      : frame.d.length === PART_SIZE && /^[A-Za-z0-9+/]+$/.test(frame.d))
}

function createTransport(options) {
  var interconnect = options.interconnect
  var schedule = options.schedule || setTimeout
  var unschedule = options.unschedule || clearTimeout
  var allocateId = transferIdFactory()
  var connect = null
  var connected = false
  var destroyed = false
  var queryVersion = 0
  var outgoing = null
  var incoming = null
  var delivered = Object.create(null)
  var deliveredOrder = []

  function send(frame, fail) {
    if (!connected || !connect) {
      if (fail) fail()
      return
    }
    try {
      connect.send({
        data: frame,
        fail: function () { if (fail) fail() }
      })
    } catch (error) {
      if (fail) fail()
    }
  }

  function ack(frame) {
    send({ v: 1, t: 'ack', id: frame.id, i: frame.i })
  }

  function finish(error) {
    if (!outgoing) return
    var completed = outgoing
    outgoing = null
    unschedule(completed.timer)
    completed.done(error)
  }

  function sendNext(transfer) {
    if (outgoing !== transfer) return
    var index = transfer.index
    var start = index * PART_SIZE
    var frame = {
      v: 1,
      t: 'part',
      id: transfer.id,
      i: index,
      n: transfer.count,
      d: transfer.data.slice(start, start + PART_SIZE)
    }
    function retry() {
      if (outgoing !== transfer || transfer.index !== index) return
      if (transfer.attempts >= ACK_RETRIES) {
        finish('同步超时，请重试')
        return
      }
      transfer.attempts++
      sendNext(transfer)
    }
    // 系统发送回调仅表示调用结果。只有手机回执能推进分片索引。
    transfer.timer = schedule(retry, ACK_TIMEOUT)
    send(frame)
  }

  function receiveAck(frame) {
    var transfer = outgoing
    if (!transfer || frame.id !== transfer.id || frame.i !== transfer.index) return
    unschedule(transfer.timer)
    transfer.index++
    if (transfer.index === transfer.count) {
      finish('')
      return
    }
    transfer.attempts = 0
    transfer.timer = schedule(function () { sendNext(transfer) }, 0)
  }

  function receivePart(frame) {
    if (!partIsValid(frame)) return
    if (delivered[frame.id]) {
      if (delivered[frame.id] === frame.n) ack(frame)
      return
    }
    if (!incoming || incoming.id !== frame.id) {
      if (frame.i !== 0) return
      incoming = { id: frame.id, count: frame.n, pieces: [] }
    }
    var transfer = incoming
    if (transfer.count !== frame.n || frame.i > transfer.pieces.length) return
    if (frame.i < transfer.pieces.length) {
      if (transfer.pieces[frame.i] === frame.d) ack(frame)
      return
    }
    transfer.pieces.push(frame.d)
    if (transfer.pieces.length === transfer.count) {
      incoming = null
      var payload
      try {
        payload = codec.decode(transfer.pieces.join(''))
      } catch (error) {
        return
      }
      if (!payload || typeof payload.kind !== 'string') return
      delivered[frame.id] = frame.n
      deliveredOrder.push(frame.id)
      if (deliveredOrder.length > MAX_RECEIVED_IDS) delete delivered[deliveredOrder.shift()]
      options.onPayload(payload)
    }
    ack(frame)
  }

  function onMessage(event) {
    if (!connected) return
    var frame = parseFrame(event)
    if (!frame) return
    if (frame.t === 'part') receivePart(frame)
    if (frame.t === 'ack') receiveAck(frame)
    if (frame.t === 'ping') options.onPing(frame.full === true)
  }

  function updateConnection(next) {
    if (connected === next) return
    connected = next
    if (!connected) {
      incoming = null
      finish('手机连接已断开')
    }
    options.onConnection(connected)
  }

  function detach(instance) {
    instance.onopen = null
    instance.onclose = null
    instance.onmessage = null
  }

  function listen(instance) {
    var previous = connect
    connect = instance
    if (previous) detach(previous)

    function observe(next) {
      if (connect !== instance) return
      queryVersion++
      updateConnection(next)
    }
    instance.onopen = function () { observe(true) }
    instance.onclose = function () { observe(false) }
    instance.onmessage = function (event) {
      if (connect === instance) onMessage(event)
    }
  }

  function refreshConnection() {
    if (destroyed || connected || !interconnect || typeof interconnect.instance !== 'function') return
    var query = ++queryVersion

    function complete(next) {
      // 后发的查询和连接事件优先于旧的查询结果。
      if (query !== queryVersion) return
      queryVersion++
      updateConnection(next)
    }

    try {
      var instance = interconnect.instance()
      if (!instance || query !== queryVersion) return
      if (instance !== connect) listen(instance)
      if (query === queryVersion && typeof instance.getReadyState === 'function') {
        instance.getReadyState({
          success: function (event) { complete(Boolean(event && event.status === 1)) },
          fail: function () { complete(false) }
        })
      }
    } catch (error) {
      complete(false)
    }
  }

  return {
    refreshConnection: refreshConnection,
    isConnected: function () { return connected },
    hello: function (fail) { send({ v: 1, t: 'hello' }, fail) },
    sendPayload: function (payload, done) {
      if (!connected) {
        done('手机连接已断开')
        return
      }
      if (outgoing) {
        done('同步正在进行')
        return
      }
      var data = codec.encode(payload, MAX_PARTS * PART_SIZE / 4 * 3)
      if (data === null) {
        done('会话太长，无法同步到手机', true)
        return
      }
      var count = Math.ceil(data.length / PART_SIZE)
      outgoing = { id: allocateId(), data: data, count: count, index: 0, attempts: 0, done: done }
      sendNext(outgoing)
    },
    destroy: function () {
      destroyed = true
      queryVersion++
      var instance = connect
      connect = null
      if (instance) detach(instance)
      updateConnection(false)
    }
  }
}

export default createTransport
