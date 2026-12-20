// 用 AIoT IDE 自带的模拟器通道回放快打。启动前请打开 S4 模拟器的空白中文九键页。
const { createHash } = require('node:crypto')
const { setTimeout: delay } = require('node:timers/promises')
const { PNG } = require('../watch/node_modules/pngjs')
const { getRunningAvdConfig } = require('../watch/node_modules/@aiot-toolkit/emulator/lib/emulatorutil/running')
const { createGrpcClient } = require('../watch/node_modules/@aiot-toolkit/emulator/lib/vvd/grpc')

// 从 466 × 466 镜像慢速单击的截图取样。只读输入框数字区域，忽略候选刷新。
const samples = {
  '1a83dc7eb4cc741d': '', '329a0cc28624a581': '2', '5924a5944cad7661': '22',
  '7b602ffc1b3ca11e': '222', 'f6dd8e224be97d91': '4', '0274f0cf308ce4bc': '42',
  '51083de005dcd748': '426', 'b9cc59247953e5cc': '46', '53b1bef4243dd5d5': '26',
  '8e86113dcd240cbf': '6'
}
const keys = { 4: [99, 302], 2: [188, 248], 6: [277, 302], delete: [366, 248] }
function digits(buffer, checkKeys = false) {
  const { data, width, height } = PNG.sync.read(buffer)
  if (width !== 466 || height !== 466) throw Error('需要 466 × 466 模拟器')
  if (checkKeys) {
    const hash = createHash('sha256').update(data.subarray(224 * 4 * width, 427 * 4 * width)).digest('hex')
    if (hash !== 'dfc7a42697fdd3dbbc652393da2eca375d955e6c160fa6752813e55d3cbb18a1') {
      throw Error('未识别到中文键盘，已停止回放。请核对镜像、字号和当前页面。')
    }
  }
  const hash = createHash('sha256')
  for (let y = 91; y < 121; y++) hash.update(data.subarray((y * width + 84) * 4, (y * width + 210) * 4))
  return samples[hash.digest('hex').slice(0, 16)] ?? '?'
}

async function until(time) {
  const wait = time - performance.now()
  if (wait > 0) await delay(Math.ceil(wait))
}

async function replay(name, rounds) {
  const config = getRunningAvdConfig().find(item => item['avd.name'] === name)
  if (!config || !Number.isInteger(rounds) || rounds < 1 || rounds > 100) {
    throw Error('用法为 node tests/ime-replay.cjs Vela_Virtual_Device 30，轮数范围 1 至 100')
  }
  const emulator = createGrpcClient(config)
  function mouse(x, y, buttons) {
    return new Promise((resolve, reject) => {
      emulator.client.sendMouse({ x, y, buttons }, emulator.authMate, err => err ? reject(err) : resolve())
    })
  }
  async function tap(key) {
    const [x, y] = keys[key]
    const down = performance.now()
    await mouse(x, y, 1)
    await until(down + 40)
    const up = performance.now()
    await mouse(x, y, 0)
    return { down, up }
  }
  const snapshot = async () => digits(await emulator.getScreenshot(), true)
  let stream
  let frames
  let failures = 0
  try {
    await emulator.waitForReady()
    if (await snapshot() !== '') throw Error('开始前需清空未提交的输入')
    stream = emulator.client.streamScreenshot({ format: 'PNG' }, emulator.authMate)
    // 先记录收帧时间，待输入完毕再解码，避免解码阻塞下一次按下。
    stream.on('data', frame => frames?.push([performance.now(), frame.image]))
    stream.on('error', error => { if (error.code !== 1) process.exitCode = 1 })
    await delay(120)
    for (const interval of [200, 120, 80]) {
      for (let round = 1; round <= rounds; round++) {
        for (const sequence of ['426', '222']) {
          frames = []
          const actions = []
          for (const key of sequence) {
            if (actions.length) await until(actions[0].down + interval * actions.length)
            actions.push(await tap(key))
          }
          await delay(480)
          const visible = await snapshot()
          if (visible !== sequence) await delay(650)
          const final = visible === sequence ? visible : await snapshot()
          const received = frames
          frames = null
          const first = received.find(([, image]) => digits(image) === sequence[0])
          const firstMs = first ? Math.round(first[0] - actions[0].up) : null
          const downMs = actions.map(action => Math.round(action.down - actions[0].down))
          console.log(JSON.stringify({ interval, sequence, round, visible, final, firstMs, downMs }))
          if (final !== sequence) failures++
          let remaining = final
          for (let tries = 0; tries < 9 && remaining !== ''; tries++) {
            await tap('delete')
            await delay(240)
            remaining = await snapshot()
          }
          if (remaining !== '') throw Error('输入未清空，已停止回放')
          await delay(65)
        }
      }
    }
  } finally {
    stream?.cancel()
    emulator.close()
  }
  if (failures) throw Error('有 ' + failures + ' 组输入与预期不符')
}
replay(process.argv[2], Number(process.argv[3] || 30)).catch(error => {
  console.error(error.message)
  process.exitCode = 1
})
