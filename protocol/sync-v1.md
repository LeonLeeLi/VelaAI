# 设备同步协议 v1

## 建立同步

手表通过 Vela 的 `system.interconnect` 与 Android 伴侣应用通信。每条帧都是独立 JSON 对象。Android 将编码后的 JSON 作为 UTF-8 字节发送，手表将帧对象传给 `connect.send({ data: frame })`。接收端从 Vela 回调的 `data` 字段或 Android SDK 的字节数组读取帧。

手表检测到连接后发送 `{"v":1,"t":"hello"}`。手机可以发送 `{"v":1,"t":"ping"}` 请求手表再次发送 `hello`。手机首次同步某台手表或手动补齐历史时可发送 `{"v":1,"t":"ping","full":true}`。这会让手表在收到配置后回传全部会话和删除标记。

一轮同步以手机收到 `hello` 开始。手机下发一条 `config` 载荷，手表应用配置与历史编辑，回传零条或多条 `history` 载荷，最后发送一条 `done`。空历史轮次也发送 `done`。

## 载荷

### 手机下发配置和历史编辑

```json
{
  "kind": "config",
  "config": {
    "providers": [{
      "id": "srv-1",
      "name": "示例服务",
      "baseUrl": "https://models.example.invalid/v1",
      "key": "",
      "models": ["example-model"],
      "thinking": {
        "example-model": { "type": "openai", "effort": "high" }
      }
    }],
    "providerId": "srv-1",
    "model": "example-model",
    "temperature": 0.7,
    "outputMode": "auto",
    "thinkingOutputMode": "auto",
    "modelOutputLimits": { "srv-1": { "example-model": 393216 } },
    "search": {
      "defaultProvider": "tavily",
      "maxResults": 5,
      "providers": [{ "id": "tavily", "baseUrl": "https://api.tavily.com/search", "key": "" }]
    },
    "maxTokens": 512,
    "thinkingMaxTokens": 4096,
    "rounds": 6,
    "phrases": ["帮我总结"]
  },
  "edits": [
    { "id": "chat-a", "title": "新标题" },
    { "id": "chat-b", "deleted": true }
  ]
}
```

`providers` 包含当前向该设备同步的启用提供方。服务地址使用 HTTPS，保留接口前缀并去掉末尾斜杠。手表请求时会追加 `/chat/completions`。`rounds` 指每次请求附带的最近几轮完整历史，一轮由一条用户消息和紧随其后的助手回复组成。当前提问独立附在请求末尾。

手机默认提供方和模型与上一轮一致时，手表保留仍可用的本地选择。手表清除密钥后仍可同步模型列表和历史，通过手表设置页主动同步可重新接收手机密钥。设备配对和密钥同步授权由 Android 伴侣应用管理。配置载荷可能包含密钥，会话载荷包含用户内容，双方应避免记录帧正文或完整请求。

`edits` 携带手机保存的历史编辑。双方按会话 ID 合并，删除标记优先于改名和会话快照。

### 构建号 4 的可选字段

协议仍为 v1。普通输出与思考共用上限模式分别为 `outputMode` 和 `thinkingOutputMode`，取值为 `auto` 或 `manual`。缺失模式时将旧默认值 512 和 4096 视为自动，其他有效值视为手动。`modelOutputLimits` 按提供方和模型 ID 两级索引，值为 1 至 1000000 的整数，仅保留有效模型。

`search.providers` 仅包含授权给当前设备的有效服务，ID 为 `tavily`、`deepseek` 或 `exa`，地址为包含路径的完整 HTTPS 地址。示例省略实际密钥，空密钥不可选。未授权时服务列表和默认 ID 均为空。`maxResults` 为 1 至 10 的整数，默认 5。手表本地的联网开关、搜索模式（`smart` 或 `direct`）、服务选择、截断标记、生成的搜索词和当次检索资料均不回传。重新生成成功后更新原会话时间戳及最后一条助手消息。

### 可选思考设置

