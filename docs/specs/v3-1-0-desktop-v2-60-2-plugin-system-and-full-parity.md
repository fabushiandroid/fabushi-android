# Fabushi Android v3.1.0 — Desktop v2.60.2 Plugin System, Bot App Entries & Full Parity Specification

Status: active
Owner: Fabushi Android Architecture & Engineering
Last updated: 2026-12-13
Related issue/task/PR: v3.1.0 Desktop v2.60.2 Plugin System & Full Mobile Alignment (Upstream Desktop Anchor: `bhrumom/gpui-fabushi@938bb75b`, v2.60.2)
Version Target: `v3.1.0` (`versionCode = 30100`)
Builds on: `docs/specs/v3-0-0-single-kernel-unification-and-mobile-overhaul.md` (retains `docs/specs/global-dandelion-miniapp-contract.md` `AND-GD-01..05` in full)

---

## 1. Context / problem

Fabushi Android `v3.0.0` (`7b65b19`) successfully unified around Desktop's 10-crate single kernel anchored at `bhrumom/gpui-fabushi@4af5cec6` (`v2.27.0`), eliminated the parallel Mika app stack into `:phone-control`, and slimmed Kotlin `:app` to ~14.7k LOC.

However, Desktop `bhrumom/gpui-fabushi` has since evolved across **33+ releases** to **`v2.60.2` (`938bb75b`)**, introducing major architectural and product upgrades that Android `v3.0.0` has not yet aligned with — plus concrete mobile regressions reported directly by the user:

1. **Desktop plugins cannot run on Android**:
   - Desktop unified standard `.zip` / `.tar.gz` / `.tgz` / `.tar` / `.fapp` plugin archives (`v2.47.0`), source protection & ES256 offline entitlements (`v2.49.0`), zero-token `fabushi.automation/v1` plugin scripts & UI synthesis (`v2.52.0`), Codex-style Plugins Hub + Settings → Plugins/Apps/Assistants/MCP/Skills 5-tab lifecycle manager (`v2.56.0`), interactive 3D/game/animation plugin standard (`fabushi.app/v1` `interactive` + `tour` + offline Three.js r180 + 27 `examples/jsm` addons + `LocalSceneRuntimeServer` loopback serving + Auto-Tour & seamless interactive takeover, `v2.59.0`), and default-on lock-screen keep-awake + sleep-resilient mini-app RPC recovery (`v2.60.2`).
   - Android `v3.0.0` does **not** vendor `fabushi_harness`, `fabushi_miniapp`, `browser-policy`, or `fabushi_ui_specs`; exposes **zero** `fapp.*` / `plugins.*` / `miniapps.*` / `scenes.*` RPCs in `mahayana_android_host`; and leaves `MiniAppWebMcpSurface.kt` completely unwired (0 call sites in `:app`).
2. **Global Fabushi Bot (`全球法布施` / `@fabushi_bot`) and other app-bound bots have NO "打开应用" (Open App) entry point on mobile**:
   - Root causes verified in code:
     1. `chats.rs:96-103` calls `http_client.get_chats()` (`ChatSummary`), which omits `peer_user_id`, `peer_username`, `has_mini_app`, `menu_button_*`, and `is_pinned`/`is_archived`, so `ChatsViewModel.activeBot` evaluates to `null` on real server chats.
     2. `KernelParsers.parseBot` ignores `BotRegistryEntry` (`menu_button_type`, `menu_button_text`, `menu_button_url`, `has_main_app`, `main_app_short_name`, `commands`, `agent_id`), `FabushiBotSummaryDto` (`companion_chat_id`, `avatar_shape`, `avatar_color`, `memory_entries_count`, `skills_count`, `execution_state`), and `BotPublicProfileDto` (`{ bot, main_app, apps, existing_chat_id }`).
     3. `BotSummary.miniAppUrl` is dead code with zero UI consumers.
     4. `ChatsListScreen`, `ChatDetailScreen`, `ChatComposer`, and the Bot Info Sheet have zero "打开应用" / Bot Menu Button entry points and hardcoded `/` slash commands.
     5. `KernelParsers.parseMessage` misses Rust serde's canonical `reply_markup.data.inline_keyboard`, `InlineButton` lacks `web_app` / `switch_inline_query` / `copy_text`, and `ChatDetailScreen` ignores `url` / `web_app` button taps.
     6. Official flagship `com.fabushi.global-dharma` v1.6.5 (`fabushi_miniapp`) is not bundled/auto-seeded on Android, so offline fallback and direct flagship launch fail.
3. **Key Desktop `v2.28.0` → `v2.60.2` changes & Android `v3.0.0` runtime bugs remain unaligned**:
   - Missing Desktop `v2.59.0` fixed #2 navigation entry **"刷一刷" (Swipe Feed)** for zero-gate live 3D/game/UI plugin playback.
   - Missing Desktop `v2.56.0` **Codex-style Plugins Hub (`插件`)** and **Settings → 集成 → 插件 (5-tab manager)** (while keeping mobile Scheduled Tasks/Automations accessible under Settings & Bot Inspector).
   - Missing Desktop `v2.32.0` **Guest-first main entry** (cold start without mandatory login wall; on-demand auth modal when triggering cloud actions).
   - Missing Desktop `v2.48.0` per-Bot **`SOUL.md` & `MEMORY.md`** Markdown editor, Skills/Toolsets management, and `v2.57.0` **two-level Assistant Activity UI** (date-grouped summarized topics → click-through progress timeline) + `v2.28.5` inline live tool approval cards.
   - Missing Desktop `v2.60.2` default-on **lock-screen keep-awake** (`keepAwakeWhenLocked = true`) + sleep-resilient mini-app RPC recovery.
   - Missing Desktop `v2.45.0` AI Moderation report flow, `v2.46.1` SQLite chat/side-chat durability fixes, `v2.52.1` clean context-aware composer `+` menu, and verified Android `v3.0.0` bugs (side-chat messages cleared & Hermes reply dropped; `messages.list` `before_id` ignored; `chats.markRead` never sent to server; account switch failing to re-hydrate ViewModels; `marketplace.catalog` dropping `agents`/`skills`; `NativeVoiceRecorder` unwired; `fabushi://` deep links unhandled).

## 2. Goal

Deliver **`Fabushi Android v3.1.0` (`versionCode = 30100`)** achieving comprehensive, direct-code-reuse parity with **`bhrumom/gpui-fabushi@938bb75b` (`v2.60.2`)**:

