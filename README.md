# VelaAI

在 Xiaomi Watch S4 上用九键拼音和 AI 聊天，在 Android 手机上设置模型、管理密钥和整理历史。手表和手机通过小米运动健康已有的蓝牙连接同步数据。

![手表首页、九键输入和模拟回复](docs/watch-preview.png)

右侧回复来自独立预览包的测试数据。实际模型由你在手机端选择。

本仓库提供测试版源码。请先按[开发说明](#开发)使用 JDK 21 构建配套安装包，在 `artifacts/` 中找到 APK 和 RPK。真机互联和在线模型调用仍待验证。

## 第一次使用

1. 手机安装小米运动健康，打开蓝牙并完成 Watch S4 配对。保持手机可联网。
2. 给 Android 8.0 及以上手机安装 `VelaAI-1.1.1-android.apk`，给手表安装同一套的 `VelaAI-1.1.1-watch.rpk`。两端包名均为 `com.leonlee.velaai`，互联还要核对签名。安装入口见[安装与排错](docs/安装与排错.md)。
3. 手机打开「提供方 → 添加」，使用 OpenAI、DeepSeek、通义千问、硅基流动模板或手填 HTTPS 地址。填写 API 密钥，手动输入模型 ID 或点击「获取模型」，测试连接后保存。
4. 两端均打开 VelaAI。手机进入「设备」，按提示授权，核对手表名称，开启「同步模型和密钥」，点击「立即同步」。建议使用专用限额密钥，手表会在本地保存它。
5. 表端首页显示模型后，点「新对话 → 输入消息」。输入拼音并选字，点「完成」返回草稿，点「发送」发给模型。闪电按钮可插入快捷短语。

## 聊天和同步

- **联网**　手表调用 Vela 的 `@system.fetch` 发起 HTTPS 请求，系统可通过蓝牙使用手机网络。同步完成后，聊天不要求手机上的 VelaAI 常驻。使用蓝牙网络时仍需保持手机连接和联网。实际可达性取决于固件、手机和目标服务。
- **模型**　使用 OpenAI 兼容的 `POST /chat/completions`，收到回复后分页显示。默认保留最近 6 轮完整上下文，输出令牌（Token）上限默认按模型匹配，官方 DeepSeek Flash 和 V4 系列可用 384K，支持温度的模型默认使用 0.7。
- **思考程度**　手机在提供方的模型列表中点「思考程度」设置接口和默认档位。手表点击聊天页顶部的模型名，再点「思考程度」即可切换。独立思考预算默认上限为 4096 个令牌，计量方式随模型而异。[查看设置说明](docs/安装与排错.md#思考程度)。
- **只保留答案**　客户端会丢弃独立推理字段和可识别的思考块。旧记录在阅读、复制、同步和发送上下文时过滤，不主动批量改写。未标记的普通正文无法可靠区分，详见[隐私说明](docs/隐私说明.md)。
- **联网搜索**　手机在「提供方 → 联网搜索」配置 Tavily、DeepSeek 或 Exa。同步后点手表聊天页的地球开启。智能模式参考 [Kelivo](https://github.com/Chevey339/kelivo) 的搜索工具，模型结合上下文按需检索。点顶部模型名可改为原文搜索或更换服务。联网默认关闭。[查看设置说明](docs/安装与排错.md#联网搜索)。
- **重新生成**　在最后一条回答末尾点「重新生成」。手表按当前设置再次提问，成功才替换原答案。
- **阅读**　上下滚动阅读长回复，底部可切换上一轮或下一轮。未收到完整回复可手动重试。输入法「完成」会保存草稿，「取消」保留先前的草稿。
- **历史**　手机可查看、复制、改名和删除，手表可继续或删除会话。双方打开应用并重新连接时同步变更。手机改名优先，任一端删除后旧记录不会在同步中复活。离线删除需等同步完成才影响另一端。
- **数据**　聊天由手表发起，手机端不提供独立聊天。没有自建中转服务、遥测、MCP 或工具调用。详见[隐私说明](docs/隐私说明.md)。

## 开发

在 Linux 上准备 Node.js 22.12 及以上、JDK 21、Android SDK 36、Python 3、OpenSSL、curl 和 unzip。在仓库根目录运行以下命令。

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk
export PATH="$JAVA_HOME/bin:$PATH"
bash tools/build.sh
```

脚本生成本机专用的双端调试签名，构建并测试手表和手机应用，最后将配套安装包和校验文件放在 `artifacts/`。首次构建需要联网。详见[构建与签名](docs/构建与签名.md)、[同步协议](protocol/sync-v1.md)和[测试报告](docs/测试报告.md)。

| 目录 | 内容 |
|---|---|
| `watch/` | 手表原生页面、输入法、会话、网络和同步 |
| `android/` | Kotlin、Jetpack Compose 伴侣应用 |
| `tests/` | 手表测试、跨端交互测试入口、预览数据 |
| `tools/` | 签名、构建、校验、预览及词库生成 |
| `docs/` | 安装指南、隐私说明、验收记录与实际截图 |

## 授权与参考

原创代码使用 [MIT 许可](LICENSE)。九键交互参考 [Vela-IME](https://github.com/FangAiden/Vela-IME)，聊天及提供方管理参考 [Cherry Studio](https://github.com/CherryHQ/cherry-studio)。输入法和应用逻辑独立实现。拼音数据来自 Unicode Unihan 17.0.0，详见[字典许可](docs/字典许可.txt)。

Android 构建时从[小米官方互联示例](https://iot.mi.com/vela/quickapp/zh/features/network/interconnect.html)获取 XMS Wearable SDK 1.4。源码包不含小米 AAR、签名私钥、个人配置或预编译应用。小米 SDK、Gradle Wrapper、各项依赖及截图中的系统界面遵循各自的授权条款。

## 赞助与捐赠

如果 VelaAI 对你有帮助，欢迎使用微信扫描下方赞赏码，支持项目的开发与维护。感谢你的支持！

VelaAI 免费开源，捐赠完全自愿，不影响下载和使用。

<img src="docs/wechat-donate.png" alt="LeonLee 的微信赞赏码，扫码支持 VelaAI" width="360">