构建号 3 继续使用协议 v1。旧端可忽略新增字段。配置中的 `thinkingMaxTokens` 为 128 至 1000000 的整数，缺省或无效时使用 4096。`providers[].thinking` 按原始模型 ID 存放设置，缺省按自动识别和自动档处理。只向已授权的设备发送启用提供方的有效模型设置。

| `type` | 除 `auto` 外的档位 | 请求方式 |
|---|---|---|
| `auto` | 按主机名、模型 ID 识别 | 未识别时不发送思考控制参数 |
| `disabled` | 无 | 不发送思考控制参数 |
| `openai` | 按模型从 `none/minimal/low/medium/high/xhigh/max` 选择 | `reasoning_effort` 和 `max_completion_tokens`，省略温度 |
| `deepseek` | `none/low/high/max` | `thinking.type` 控制开关，开启时传 `reasoning_effort` |
| `budget` | `none/low/medium/high/xhigh` | `enable_thinking` 和独立的 `thinking_budget` |
| `toggle` | `none/enabled` | `enable_thinking` |
| `siliconflow` | `none/high/max` | `enable_thinking` 和 `reasoning_effort` |

自动档省略思考控制参数，`none` 表示明确关闭。可选档位以实际模型为准。手表按提供方 ID 与模型 ID 在本机保存选择，普通同步保留该选择。模型被移除、服务地址变化、有效接口或手机默认档位改变时，放弃相应覆盖项。手表不会将覆盖项回传给手机。

### 手表回传历史

```json
{
  "kind": "history",
  "chats": [{
    "id": "chat-a",
    "title": "新标题",
    "updated": 1770000000000,
    "messages": [
      { "role": "user", "content": "你好" },
      { "role": "assistant", "content": "你好！" }
    ]
  }],
  "deleted": ["chat-b"]
}
```

`updated` 是毫秒时间戳。`messages` 只传用户原文和助手最终正文，不附加推理字段、思考档位或请求指令。手表在分片前过滤旧助手消息，手机在合并前再次过滤，空答案不写入。过滤不改变原会话的修改时间。`deleted` 是删除标记的会话 ID 数组。手表通常每条载荷发一段会话或一组删除标记。两数组都可以为空。对于重复到达的会话，手机按 ID 比较 `updated`，再应用仍有效的手机改名和双方的删除标记。

手表使用 `{"kind":"done"}` 结束每一轮，并在收到它的完整回执后清除该轮已完成的增量标记。轮次期间发生的新改动继续保留在待同步列表中。若某个会话序列化后超过 1966080 字节，手表跳过它并保留待同步标记，继续传输其他会话，在结束时提示部分未同步。

## 分片与回执

1. 将载荷序列化为 JSON，按 UTF-8 编码，再转换成带标准填充的 Base64 字符串。编码不插入换行。
2. Base64 每 640 个 ASCII 字符分成一片。末片可短于 640 个字符。每个载荷最多 4,096 片。传输 ID 是不超过 128 个字符的非空字符串，每次传输使用新的 ID。
3. 每片使用 `{"v":1,"t":"part","id":"transfer-id","i":0,"n":2,"d":"..."}`。其中 `i` 是从 0 开始的分片索引，`n` 是总片数，`d` 是分片内容。
4. 每片等待对应的 `{"v":1,"t":"ack","id":"transfer-id","i":0}` 后才发下一片。2 秒内未收到回执，重发同一片，最多再试 3 次。
5. 接收端按 `id` 和 `i` 去重，可重复回执已接收的分片。完整载荷仅应用一次。手机先保存合并后的历史或同步时间，再回执该载荷的最后一片。
6. 连接断开后，发送端保留未确认的业务变更，等下一轮使用新传输 ID 重新发送。接收端按会话 ID 合并，因此重复传输同一快照不会增加会话或复活已删记录。

[Vela 设备通信](https://iot.mi.com/vela/quickapp/zh/features/network/interconnect.html) · [Vela 数据请求](https://iot.mi.com/vela/quickapp/zh/features/network/fetch.html)
