<div align="center">
  <img src="docs/icon.png" alt="App 圖標" width="100" />
  <h1>RikkaHub</h1>

一個原生Android LLM 聊天客戶端，支持切換不同的供應商進行聊天 🤖💬

點擊加入我們的Discord伺服器 👉 [【RikkaHub】](https://discord.gg/9weBqxe5c4)

[English](README.md) | 繁體中文 | [简体中文](README_ZH_CN.md)

</div>

<div align="center">
  <img src="docs/img/poster.png" alt="RikkaHub" width="800" />
</div>

> [!IMPORTANT]
> **這是 [RikkaHub](https://github.com/rikkahub/rikkahub) 的個人 fork（魔改版）。**
> 基於上游 **3.3.1**（`2435dbdf`），額外實作了對話「擲骰子」功能、SSH 本機連接埠轉送與酒館腳本宿主（TavernHelper）。
> 下方的官方下載連結仍然指向官方發布，本 fork 的下載見 [下載本 fork](#-下載本-fork)。
> 上游不接受 Pull Request，本 fork 與上游專案沒有隸屬關係，也不受其支援。

## 🍴 關於本 fork

| | |
|:---|:---|
| **基線** | RikkaHub `3.3.1`（`2435dbdf`） |
| **儲存庫** | https://github.com/AsCrovo/rikkahub |
| **分支** | [`local/dice`](https://github.com/AsCrovo/rikkahub/tree/local/dice) |
| **發布** | [`local-v6`](https://github.com/AsCrovo/rikkahub/releases/tag/local-v6) |
| **授權** | AGPL-3.0，繼承自上游 |
| **實作方式** | Vibe coding —— 見 [Vibe Coding 聲明](#-vibe-coding-聲明) |

## 🚀 下載

🔗 [前往官網下載](https://rikka-ai.com/download)（推薦，官方版）

🔗 [前往 Google Play 下載](https://play.google.com/store/apps/details?id=me.rerere.rikkahub)（官方版）

> [!WARNING]
> RikkaHub 存在許多 fork 版本，fork 版本出現問題與 RikkaHub 無關，請謹慎使用 fork 版本，避免隱私洩露或者過度索要權限問題。
> **本儲存庫正是其中一個 fork**，請不要將本 fork 的問題回報給上游。

## 🍴 下載本 fork

到 [**最新 Release**](https://github.com/AsCrovo/rikkahub/releases/tag/local-v6) 下載 APK：

| 檔案 | 適用場景 |
|:---|:---|
| `RikkaHub-Local-v6-universal.apk`（61.1 MB） | 通用包，任何裝置都能裝，最保險 |
| `RikkaHub-Local-v6-arm64-v8a.apk`（58.2 MB） | 絕大多數真機 |
| `RikkaHub-Local-v6-x86_64.apk`（58.3 MB） | 模擬器（MuMu、雷電等） |

套件名為 `me.rerere.rikkahub.debug`，可以與官方版共存。需要 Android 8.0+（`minSdk 26`）。

## 🎲 骰子功能

在輸入框中直接擲骰子，適合跑團、角色扮演等場景。

**一期 —— 擲骰子**（零資料庫改動）

- 輸入框工具列新增骰子按鈕，點擊彈出「擲骰子」對話框
- 可以立即投擲，把結果數字插入輸入框
- 也可以插入 `{{dice:1-100}}` 佔位符，**發送時才兌現**成隨機數（訊息落庫前替換）
- 支援 `{{dice:min-max}}`、`[dice:min-max]`、中文關鍵字「骰子」，以及 `{{dice:6}}`（等價 1~6）、`{{dice:-6}}`（等價 -6~-1）

**二期 —— 骰子預設**（存在 DataStore，不動資料庫）

- 對話框內可管理快捷預設（預設 D6 / D20 / D100）
- 「存為預設」儲存目前區間；「管理」裡可以新增、刪除、恢復預設
- 預設全域共用，重新啟動後保留

**修復 —— 資料庫遷移強化**

- 修掉從其他第三方魔改版（如 `rikkahub-antigravity`）升級過來的裝置啟動崩潰：
  `IllegalStateException: Migration didn't properly handle: ConversationEntity`
- 新增 `Migration_33_34`：清理殘留的 `ConversationEntity.dice_presets` 欄位，並補齊第三方版缺少的三張 `media_creation_*` 表
- 從官方 3.3.0 / 3.3.1 升級**不受影響**

### 備份相容性

本版資料庫版本為 **v34**，與官方 3.3.1 完全一致（schema identity hash 相同）。

| 操作 | 結果 |
|:---|:---|
| 本 fork 的本機版之間互相覆蓋安裝，再匯入備份 | ✅ 正常 |
| 從第三方魔改版升級到本版 | ✅ 正常 |
| 從本版降級到第三方魔改版 | ⚠️ 不保證 |

## 🔌 SSH 連接埠轉送

把 App 當成輕量 `ssh -L` 用戶端用，讓只監聽在遠端機器上的模型服務可以直接用
`http://127.0.0.1:<連接埠>` 存取，不用再同時開 ConnectBot。

**轉送規則掛在 SSH 工作區上** —— 複用該工作區的主機、憑證、主機金鑰驗證和跳板機。
先建一個 SSH 工作區（遠端目錄填 `/` 即可），再點工作區詳情頁工具列裡的網路圖示。

- 每條規則對應 `本機連接埠 → 遠端主機:遠端連接埠`，在卡片上開關啟停
- 可只綁定本機回環（預設）或所有網路卡
- 可選「自動啟動」，App 啟動時自動重開通道
- 規則存在工作區的 `ssh_config` JSON 裡 —— **不動資料庫 schema**
- 前景服務保持運作，SSH 連線中斷時按指數退避自動重連（3 秒 → 30 秒）

## 🔔 通知修復

**「正在產生回覆…」常駐通知不消失**

這個 bug 來自官方程式碼，不是魔改引入的：

- 產生結束時透過 `context.startService()` 送出 release 意圖，但應用程式在背景時
  Android 8+ 會拒絕啟動背景服務
- 該例外被 `runCatching` 靜默吞掉，服務裡的 `activeGenerations` 登記表永遠清不空
- `stopSelf()` 不執行，`setOngoing(true)` 的通知就一直掛在通知列上

修法是換掉這套跨行程的 intent 往返：

- 新增行程內登記簿 `ChatGenerationTracker`，前景服務的存活由它同步決定
- `acquire` 先登記再拉起服務，失敗回滾；`release` 先清登記，再做 best-effort 通知
- `ChatNotificationManager` 啟動時清掉無主通知，並訂閱登記簿兜底取消
- 順帶修掉 `SshForwardService` 與前景產生通知共用 ID 2002 的撞號問題

## 📜 酒館腳本宿主（TavernHelper）

在 App 內嵌一個持久化的 Android WebView 腳本宿主，直接執行 TavernHelper 腳本（適配如《盧克之光 V13.0》等腳本），產生時把 LLM 請求交給腳本處理。

- **內嵌持久化 Android WebView 腳本宿主 + 本機無 CORS 雙向真流式橋接**：本機 Ktor CIO 環回橋接服務，`/upstream` 走從預設用戶端拆出的 `directOkHttpClient`（杜絕攔截器遞迴），OkHttp 真流式逐塊轉送並支援取消；複用 RikkaHub 的代理設定、SSH 連接埠轉送與逾時設定
- **穩定 origin**：優先綁定固定回環連接埠 `127.0.0.1:47891`，保持 WebView origin 穩定，持久化腳本的 `localStorage` 設定
- **匯入方式**：支援匯入 TavernHelper 單物件 JSON、JSON 陣列和原始 `.js`；正文存 `filesDir/tavern_scripts`，元資訊與總開關存 DataStore —— **零 Room 資料庫 schema 改動**（繼續與官方 DB v34 備份互通）
- **入口**：**擴充功能 → 酒館腳本** 匯入與啟停；匯入後聊天輸入框骰子旁出現快捷按鈕，一鍵開啟控制面板（頂列蟲形按鈕可看 WebView 主控台日誌），產生期間結合 `ChatGenerationTracker` 保持背景活躍

## 🤖 Vibe Coding 聲明

> [!NOTE]
> **本專案是 vibe coding 的產物** —— 程式碼主要由 AI 程式設計智能體
> （DeepSeek Harness 驅動 `deepseek-v4.1-flash`）依據一份方案文件寫成，
> 人類負責掌握方向並逐步確認。

具體來說：

- **每一處改動都可查。** 工作拆成多個小提交，分別打了 tag（`dice-impl-v1` → `local-v6`），
  放在獨立分支上，沒有對上游歷史做過 force-push。
- **是驗證過的，不是只生成過。** 改動通過了 `compileGithubDebugKotlin`、`spotlessCheck`、
  完整的 `assembleGithubDebug` 建置，以及骰子邏輯與 SSH 轉送堆疊的 JVM 單元測試；
  酒館腳本宿主已通過 `spotlessCheck`、JVM 單元測試（含真實 `V13.0.json` 解析、URL 比對及本機環回流式/取消測試）與 `assembleGithubDebug` 建置。
  另外補充了 Koin DI 回歸單測 `TavernKoinWiringTest`：它只綁定 `AppScope`、刻意不綁定
  `CoroutineScope`（還原真實 `appModule`），實測四處酒館相關依賴與預設 `OkHttpClient` 都能解析，
  防止啟動期再次出現 `NoDefinitionFoundException` 秒退。
  （暫未完成真機/模擬器端到端實測；骰子、資料庫遷移、連接埠轉送與通知生命週期已在模擬器上實跑過）。
- **與上游相容。** 資料庫 schema 與 identity hash 和官方 3.3.1 完全一致，備份與安裝可以互通。
- **但它仍然是一個 fork，而且 AI 寫的程式碼比手寫程式碼更值得警惕。**
  它沒有經過上游作者審閱，可能存在「看起來合理、實際有細微錯誤」的邏輯，也不提供任何上游支援。
  在拿它處理你在意的資料之前，請先讀 diff。

如果你要的是經過審閱、受支援、官方測試過的版本，請使用 [上游 RikkaHub](https://github.com/rikkahub/rikkahub)。

## 💖 贊助商

| 贊助商 | 介紹 |
|:---:|:---|
| <img src="docs/sponsors/sta1n.png" alt="STA1N API" width="50" /><br /><b><a href="https://sta1n.ai">STA1N API🍪</a></b> | 感謝<a href="https://sta1n.ai">STA1N API</a>對本項目的贊助！主營 RP 的站。 |
| <img src="docs/sponsors/api-mart.png" alt="APIMart" width="50" /><br /><b><a href="https://go.apimart.ai/gh-rikkahub">APIMart</a></b> | 感謝 APIMart 贊助了本專案！APIMart 是專注 AI 圖片/影片生成的低價 API 平台，GPT-Image-2 低至 $0.006/張，1 美元可出圖 160+ 張。圖片、影片一套非同步 API 通吃，提交任務拿 ID、回呼取結果，批次生成萬張不逾時、換模型不改程式碼。按量付費、無月費，透過<a href="https://go.apimart.ai/gh-rikkahub">此註冊連結</a>註冊即可開始使用。 |
| <img src="docs/sponsors/suixiang.jpg" alt="隨想AI網關" width="50" /><br /><b>隨想AI網關</b> | 感謝隨想AI網關對本項目的贊助！隨想AI網關 是一家可靠高效的 API 中繼服務提供商，提供 Claude、Codex、Gemini 等的中繼服務。注重隱私的中轉站·無數據倒賣·無模型摻水，隱私，透明，極速售後。新帳戶註冊每日簽到就送 0.5 元測試額度，儲值額度 1:1，無需訂閱，按量付費。多線路冗餘、跨區域容災、自動故障切換，長鏈路 SSE 不中斷。99.9% 可用性，關鍵呼叫從不掉隊。 |
| <img src="docs/sponsors/maru.png" alt="MaruCode" width="50" /><br /><b><a href="https://api.muteki.site/register?aff=Rikkahub&promo=Rikkahub">MaruCode</a></b> | <b><a href="https://api.muteki.site/register?aff=Rikkahub&promo=Rikkahub">MaruCode</a></b> 是一家偶爾做做慈善的小破站 API，自營號池，主要提供 Codex、Claude Code、GPT Image 等主流模型，支援 Websocket 協定，明碼標價(Codex 0.25x, CC 1.5x)，透明匯率(1:1)，<a href="https://api.muteki.site/register?aff=Rikkahub&promo=Rikkahub">新用戶註冊送 2 刀</a>。<a href="https://images-2.muteki.site">生图工作台🖼️</a> |
| <img src="docs/sponsors/naapi.png" alt="鈉API" width="50" /><br /><b><a href="https://naapi.cc/register?aff=rikkahub">鈉API</a></b> | 感謝<a href="https://naapi.cc/register?aff=rikkahub">鈉API</a>對本項目的贊助！鈉API（naapi.cc）是 OpenAI 相容的 LLM 閘道，以優惠價格提供 OpenAI、Anthropic、Google 等 300+ 模型存取。一個 base URL 加一個 key 即可接入；多線路冗餘、自動故障切換，長鏈路 SSE 不中斷；按量付費、儲值額度 1:1，無訂閱、無隱藏加價。 |

## ✨ 功能特色

- 🎨 現代化安卓APP設計（Material 3 Expressive / 預測性返回）
- 📦 工作區：基於 proot 的 Linux 智能體環境
- 📱 Phone Use：讓 AI 操控手機
- 🎬 媒體生成（圖片、影片）
- 🔄 多種類型的供應商支持，自定義 API / URL / 模型（目前支持 OpenAI、Google、Anthropic）
- 🖥️ Web多端訪問支持
- 🛠️ MCP 與 Skills 支持
- 📝 Markdown 渲染（支持代碼高亮、數學公式、表格、Mermaid）
- 🔍 搜尋功能（Exa、Tavily、Zhipu、LinkUp、Brave、Perplexity、..）
- 🧩 Prompt 變量（模型名稱、時間等）
- 🤳 二維碼導出和導入提供商
- 🤖 智能體自定義
- 🧠 基於檔案的記憶
- 📝 AI翻譯
- 🌐 自定義HTTP請求頭和請求體
- 💌 SillyTavern 角色卡匯入

## ✨ 開發

> [!IMPORTANT]
> 本項目不接受 Pull Request（PR）。

本項目使用[Android Studio](https://developer.android.com/studio)開發。

技術棧文檔:

- [Kotlin](https://kotlinlang.org/) (開發語言)
- [Koin](https://insert-koin.io/) (依賴注入)
- [Jetpack Compose](https://developer.android.com/jetpack/compose) (UI 框架)
- [DataStore](https://developer.android.com/topic/libraries/architecture/datastore?hl=zh-cn#preferences-datastore) (
  偏好數據存儲)
- [Room](https://developer.android.com/training/data-storage/room) (數據庫)
- [Coil](https://coil-kt.github.io/coil/) (圖片加載)
- [Material 3 Expressive](https://m3.material.io/) (UI 設計)
- [Navigation 3](https://developer.android.com/guide/navigation/navigation-3) (導航)
- [Okhttp](https://square.github.io/okhttp/) (HTTP 客戶端)
- [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) (Json序列化)

> [!TIP]
> 你需要在 `app` 資料夾下添加 `google-services.json` 檔案才能構建應用。

## 💰 捐贈

* [Ko-fi](https://ko-fi.com/reovodev)
* [愛發電](https://afdian.com/a/reovo)

## ⭐ Star History

如果喜歡這個項目，請給個Star ⭐

<a href="https://www.star-history.com/?type=date&repos=re-ovo%2Frikkahub">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=re-ovo/rikkahub&type=date&theme=dark&legend=top-left&sealed_token=qSytWeq7LkzQQViTjK0MYlvvA_qkfuwjOxOqgbRpLUZZwok5rO6LXhpVL7Mq-q3o89BfKpzE7g66BCy18H6eiqTsD8czD0J-HejLqmHy-npcvCTHu11wZw" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=re-ovo/rikkahub&type=date&legend=top-left&sealed_token=qSytWeq7LkzQQViTjK0MYlvvA_qkfuwjOxOqgbRpLUZZwok5rO6LXhpVL7Mq-q3o89BfKpzE7g66BCy18H6eiqTsD8czD0J-HejLqmHy-npcvCTHu11wZw" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=re-ovo/rikkahub&type=date&legend=top-left&sealed_token=qSytWeq7LkzQQViTjK0MYlvvA_qkfuwjOxOqgbRpLUZZwok5rO6LXhpVL7Mq-q3o89BfKpzE7g66BCy18H6eiqTsD8czD0J-HejLqmHy-npcvCTHu11wZw" />
 </picture>
</a>

## 📄 許可證

本項目基於 [GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0) 開源。
