<div align="center">
  <img src="docs/icon.png" alt="App Icon" width="100" />
  <h1>RikkaHub</h1>

A native Android LLM chat client that supports switching between different providers for
conversations 🤖💬

Click to join our Discord server 👉 [【RikkaHub】](https://discord.gg/9weBqxe5c4)

[简体中文](README_ZH_CN.md) | [繁體中文](README_ZH_TW.md) | English
</div>

<div align="center">
  <img src="docs/img/poster.png" alt="RikkaHub" width="800" />
</div>

> [!IMPORTANT]
> **This is a personal fork of [RikkaHub](https://github.com/rikkahub/rikkahub).**
> It is based on upstream **3.3.1** (`2435dbdf`) and adds a **Dice** feature for conversations,
> **SSH local port forwarding** for workspaces, and a **TavernHelper script host**.
> All upstream download links below still point to the official releases — for this fork, see
> [Download This Fork](#-download-this-fork).
> Upstream does not accept pull requests; this fork is not affiliated with or supported by the upstream project.

## 🍴 About This Fork

| | |
|:---|:---|
| **Base** | RikkaHub `3.3.1` (`2435dbdf`) |
| **Fork** | https://github.com/AsCrovo/rikkahub |
| **Branch** | [`local/dice`](https://github.com/AsCrovo/rikkahub/tree/local/dice) |
| **Release** | [`local-v6`](https://github.com/AsCrovo/rikkahub/releases/tag/local-v6) |
| **License** | AGPL-3.0, inherited from upstream |
| **How it was built** | Vibe coding — see the [Vibe Coding Declaration](#-vibe-coding-declaration) |

## 🚀 Download

🔗 [Download from Website](https://rikka-ai.com/download) (Recommended)

🔗 [Download from Google Play](https://play.google.com/store/apps/details?id=me.rerere.rikkahub)

> [!WARNING]
> There are many forked versions of RikkaHub. Issues with forks are unrelated to RikkaHub, so please use forks with caution to avoid privacy leaks or excessive permission requests.
> **This repository is one of those forks** — please do not report its issues to upstream.

## 🍴 Download This Fork

Grab the APK for this fork from the [**latest release**](https://github.com/AsCrovo/rikkahub/releases/tag/local-v6):

| File | Use for |
|:---|:---|
| `RikkaHub-Local-v6-universal.apk` (61.1 MB) | Any device — safest choice |
| `RikkaHub-Local-v6-arm64-v8a.apk` (58.2 MB) | Most real phones |
| `RikkaHub-Local-v6-x86_64.apk` (58.3 MB) | Emulators (MuMu, LDPlayer, ...) |

Package name is `me.rerere.rikkahub.debug`, so it installs side by side with the official build.
Requires Android 8.0+ (`minSdk 26`).

## 🎲 Dice Feature

Chat with virtual dice directly in the input box — handy for tabletop role-play and similar use cases.

**Stage 1 — Roll dice** (zero database changes)

- A dice button in the input toolbar opens a "Roll dice" dialog
- Roll immediately and insert the resulting number into the input box
- Or insert a `{{dice:1-100}}` placeholder that is **resolved only when the message is sent** (replaced before the message is persisted)
- Accepts `{{dice:min-max}}`, `[dice:min-max]`, the Chinese keyword `骰子`, one-sided forms like `{{dice:6}}` (means 1–6) and `{{dice:-6}}` (means -6–-1)

**Stage 2 — Dice presets** (stored in DataStore, no database change)

- Manage quick presets inside the dialog (defaults: D6 / D20 / D100)
- "Save as preset" stores the current range; "Manage" allows adding, deleting and resetting to defaults
- Presets are global and survive restarts

**Fix — Hardened database migration**

- Fixes a startup crash on devices upgraded from other third-party forks (e.g. `rikkahub-antigravity`):
  `IllegalStateException: Migration didn't properly handle: ConversationEntity`
- Adds `Migration_33_34`, which drops a leftover `ConversationEntity.dice_presets` column and recreates three missing `media_creation_*` tables
- Upgrading from official 3.3.0 or 3.3.1 is **unaffected**

### Backward compatibility

This build uses database version **v34**, identical to official 3.3.1 (same schema identity hash).

| Operation | Result |
|:---|:---|
| Install any local build of this fork over another, then import a backup | ✅ Works |
| Upgrade from a third-party fork to this build | ✅ Works |
| Downgrade from this build to a third-party fork | ⚠️ Not supported |

## 🔌 SSH Port Forwarding

Turns the app into a lightweight `ssh -L` client, so a model provider that only listens on a
remote machine can be reached as `http://127.0.0.1:<port>` without running ConnectBot alongside.

**Rules live on an SSH workspace** — they reuse that workspace's host, credentials, host-key
verification and jump host. Create an SSH workspace first (remote directory can just be `/`),
then tap the network icon in the workspace detail toolbar.

- Each rule maps `local port → remote host:remote port`; toggle it on the rule card
- Bind to loopback only (default) or to all interfaces
- Optional auto-start reopens the tunnel when the app launches
- Rules are stored inside the workspace's `ssh_config` JSON — **no database schema change**
- A foreground service keeps tunnels alive in the background, with exponential-backoff
  auto-reconnect (3 s → 30 s) when the SSH connection drops

## 🔔 Notification Fix

**The "generating reply…" ongoing notification never went away**

That bug comes from the upstream code, not from this fork:

- When a generation finished it sent the release intent through `context.startService()`, but
  Android 8+ rejects starting a background service while the app is in the background
- The exception was swallowed silently by `runCatching`, so the service's `activeGenerations`
  registry was never emptied
- `stopSelf()` never ran, and the `setOngoing(true)` notification stayed pinned to the shade

The fix replaces that cross-process intent round-trip:

- A new in-process registry, `ChatGenerationTracker`, is now the single source of truth for
  whether the foreground service should be alive
- `acquire` registers first and then starts the service, rolling back on failure; `release`
  clears the registry first and then does a best-effort service kick
- `ChatNotificationManager` clears orphaned notifications at startup and subscribes to the
  registry as a safety net
- Also fixes a notification-ID collision between `SshForwardService` and the foreground
  generation notification (both used 2002)

## 📜 TavernHelper Script Host

An embedded, persistent Android WebView script host that runs TavernHelper scripts (e.g. 《卢克之光 V13.0》)
directly inside the app, routing outgoing LLM generation requests through the scripts.

- **Embedded persistent Android WebView host + local CORS-free, truly streaming bridge**: a local Ktor CIO
  loopback bridge whose `/upstream` uses a separate `directOkHttpClient` (split out of the default client to
  prevent interceptor recursion); OkHttp streams upstream bytes chunk by chunk with cancellation, reusing
  RikkaHub's proxy settings, SSH port forwarding and timeout settings
- **Stable origin**: prefers the fixed loopback port `127.0.0.1:47891`, keeping the WebView origin stable so
  the scripts' `localStorage` configuration persists
- **Import formats**: TavernHelper single-object JSON, JSON arrays and raw `.js`; script bodies live in
  `filesDir/tavern_scripts`, metadata and the global switch live in DataStore — **zero Room database schema
  changes** (backups stay interchangeable with official DB v34)
- **Entry points**: **Extensions → Tavern Scripts** to import and toggle scripts; once imported, a shortcut
  button appears next to the dice button in the chat input bar to open the control panel (the bug icon in the
  top bar shows WebView console logs); during generation it hooks `ChatGenerationTracker` to stay alive in
  the background

## 🤖 Vibe Coding Declaration

> [!NOTE]
> **This fork was produced by vibe coding** — it was largely written by an AI coding agent
> (DeepSeek Harness driving `deepseek-v4.1-flash`) from a design document, with a human steering
> direction and approving each step.

What that means in practice:

- **Every change is inspectable.** Work is split into small commits, each tagged
  (`dice-impl-v1` → `local-v6`), on a dedicated branch. Nothing was force-pushed over upstream history.
- **It was verified, not merely generated.** Changes passed `compileGithubDebugKotlin`,
  `spotlessCheck`, the full `assembleGithubDebug` build, and JVM unit tests for the dice logic
  and the SSH forwarding stack. The TavernHelper script host passed `spotlessCheck`, JVM unit tests
  (including parsing the real `V13.0.json`, URL matching, and loopback streaming/cancellation tests) and
  the `assembleGithubDebug` build. A Koin DI regression test (`TavernKoinWiringTest`) was added on top:
  it binds only `AppScope` and deliberately leaves `CoroutineScope` unbound (mirroring the real
  `appModule`), then asserts that the tavern dependencies and the default `OkHttpClient` all resolve,
  so a startup `NoDefinitionFoundException` cannot come back unnoticed (end-to-end testing on a
  device/emulator is not done yet; the dice, database migration, port forwarding and notification
  lifecycle were exercised on a real Android 12 emulator (MuMu) and on a physical device).
- **It is upstream-compatible.** The database schema and identity hash are byte-identical to
  official 3.3.1, so backups and installs interoperate.
- **It is still a fork, and AI-written code deserves more scrutiny than hand-written code.**
  It has not been reviewed by the upstream authors, may contain logic that looks plausible but is
  subtly wrong, and receives no upstream support. Read the diff before trusting it with data you
  care about.

If you want the reviewed, supported, officially tested version of the app, use
[upstream RikkaHub](https://github.com/rikkahub/rikkahub) instead.

## 💖 Sponsors

| Sponsor | Description |
|:---:|:---|
| <img src="docs/sponsors/sta1n.png" alt="STA1N API" width="50" /><br /><b><a href="https://sta1n.ai">STA1N API🍪</a></b> | 感谢<a href="https://sta1n.ai">STA1N API</a>对本项目的赞助！STA1N API 是一家专注于 RP（角色扮演）的 API 提供商。 |
| <img src="docs/sponsors/api-mart.png" alt="APIMart" width="50" /><br /><b><a href="https://go.apimart.ai/gh-rikkahub">APIMart</a></b> | Thanks to APIMart for sponsoring this project! APIMart is a low-cost API platform for AI image & video generation — GPT-Image-2 from $0.006/image, 160+ images per dollar. One async API covers both image and video: submit a task, get an ID, fetch results via polling or callback. Batch tens of thousands of images without timeouts, switch models without changing code. Pay-as-you-go with no monthly fee — <a href="https://go.apimart.ai/gh-rikkahub">sign up here</a> to get started. |
| <img src="docs/sponsors/suixiang.jpg" alt="随想AI中转" width="50" /><br /><b><a href="https://sui-xiang.com">随想AI中转</a></b> | 感谢<a href="https://sui-xiang.com">随想AI中转</a>对本项目的赞助！随想AI中转 是一家可靠高效的 API 中继服务提供商，提供 Claude、Codex、Gemini 等的中继服务。注重隐私的中转站·无数据倒卖·无模型掺水，隐私，透明，极速售后。新账户注册每日签到就送 0.5 元测试额度，充值额度 1:1，无需订阅，按量付费。多线路冗余、跨区域容灾、自动故障切换，长链路 SSE 不中断。99.9% 可用性，关键调用从不掉队。 |
| <img src="docs/sponsors/ztest.png" alt="真测 ztest.ai" width="50" /><br /><b><a href="https://ztest.ai">真测 ztest.ai</a></b> | 感谢<a href="https://ztest.ai">真测 ztest.ai</a>对本项目的赞助！真测 ztest.ai 是一个 AI 中转站模型检测平台，检测结果数据全公开，23 项探针覆盖协议、身份、能力、内容完整性、安全性、性能六大维度，交叉印证识别伪造与降级。作为独立第三方验证平台，实时监测 AI 中转站的模型真实性、响应质量与服务可用性。 |
| <img src="docs/sponsors/maru.png" alt="MaruCode" width="50" /><br /><b><a href="https://api.muteki.site/register?aff=Rikkahub&promo=Rikkahub">MaruCode</a></b> | <b><a href="https://api.muteki.site/register?aff=Rikkahub&promo=Rikkahub">MaruCode</a></b> 是一家偶尔做做慈善的小破站 API，自营号池，主要提供 Codex、Claude Code、GPT Image 等主流模型，支持 Websocket 协议，明码标价(Codex 0.25x, CC 1.5x)，透明汇率(1:1)，<a href="https://api.muteki.site/register?aff=Rikkahub&promo=Rikkahub">新用户注册送 2 刀</a>。<a href="https://images-2.muteki.site">生图工作台🖼️</a> |
| <img src="docs/sponsors/naapi.png" alt="NaAPI 钠API" width="50" /><br /><b><a href="https://naapi.cc/register?aff=rikkahub">NaAPI 钠API</a></b> | 感谢<a href="https://naapi.cc/register?aff=rikkahub">NaAPI</a>（naapi.cc）对本项目的赞助！NaAPI 是一个兼容 OpenAI 的 LLM 网关，以优惠价格稳定提供 OpenAI、Anthropic、Google 等厂商的 300+ 款模型。只需一个 Base URL 和一个 Key 即可接入；多线路冗余、自动故障切换，长链路 SSE 不中断；严格按量付费，充值 1:1，无需订阅，无隐藏加价。 |

## ✨ Features

- 🎨 Material 3 Expressive design
- 📦 Workspace: a proot-based Linux agent environment
- 📱 Phone Use: let the AI operate your phone
- 🎬 Media generation (image and video)
- 🔄 Multiple AI Provider Support: custom API / URL / models (all OpenAI, Google, Anthropic compatible api)
- 🖥️ Web access for multi-platform use
- 🛠️ MCP and Skills support
- 📝 Markdown Rendering (with code highlighting, Latex formulas, tables, Mermaid)
- 🔍 Search capabilities (Exa, Tavily, Zhipu, LinkUp, Brave, Perplexity, etc.)
- 🧩 Prompt variables (model name, time, etc.)
- 🤳 QR code export and import for providers
- 🤖 Agent customization
- 🧠 File-based memory
- 📝 AI Translation
- 🌐 Custom HTTP request headers and request bodies
- 💌 Silly Tavern character card import

## ✨ Development

> [!IMPORTANT]
> This project does not accept pull requests (PRs).

This project is developed using [Android Studio](https://developer.android.com/studio).

Technology stack documentation:

- [Kotlin](https://kotlinlang.org/) (Development language)
- [Koin](https://insert-koin.io/) (Dependency Injection)
- [Jetpack Compose](https://developer.android.com/jetpack/compose) (UI framework)
- [DataStore](https://developer.android.com/topic/libraries/architecture/datastore) (Preference data
  storage)
- [Room](https://developer.android.com/training/data-storage/room) (Database)
- [Coil](https://coil-kt.github.io/coil/) (Image loading)
- [Material 3 Expressive](https://m3.material.io/) (UI design)
- [Navigation 3](https://developer.android.com/guide/navigation/navigation-3) (Navigation)
- [Okhttp](https://square.github.io/okhttp/) (HTTP client)
- [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) (JSON serialization)

> [!TIP]
> You need a `google-services.json` file at `app` folder to build the app.

## 💰 Donate

* [Ko-fi](https://ko-fi.com/reovodev)
* [爱发电](https://afdian.com/a/reovo)

## ⭐ Star History

If you like this project, please give it a star ⭐

<a href="https://www.star-history.com/?type=date&repos=re-ovo%2Frikkahub">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=re-ovo/rikkahub&type=date&theme=dark&legend=top-left&sealed_token=qSytWeq7LkzQQViTjK0MYlvvA_qkfuwjOxOqgbRpLUZZwok5rO6LXhpVL7Mq-q3o89BfKpzE7g66BCy18H6eiqTsD8czD0J-HejLqmHy-npcvCTHu11wZw" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=re-ovo/rikkahub&type=date&legend=top-left&sealed_token=qSytWeq7LkzQQViTjK0MYlvvA_qkfuwjOxOqgbRpLUZZwok5rO6LXhpVL7Mq-q3o89BfKpzE7g66BCy18H6eiqTsD8czD0J-HejLqmHy-npcvCTHu11wZw" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=re-ovo/rikkahub&type=date&legend=top-left&sealed_token=qSytWeq7LkzQQViTjK0MYlvvA_qkfuwjOxOqgbRpLUZZwok5rO6LXhpVL7Mq-q3o89BfKpzE7g66BCy18H6eiqTsD8czD0J-HejLqmHy-npcvCTHu11wZw" />
 </picture>
</a>

## 📄 License

This project is licensed under the [GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0).