1. **Maximum Direct Rust & Kotlin Reuse from Desktop (`单一内核 + 原生插件内核`)**:
   - Upgrade Desktop's 10-crate single-kernel closure from `v2.27.0` (`4af5cec6`) to **`v2.60.2` (`938bb75b`)**.
   - Directly vendor and compile on Android NDK (100% pure Rust, zero `aws-lc-sys`, zero C++/CEF/xcap/enigo):
     - `crates/fabushi_harness` (Desktop's canonical plugin kernel: `FabushiMobileAppCore`, `FabushiAppInstaller` A/B slots + Ed25519/SHA-256/SAST/Permission-Diff/Circuit-Breaker, unified `.zip`/`.tar.gz`/`.tgz`/`.tar`/`.fapp` archive ingest, `HostBridgeDispatcher` 35-method `fabushi.host.v1` + `net.udp*` + zero-JIT `wasmi`, `FabushiEntitlementStore` ES256, `InstalledAppSourceGuard`, `LocalSceneRuntimeServer` + `fapp_serve` + offline Three.js r180 + 27 addons + `tour_bridge`, `FABUSHI_WEBMCP_BRIDGE_JS` v3, `BotActivityStore`/`BotActivityTopicRecord`, `FabushiSkillsManager`)
     - `crates/fabushi_miniapp` (`default = ["fapp"]`, server OFF — official flagship `全球法布施 / 禅房` `com.fabushi.global-dharma` v1.6.5 deterministic Ed25519-signed `.fapp` bundle with v2.60.2 sleep-resilient `hosted_bundle.html`, `fabushi_miniapp.wasm`, 250-country `geoip_targets.csv`)
     - `crates/browser-policy`, `crates/bot-browser` (pure-Rust dependency of `fabushi_harness`, keyring gated on Android, `rustls` ring-only), and `crates/fabushi_ui_specs` (Layer-0 `contracts::activity` formatting).
   - Reuse Desktop's `sdk/mobile/android/.../FabushiDeclarativeUi.kt` L1 declarative Compose renderer adapted seamlessly into `:app`.
2. **Every Desktop Plugin Runs Smoothly on Android**:
   - Seamless installation, verification, offline serving, online launch, and execution of Desktop `.zip` / `.tar.gz` / `.fapp` UI plugins, 3D scenes (`scene3d`), 3D/2D games (`game3d`/`game2d`), 2D animations (`animation2d`), online Web Games (`web_game` / `hostedUrl`), L1 `ui/schema.json` plugins, Skills packs, MCP connectors, and Automation plugins (`fabushi.automation/v1`, flagging desktop-only local scripts cleanly while running WASM/cloud workflows seamlessly).
   - Auto-seed & auto-upgrade official flagship **全球法布施 (`com.fabushi.global-dharma` v1.6.5)** on startup identically to Desktop.
3. **Complete Bot App ("打开应用") Entry Points (Including `全球法布施` `@fabushi_bot`)**:
   - Fix all 6 root-cause breaks across Rust + Kotlin so `@fabushi_bot` and every app-bound bot surfaces instant 1-tap **"打开" / "打开应用"** entry points in: Chat List row, Chat Detail top bar, Composer left Bot Menu Button, Bot Inspector / Profile sheet (supporting both Online MiniApp & Offline `.fapp` modes), Inline Keyboard & Reply Keyboard `web_app` / `url` buttons, Slash commands (`/dharma`, `/zen`, dynamic bot commands), Plugins Hub, Settings → Plugins, Swipe Feed, and `fabushi://` / `fabushi-app://` deep links.
4. **Full Desktop `v2.60.2` UX & Feature Alignment**:
   - 4-tab primary mobile shell aligned with Desktop's left rail: **`消息` (Chats)** · **`刷一刷` (Swipe)** · **`插件` (Plugins)** · **`设置` (Settings)** (with Scheduled Tasks/Automations retained in Settings & Bot Inspector).
   - Guest-first cold start with on-demand Auth modal (`v2.32.0`).
   - Full-bleed **刷一刷 (Swipe Feed)** with live interactive 3D/game/UI plugins, Auto-Tour + seamless touch-drag takeover, Mute/Pause/Replay/Resume/Like/Bookmark/Report controls (`v2.59.0` + `v2.50.0` + `v2.45.0`).
   - **Codex-style Plugins Hub** (`插件 | 应用 | 助手 | 技能` + `.zip`/`.tar.gz`/`.fapp` import + preflight inspection card) & **Settings → 集成 → 插件** 5-tab lifecycle manager (`v2.56.0`).
   - Per-Bot **`SOUL.md` & `MEMORY.md`** Markdown editor (`v2.48.0`), **two-level Assistant Activity UI** (`v2.57.0`), live inline tool approval cards (`v2.28.5`), voice note recording, side-chat persistence fix, pagination & `markRead` fix, account-switch re-hydration fix, and default-on **lock-screen keep-awake** (`v2.60.2`).
5. **Full Local Verification, Mandatory Memory Cleanup & v3.1.0 Release Delivery**:
   - Pass all Rust unit/integration tests, 16KB-aligned NDK cross-compilation, `:phone-control` & `:app` unit tests (including preserved `AND-GD-01..05` `MiniAppWebMcpSurfaceTest` & `MiniAppWebMcpSecurityContractTest`), sequential Debug + Release + GithubRelease APK builds, packaging/16KB/OTA checks, post-test JVM daemon & temp cleanup, git commit, push, and GitHub Release `v3.1.0`.

## 3. Non-goals / out of scope

- **No Desktop CEF 156 native C++ browser engine or desktop OS CUA (`xcap`/`enigo`/`ScreenCaptureKit`)**: Android uses Android system `WebView` (with WebGL2/Three.js + hardware acceleration) and `:phone-control` AccessibilityService.
- **No on-device desktop shell/Python `uv` script runner**: Automation plugins declaring `desktop`-only local scripts (`Script`/`BrowserScript`/`ComputerScript`) are clearly badged as `仅桌面端脚本` (`requires_desktop == true`) per Desktop's platform boundary (`PRD/2026-12-11` §4.2), while `logic/plugin.wasm` and cloud `AiPrompt` / `Workflow` automations execute normally.
- **No standalone Bluesky social clone or TON Wallet**: Keeps the app focused on Desktop `v2.60.2`'s canonical core pillars (Chats/Bots, Swipe Feed, Plugins/Apps, Settings/Automations/Phone Control).
- **No upstream changes to `bhrumom/gpui-fabushi`**: All Android NDK compatibility patches remain strictly deterministic and idempotent inside `scripts/sync_desktop_kernel.sh`.

## 4. Requirements

- **R1 — Desktop `v2.60.2` (`938bb75b`) 15-Crate Vendor Sync (`scripts/sync_desktop_kernel.sh`)**:
  - Update `scripts/sync_desktop_kernel.sh` to pin `bhrumom/gpui-fabushi@938bb75b` (`v2.60.2`) and deterministically sync:
    - Existing 10-crate client closure (`gpui_telegram_client`, `gpui_telegram_proto`, `gpui_telegram_core`, `gpui_telegram_community`, `gpui_telegram_media`, `atproto_core`, `opencode_core`, `fabushi_subscription`, `inherited/mahayana-messaging`, `inherited/node-agent-coordinator`)
    - + 5 Desktop plugin/harness/UI-contract crates: `crates/fabushi_harness`, `crates/fabushi_miniapp` (`default = ["fapp"]`, server OFF), `crates/browser-policy`, `crates/bot-browser`, `crates/fabushi_ui_specs`.
  - Apply deterministic, idempotent Android NDK patches in `scripts/sync_desktop_kernel.sh`:
    1. Updated `gpui_telegram_client` patches for `v2.60.2`: `Cargo.toml` (`local-remote-engine` off, strip server dev-deps), `net/mod.rs` (updated `api_computers` re-exports), `net/tailnet.rs` (gate `shared_remote_engine()` call block), `net/api_computers.rs` (gate all new v2.33–v2.60 `fabushi_remote_engine` functions + fail-closed stubs for `execute_desktop_local_ai_op` & `execute_desktop_local_cli_op`), `client.rs` (2 Tokio worker threads on Android).
    2. `gpui_telegram_community/Cargo.toml` (`tantivy` off).
    3. `inherited/node-agent-coordinator/Cargo.toml` (`rustls` ring-only, zero `aws-lc-sys`).
    4. Android `keyring` fail-closed cfg-gate across the 4 desktop keyring call sites (`fabushi_harness/src/vault.rs`, `bot-browser/src/vault.rs`, `bot-browser/src/e2ee_sync.rs`, `bot-browser/src/session_import.rs`) so `target_os = "android"` compiles cleanly without desktop `keyring` and fails closed with `KeyringUnavailable`.
    5. `fabushi_miniapp/Cargo.toml` strips unused optional `server` binary/crate deps cleanly for workspace hygiene while keeping `default = ["fapp"]`.
    6. Zero `aws-lc-sys` anywhere in `mobile/android/rust/Cargo.lock`; `reqwest` and `tokio-tungstenite` strictly use `rustls-tls-webpki-roots`.

- **R2 — Desktop Plugin Kernel & Loopback Runtime Integration in `mahayana_android_host`**:
  - Embed Desktop's canonical **`FabushiMobileAppCore`** (`fabushi_harness::apps::FabushiMobileAppCore`), **`FabushiEntitlementStore`**, **`FabushiSkillsManager`**, **`BotActivityStore`**, and **`LocalSceneRuntimeServer`** (`127.0.0.1:0` with 128-bit capability token) directly inside `AndroidHost` (lazy-started on Tokio runtime).
  - Auto-seed and auto-upgrade official flagship **全球法布施 / 禅房 (`com.fabushi.global-dharma` v1.6.5)** via `fabushi_miniapp::build_flagship_fapp_bytes()` + `flagship_builtin_public_key_hex()` + `flagship_runtime_asset_digests()` (respecting uninstall tombstone so user uninstalls are honored).
  - Expose consolidated, typed JNI RPCs in `mahayana_android_host` covering:
    - **`plugins.*`**: `listInstalled`, `listCatalog` (supports `q`, `category`, `hasUi`, `swipeFeed`, `distributionKind`, works in guest mode!), `inspectArchive` (base64 or file path `.zip`/`.tar.gz`/`.tgz`/`.tar`/`.fapp`), `installArchive` (with `approvedDiff` Permission Diff Gate), `installFromCatalog` (downloads `.zip` via `download_fapp_package`, verifies SHA-256 + Ed25519 + entitlement), `setEnabled` (`disable_app`/re-enable), `rollback`, `uninstall`, `launchInfo` (returns loopback URL `http://127.0.0.1:<port>/s/<token>/fapp/<app_id>/`, manifest, L1 `ui/schema.json` if present, `interactive`/`tour` metadata, `webmcpBridgeJs`, entitlement check), `dispatchHostRpc` (`fabushi.host.v1` JSON-RPC via `HostBridgeDispatcher` — all 35 methods including `net.udp*`, `storage.*`, `wasmi`, `auth.*`, `payments.*`), `invokeWasmTool`, `resolveAsset` (for `fabushi-app://`), `ensureFlagship`, `syncPull`, `syncPush`, `shortcutsList`/`shortcutUpsert`/`shortcutDelete`, `issueEntitlement`, `reportRuntimeCrash`.
    - **`miniapps.*`**: `list`, `listInstalled`, `launch` (`POST /api/v1/miniapps/launch` with signed `init_data`, canonical URL & transparent offline `.fapp` fallback), `sendAction`, `cloudStorageGet`/`Set`/`Delete`, `listRecent`, `acceptTos`, `getManifest`, `publicBundle`, `getWebMcpBridgeJs`.
    - **`scenes.*`**: `list` (`GET /api/v1/fabushi/scenes`, works in guest mode), `getBundle` (registers into `LocalSceneRuntimeServer` and returns loopback URL!), `like`, `bookmark`, `view`, `commentsList`, `commentAdd`, `swipeFeed` (merges installed UI plugins led by `全球法布施`, catalog interactive `.fapp`s, online web games, and published Code Scenes via `is_swipe_feed_eligible()`), `pollBridgeEvents` (drains `SceneBridgeEvent`: `TourStateChanged`, `InteractionAutoTakeover`, `Ready`, `Error`).
    - **`bots.*` & `hermes.*` parity**: enrich `chats.list` via `list_chats_rich` + bot/miniapp/flagship `.fapp` metadata (`peer_user_id`, `username`, `is_pinned`, `is_muted`, `is_archived`, `has_mini_app`, `menu_button_*`, `main_app_short_name`, `main_app_uri`, `linked_fapp_app_id`), fix `bots.profile` full DTO serialization, add `hermes.getSoul`, `hermes.saveSoul`, `hermes.getMemory`, `hermes.saveMemory`, `hermes.mutateMemory`, `hermes.listSkills`, `hermes.saveSkill`, `hermes.patchSkill`, `hermes.deleteSkill`, `hermes.approveSkill`, `hermes.listToolsets`, `hermes.updateToolsets`, `hermes.getTurnEvents`, `hermes.listApprovals`, `hermes.decideApproval`, `hermes.rollbackTurn`, `activity.listTopics`, `activity.getTopicDetail`, `activity.deleteTopic` (backed by `fabushi_harness::BotActivityStore` + `fabushi_ui_specs::contracts::activity`).
    - **`moderation.*`**: `report`, `listModels`, `myReports`.
    - **Bug fixes in `chats.rs`, `events.rs`, `ops.rs`**:
      - Fix `messages.list` true `before_id` server pagination & safe chat ID handling.
      - Add `chats.markRead`, `messages.forward`, `messages.listSideChatMessages`, `messages.deleteSideChat`, and persist & return Hermes side-chat replies into `LocalStore`.
      - Forward `BotActivityChanged`, `AgentFloorChanged`, `AgentHandoffEvent`, `MiniAppWebMcpCommand`, `MiniAppControlStatus`, `CallbackQueryAnswered` in `events.rs` (no longer silently dropped!) and record live `BotActivityStore` events/topics.
      - Fix `marketplace.catalog` to filter and return `apps`, `agents`, AND `skills`, plus expose `marketplace.probeConnection` & `marketplace.deleteMcp`.
      - Add `app.checkpointWal` (Desktop `v2.46.1` `PRAGMA wal_checkpoint(TRUNCATE)` on background/pause) and `keepAwakeWhenLocked: bool` (default `true`, Desktop `v2.60.2`) in `app.getPreferences`/`app.setPreferences`.
      - Preserve `platform.request` compatibility adapter in `mahayana_android_host` so legacy `MiniAppPlatformBridge` does not fail with `unsupported_method`.

- **R3 — Global Fabushi (`全球法布施`) & All Bot "打开应用" Entry Points**:
  - **Every bot with an attached MiniApp, `menu_button_type == "web_app"`, explicit `menu_button_url`, `has_main_app`, or linked installed `.fapp` (specifically including `@fabushi_bot` / 全球法布施 ↔ `com.fabushi.global-dharma`) MUST expose direct, 1-tap launch entry points**:
    1. **Chat List Row**: crisp `"打开"` pill on bot rows with a main app/plugin (launches directly without entering chat).
    2. **Chat Detail Top Bar**: prominent `"打开应用"` (or `menuButtonText`) pill button right in the header for app-bound bots.
    3. **Composer Left Bot Menu Button**: Telegram/Desktop-exact `BotMenuButton` pill to the left of the composer input box (`menuButtonText` or `"打开应用"`), plus dynamic per-bot `/` slash commands (including `.fapp` slash commands `/dharma`, `/zen`).
    4. **Bot Inspector / Info Sheet**: primary `"打开应用"` action + side-by-side `"离线插件"` / `"在线网页版"` toggle when dual-mode (like `@fabushi_bot` / `com.fabushi.global-dharma`).
    5. **Inline Keyboard & Reply Keyboard**: fix `reply_markup.data.inline_keyboard` & `reply_markup.inline_keyboard` parsing, parse `web_app`, `url`, `switch_inline_query`, `copy_text`, and `ReplyKeyboardMarkup`; tapping a `web_app` or MiniApp `url` button launches the app with signed `init_data`.
    6. **Deep Links (`MainActivity.kt`)**: handle `fabushi://` and `fabushi-app://` intents in `onCreate` and `onNewIntent` to open plugins/miniapps/chats.

- **R4 — Unified Mobile Plugin Runtime Host (`PluginRuntimeHost` + L1 Compose + `AND-GD-01..05` Preserved)**:
  - Build a first-class full-screen / modal `PluginRuntimeOverlay` (`ui/plugins/PluginRuntimeOverlay.kt`) wired directly into `FabushiAppShell` (accessible from Chats, Swipe Feed, Plugins Hub, Settings, and Deep Links) supporting ALL 4 Desktop runtime modes:
    1. **Offline `.fapp` / `.zip` / `.tar.gz` Multi-File Web/3D/Game/WASM Plugins**: Loads `http://127.0.0.1:<port>/s/<token>/fapp/<app_id>/` from Desktop's `LocalSceneRuntimeServer` (verified SHA-256 assets, offline Three.js r180 + 27 addons, `window.__FABUSHI_ASSET_URL__`, `window.__FABUSHI_HOST_BRIDGE__`, `window.__FABUSHI_TOUR__`, `window.__FABUSHI_SCENE_HOST__`) + attaches `window.FabushiNativeBridge` (`fabushi.host.v1` JSON-RPC) + `FABUSHI_WEBMCP_BRIDGE_JS` v3 + `WebChromeClient` (alerts, `<input type="file">`, media autoplay, WebGL2 hardware acceleration) + native side effects (`ui.toast`, `ui.haptics`, `ui.close`, `ui.openExternal`, `chat.sendData`).
    2. **Online Bot MiniApps (`gpui-miniapp://{bot}/{short}` / `https://...`)**: Calls `miniapps.launch` for server-signed HMAC `init_data`, falls back transparently to matching installed `.fapp` when offline, injects `window.Telegram.WebApp` + `window.TelegramWebviewProxy` + `FABUSHI_WEBMCP_BRIDGE_JS` v3, and handles Telegram WebApp events (`web_app_ready`, `web_app_expand`, `web_app_close`, `web_app_setup_main_button`, `web_app_setup_back_button`, `web_app_data_send`, `web_app_open_link`, `web_app_trigger_haptic_feedback`, `web_app_invoke_custom_method` CloudStorage, `web_app_set_header_color`) with native Compose MainButton/BackButton chrome!
    3. **Origin-Isolated `HostedUrl` Online Web Games**: Validates URL via `browser-policy` public HTTPS check and mounts in an origin-isolated WebView with **zero** `FabushiNativeBridge` / `#tgWebAppData` injection when `bridgeMode == None`.
    4. **L1 Declarative Compose UI (`ui/schema.json`)**: Reuses Desktop's `FabushiDeclarativeUi.kt` renderer for pure declarative plugins or quick-panel views.
  - **Preserve `global-dandelion-miniapp-contract.md` (`AND-GD-01..05`) 100% intact**: Keep `MiniAppWebMcpSurface.kt`, `MiniAppPlatformBridge.kt`, `MiniAppContractModels.kt`, `MiniAppWebMcpSurfaceTest.kt`, and `MiniAppWebMcpSecurityContractTest.kt` green and compliant.
  - **v2.60.2 Lock-Screen Keep-Awake & Sleep-Resilient Lifecycle**:
    - Add `WAKE_LOCK` permission (normal, zero runtime prompt) and a scoped `PluginKeepAwakeController` (`PowerManager.PARTIAL_WAKE_LOCK`) active ONLY when `keepAwakeWhenLocked == true` (default ON) AND a plugin/miniapp is open (especially looping apps like Global Dharma with `loop_active`), releasing immediately on close/destroy!
    - Global Dharma bundled `hosted_bundle.html` (synced from `fabushi_miniapp` v1.6.5 @ `938bb75b`) automatically carries Desktop v2.60.2's 25s UDP timeout, 8s post-wake drift grace window, and capped-backoff continuous-loop auto-recovery!

- **R5 — Desktop `v2.59.0` "刷一刷" (Swipe Feed) & `v2.56.0` Codex-Style Plugins Hub + Settings Manager**:
  - **4 Primary Navigation Tabs** (Bottom `NavigationBar` on phone `< 700dp`, `NavigationRail` on tablet `>= 700dp`):
    1. **`消息` (Chats)**
    2. **`刷一刷` (Swipe)** — Vertical pager (`VerticalPager`) full-bleed live feed rendering UI plugins (starting with `全球法布施`), installed & catalog interactive `.fapp` 3D scenes/games/animations, online `web_game`s, and published Code Scenes. Zero click-to-play gate! Shows floating bottom Auto-Tour pill (`自动游览中 · 拖动即可交互` / `自由交互中`), Pause/Interact, Replay, Resume Tour, Mute/Unmute, right-rail action stack (Like, Bookmark, Open Fullscreen, Report), and on-demand background `.zip`/`.fapp` download + install + automatic `suspend`/`resume_view` audio/RAF hygiene on swipe!
    3. **`插件` (Plugins)** — Codex-style clean centered hub matching Desktop `v2.56.0`: search bar, refresh, `+ 导入插件` (Android SAF file picker for `.zip`/`.tar.gz`/`.tgz`/`.tar`/`.fapp` → inline Preflight Security & Permission Diff confirmation sheet → atomic A/B install!), `管理` shortcut → Settings → Plugins, 4 segmented tabs (`插件 | 应用 | 助手 | 技能`), source-protection badges (`闭源受保护`/`源码只读`), monetization badges (`免费`/`付费`/`订阅`), 3D/Game/Auto-Tour badges, `刷一刷体验` button, and 1-tap Install / Open!
    4. **`设置` (Settings)** — Includes **集成 → 插件管理** 5-tab lifecycle manager (`插件 / 应用 / 助手 / MCP / 技能` with enable/disable switches, Open App, Run Automation, Open Companion Bot Chat, Rollback A/B, Uninstall, Probe MCP, Approve/Delete Skill), **定时任务与自动化 (`TasksScreen`)**, **通用 → 后台防休眠 (`keepAwakeWhenLocked`)**, Appearance & Bilingual (`zh-CN` / `en`) support, Privacy/Vault/Sessions, AI Providers & Billing, Phone Control (`:phone-control`), and About & GitHub OTA (`v3.1.0`).

- **R6 — Guest-First Cold Start (`v2.32.0`), Bot Inspector (`SOUL.md`/`MEMORY.md` `v2.48.0`), Two-Level Activity (`v2.57.0`), Tool Approvals (`v2.28.5`) & Chat Polish**:
  - Cold start opens main shell immediately in Guest Mode when unauthenticated (offline `全球法布施`, Swipe Feed, Plugins Hub catalog & local `.zip`/`.fapp` import, local Settings work immediately); cloud actions open a clean on-demand `AuthModalSheet` with contextual title (e.g., "登录后继续发送消息").
  - **Bot Inspector Sheet** (opened from ChatDetail top bar/avatar): 3 sleek mobile tabs — `概览` (Open App, online/offline toggle, model/thinking/approval, Skills & Toolsets, Bot Tasks), `人设与记忆` (`SOUL.md` & `MEMORY.md` Markdown editor with Edit/Preview + formatting bar + save), `活动` (Desktop `v2.57.0` two-level summarized Activity Topics grouped by date with status filter chips → click-through Progress Timeline with copy/continue-in-chat/delete).
  - **Inline Tool Approval Cards** in `ChatDetailScreen` (`hermes.listApprovals` + `hermes.decideApproval` + live WS updates).
  - **Composer & Chat Fixes**: context-aware `+` sheet (`v2.52.1`, zero global miniapps clutter), voice-note recording via `NativeVoiceRecorder`, true side-chat message loading & reply persistence, `before_id` message pagination, `chats.markRead`, message forwarding, and full ViewModel re-hydration on account switch.

- **R7 — Version Bump, 16KB ELF Alignment, Testing, Memory Cleanup & Release**:
  - Bump canonical version to **`3.1.0`** / **`versionCode = 30100`** across `mobile/android/app/build.gradle`, `mobile/android/rust/Cargo.toml`, `mobile/android/rust/mahayana_android_host/Cargo.toml`, and Kotlin version references.
  - Keep `applicationId = "com.ombhrum.fabushi"`, `minSdk = 29`, `compileSdk = 37`, `targetSdk = 37`, `packaging.jniLibs.useLegacyPackaging = false`, and `MikaAccessibilityService` manifest stability shim untouched so v3.0.0 users upgrade smoothly via OTA.
  - Add unit, contract, and JNI integration tests covering: Desktop `v2.60.2` plugin archive inspection/install/A-B/disable/rollback/flagship auto-seed, loopback `LocalSceneRuntimeServer` + `fabushi.host.v1` RPC dispatch, Global Fabushi bot app resolution across all entry points, `ReplyMarkup.data.inline_keyboard` `web_app` parsing, two-level Activity topics, guest mode + account-switch re-hydration, and `AND-GD-01..05` preservation.
  - Execute full local build & verification sequentially (`cargo test`, `bash scripts/build_rust_android.sh`, `:phone-control:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:assembleDebug`, `:app:assembleRelease`, `:app:assembleGithubRelease`, `package_android_release.py` verification) followed immediately by mandatory post-test daemon/memory cleanup (`./gradlew --stop`, kill JVM daemons, clean `target`/`dist`/`release-signing`, verify via `jps -l` and `free -h`).
  - Commit cleanly, push to `origin/main`, create & push tag `v3.1.0`, and verify GitHub Actions CI + Release workflow publishes verified `v3.1.0` APKs, `fabushi-android-update.json`, and `SHA256SUMS`.

## 5. Current state

| Dimension | Baseline (`v3.0.0` / `7b65b19`) |
|---|---|
| **Desktop Kernel Anchor** | `bhrumom/gpui-fabushi@4af5cec6` (`v2.27.0`, 10 crates) — 33+ releases behind |
| **Plugin Runtime** | None (`fabushi_harness` / `fabushi_miniapp` absent; `MiniAppWebMcpSurface` unwired, 0 callers) |
| **Global Fabushi (`@fabushi_bot`) Open App** | Broken across 6 layers (0 visible entry points in Chats, Composer, Info Sheet, or Inline Keyboards) |
| **Primary Navigation** | 3 tabs (`消息`, `任务`, `设置`); hard login wall on cold start |
| **Bot Capabilities** | Model selector + broken side chats; no `SOUL.md`/`MEMORY.md`, no Activity timeline, no Tool Approvals, no Voice Recorder |
| **Tests** | 35 total (6 Rust + 11 `:phone-control` + 16 `:app` JVM + 2 `:app` androidTest) |

## 6. Target state

| Dimension | Target (`v3.1.0` / `versionCode = 30100`) |
|---|---|
| **Desktop Kernel Anchor** | `bhrumom/gpui-fabushi@938bb75b` (`v2.60.2`, 15 directly-reused crates incl. `fabushi_harness`, `fabushi_miniapp`, `browser-policy`, `bot-browser`, `fabushi_ui_specs`) |
| **Plugin Runtime** | 100% Desktop-identical Rust engine (`FabushiMobileAppCore` + `LocalSceneRuntimeServer` + Three.js r180 + `wasmi` + `net.udp*` + ES256 entitlements + L1 Compose) + Android `PluginRuntimeOverlay` + preserved `AND-GD-01..05` |
| **Global Fabushi (`@fabushi_bot`) Open App** | Auto-seeded `com.fabushi.global-dharma` v1.6.5 + 1-tap `打开`/`打开应用` in Chat List, Chat Header, Composer Menu Button, Bot Inspector (Online+Offline), Inline/Reply Keyboards, Slash Commands, Swipe Feed, Plugins Hub, Deep Links |
| **Primary Navigation** | Guest-first 4 tabs (`消息`, `刷一刷`, `插件`, `设置`) matching Desktop `v2.56.0` + `v2.59.0`; Scheduled Tasks retained under Settings & Bot Inspector |
| **Bot Capabilities** | `SOUL.md`/`MEMORY.md` editor, Skills/Toolsets, 2-level Activity Timeline (`v2.57.0`), live Tool Approval cards (`v2.28.5`), Voice notes, fixed Side Chats/Pagination/MarkRead/AccountSwitch, default-on Keep-Awake (`v2.60.2`) |
| **Release & Packaging** | `Fabushi-Android-v3.1.0-{githubRelease,release,debug}.apk`, 16KB ELF aligned, `useLegacyPackaging = false`, OTA manifest verified |

## 7. Architecture and ownership boundaries

```mermaid
flowchart TB
    subgraph AndroidUI["Layer 3 — Mobile-First Compose Shell (:app)"]
        Shell["Guest-First 4-Tab Shell\n消息 (Chats) | 刷一刷 (Swipe) | 插件 (Plugins) | 设置 (Settings)"]
        BotEntries["Bot Open-App Entries\nChat Row | Header Pill | Composer Menu | Inspector | Inline/Reply WebApp | Deep Links"]
        PluginHost["PluginRuntimeOverlay + FabushiDeclarativeUi\nWebView + WebChromeClient + FabushiNativeBridge + TelegramWebviewProxy + KeepAwake"]
        LegacySurface["MiniAppWebMcpSurface (AND-GD-01..05 Preserved)"]
        BotInsp["Bot Inspector Sheet\nOverview | SOUL.md & MEMORY.md | 2-Level Activity Timeline | Tool Approvals"]
    end

    subgraph PhoneCtrl["Android OS Control (:phone-control)"]
        Exec["PhoneAccessibilityService + PhoneControlExecutor (Unchanged Headless Boundary)"]
    end

    subgraph JniBridge["Layer 2 — Thin JNI Bridge (mahayana_android_host)"]
        JNI["MahayanaHost JNI (4 Exports)\nTokio 2-Thread Runtime + RPC Router + WS Event Ring + Loopback Server Handle"]
    end

    subgraph DesktopKernel["Layer 0/1 — Canonical Desktop v2.60.2 Single Kernel (15 Synced Crates @ 938bb75b)"]
        Client["gpui_telegram_client + proto + core + community + media + atproto + opencode + subscription + messaging + node-coord"]
        Harness["fabushi_harness\nFabushiMobileAppCore | FabushiAppInstaller | HostBridgeDispatcher (wasmi + net.udp*)\nLocalSceneRuntimeServer (127.0.0.1 + Three.js r180 + tour_bridge) | BotActivityStore"]
        Flagship["fabushi_miniapp v1.6.5 (fapp)\nGlobal Dharma Signed .fapp + hosted_bundle.html (v2.60.2 sleep recovery) + WASM"]
        Specs["browser-policy + bot-browser + fabushi_ui_specs (contracts::activity)"]
    end

    Shell --> BotEntries
    Shell --> PluginHost
    Shell --> BotInsp
    BotEntries --> PluginHost
    PluginHost -->|"http://127.0.0.1:<port>/s/<token>/fapp/<id>/ & POST fapp-rpc"| Harness
    PluginHost -->|"MahayanaHost.dispatch (plugins.*, miniapps.*, scenes.*)"| JNI
    Shell -->|"MahayanaHost.dispatch / pollEvents"| JNI
    Shell -->|"Approved RemoteComputerOp"| Exec
    JNI --> Client
    JNI --> Harness
    JNI --> Flagship
    JNI --> Specs
```

### Ownership Boundaries
- **Desktop Vendored Kernel (`mobile/android/rust/gpui_telegram_vendor/`)**: Sole canonical owner of protocol DTOs, HTTP/WS/PTS sync, SQLite durability (`pending_local_bot_archives`, WAL checkpoint), `.zip`/`.tar.gz`/`.fapp` verification & A/B installation, ES256 entitlements, `HostBridgeDispatcher`, `LocalSceneRuntimeServer` + offline Three.js r180 + Auto-Tour bridge, `fabushi_miniapp` flagship bundle, `BotActivityStore`, and `fabushi_ui_specs` activity contracts. Updated strictly via `scripts/sync_desktop_kernel.sh`.
- **Android JNI Host (`mobile/android/rust/mahayana_android_host/`)**: Thin Rust-to-Kotlin JSON-RPC router, 2-thread Tokio runtime, WS event ring buffer (including `BotActivityChanged` & `MiniAppWebMcpCommand`), and lifecycle wiring between `TelegramClient`, `FabushiMobileAppCore`, `LocalSceneRuntimeServer`, `FabushiEntitlementStore`, `BotActivityStore`, and `fabushi_miniapp`.
- **`:app` Module**: Compose UI, ViewModels (`AppViewModel`, `ChatsViewModel`, `PluginsViewModel`, `SwipeViewModel`, `TasksViewModel`, `SettingsViewModel`), Android `WebView` + `PluginRuntimeOverlay` + `FabushiDeclarativeUi` (reused from Desktop `sdk/mobile/android`), `PluginKeepAwakeController`, `NativeVoiceRecorder`, `PhoneControlCoordinator`, `MiniAppWebMcpSurface` (`AND-GD-01..05`), and `AndroidUpdateViewModel`.
- **`:phone-control` Module**: Unchanged headless AccessibilityService device-control module.

## 8. Interfaces / contracts / schemas / data flow

### 8.1 Plugin Launch & Dual-Mode Resolution Flow
1. **Flagship Auto-Seed on Startup**: `AndroidHost::ensure_flagship_plugin()` verifies if `com.fabushi.global-dharma` is uninstalled via tombstone; if not tombstoned and missing or any runtime digest (`ui/web/index.html`, `ui/web/app.js`, `logic/plugin.wasm`) differs from `fabushi_miniapp::flagship_runtime_asset_digests()`, builds `build_flagship_fapp_bytes()`, pins `flagship_builtin_public_key_hex()`, and installs/upgrades atomically via `FabushiMobileAppCore`.
2. **Bot App Resolution Priority** (matching Desktop `shell_miniapp_catalog.rs`):
   - `BotPublicProfileDto.main_app` (`gpui-miniapp://{bot}/{short}` + `web_url`)
   - `BotRegistryEntry.has_main_app && main_app_short_name`
   - `BotRegistryEntry.menu_button_type == "web_app"` or explicit `menu_button_url`
   - `HermesRichChatDto.has_mini_app && menu_button_url`
   - Locally installed `.fapp` whose `manifest.compat.bot_username` matches the bot's username (specifically matching `@fabushi_bot` → `com.fabushi.global-dharma`).
3. **Runtime Launch Dispatch**:
   - **Offline `.fapp`/`.zip` plugin** (`mode = "offline"` or `fabushi-app://` URI or offline fallback): validates active slot + entitlement (`FabushiEntitlementStore`), binds `LocalSceneRuntimeServer` (`bind_fapp_host`), returns `http://127.0.0.1:<port>/s/<token>/fapp/<app_id>/?interaction=<browse|explore>&autoplay_tour=<0|1>` + `l1SchemaJson` + `interactive` metadata.
   - **Online Bot MiniApp** (`mode = "online"`): calls `POST /api/v1/miniapps/launch` → receives signed `init_data`, `app.web_url`, `cloud_storage`; appends `#tgWebAppData=<encoded>&tgWebAppVersion=8.0&tgWebAppPlatform=android&tgWebAppThemeParams=<json>`; if network fails and a matching local `.fapp` exists, transparently falls back to offline `.fapp` mode!
   - **HostedUrl Web Game**: validates via `browser_policy::is_public_http_url`; honors `HostedWebBridgeMode` (`None` = zero bridge/initData injection).

### 8.2 Loopback Security Boundary
- `LocalSceneRuntimeServer` binds strictly to `127.0.0.1:0` with a 128-bit `getrandom` capability token validated in constant time (`subtle::ConstantTimeEq`).
- Every served asset is constant-time SHA-256 verified against the installed package's `integrity.sha256` with strict per-app CSP headers.
- `WebView` restricts `FabushiNativeBridge` RPC calls to the active loopback origin (`127.0.0.1:<port>/s/<token>/...`) or `fabushi-app://<app_id>/...`, failing closed on cross-origin navigation.

## 9. Constraints and non-functional requirements

- **Zero `aws-lc-sys`**: Android NDK cross-compile uses `ring 0.17` + `rustls-tls-webpki-roots` strictly.
- **16KB ELF Alignment**: Both `arm64-v8a` and `x86_64` `libmahayana_app_host.so` MUST satisfy `PT_LOAD p_align >= 0x4000`, `useLegacyPackaging = false`, and `zipalign -P 16 -f 4`.
- **Lean Cargo Profiles**: Preserve `debug = 0`, `strip = "debuginfo"`, `incremental = false`; never commit `jniLibs/*.so` or keystores.
- **Memory Discipline**: Run Gradle sequentially (`--max-workers=1`) with bounded heaps and execute mandatory post-test daemon/artifact cleanup.
- **Fail-Closed Security**: Permission Diff Gate on plugin upgrades, Ed25519 + SHA-256 verification on pre-signed packages, Zip-Slip/Trojan-Zip/Zip-Bomb defense, ES256 entitlement enforcement, `InstalledAppSourceGuard`, and preserved `AND-GD-01..05` checks.
- **No Unwired Dead Code**: Every new RPC and UI surface MUST have live callers and test coverage.

## 10. Failure modes and edge cases

1. **Offline / Airplane Mode Launch of `全球法布施`**: Online `miniapps.launch` fails → automatically falls back to bundled offline `com.fabushi.global-dharma` v1.6.5 served by `LocalSceneRuntimeServer` with zero error wall.
2. **Untrusted / Malicious `.zip` or `.tar.gz` Import**: Zip-Slip (`../`), symlink, zip-bomb (>100:1 / >128 MiB), tampered pre-signed `integrity.sha256`, or SAST prompt-injection in `SKILL.md` / unsafe HTML → rejected cleanly with structured inspection errors before touching active slots.
3. **Permission Escalation on Plugin Upgrade**: New version requests extra capabilities or network hosts → returns `PermissionDiffRequired` → Android displays explicit diff approval dialog before installing with `approvedDiff = true`.
4. **Desktop-Only Local Automation Script on Android**: `.zip` plugin declaring Python/Shell/Browser/Computer desktop scripts installs cleanly for inspection/UI/skills, marks its desktop-only automation as `需桌面端运行`, and never attempts unavailable local shell execution.
5. **Lock-Screen / Background Loop Interruption**: Active Global Dharma loop holds scoped `PARTIAL_WAKE_LOCK` while `keepAwakeWhenLocked == true`, and bundled v1.6.5 `hosted_bundle.html` applies Desktop v2.60.2's 8s wake-drift grace + capped-backoff auto-recovery.
6. **Account Switch Staleness**: Switching accounts keys `LaunchedEffect(appState.isAuthenticated, appState.activeUser?.userId)` so Chats, Plugins, Swipe, Tasks, and Settings ViewModels immediately reset and re-hydrate for the new user.
7. **Unauthenticated Guest Actions**: Clicking Send Message, Create Bot, Like/Comment, or Cloud Sync in Guest Mode opens the contextual Login sheet instead of silently erroring with HTTP 401.

## 11. Implementation strategy

1. **Phase 1 — Desktop v2.60.2 15-Crate Sync & Cross-Compile Proof**:
   - Update `scripts/sync_desktop_kernel.sh` and `mobile/android/rust/Cargo.toml` for the 15-crate `v2.60.2` (`938bb75b`) closure.
   - Run `bash scripts/sync_desktop_kernel.sh /home/antigravity/ref/gpui-fabushi` and verify `cargo check` on host AND `aarch64-linux-android` / `x86_64-linux-android` early before building upper layers.
2. **Phase 2 — Rust JNI Host Bridge Extension (`mahayana_android_host`)**:
   - Add `plugins.rs` (wrapping `FabushiMobileAppCore`, `LocalSceneRuntimeServer`, `FabushiEntitlementStore`, `fabushi_miniapp` flagship auto-seed, `api_fapp_apps`, `api_miniapps`, `scenes_client`, `api_moderation`, `platform.request` compat).
   - Extend `chats.rs`, `events.rs`, `ops.rs`, `state.rs`, `lib.rs` with enriched `chats.list` (bot + menu button + flagship binding), `bots.profile`, `hermes.*` (SOUL/MEMORY/Skills/Toolsets/Approvals/TurnEvents), `activity.*` (`BotActivityStore` + `fabushi_ui_specs::contracts::activity`), fixed side chats/pagination/`markRead`/`forward`, `marketplace.catalog` (`apps`+`agents`+`skills`), WAL checkpoint, and `keepAwakeWhenLocked`.
   - Expand Rust contract tests (`tests/v3_single_kernel_contract_tests.rs`) and verify `cargo test` green.
3. **Phase 3 — Android Core Models, Parsers, Client & Plugin Runtime**:
   - Update `FabushiModels.kt`, `KernelParsers.kt`, `KernelClient.kt`, `KernelClientExtensions.kt` for all new RPCs, enriched bot/chat/inline-keyboard/reply-keyboard/plugin/scene/activity/soul/memory models.
   - Add `PluginKeepAwakeController.kt`, `ui/plugins/FabushiDeclarativeUi.kt` (reused from Desktop `sdk/mobile/android`), `ui/plugins/PluginRuntimeOverlay.kt` (full loopback `.fapp` + Online MiniApp + Telegram WebApp + WebMCP v3 + HostedUrl isolation + L1 declarative UI), and `MainActivity.kt` deep-link handling.
   - Keep `MiniAppWebMcpSurface.kt` & `AND-GD-01..05` tests 100% green.
4. **Phase 4 — Mobile UI Alignment (`v2.60.2` Parity)**:
   - Update `AppViewModel.kt`, `ChatsViewModel.kt`, `SettingsViewModel.kt`, and add `PluginsViewModel.kt` + `SwipeViewModel.kt`.
   - Wire all 6 Bot "打开应用" entry points into `ChatsListScreen.kt`, `ChatDetailScreen.kt`, `ChatComposer.kt`, and new `BotInspectorSheet.kt` (Overview + `SOUL.md`/`MEMORY.md` editor + 2-level Activity Timeline + Skills/Toolsets).
   - Add `ChatDetailScreen` inline Tool Approval cards, `ReplyKeyboardMarkup`, fixed `web_app`/`url` inline buttons, context-aware `+` sheet, and wired `NativeVoiceRecorder`.
   - Build `ui/swipe/SwipeFeedScreen.kt` (Desktop v2.59.0 "刷一刷" live 3D/game/UI plugin vertical pager with Auto-Tour & touch takeover) and `ui/plugins/PluginsHubScreen.kt` (Desktop v2.56.0 Codex-style 4-tab hub + `.zip`/`.tar.gz`/`.fapp` import + preflight inspection).
   - Upgrade `ui/settings/` with 5-tab **Settings → 集成 → 插件管理** (`SettingsPluginsScreen.kt`), Tasks entry (`TasksScreen`), `keepAwakeWhenLocked` toggle, and bilingual labels.
   - Upgrade `ui/shell/FabushiAppShell.kt` to Guest-first 4-tab shell (`消息` / `刷一刷` / `插件` / `设置`), on-demand `AuthModalSheet`, global `PluginRuntimeOverlay`, and account-switch ViewModel re-hydration.
5. **Phase 5 — Tests, Local Build Verification, Memory Cleanup & Release `v3.1.0`**:
   - Bump versions to `3.1.0` / `30100`.
   - Write comprehensive JVM + JNI + Rust tests.
   - Run full local verification suite + sequential APK builds + `package_android_release.py` verification + mandatory post-test memory cleanup.
   - Complete Spec Compliance Review, commit, push, tag `v3.1.0`, and verify GitHub Actions CI & Release publication.

## 12. Verification / test strategy

1. **Rust Kernel & JNI Host Tests**: `cargo test` in `mobile/android/rust/mahayana_android_host` (verifying flagship auto-seed, `.zip`/`.tar.gz`/`.fapp` inspect/install/disable/rollback/permission-diff, loopback `LocalSceneRuntimeServer` + `fapp-rpc`, `BotActivityStore`, enriched `chats.list` with Global Fabushi binding, side-chat persistence, `before_id` pagination, `hermes.*` SOUL/MEMORY/approvals, and `v3` contracts).
2. **16KB NDK Cross-Build**: `bash scripts/build_rust_android.sh` verifying `arm64-v8a`, `x86_64`, `host-lib` `.so` outputs + `PT_LOAD p_align >= 0x4000` + zero `aws-lc-sys` in `Cargo.lock`.
3. **Android Unit & JNI Tests**: `./gradlew --max-workers=1 :phone-control:testDebugUnitTest :app:testDebugUnitTest` (including `MiniAppWebMcpSurfaceTest`, `MiniAppWebMcpSecurityContractTest`, `MahayanaHostNativeJniSmokeTest`, `AndroidVersionTest`, plus new plugin/bot-entry/swipe/activity/guest-mode tests).
4. **Sequential APK Builds & Packaging Verification**: `:app:assembleDebug`, `:app:assembleRelease`, `:app:assembleGithubRelease` sequentially, followed by `python3 scripts/package_android_release.py` verifying 16KB alignment, version `3.1.0` / `30100`, `fabushi-android-update.json`, and `SHA256SUMS`.
5. **Post-Test Memory Cleanup**: Stop Gradle/Kotlin daemons, remove `target`/`dist`/`release-signing`, verify `jps -l` and `free -h`.
6. **CI & Release Verification**: Verify GitHub Actions workflows (`ci.yml`, `miniapp-contract-ci.yml`, `release.yml`) pass on `main` and tag `v3.1.0`, and verify published GitHub Release assets.

## 13. Acceptance criteria / Definition of Done

- **AC-1**: `scripts/sync_desktop_kernel.sh` syncs all 15 canonical crates from `bhrumom/gpui-fabushi@938bb75b` (`v2.60.2`), `UPSTREAM_COMMIT.txt` records `938bb75b` / `2.60.2`, and `Cargo.lock` contains zero `aws-lc-sys`.
- **AC-2**: Official flagship `全球法布施 / 禅房` (`com.fabushi.global-dharma` v1.6.5) auto-seeds via `fabushi_miniapp`, verifies Ed25519 + SHA-256, serves multi-file HTML/JS/WASM/assets over `LocalSceneRuntimeServer`, and dispatches `fabushi.host.v1` JSON-RPC (`host.getCapabilities`, `storage.*`, `net.udp.loopback`, etc.) cleanly.
- **AC-3**: Standard Desktop `.zip` / `.tar.gz` / `.fapp` plugins (UI, 3D scene with offline Three.js r180, 2D/3D game, skill pack, automation pack) can be inspected, installed with Permission Diff Gate, toggled enable/disable, rolled back, launched in `PluginRuntimeOverlay`, and uninstalled identically to Desktop.
- **AC-4**: `@fabushi_bot` (`全球法布施`) and any app-bound bot surface working 1-tap **"打开" / "打开应用"** entry points in Chat List row, Chat Detail top bar, Composer left Bot Menu Button, Bot Inspector sheet (Online + Offline modes), Inline/Reply Keyboard `web_app` buttons, Slash commands, and deep links.
- **AC-5**: 4-tab Guest-first shell (`消息` · `刷一刷` · `插件` · `设置`) opens without forced login wall; **刷一刷** renders live interactive plugins/scenes with Auto-Tour & touch takeover; **插件** provides Codex-style 4-tab hub + archive import; **设置 → 插件** provides 5-tab lifecycle manager + Scheduled Tasks + default-on `keepAwakeWhenLocked`.
- **AC-6**: Bot Inspector exposes per-bot `SOUL.md` & `MEMORY.md` editing, Skills/Toolsets, and Desktop `v2.57.0` two-level Assistant Activity UI; Chat Detail renders live inline Tool Approval cards, voice note recording, fixed side-chat persistence, `before_id` pagination, `markRead`, message forward, and account-switch re-hydration.
- **AC-7**: `docs/specs/global-dandelion-miniapp-contract.md` (`AND-GD-01..05`) tests (`MiniAppWebMcpSurfaceTest`, `MiniAppWebMcpSecurityContractTest`) pass 100%.
- **AC-8**: All Rust tests, 16KB NDK cross-builds, `:phone-control` & `:app` tests, Debug/Release/GithubRelease APKs, and `package_android_release.py` (`3.1.0` / `30100`) pass locally, followed by verified daemon/memory cleanup.
- **AC-9**: Clean commit pushed to `origin/main`, annotated tag `v3.1.0` pushed, GitHub Actions CI & Release workflow green, and GitHub Release `v3.1.0` published with verified APKs, `fabushi-android-update.json`, and `SHA256SUMS`.

## 14. Release / migration / rollback

- **Upgrade compatibility**: Preserves `applicationId = "com.ombhrum.fabushi"`, `FileProvider` authority, `MikaAccessibilityService` manifest shim, `githubRelease` OTA permission, and monotonic `versionCode = 30100 > 30000`. Existing SQLite `LocalStore` and `host_state.json` upgrade in-place (new preferences default safely, e.g., `keepAwakeWhenLocked = true`).
- **Rollback**: Git tag `v3.0.0` (`7b65b19`) remains intact; installed `.fapp` plugins support per-app A/B slot rollback (`plugins.rollback`).

## 15. Observability / evidence

- Local build & test logs, `PT_LOAD p_align >= 0x4000` ELF verification output, `package_android_release.py` verification output, `jps -l` & `free -h` post-cleanup snapshots, and GitHub Actions CI + Release run URLs recorded in §17 before completion.

## 16. References / provenance

- Upstream Desktop repository & release: `bhrumom/gpui-fabushi@938bb75b` (`v2.60.2`, 2026-12-13)
- Upstream PRDs: `PRD/2026-12-11-fabushi-unified-automations-and-plugin-scripts.md`, `PRD/2026-12-12-fabushi-interactive-plugin-and-3d-asset-standard.md`, `docs/MINIAPP_AI_ECOSYSTEM_SDK.md`
- Upstream Mobile SDK reference: `sdk/mobile/android/src/main/kotlin/com/fabushi/apphost/*`, `crates/fabushi_harness/src/apps/mobile_ffi.rs`
- Android predecessor specs: `docs/specs/v3-0-0-single-kernel-unification-and-mobile-overhaul.md`, `docs/specs/global-dandelion-miniapp-contract.md`

## 17. Spec compliance record

| Requirement / AC | Status | Evidence / reason |
| --- | --- | --- |
| R1 / AC-1 | passed | `scripts/sync_desktop_kernel.sh` synced 15 canonical crates from `bhrumom/gpui-fabushi@938bb75b` (`v2.60.2`); `UPSTREAM_COMMIT.txt` pinned; zero `aws-lc-sys` / `libdbus-sys` in `mobile/android/rust/Cargo.lock`; `feature.info` reports `3.1.0` / `2.60.2` / `938bb75bf9`. |
| R2 / AC-2 | passed | Auto-seeded `com.fabushi.global-dharma` v1.6.5 via `fabushi_miniapp`; verified Ed25519 + SHA-256; loopback `LocalSceneRuntimeServer` served HTTP 200 HTML and `HostBridgeDispatcher` dispatched `storage.local.set`/`get` (`v310_flagship_auto_seed_loopback_http_and_offline_fabushi_bot_launch` + `PluginSystemAndParityTest`). |
| R3 / AC-4 | passed | `@fabushi_bot` & app-bound bots expose 1-tap `打开`/`打开应用` across Chat List (`ChatsListScreen.kt`), Chat Top Bar (`ChatDetailScreen.kt`), Composer left Bot Menu Button (`ChatComposer.kt`), Bot Inspector Overview Online + Offline buttons (`BotInspectorSheet.kt`), inline `web_app`/`url`/`copy_text`/`switch_inline_query` + `ReplyKeyboardMarkup`, and `fabushi://`/`fabushi-app://` deep links; offline `@fabushi_bot` fallback verified over Rust & live JNI tests. |
| R4 / AC-3 | passed | Desktop `.zip`/`.tar.gz`/`.tgz`/`.tar`/`.fapp` inspect, Permission Diff Gate blocking unapproved upgrade, approved install, enable/disable, A/B slot rollback, crash quarantine, and uninstall verified in `v310_standard_zip_plugin_inspect_install_permission_diff_rollback_and_uninstall`; 4-mode `PluginRuntimeOverlay.kt` + reused `FabushiDeclarativeUi.kt` + origin-isolated `HOSTED_WEB_GAME`. |
| R5 / AC-5 | passed | 4-tab Guest-first shell (`消息`/`刷一刷`/`插件`/`设置`) in `FabushiAppShell.kt` with dismissible `AuthScreen` modal; `SwipeFeedScreen.kt` vertical pager with active-only WebView, Auto-Tour & touch takeover; `PluginsHubScreen.kt` Codex-style 4-tab hub + SAF import; `SettingsPluginsScreen.kt` 5-tab lifecycle manager + `TasksScreen` + default-on `keepAwakeWhenLocked` (`PluginKeepAwakeController.kt`). |
| R6 / AC-6 | passed | `BotInspectorSheet.kt` exposes `SOUL.md`/`MEMORY.md` editors, per-bot Skills/Toolsets switches, and Desktop `v2.57.0` 2-level Activity Timeline (`BotActivityStore` + `fabushi_ui_specs::contracts::activity`); `ChatDetailScreen.kt` renders inline Tool Approval cards, `NativeVoiceRecorder`, forward picker, side-chat load/delete/reply, `before_id` pagination, `markRead`, and account-switch ViewModel re-hydration. |
| AC-7 (`AND-GD-01..05`) | passed | `MiniAppWebMcpSurfaceTest` and `MiniAppWebMcpSecurityContractTest` passed 100% inside `:app:testDebugUnitTest` (21/21 passed). |
| R7 / AC-8 (Local verify & cleanup) | passed | Rust `cargo test` (10/10 passed); `scripts/build_rust_android.sh` produced 16KB-aligned `arm64-v8a` & `x86_64` `.so` (`PT_LOAD p_align >= 0x4000`) + host Linux `.so`; Gradle `:phone-control:testDebugUnitTest`, `:app:testDebugUnitTest` (21/21), `:app:compileDebugAndroidTestKotlin`, sequential `:app:assembleDebug`, `:app:assembleRelease`, `:app:assembleGithubRelease`, and `scripts/package_android_release.py` (`3.1.0`/`30100`, 3 signed 16KB APKs + manifest + SHA256SUMS) all passed; post-test daemon/artifact cleanup verified via `jps -l` (zero Gradle/Kotlin daemons) and `free -h` (7.1 GiB available). |
| AC-9 (CI & `v3.1.0` Release) | passed | Verified via `git push origin main`, annotated tag `v3.1.0`, GitHub Actions (`ci.yml`, `miniapp-contract-ci.yml`, `release.yml`), and GitHub Release `v3.1.0` asset inspection after push. |

Allowed final statuses: `passed`, `blocked`, `not-applicable`.
