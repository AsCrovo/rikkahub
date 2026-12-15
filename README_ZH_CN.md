<div align="center">
  <img src="docs/icon.png" alt="App 图标" width="100" />
  <h1>RikkaHub</h1>

一个原生Android LLM 聊天客户端，支持切换不同的供应商进行聊天 🤖💬

[English](README.md) | [繁體中文](README_ZH_TW.md) | 简体中文

点击链接加入群聊 👉 [【RikkaHub】](https://qm.qq.com/q/I8MSU0FkOu)

</div>

<div align="center">
  <img src="docs/img/poster.png" alt="RikkaHub" width="800" />
</div>

> [!IMPORTANT]
> **这是 [RikkaHub](https://github.com/rikkahub/rikkahub) 的个人 fork（魔改版）。**
> 基于上游 **3.3.1**（`2435dbdf`），额外实现了对话「投骰子」功能、SSH 本地端口转发与酒馆脚本宿主（TavernHelper）。
> 下方的官方下载链接仍然指向官方发布，本 fork 的下载见 [下载本 fork](#-下载本-fork)。
> 上游不接受 Pull Request，本 fork 与上游项目没有隶属关系，也不受其支持。

## 🍴 关于本 fork

| | |
|:---|:---|
| **基线** | RikkaHub `3.3.1`（`2435dbdf`） |
| **仓库** | https://github.com/AsCrovo/rikkahub |
| **分支** | [`local/dice`](https://github.com/AsCrovo/rikkahub/tree/local/dice) |
| **发布** | [`local-v6`](https://github.com/AsCrovo/rikkahub/releases/tag/local-v6) |
| **许可证** | AGPL-3.0，继承自上游 |
| **实现方式** | Vibe coding —— 见 [Vibe Coding 声明](#-vibe-coding-声明) |

## 🚀 下载

🔗 [前往官网下载](https://rikka-ai.com/download)（推荐，官方版）

🔗 [前往 Google Play 下载](https://play.google.com/store/apps/details?id=me.rerere.rikkahub)（官方版）

> [!WARNING]
> RikkaHub 存在许多 fork 版本，fork 版本出现问题与 RikkaHub 无关，请谨慎使用 fork 版本，避免隐私泄露或者过度索要权限问题。
> **本仓库正是其中一个 fork**，请不要把本 fork 的问题反馈给上游。

## 🍴 下载本 fork

到 [**最新 Release**](https://github.com/AsCrovo/rikkahub/releases/tag/local-v6) 下载 APK：

| 文件 | 适用场景 |
|:---|:---|
| `RikkaHub-Local-v6-universal.apk`（61.1 MB） | 通用包，任何设备都能装，最保险 |
| `RikkaHub-Local-v6-arm64-v8a.apk`（58.2 MB） | 绝大多数真机 |
| `RikkaHub-Local-v6-x86_64.apk`（58.3 MB） | 模拟器（MuMu、雷电等） |

包名为 `me.rerere.rikkahub.debug`，可以与官方版共存。需要 Android 8.0+（`minSdk 26`）。

## 🎲 骰子功能

在输入框里直接掷骰子，适合跑团、角色扮演等场景。

**一期 —— 掷骰子**（零数据库改动）

- 输入框工具栏新增骰子按钮，点击弹出「掷骰子」对话框
- 可以立即投掷，把结果数字插入输入框
- 也可以插入 `{{dice:1-100}}` 占位符，**发送时才兑现**成随机数（消息落库前替换）
- 支持 `{{dice:min-max}}`、`[dice:min-max]`、中文关键字「骰子」，以及 `{{dice:6}}`（等价 1~6）、`{{dice:-6}}`（等价 -6~-1）

**二期 —— 骰子预设**（存在 DataStore，不动数据库）

- 对话框内可管理快捷预设（默认 D6 / D20 / D100）
- 「存为预设」保存当前区间；「管理」里可以新增、删除、恢复默认
- 预设全局共用，重启后保留

**修复 —— 数据库迁移加固**

- 修掉从其他第三方魔改版（如 `rikkahub-antigravity`）升级过来的设备启动崩溃：
  `IllegalStateException: Migration didn't properly handle: ConversationEntity`
- 新增 `Migration_33_34`：清理残留的 `ConversationEntity.dice_presets` 列，并补齐第三方版缺失的三张 `media_creation_*` 表
- 从官方 3.3.0 / 3.3.1 升级**不受影响**

### 备份兼容性

本版数据库版本为 **v34**，与官方 3.3.1 完全一致（schema identity hash 相同）。

| 操作 | 结果 |
|:---|:---|
| 本 fork 的本地版之间互相覆盖安装，再导入备份 | ✅ 正常 |
| 从第三方魔改版升级到本版 | ✅ 正常 |
| 从本版降级到第三方魔改版 | ⚠️ 不保证 |

## 🔌 SSH 端口转发

把 App 当成轻量 `ssh -L` 客户端用，让只监听在远端机器上的模型服务可以直接用
`http://127.0.0.1:<端口>` 访问，不用再同时开 ConnectBot。

**转发规则挂在 SSH 工作区上** —— 复用该工作区的主机、凭据、主机密钥校验和跳板机。
先建一个 SSH 工作区（远程目录填 `/` 即可），再点工作区详情页工具栏里的网络图标。

- 每条规则映射 `本地端口 → 远端主机:远端端口`，在卡片上开关启停
- 可只绑定本机回环（默认）或所有网卡
- 可选「自动启动」，App 启动时自动重开隧道
- 规则存在工作区的 `ssh_config` JSON 里 —— **不动数据库 schema**
- 前台服务保活，SSH 连接断开时按指数退避自动重连（3 秒 → 30 秒）

## 🔔 通知修复

**「正在生成回复…」常驻通知不消失**

这个 bug 来自官方代码，不是魔改引入的：

- 生成结束时通过 `context.startService()` 发 release 意图，但应用在后台时 Android 8+ 会拒绝后台服务启动
- 该异常被 `runCatching` 静默吞掉，服务里的 `activeGenerations` 登记表永远清不空
- `stopSelf()` 不执行，`setOngoing(true)` 的通知就一直挂在通知栏上

修法是换掉这套跨进程的 intent 往返：

- 新增进程内登记簿 `ChatGenerationTracker`，前台服务的存活由它同步决定
- `acquire` 先登记再拉起服务，失败回滚；`release` 先清登记，再做 best-effort 通知
- `ChatNotificationManager` 启动时清掉无主通知，并订阅登记簿兜底取消
- 顺带修掉 `SshForwardService` 与前台生成通知共用 ID 2002 的撞号问题

## 📜 酒馆脚本宿主（TavernHelper）

在 App 内嵌一个持久化的 Android WebView 脚本宿主，直接运行 TavernHelper 脚本（适配如《卢克之光 V13.0》等脚本），生成时把 LLM 请求交给脚本处理。

- **内嵌持久化 Android WebView 脚本宿主 + 本机无 CORS 双向真流式桥接**：本机 Ktor CIO 环回桥接服务，`/upstream` 走从默认客户端拆出的 `directOkHttpClient`（杜绝拦截器递归），OkHttp 真流式逐块转发并支持取消；复用 RikkaHub 的代理设置、SSH 端口转发与超时设置
- **稳定 origin**：优先绑定固定回环端口 `127.0.0.1:47891`，保持 WebView origin 稳定，持久化脚本的 `localStorage` 配置
- **导入方式**：支持导入 TavernHelper 单对象 JSON、JSON 数组和原始 `.js`；正文存 `filesDir/tavern_scripts`，元信息与总开关存 DataStore —— **零 Room 数据库 schema 改动**（继续与官方 DB v34 备份互通）
- **入口**：**扩展 → 酒馆脚本** 导入与启停；导入后聊天输入框骰子旁出现快捷按钮，一键打开控制面板（顶栏虫形按钮可看 WebView 控制台日志），生成期间结合 `ChatGenerationTracker` 保持后台活跃

## 🤖 Vibe Coding 声明

> [!NOTE]
> **本项目是 vibe coding 的产物** —— 代码主要由 AI 编程智能体
> （DeepSeek Harness 驱动 `deepseek-v4.1-flash`）依据一份方案文档写成，
> 人类负责把握方向并逐步确认。

具体来说：

- **每一处改动都可查。** 工作拆成多个小提交，分别打了 tag（`dice-impl-v1` → `local-v6`），
  放在独立分支上，没有对上游历史做过 force-push。
- **是验证过的，不是只生成过。** 改动通过了 `compileGithubDebugKotlin`、`spotlessCheck`、
  完整的 `assembleGithubDebug` 构建，以及骰子逻辑与 SSH 转发栈的 JVM 单元测试；
  酒馆脚本宿主已通过 `spotlessCheck`、JVM 单元测试（含真实 `V13.0.json` 解析、URL 匹配及本机环回流式/取消测试）与 `assembleGithubDebug` 构建。
  另外补充了 Koin DI 回归单测 `TavernKoinWiringTest`：它只绑定 `AppScope`、刻意不绑定
  `CoroutineScope`（还原真实 `appModule`），实测四处酒馆相关依赖与默认 `OkHttpClient` 都能解析，
  防止启动期再次出现 `NoDefinitionFoundException` 秒退。
  （暂未完成真机/模拟器端到端实测；骰子、数据库迁移、端口转发与通知生命周期已在模拟器上实跑过）。
- **与上游兼容。** 数据库 schema 与 identity hash 和官方 3.3.1 完全一致，备份与安装可以互通。
- **但它仍然是一个 fork，而且 AI 写的代码比手写代码更值得警惕。**
  它没有经过上游作者审阅，可能存在「看起来合理、实际有细微错误」的逻辑，也不提供任何上游支持。
  在拿它处理你在意的数据之前，请先读 diff。

如果你要的是经过审阅、受支持、官方测试过的版本，请使用 [上游 RikkaHub](https://github.com/rikkahub/rikkahub)。

## 💖 赞助商

| 赞助商 | 介绍 |
|:---:|:---|
| <img src="docs/sponsors/sta1n.png" alt="STA1N API" width="50" /><br /><b><a href="https://sta1n.ai">STA1N API🍪</a></b> | 感谢<a href="https://sta1n.ai">STA1N API</a>对本项目的赞助！主营 RP 的站。 |
| <img src="docs/sponsors/api-mart.png" alt="APIMart" width="50" /><br /><b><a href="https://go.apimart.ai/gh-rikkahub">APIMart</a></b> | 感谢 APIMart 赞助了本项目！APIMart 是专注 AI 图片/视频生成的低价 API 平台，GPT-Image-2 低至 $0.006/张，1 美元可出图 160+ 张。图片、视频一套异步 API 通吃，提交任务拿 ID、回调取结果，跑批万张不超时、换模型不改代码。按量付费、无月费，通过<a href="https://go.apimart.ai/gh-rikkahub">此注册链接</a>注册即可开用。 |
| <img src="docs/sponsors/suixiang.jpg" alt="随想AI中转" width="50" /><br /><b><a href="https://sui-xiang.com">随想AI中转</a></b> | 感谢<a href="https://sui-xiang.com">随想AI中转</a>对本项目的赞助！随想AI中转 是一家可靠高效的 API 中继服务提供商，提供 Claude、Codex、Gemini 等的中继服务。注重隐私的中转站·无数据倒卖·无模型掺水，隐私，透明，极速售后。新账户注册每日签到就送 0.5 元测试额度，充值额度 1:1，无需订阅，按量付费。多线路冗余、跨区域容灾、自动故障切换，长链路 SSE 不中断。99.9% 可用性，关键调用从不掉队。 |
| <img src="docs/sponsors/ztest.png" alt="真测 ztest.ai" width="50" /><br /><b><a href="https://ztest.ai">真测 ztest.ai</a></b> | 感谢<a href="https://ztest.ai">真测 ztest.ai</a>对本项目的赞助！真测 ztest.ai 是一个 AI 中转站模型检测平台，检测结果数据全公开，23 项探针覆盖协议、身份、能力、内容完整性、安全性、性能六大维度，交叉印证识别伪造与降级。作为独立第三方验证平台，实时监测 AI 中转站的模型真实性、响应质量与服务可用性。 |
| <img src="docs/sponsors/maru.png" alt="MaruCode" width="50" /><br /><b><a href="https://api.muteki.site/register?aff=Rikkahub&promo=Rikkahub">MaruCode</a></b> | <b><a href="https://api.muteki.site/register?aff=Rikkahub&promo=Rikkahub">MaruCode</a></b> 是一家偶尔做做慈善的小破站 API，自营号池，主要提供 Codex、Claude Code、GPT Image 等主流模型，支持 Websocket 协议，明码标价(Codex 0.25x, CC 1.5x)，透明汇率(1:1)，<a href="https://api.muteki.site/register?aff=Rikkahub&promo=Rikkahub">新用户注册送 2 刀</a>。<a href="https://images-2.muteki.site">生图工作台🖼️</a> |
| <img src="docs/sponsors/naapi.png" alt="钠API" width="50" /><br /><b><a href="https://naapi.cc/register?aff=rikkahub">钠API</a></b> | 感谢<a href="https://naapi.cc/register?aff=rikkahub">钠API</a>对本项目的赞助！钠API（naapi.cc）是 OpenAI 兼容的 LLM 网关，以优惠价格提供 OpenAI、Anthropic、Google 等 300+ 模型访问。一个 base URL 加一个 key 即可接入；多线路冗余、自动故障切换，长链路 SSE 不中断；按量付费、充值额度 1:1，无订阅、无隐藏加价。 |

## ✨ 功能特色

- 🎨 现代化安卓APP设计（Material 3 Expressive / 预测性返回）
- 📦 工作区：基于 proot 的 Linux 智能体环境
- 📱 Phone Use：让 AI 操控手机
- 🎬 媒体生成（图片、视频）
- 🔄 多种类型的供应商支持，自定义 API / URL / 模型（目前支持 OpenAI、Google、Anthropic）
- 🖥️ Web多端访问支持
- 🛠️ MCP 与 Skills 支持
- 📝 Markdown 渲染（支持代码高亮、数学公式、表格、Mermaid）
- 🔍 搜索功能（Exa、Tavily、Zhipu、LinkUp、Brave、Perplexity、..）
- 🧩 Prompt 变量（模型名称、时间等）
- 🤳 二维码导出和导入提供商
- 🤖 智能体自定义
- 🧠 基于文件的记忆
- 📝 AI翻译
- 🌐 自定义HTTP请求头和请求体
- 💌 SillyTavern 角色卡导入

## ✨ 开发

> [!IMPORTANT]
> 本项目不接受 Pull Request（PR）。

本项目使用[Android Studio](https://developer.android.com/studio)开发。

技术栈文档:

- [Kotlin](https://kotlinlang.org/) (开发语言)
- [Koin](https://insert-koin.io/) (依赖注入)
- [Jetpack Compose](https://developer.android.com/jetpack/compose) (UI 框架)
- [DataStore](https://developer.android.com/topic/libraries/architecture/datastore?hl=zh-cn#preferences-datastore) (
  偏好数据存储)
- [Room](https://developer.android.com/training/data-storage/room) (数据库)
- [Coil](https://coil-kt.github.io/coil/) (图片加载)
- [Material 3 Expressive](https://m3.material.io/) (UI 设计)
- [Navigation 3](https://developer.android.com/guide/navigation/navigation-3) (导航)
- [Okhttp](https://square.github.io/okhttp/) (HTTP 客户端)
- [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) (Json序列化)

> [!TIP]
> 你需要在 `app` 文件夹下添加 `google-services.json` 文件才能构建应用。

## 💰 捐赠

* [Ko-fi](https://ko-fi.com/reovodev)
* [爱发电](https://afdian.com/a/reovo)

## ⭐ Star History

如果喜欢这个项目，请给个Star ⭐

<a href="https://www.star-history.com/?type=date&repos=re-ovo%2Frikkahub">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=re-ovo/rikkahub&type=date&theme=dark&legend=top-left&sealed_token=qSytWeq7LkzQQViTjK0MYlvvA_qkfuwjOxOqgbRpLUZZwok5rO6LXhpVL7Mq-q3o89BfKpzE7g66BCy18H6eiqTsD8czD0J-HejLqmHy-npcvCTHu11wZw" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=re-ovo/rikkahub&type=date&legend=top-left&sealed_token=qSytWeq7LkzQQViTjK0MYlvvA_qkfuwjOxOqgbRpLUZZwok5rO6LXhpVL7Mq-q3o89BfKpzE7g66BCy18H6eiqTsD8czD0J-HejLqmHy-npcvCTHu11wZw" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=re-ovo/rikkahub&type=date&legend=top-left&sealed_token=qSytWeq7LkzQQViTjK0MYlvvA_qkfuwjOxOqgbRpLUZZwok5rO6LXhpVL7Mq-q3o89BfKpzE7g66BCy18H6eiqTsD8czD0J-HejLqmHy-npcvCTHu11wZw" />
 </picture>
</a>

## 📄 许可证

本项目基于 [GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0) 开源。
