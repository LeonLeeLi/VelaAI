// Android 单元测试用标准输入输出代替蓝牙，两端仍运行各自真实的编解码和同步状态机。
import { createInterface } from 'node:readline'
import assert from 'node:assert/strict'
import createCore from '../watch/src/common/core/index.js'

const link = {
  getReadyState({ success }) { success({ status: 1 }) },
  send({ data }) { process.stdout.write(JSON.stringify(data) + '\n') }
}
const question = '腕上问答 · 你好'
const thinking = process.argv[2] === 'thinking'
const core = createCore({
  storage: {
    get({ success }) { success('') },
    set({ success }) { success() }
  },
  interconnect: { instance: () => link },
  network: { getType({ success }) { success({ type: 'bluetooth' }) } },
  fetch: {
    fetch(req) {
      assert.equal(req.url, 'https://models.example.invalid/v1/chat/completions')
      const body = JSON.parse(req.data)
      assert.equal(body.model, 'demo')
      assert.equal(body.messages.at(-1).content, question)
      if (thinking) {
        assert.deepEqual(body.thinking, { type: 'enabled' })
        assert.equal(body.reasoning_effort, 'high')
        assert.equal(body.max_tokens, 3072)
        assert.equal(body.messages[0].role, 'system')
      } else {
        assert.equal(body.messages.length, 1)
        assert.equal(body.thinking, undefined)
      }
      const message = { content: '早上好 👋 '.repeat(75) }
      if (thinking) {
        message.reasoning_content = '模拟推理字段'
        message.content = '<think>模拟推理片段</think>' + message.content
      }
      req.success({ code: 200, data: { choices: [{ message }] } })
    }
  }
})
core.init()
for await (const line of createInterface({ input: process.stdin })) {
  if (line === 'ask') {
    assert.equal(core.networkType, 'bluetooth')
    assert.equal(core.config.phrases.length, 80)
    core.send(question)
  } else if (line === 'quit') {
    core.destroy()
    break
  } else {
    link.onmessage({ data: line })
  }
}
