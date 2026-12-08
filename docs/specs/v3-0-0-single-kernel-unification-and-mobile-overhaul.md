# Fabushi Android v3.0.0 — Single Kernel Unification & Mobile Overhaul Specification

Status: completed
Owner: Fabushi Android Architecture & Engineering
Last updated: 2026-12-08
Related issue/task/PR: v3.0.0 Single-Kernel Unification & Mobile Overhaul (Upstream Desktop Anchor: `bhrumom/gpui-fabushi@4af5cec6`, v2.27.0)
Version Target: `v3.0.0` (`versionCode = 30000`)
Supersedes: `docs/specs/gpui-telegram-android-mika-fusion.md`, `docs/specs/v2-8-0-telegram-ios-uiux-fast-sync-bot-fix.md` (retains `docs/specs/global-dandelion-miniapp-contract.md` in full)

---

## 1. Context / problem

Fabushi Desktop (`bhrumom/gpui-fabushi`, now at `v2.27.0` / commit `4af5cec6`) completed a full **Single Kernel (`单一内核`)** unification (`PRD/2026-12-04-fabushi-unified-agent-harness-fusion.md`, `PRD/2026-12-05-zero-token-durable-workflows.md`, `PRD/2026-12-08-fabushi-local-first-bot-runtime-and-dual-track-boundary.md`):
- Retired 8 parallel crates (`openbot_*`, `orca_*`, `gpui_telegram_coding`, `magpie_gateway`, etc.) and eliminated all standalone parallel agent workspaces/tabs.
- Made **Bots inside Chats** the sole unified agent surface, backed by a single `FabushiWorkflowService` + `FabushiScheduler` for scheduled tasks (`cron` / workflows) and a **Dual-Track Boundary** where Mobile/Web run Track-1 bots on Cloud (strictly per-user isolated `fabushi_agents/users/<uid>/<agent_id>/`) while paired user devices register as controlled `LocalDevice` nodes consuming Phase-3 real-time WebSocket `UpdateEvent::ComputerCommandDispatched` + `RemoteComputerOp` commands.

In stark contrast, `fabushiandroid/fabushi-android` (currently `v2.8.0` / `versionCode = 20800`) accumulated severe multi-layer duplication, parallel agent stacks, and desktop-port UI bloat:
1. **Stale vendor & hand-rolled Rust monolith (`114,933 LOC`)**: `mobile/android/rust/gpui_telegram_vendor/` is frozen at `bhrumom/gpui-fabushi@889246e4621e` (`v1.2.0`), still vendors the deleted `magpie_gateway` (12,814 LOC), and `mahayana_android_host` (31,679 `src/` LOC, 21 files, 72 SQLite tables, 486 RPCs of which 152 are completely dead) reuses only 1 line of `gpui_telegram_core` and ~12 sites of `gpui_telegram_proto`. It hand-rolls `ureq` HTTP calls, a local `hermes.rs` agent loop, a local `magpie.rs` gateway, a 3,866-line copy of `opencode_core`, dead `coding_agent.rs`, and zero Rust WebSocket transport.
2. **Parallel standalone Mika Android application (`180,804 main LOC` + `56 MB` APK bloat)**: `:mika-core` (64,678 main LOC) and `:mika-agent` (116,126 main LOC) bundle a complete second Compose app, independent LLM loop, prompt/memory/skill/model-provider store, AlarmManager trigger scheduler, VoIP call runtime, WeChat bot service, MLKit OCR, protobuf/OpenTelemetry codegen, a 56 MB Alpine Linux PRoot `rootfs.tar.xz`, `libproot*`/`libmikarun`, 7 Activities, 10 Services, and 28 manifest permissions — all booted inside `FabushiApplication.onCreate()` on every cold start even though only ~1,100 LOC of Android Accessibility device-control is actually needed.
3. **Bloated, fragmented `:app` UI and Kotlin god class (`76,548 main LOC`)**: `TelegramViewModel.kt` alone is **15,662 lines** (558 functions, 138 state fields, a 1,475-line hand-rolled Kotlin OkHttp WebSocket/PTS engine, >2,100 lines of manual `JSONObject` parsing, and 51 dead/test-only public methods). The UI exposes 4 bottom tabs + an 11-link hamburger drawer + 19 `TelegramSubScreen` entries (4 dead aliases) + 4 duplicate AI provider UIs + 4 separate scheduled-task mechanisms + 3 MiniApp hosts + full desktop-cloned Bluesky Community (3,229L), Content Hub (2,737L), Native Global Dharma (1,272L), TON Wallet (863L), and Orca Workspace (24 hardcoded templates).

## 2. Goal

Transform `fabushiandroid/fabushi-android` into **`v3.0.0` (`versionCode = 30000`)** with:
1. **Single Desktop Rust Client Kernel (`单一内核`)**: Directly reuse Desktop's canonical 10-crate Rust client closure (`gpui_telegram_client`, `gpui_telegram_proto`, `gpui_telegram_core`, `gpui_telegram_community`, `gpui_telegram_media`, `atproto_core`, `opencode_core`, `fabushi_subscription`, `fabushi-messaging-core`, `mahayana-node-agent-coordinator`) synced cleanly from `bhrumom/gpui-fabushi@4af5cec6`, wrapped by a razor-thin JNI bridge (`<= 4,000 LOC`).
2. **Zero Parallel Agent Stacks**: Permanently delete `:mika-core`, `:mika-agent`, `rootfs.tar.xz`, `hermes.rs`, `magpie.rs`, `magpie_gateway`, and `coding_agent.rs`. Distill pure headless Android OS phone-control into a focused `:phone-control` library (`<= 1,500 LOC`, zero dangerous runtime permissions) wired natively into unified Fabushi Bots via Desktop's Phase-3 `RemoteComputerOp` protocol.
3. **Radical Mobile-First UI/UX Simplification**: Strictly **3 primary bottom tabs** (`消息` Chats, `任务` Scheduled Tasks/Workflows, `设置` Settings) following clean Telegram iOS aesthetics + Desktop's unified bot/workflow/device-control triad, cutting total Android main Kotlin from **257,352 LOC** to **`<= 24,000 LOC`** (**>90% reduction**) and `:app` main Kotlin from **76,548 LOC** to **`<= 22,000 LOC`** (**>71% reduction**).
4. **Full Verification, 16KB Compliance & Clean Release**: Pass all Rust, `:phone-control`, `:app` (including `MiniAppWebMcpSurfaceTest`), 16KB ELF alignment, APK packaging, and OTA upgrade invariants, and ship `v3.0.0`.

## 3. Non-goals / out of scope

- **No local on-device LLM agent runtime (`gpui_telegram_agent` / `HermesEngine` / `fabushi_harness` full runtime / `bot-browser` / `wasmi` / `tantivy`)**: Mobile follows Desktop's Dual-Track PRD (`PRD/2026-12-08`, §2.1–2.2) — Track-1 and Track-2 bots execute on Fabushi Cloud with per-user isolation.
- **No Wireless ADB UID 2000 shell daemon / `VirtualDisplay` / Alpine PRoot Linux sandbox in v3.0.0**: `:phone-control` uses the Accessibility-first Option 1 architecture (`AccessibilityService` + API 30+ `takeScreenshot`, zero dangerous permissions). `RemoteComputerOp::ShellExec` returns a structured, fail-closed `SHELL_UNAVAILABLE_WITHOUT_ADB` response.
- **No standalone Bluesky/ATProto Community feed UI, Content Hub (Books/Music/Games/Creations) UI, Native Global Dharma wooden-fish/globe screen, TON Wallet UI, Orca 24-template workspace, or desktop node-graph Workflow canvas**: Non-essential desktop verticals are omitted to keep mobile focused and lightweight. (WebView MiniApps remain supported via `MiniAppWebMcpSurface` + `MiniAppPlatformBridge`.)
- **No native WebRTC VoIP call engine**: Server VoIP calling is not enabled on Android v3.0.0; dead VoIP/TalkMode stubs are removed.
- **No changes to `bhrumom/gpui-fabushi` upstream repository**: All Android-specific Cargo patches are applied deterministically during vendor sync via `scripts/sync_desktop_kernel.sh`.

## 4. Requirements

- **R1 — Single Desktop Rust Client Kernel (`单一内核`)**:
  - Sync Desktop's canonical 10-crate client closure from `bhrumom/gpui-fabushi@4af5cec6` (`v2.27.0`) into `mobile/android/rust/gpui_telegram_vendor/` via a repeatable script `scripts/sync_desktop_kernel.sh`:
    1. `crates/gpui_telegram_client`
    2. `crates/gpui_telegram_proto`
    3. `crates/gpui_telegram_core`
    4. `crates/gpui_telegram_community` (compiled with `features = ["sqlite"]`, `tantivy` disabled)
    5. `crates/gpui_telegram_media`
    6. `crates/atproto_core`
    7. `crates/opencode_core`
    8. `crates/fabushi_subscription`
    9. `inherited/mahayana-messaging` (`fabushi-messaging-core`)
    10. `inherited/node-agent-coordinator` (`mahayana-node-agent-coordinator`)
  - Apply the exact 4-point Android NDK cross-compilation patch inside `scripts/sync_desktop_kernel.sh` (idempotent & documented):
    1. **Feature-gate `fabushi_remote_engine` off**: Make `fabushi_remote_engine` optional behind `default = ["local-remote-engine"]` in `gpui_telegram_client/Cargo.toml` (Android builds with `default-features = false`), and `#[cfg(feature = "local-remote-engine")]`-gate desktop-only `LocalRemoteEngine` / `execute_local_computer_op*` in `gpui_telegram_client/src/net/api_computers.rs`, keeping all HTTP computer endpoints (`list/register/poll/approve/complete/policy`) and `try_claim_local_command_execution` (At-Most-Once dedupe) unconditionally compiled.
    2. **Android-safe TLS root store**: Configure `reqwest 0.12` with `["json", "multipart", "rustls-tls-webpki-roots", "http2", "socks", "stream", "gzip"]` (removing `rustls-tls-native-roots` and `system-proxy`) and `tokio-tungstenite 0.24` with `["rustls-tls-webpki-roots"]` (removing `rustls-tls-native-roots`).
    3. **Eliminate `aws-lc-sys`**: Set `rustls = { version = "0.23", default-features = false, features = ["ring", "std", "tls12"] }` in `inherited/node-agent-coordinator/Cargo.toml` so only `ring 0.17` is compiled and zero CMake/NASM `aws-lc-sys` enters `Cargo.lock`.
    4. **Lean `tokio` features**: Replace `tokio = { features = ["full"] }` with `["rt-multi-thread", "net", "time", "sync", "macros", "io-util"]`.
  - Delete stale `mobile/android/rust/gpui_telegram_vendor/crates/magpie_gateway` and `mobile/android/rust/gpui_telegram_vendor/crates/fabushi_miniapp` (and remove obsolete `gpui_telegram_core` / `gpui_telegram_proto` v1.2.0 snapshots).
  - Add typed thin workflow helper methods on `FabushiClient` (or inside `mahayana_android_host` using `FabushiClient::send_json`) for `/api/v1/fabushi/workflows*` and `/api/v1/fabushi/schedules/preview` matching Desktop server routes 1:1.

- **R2 — Razor-Thin JNI Host Bridge (`mahayana_android_host`)**:
  - Replace the 31,679 LOC / 21-file / 486-RPC / 72-table hand-rolled host with a razor-thin JNI adapter (`mobile/android/rust/mahayana_android_host/src/` **`<= 4,000 LOC`**) preserving the 4 JNI exports (`Java_com_ombhrum_fabushi_core_MahayanaHost_{nativeCreate,nativeCreateTest,nativeDispatch,nativeDestroy}`) and C ABI shims.
  - Delegate all HTTP, Split-Key V2 Auth, WebSocket (`WsTransport`/`WsChannel` with real-time event queue/drain into Kotlin), PTS Sync (`ClientSyncCoordinator`), SQLite persistence (`LocalStore` + `SessionPersistenceBridge`), E2EE (`api_e2ee` + `E2eeManager`), User Vault (`api_user_vault`), Bots (`api_miniapps`), Unified Workflows & Cron (`/api/v1/fabushi/workflows*`, `/api/v1/fabushi/cron*`, `/api/v1/fabushi/schedules/preview`), Remote Computers (`/api/v1/computers/*` + `try_claim_local_command_execution`), Billing (`BillingClient`), Marketplace (`api_marketplace`), and `opencode_core` resilience (`Attempt`/`Ticket`, `DraftJournal`, `WireError`, `LineReveal`) directly to Desktop's `TelegramClient` and `opencode_core`.
  - Delete all hand-rolled parallel/duplicate Rust modules: `hermes.rs`, `magpie.rs`, `coding_agent.rs`, `messaging.rs`, `wallet.rs`, `e2ee.rs`, `waveform.rs`, `resilience.rs`, `telegram_ext.rs`, `fabushi_miniapp.rs`, `computer.rs`, `community.rs`, `content_hub.rs`, `fapp.rs`, `billing.rs`, `integrations.rs`, `workflows.rs`, `user_vault.rs`, `local_cards.rs`, `theme.rs`, and legacy V1 `lib.rs` bloat (`AUTH_TEST_ONLY`, hardcoded 6-plugin HTML runtime, `feature.messaging.execute` legacy v2).
  - Own a bounded multi-thread Tokio runtime (2 worker threads) inside the JNI host handle and drive `WsTransport` natively in Rust so Kotlin never manages raw WebSocket sockets or PTS math.

- **R3 — Eliminate Parallel Mika App Stack & Distill `:phone-control`**:
  - Remove `:mika-core` and `:mika-agent` from `mobile/android/settings.gradle`, `mobile/android/app/build.gradle`, and delete `mobile/android/mika-core/` and `mobile/android/mika-agent/` (eliminating `rootfs.tar.xz` 56 MB, `libproot.so`, `libproot_loader.so`, `libmikarun.so`, MLKit OCR, ZXing, protobuf/OpenTelemetry, `xterm.js`, 7 Activities, 10 Services, 28 permissions).
  - Remove `FabushiApplication : MikaApp()` inheritance, `TelegramMikaChannel.kt`, `TelegramMikaChannelBridge.kt`, `MIKA_WORKSPACE`, `BuiltInMikaControlFallbackScreen`, and all Mika UI cards/bridges from `:app`.
  - Create a focused, headless Android library module **`:phone-control`** (`mobile/android/phone-control/`, namespace `com.ombhrum.fabushi.phonecontrol`, **`<= 1,500 LOC`** main Kotlin) containing ONLY Option-1 Accessibility-first device control:
    - `com.wangzan101.mika.a11y.MikaAccessibilityService` manifest-stability shim extending `PhoneAccessibilityService` so upgrading v2.8.0 users retain granted Accessibility permission without re-enabling.
    - `PhoneAccessibilityService` / `ScreenAccessibility` (API 30+ `AccessibilityService.takeScreenshot` -> PNG/JPEG base64 data URL, `dispatchGesture` tap/double-tap/long-press/swipe/scroll, `performGlobalAction` back/home/recents/notifications/quick_settings).
    - `ScreenReader` + `UiTree` + `UiTreeJson` (`@e1..@eN` interactive element tree, `isPassword` redaction, mapping to Desktop `AccessibilityNodeDto`).
    - `NodeIds` (bounded `@eN` live node snapshot buffer) and `ClickFallback` (coordinate-to-clickable-node fallback with inline irreversible-action guard for pay/send/delete/confirm).
    - `PhoneControlExecutor` (headless deterministic executor mapping Desktop's `RemoteComputerOp` JSON contract to Android OS actions: `GetCapabilities`, `CaptureScreen`/`CaptureFrame`, `AccessibilityTree`, `SemanticAction`, `TargetedAction`, `GuiInput`/`MouseAction`/`PointerEvent`, `KeyboardAction`/`KeyEvent`, `ListApps`, `open_app`, `ClipboardGet`/`ClipboardSet`, `TestConnection`; fail-closed `SHELL_UNAVAILABLE_WITHOUT_ADB` for `ShellExec`).
  - Zero Bucket-A imports, zero Compose UI, zero LLM loop, zero dangerous runtime permissions (only `BIND_ACCESSIBILITY_SERVICE` + `<queries>` for `ACTION_MAIN`/`CATEGORY_LAUNCHER`).

- **R4 — Unified Bot Native Phone-Control Integration**:
  - Register the Android device as a `LocalDevice` node via Rust `TelegramClient` -> `POST /api/v1/computers/local/register` (`device_id`, `display_name`, `os_name: "Android <release>"`, `resolution: "<w>x<h>"`) whenever Phone Control is enabled and authenticated.
  - Subscribe to Rust `WsChannel` events for Desktop Phase-3 `UpdateEvent::ComputerCommandDispatched(PendingComputerCommandDto)` and `UpdateEvent::ComputerCommandCancelled { command_id, computer_id }`, plus fallback `GET /api/v1/computers/local/poll` (3–5s interval ONLY when WS is disconnected).
  - Deduplicate every command strictly At-Most-Once via Rust `try_claim_local_command_execution(&command_id)` before execution.
  - Enforce `ComputerRunPolicy` (`AskEveryTime` [default], `AllowReadOnly`, `AlwaysAllowAuthorized`, `Disabled`):
    - When `requires_user_approval && !approved`, show a top-level `PendingPhoneControlApprovalBanner` displaying caller bot label, human-readable operation summary, and `允许一次` (Approve) / `拒绝` (Deny) actions within the server's 90s Phase-A approval window; dismiss immediately on `ComputerCommandCancelled`.
    - On Approve, call `POST /api/v1/computers/commands/{command_id}/approve` (`approved: true`), execute locally via `:phone-control` `PhoneControlExecutor`, and report `RemoteComputerCommandResult` via `POST /api/v1/computers/commands/{command_id}/complete`.
  - Allow unified Fabushi Bots (`@fabushi_ai_bot`, `@fabushi_bot`, custom user bots) to invoke Android phone-control tools seamlessly with zero separate Mika agent.

- **R5 — Radical Mobile UI Simplification (3-Tab Telegram iOS + Desktop Triad)**:
  - Strictly **3 primary bottom tabs** on phone (`< 700dp`) and a compact 3-item navigation rail on tablet (`>= 700dp`):
    1. **`消息` (Chats)**: Unified human + bot + group + channel chat list (Telegram iOS aesthetic: search bar, folder filter pills, pinned/muted/unread badges, swipe actions, compose FAB/button for New Chat / New Group / New Channel / New Bot / Add Contact, Multi-Account switcher).
    2. **`任务` (Tasks / Workflows)**: Mobile-first Scheduled Tasks & Workflows manager (see R6).
    3. **`设置` (Settings)**: Consolidated single-entry Settings (see R8).
  - Permanently delete all redundant, parallel, and desktop-bloat UI surfaces:
    - Hamburger `OpenBotWorkspaceDrawer` (11-link duplicate nav)
    - 4th `智能体` bottom tab (`BotFatherWorkspaceScreen` 7-icon rail)
    - `MIKA_WORKSPACE` & `BuiltInMikaControlFallbackScreen`
    - `OrcaWorkspaceScreen` (24 hardcoded bot templates)
    - `CommunityScreens` (3,229L Bluesky clone)
    - `ContentHubOrcaScreens` (2,737L book/music/game/creations hub)
    - `GlobalDharmaMiniAppScreen` + `GlobalDharmaHostShell` + `GlobalDharmaCommercePanel`
    - `TonWalletScreen`
    - `FlowerFruitPlushAvatar`, `OpenBotAppearanceStudio`, `OpenBotBackdropCanvas`
    - `MarketplaceViewModel` (V1 legacy), `SharedMessagingModels` (legacy)
    - `HermesMagpieComputerScreens`, bloated `MuseInspectorSheet` (1,534L), and all dead/aliased `TelegramSubScreen` enum variants (`HERMES_STUDIO`, `MAGPIE_GATEWAY`, `CLOUD_COMPUTER`, `CALLS_HISTORY`).
  - **Preserve** `MiniAppWebMcpSurface.kt`, `MiniAppPlatformBridge.kt`, and `MiniAppWebMcpSurfaceTest.kt` intact so `docs/specs/global-dandelion-miniapp-contract.md` (`AND-GD-01..05`) and `.github/workflows/miniapp-contract-ci.yml` stay 100% green.

- **R6 — Mobile-First Scheduled Tasks & Workflows UI (`定时任务`)**:
  - Backed 100% by Desktop's canonical `/api/v1/fabushi/workflows*`, `/api/v1/fabushi/cron*`, and `/api/v1/fabushi/schedules/preview` endpoints via Rust `TelegramClient` (zero local Mika AlarmManager, zero local Rust cron engine).
  - Present a clean mobile card list in the `任务` tab:
    - Each card displays name, target bot badge, human-readable schedule summary (`next_run_formatted` / Cron + IANA timezone), enabled/pause toggle switch, last run status badge, and `立即运行` (Run Now) button.
    - Tapping a card opens a clean detail/history bottom sheet showing recent runs (`WorkflowRunReport` traces, `llm_tokens_used`, duration, error) and interactive **HumanCheckpoint Approval / Takeover Resume** buttons (`POST /api/v1/fabushi/workflows/runs/{run_id}/resume`) when a run is paused awaiting approval.
    - `+ 新建定时任务` opens a focused mobile bottom sheet with preset schedule chips (Daily / Weekly / Monthly / Custom Cron + timezone) validated live via `/api/v1/fabushi/schedules/preview`, target bot picker, and task prompt/description — zero desktop node-graph canvas, zero raw JSON step editor, zero 44-day calendar bloat.

- **R7 — Lean Unified Chat Screen & Bot Experience**:
  - Rebuild `TelegramChatScreen` and `TelegramComposer` cleanly (Telegram iOS aesthetic) supporting both human peers (DMs, groups, channels) and unified AI bots (`@fabushi_ai_bot`, `@fabushi_bot`, custom Fabushi bots):
    - Message list: text & rich Markdown bubbles, reply previews, forwarded header, edited/timestamp/read receipts, reactions, media/image/file/voice playback, polls, inline bot keyboards (`callback_query`), streaming bot replies (`LineReveal` / live deltas), pinned message banner, in-chat search bar, and message context sheet (Reply, Copy, Edit, Forward, Pin, Delete, React).
    - Bot-native controls (shown cleanly only on bot chats): compact execution/model status pill (`云端` + active model, tapping opens a compact model/mode selector sheet), `/` slash-command suggestions, `@` mention autocomplete, stop-generation button while streaming, and inline `PendingPhoneControlApprovalBanner` when a bot requests phone control.
    - Compact Chat/Bot Info bottom sheet (peer/bot avatar, bio/persona, mute/pin/clear/export, bot model override, bound phone-control status, and MiniApp launcher if the bot has an attached MiniApp).
    - Live real-time message delivery, typing indicators, read receipts, and PTS gap sync driven strictly by Rust `WsTransport`/`WsChannel` + `ClientSyncCoordinator` (permanently deleting the 1,475-line Kotlin OkHttp WebSocket engine).

- **R8 — Consolidated Single-Entry Settings**:
  - Clean Telegram iOS grouped list inside the `设置` tab with zero duplicated entries:
    1. **Account & Profile**: Profile editor (name, username, bio) + Multi-Account switcher + Logout.
    2. **Appearance & Language**: Theme mode (System / Light / Dark), font size, language (`zh-CN` / `en`).
    3. **Privacy & Security**: App Passcode lock, Split-Key V2 Vault status & device sync, Active Sessions (list & revoke).
    4. **Notifications, Storage & Network**: Notification toggles, local SQLite/media cache clear, Server Endpoint & Proxy config.
    5. **AI Providers & Subscription** *(single unified page replacing 4 old UIs)*: Fabushi Subscription plan/quota summary (`BillingClient`), Cloud Hosting credential mode (`PlatformGateway` / `CustomApiKey`), BYOK provider list/upsert/delete, and usage limits.
    6. **Phone Control (`手机控制`)**: Single card showing Accessibility Service status (1-tap open Android Accessibility Settings), paired `LocalDevice` node status, `ComputerRunPolicy` selector (`每次询问` / `自动允许只读` / `始终允许已授权` / `禁止运行`), and kill-switch toggle.
    7. **Bots & Connectors (`助手与连接器`)**: Single discovery sheet to browse/connect Marketplace MCP connectors (`api_marketplace`), browse installed bots, or create a new Fabushi Bot (`create_fabushi_bot` / NL create).
    8. **About & Updates**: App version (`3.0.0`), GitHub OTA Update checker (`AndroidUpdateViewModel`, `githubRelease` only).

- **R9 — Modular Slim Kotlin Architecture (`>= 50%` Codebase Reduction; >90% Total Reduction)**:
  - Decompose the 15,662-line `TelegramViewModel.kt` god class into focused, single-responsibility repositories & ViewModels:
    - `KernelBridge` / `FabushiKernelClient` (thin typed wrapper over `MahayanaHost.dispatch` + Rust WS event loop collector)
    - `AuthViewModel` (Split-Key V2 login/register, 2FA, Alipay, multi-account, passcode)
    - `ChatListViewModel` (dialogs, folders, search, create chat/group/bot)
    - `ChatViewModel` (active chat messages, streaming, composer, media, polls, bot controls)
    - `TasksViewModel` (unified workflows/cron list, preview, create/toggle/run/resume)
    - `SettingsViewModel` (profile, appearance, privacy/vault/sessions, providers/billing, marketplace, phone-control policy)
    - `PhoneControlCoordinator` (lifecycle-safe registration + WS `ComputerCommandDispatched` -> approval state -> `PhoneControlExecutor` -> `complete_computer_command`)
  - Enforce hard LOC budgets:
    - `:app` `src/main/java` **`<= 22,000 LOC`** (down from 76,548 LOC; `>= 71%` reduction)
    - `:phone-control` `src/main/java` **`<= 1,500 LOC`** (down from 180,804 LOC across `:mika-core` + `:mika-agent`; `> 99%` reduction)
    - Total Android main Kotlin (`:app` + `:phone-control`) **`<= 24,000 LOC`** (down from 257,352 LOC; **`> 90%` reduction**)
    - No single Kotlin file in `:app` or `:phone-control` exceeds `2,000 LOC`.

- **R10 — Packaging, 16KB ELF Alignment, OTA Compatibility & CI/Release Pipeline**:
  - Bump canonical version to **`3.0.0`** and **`versionCode = 30000`** across `mobile/android/app/build.gradle`, `mobile/android/rust/Cargo.toml`, `mobile/android/rust/mahayana_android_host/Cargo.toml`, and Kotlin version constants.
  - Keep `applicationId = "com.ombhrum.fabushi"`, `minSdk = 29`, `compileSdk = 37`, `targetSdk = 37`, `FileProvider` authority `${applicationId}.media`, and `githubRelease` `REQUEST_INSTALL_PACKAGES` manifest permission unchanged so existing v2.8.0 installs upgrade cleanly via OTA.
  - Remove `androidResources.noCompress += 'xz'` and switch `packaging.jniLibs.useLegacyPackaging = false` in `mobile/android/app/build.gradle` for Play Store 16KB uncompressed `.so` compliance.
  - Update `scripts/package_android_release.py`:
    - Remove hardcoded Mika sandbox assertions (`libmikarun.so`, `libproot.so`, `libproot_loader.so`, `assets/runtime/rootfs.tar.xz` `ZIP_STORED` check).
    - Rename release APKs to `Fabushi-Android-{tag}-{variant}.apk` (verified 100% OTA-compatible with `AndroidUpdateViewModel.kt:238-269`) and emit valid `dist/fabushi-android-update.json` (`schemaVersion: 1`, `version: "3.0.0"`, `versionCode: 30000`, `apk`, `sha256`, `size`) + `dist/SHA256SUMS`.
    - Preserve strict 16KB ELF64 `PT_LOAD p_align >= 0x4000` checks on `lib/arm64-v8a/libmahayana_app_host.so` and `lib/x86_64/libmahayana_app_host.so`, `zipalign -P 16 -f 4`, AXML/`aapt2` version parity, and `apksigner verify --verbose`.
  - Update `.github/workflows/ci.yml` and `.github/workflows/release.yml` (replace `:mika-core:*` / `:mika-agent:*` with `:phone-control:testDebugUnitTest`, update Rust cache workspace path to `mobile/android/rust`, update release titles to `Fabushi Android`). Keep `.github/workflows/miniapp-contract-ci.yml` green.
  - Update `AGENTS.md` (L7) and `docs/specs/spec-first-ai-development.md` (L6) repository scope wording from `(:mika-core, :mika-agent)` to `(:phone-control)` and prune obsolete Mika-specific E2E scripts (`e2e/` / `scripts/verify_v260_opaque_e2e.py`).

- **R11 — Verification, Security & Post-Test Memory Hygiene**:
  - Run full local verification before delivery:
    1. Rust unit & contract tests: `cargo test` in `mobile/android/rust/mahayana_android_host`.
    2. 16KB NDK cross-build + host JVM `.so`: `bash scripts/build_rust_android.sh` (verifying `arm64-v8a`, `x86_64`, and `host-lib` `.so` outputs + `PT_LOAD p_align >= 0x4000`).
    3. Android Gradle unit tests: `./gradlew --max-workers=1 :phone-control:testDebugUnitTest :app:testDebugUnitTest` (explicitly verifying `MiniAppWebMcpSurfaceTest` passes).
    4. Sequential APK builds: `./gradlew --max-workers=1 :app:assembleDebug`, then `:app:assembleRelease`, then `:app:assembleGithubRelease` (never parallel R8).
    5. Packaging verification: validate APK contents, 16KB alignment, version metadata (`3.0.0` / `30000`), and OTA JSON schema with `scripts/package_android_release.py`.
  - Execute mandatory post-test memory & artifact cleanup per `AGENTS.md` (`./gradlew --stop`, kill `GradleDaemon`/`KotlinCompileDaemon`, `rm -rf mobile/android/rust/mahayana_android_host/target dist release-signing`, confirm via `jps -l` and `free -h`).

- **R12 — Release Delivery**:
  - Commit all changes cleanly (zero committed `jniLibs/*.so`, zero keystores, zero build artifacts), push to `origin/main` (or open PR if branch protection requires), create and push annotated tag `v3.0.0`, and verify GitHub Actions CI & Release workflow / GitHub Release with verified APKs, `fabushi-android-update.json`, and `SHA256SUMS`.

## 5. Current state

| Dimension | Current Baseline (`v2.8.0` / `0b3bdd1`) |
|---|---|
| **Gradle Modules** | 3 (`:app`, `:mika-core`, `:mika-agent`) |
| **Main Kotlin/Java/AIDL LOC** | **257,352 LOC** (`:app` 76,548 + `:mika-agent` 116,126 + `:mika-core` 64,678) |
| **Test Kotlin LOC** | 140,167 LOC (`:app` 26,387 + `:mika-agent` 49,601 + `:mika-core` 64,179) |
| **Rust LOC (`mobile/android/rust/`)** | **114,933 LOC** (`mahayana_android_host` 31,679 `src/` + 22,631 `tests/`; stale vendor `v1.2.0` 60,623 incl. deleted `magpie_gateway` 12,814) |
| **JNI RPC Surface / SQLite Tables** | 486 RPCs (152 dead in Kotlin `src/main`), 72 SQLite tables, 0 Rust WS (1,475L Kotlin OkHttp WS in `TelegramViewModel.kt`) |
| **Largest File** | `TelegramViewModel.kt` (**15,662 LOC**, 558 functions, 138 state fields) |
| **APK Binary Bloat** | **56 MB** uncompressed `assets/runtime/rootfs.tar.xz` + `libproot*`/`libmikarun` + MLKit OCR + protobuf + 28 merged Mika permissions |
| **UI Entrypoints** | 4 bottom tabs + 11-link hamburger drawer + 19 `TelegramSubScreen` entries + 4 AI provider UIs + 4 scheduled-task stacks + 3 MiniApp hosts |
| **Upstream Desktop Sync** | Frozen at `889246e4621e` (`v1.2.0`); 25+ Desktop releases behind `bhrumom/gpui-fabushi@4af5cec6` (`v2.27.0`) |

## 6. Target state

| Dimension | Target (`v3.0.0` / `versionCode = 30000`) |
|---|---|
| **Gradle Modules** | **2** (`:app`, `:phone-control`) |
| **Main Kotlin LOC** | **`<= 24,000 LOC`** (`:app <= 22,000` + `:phone-control <= 1,500`; **`> 90%` reduction**) |
| **Rust Architecture** | Canonical **10-crate** Desktop closure synced from `gpui-fabushi@4af5cec6` + **`<= 4,000 LOC`** razor-thin `mahayana_android_host/src/` (`~87%` cut in hand-rolled Rust) |
| **Transport & Sync** | 100% Rust `TelegramClient` (`reqwest`+`webpki-roots`, `WsTransport`/`WsChannel`, `ClientSyncCoordinator`, `LocalStore` WAL SQLite, `opencode_core`); **0** Kotlin WebSocket code |
| **Phone Control** | Headless `:phone-control` (`<= 1,500 LOC`, 0 dangerous permissions) registered as `LocalDevice` node consuming Phase-3 `UpdateEvent::ComputerCommandDispatched` + `RemoteComputerOp` with user approval banner |
| **APK Packaging** | **0 MB** `rootfs.tar.xz`/PRoot/MLKit bloat; `useLegacyPackaging = false`; 16KB ELF aligned; `Fabushi-Android-v3.0.0-{githubRelease,release,debug}.apk` |
| **UI Navigation** | Strictly **3 bottom tabs** (`消息`, `任务`, `设置`), zero drawer, zero parallel agent tabs, 1 unified AI Providers/Subscription page, 1 unified Scheduled Tasks/Workflows UI |

## 7. Architecture and ownership boundaries

```mermaid
flowchart TB
    subgraph AndroidUI["Layer 3 — Slim Android UI & ViewModels (:app <= 22k LOC)"]
        Tabs["3-Tab Shell\n消息 (Chats) | 任务 (Tasks) | 设置 (Settings)"]
        Approval["PendingPhoneControlApprovalBanner\n(90s Phase-A Approval UI)"]
        MiniApp["MiniAppWebMcpSurface + Bridge\n(AND-GD-01..05 Preserved)"]
        VMs["Modular ViewModels\nAuth | ChatList | Chat | Tasks | Settings | PhoneControlCoordinator"]
    end

    subgraph PhoneCtrl["Android OS Device Capability (:phone-control <= 1.5k LOC)"]
        A11y["MikaAccessibilityService -> PhoneAccessibilityService\nScreenReader | NodeIds | ClickFallback"]
        Exec["PhoneControlExecutor\n(RemoteComputerOp -> Android OS Primitives)"]
    end

    subgraph JniBridge["Layer 2 — Razor-Thin JNI Bridge (mahayana_android_host <= 4k LOC)"]
        JNI["MahayanaHost JNI (4 exports)\nBounded 2-thread Tokio Runtime + JSON-RPC Router + Event Queue"]
    end

    subgraph DesktopKernel["Layer 0/1 — Canonical Desktop Single Kernel (10 Synced Crates @ 4af5cec6)"]
        Client["gpui_telegram_client (local-remote-engine OFF, webpki-roots)\nTelegramClient | HttpClient | WsTransport | ClientSyncCoordinator | LocalStore"]
        Proto["gpui_telegram_proto + gpui_telegram_core + opencode_core + fabushi_subscription\n+ community(sqlite) + media + atproto_core + fabushi-messaging-core + node-agent-coordinator(ring)"]
    end

    subgraph Cloud["Fabushi Cloud Server (bhrumom/gpui-fabushi)"]
        API["/api/v1/{auth,chats,messages,ws,fabushi/workflows,fabushi/cron,computers,billing,marketplace}"]
        Bots["Track-1 & Track-2 Cloud Bots\nPer-User Isolated UserBotEngines(uid, bot_id)"]
    end

    Tabs --> VMs
    Approval --> VMs
    MiniApp --> VMs
    VMs -->|"MahayanaHost.dispatch / pollEvents"| JNI
    VMs -->|"On Approved ComputerCommand"| Exec
    Exec --> A11y
    JNI --> Client
    Client --> Proto
    Client <-->|"HTTPS (rustls+webpki) & WSS (/api/v1/ws)"| API
    API <--> Bots
    Bots -.->|"Phase-3 ComputerCommandDispatched"| API
```

### Ownership Boundaries
- **Desktop Canonical Rust Kernel (`gpui_telegram_vendor/`)**: Sole owner of protocol DTOs, Split-Key V2 auth cryptography, HTTP requests, WebSocket framing/reconnect/heartbeat, PTS sync gap buffering, SQLite message/chat/side-chat/session persistence, At-Most-Once remote command dedupe (`try_claim_local_command_execution`), and `opencode_core` attempt/queue/reveal/draft primitives. Treated as read-only upstream mirror updated strictly via `scripts/sync_desktop_kernel.sh`.
- **Android JNI Host (`mahayana_android_host`)**: Owns ONLY JNI marshaling, the 2-thread Tokio runtime, mapping consolidated JSON-RPC methods to `TelegramClient` / `opencode_core`, draining `WsChannel` `WsServerFrame`s into an inbound event queue for Kotlin, and persisting lightweight Android app preferences (passcode hash, local multi-account index). Contains **zero** hand-rolled HTTP/WS/crypto/agent/cron logic.
- **`:phone-control` Module**: Owns ONLY Android AccessibilityService lifecycle, UI tree snapshot + password redaction, API 30+ `takeScreenshot`, gesture/key/app/clipboard execution, irreversible-action guard, and `RemoteComputerOp` JSON dispatch. Zero networking, zero Compose UI, zero LLM/prompt logic.
- **`:app` Module**: Owns ONLY Jetpack Compose UI, modular ViewModels, lifecycle orchestration, Android media/voice recording & playback, `MiniAppWebMcpSurface` WebView boundary (`AND-GD-01..05`), `PhoneControlCoordinator` approval UX, and `AndroidUpdateViewModel` OTA flow. Contains **zero** OkHttp WebSocket engines, **zero** PTS sync state machines, and **zero** parallel agent loops.

## 8. Interfaces / contracts / schemas / data flow

### 8.1 Desktop Kernel Vendor Sync Contract (`scripts/sync_desktop_kernel.sh`)
- Inputs: `--source <path-to-gpui-fabushi>` (default `/tmp/gpui-fabushi`), pinned commit verification (`4af5cec6`).
- Copies exact 10 crates into `mobile/android/rust/gpui_telegram_vendor/{crates,inherited}/`, writes `mobile/android/rust/gpui_telegram_vendor/VENDOR_SOURCE.txt` (repo, commit SHA, date, patch list), removes any stale crates (`magpie_gateway`, `fabushi_miniapp`), and applies the 4 idempotent Android NDK patches from **R1**.

### 8.2 Consolidated JNI Bridge Contract (`MahayanaHost`)
Preserves the exact existing 4 native JNI symbols in `com.ombhrum.fabushi.core.MahayanaHost`:
- `nativeCreate(appDataDir: String): Long`
- `nativeCreateTest(appDataDir: String): Long`
- `nativeDispatch(handle: Long, requestJson: String): String`
- `nativeDestroy(handle: Long)`

Request envelope: `{"method": "<namespace>.<op>", "params": { ... }}` -> Response envelope: `{"ok": true, "data": <Value>}` or `{"ok": false, "error": {"code": "<string>", "message": "<string>", "retryable": <bool>}}` (mapped via `opencode_core::WireError`).

See **Section 18 (Canonical v3 JNI RPC & Event Stream Contract)** for the complete, locked method inventory, request/response field schemas, and event-stream specification shared by Rust (`mahayana_android_host`) and Kotlin (`:app`).

### 8.3 Scheduled Tasks / Workflows Wire Contract (1:1 Desktop Parity)
- Canonical routes:
  - `GET/POST /api/v1/fabushi/workflows`, `POST /api/v1/fabushi/workflows/validate`
  - `GET/PUT/PATCH/DELETE /api/v1/fabushi/workflows/{id}`
  - `POST /api/v1/fabushi/workflows/{id}/{run,pause,resume}`, `GET /api/v1/fabushi/workflows/{id}/runs`
  - `GET /api/v1/fabushi/workflows/runs/{run_id}`, `POST /api/v1/fabushi/workflows/runs/{run_id}/resume`
  - `POST /api/v1/fabushi/schedules/preview` (`{ expression, timezone?, count?: 1..50 }` -> `{ schedule, count, runs }`)
  - `GET/POST /api/v1/fabushi/cron[?bot_id=]`, `PATCH/DELETE /api/v1/fabushi/cron/{id}`, `POST /api/v1/fabushi/cron/{id}/run`, `GET /api/v1/fabushi/cron/{id}/history`
- Wire DTOs: `WorkflowDto` (`id`/`workflow_id`, `name`, `description`, `owner_bot_id?`, `enabled`, `mode`, `schedule?: ScheduleSpec`, `misfire_policy`, `next_run_at_ms`, `next_run_formatted`, `last_run_id?`, `last_run_status?`, `last_run_at_ms?`), `ScheduleSpec` (`OnceAt { run_at_ms }` | `Interval { every_ms, first_run_at_ms }` | `Cron { expression, timezone? }`), `WorkflowRunReport` (`run_id`, `status`, `dry_run`, `llm_tokens_used`, `steps_executed`, `duration_ms`, `traces`, `pending_takeover?`, `pending_approval_reason?`, `error?`), `HermesCronJobDto`.

### 8.4 Unified Bot Phone-Control Wire Contract (Desktop Phase-3 Parity)
- **Node Registration**: `POST /api/v1/computers/local/register` -> `RegisterLocalComputerRequest { device_id, display_name, ip_address, os_name, resolution }` -> `ComputerNodeDto`.
- **Command Dispatch**:
  - Real-time WS: `UpdateEvent::ComputerCommandDispatched(PendingComputerCommandDto)` & `UpdateEvent::ComputerCommandCancelled { command_id, computer_id }`.
  - Fallback poll (only while WS disconnected): `GET /api/v1/computers/local/poll`.
- **Approval & Result**:
  - `POST /api/v1/computers/commands/{command_id}/approve` (`ApproveComputerCommandRequest { approved: bool }`) -> `PendingComputerCommandDto`.
  - `POST /api/v1/computers/commands/{command_id}/complete` (`RemoteComputerCommandResult { command_id, node_id, ok, exit_code, stdout, stderr, entries, data_url?, duration_ms }`).
- **`RemoteComputerOp` (`#[serde(tag = "op", rename_all = "snake_case")]`) -> `:phone-control` `PhoneControlExecutor` 1:1 Mapping**:

| `RemoteComputerOp` Variant | Read-Only | Android `:phone-control` Implementation |
|---|:---:|---|
| `GetCapabilities` / `TestConnection` / `ListPresence` | Yes | Return Android OS version, screen dimensions, Accessibility enabled state, supported op list |
| `CaptureScreen` / `CaptureFrame` | Yes | API 30+ `AccessibilityService.takeScreenshot` -> downscaled JPEG/PNG `data:image/...;base64,...` in `data_url` (API 29 returns structured `SCREENSHOT_REQUIRES_API_30`) |
| `AccessibilityTree { max_depth? }` | Yes | `ScreenReader.read()` -> JSON array of Desktop-compatible `AccessibilityNodeDto` + `@e1..@eN` refs in `stdout` (passwords redacted) |
| `SemanticAction { element_id, action, value? }` | No | Lookup `@eN` in `NodeIds` -> `ACTION_CLICK` / `ACTION_LONG_CLICK` / `ACTION_SET_TEXT` / `ACTION_SCROLL_*` / `ACTION_FOCUS` |
| `GuiInput` / `MouseAction` / `PointerEvent` | No | `dispatchGesture` tap, double-tap, long-press, swipe, scroll (+ `ClickFallback` with irreversible-action guard) |
| `KeyboardAction` / `KeyEvent` | No | Focused-node `ACTION_SET_TEXT` for `text`; `performGlobalAction` for `back`/`home`/`recents`/`notifications`/`quick_settings` |
| `ListApps` | Yes | `PackageManager.queryIntentActivities(ACTION_MAIN/CATEGORY_LAUNCHER)` -> JSON package/label list in `entries` & `stdout` |
| `TargetedAction` | No | Launch package (`open_app` via `getLaunchIntentForPackage`) or targeted `@eN`/coordinate gesture |
| `ClipboardGet` / `ClipboardSet` | Get=Yes | `ClipboardManager` primary clip read/write |
| `ShellExec` | No | Fail-closed `ok=false, exit_code=126, stderr="SHELL_UNAVAILABLE_WITHOUT_ADB"` |

### 8.5 MiniApp WebView Bridge & OTA Update Contracts (Preserved)
- `fabushi.miniapp.tools.v1`: 100% preserved per `docs/specs/global-dandelion-miniapp-contract.md` (`AND-GD-01..05`, `MiniAppWebMcpSurfaceTest`).
- OTA Manifest (`fabushi-android-update.json`): `schemaVersion: 1`, `repository: "fabushiandroid/fabushi-android"`, `tag: "v3.0.0"`, `version: "3.0.0"`, `versionCode: 30000`, `apk: "Fabushi-Android-v3.0.0-githubRelease.apk"`, `sha256`, `size`; verified against `applicationId = "com.ombhrum.fabushi"` and matching keystore digest.

## 9. Constraints and non-functional requirements

- **Android SDK / NDK**: `minSdk = 29`, `compileSdk = 37`, `targetSdk = 37`, NDK `27.2.12479018`, ABIs `arm64-v8a` + `x86_64` (+ host `x86_64-unknown-linux-gnu` for JVM unit tests).
- **16KB Page Alignment**: Mandatory `-C link-arg=-Wl,-z,max-page-size=16384`, ELF64 `PT_LOAD p_align >= 0x4000` verification on every `.so`, `packaging.jniLibs.useLegacyPackaging = false`, and `zipalign -P 16 -f 4`.
- **Lean Rust Profiles & Zero Repo Bloat**: `debug = 0`, `strip = "debuginfo"`, `incremental = false`, `opt-level = "z"`, `lto = "thin"`, `codegen-units = 1`, `panic = "abort"`. Never commit `jniLibs/*/libmahayana_app_host.so` or signing keystores.
- **Security & Trust Boundaries**:
  - Zero `AUTH_TEST_ONLY` or production mock auth routes.
  - Zero LLM-parameter privilege escalation: phone-control authorization is strictly enforced by `ComputerRunPolicy` + human tap in `PendingPhoneControlApprovalBanner` + `ClickFallback` irreversible-action guard.
  - Password fields (`isPassword`) are always redacted by `ScreenReader` before leaving the device.
  - `MiniAppWebMcpSurface` tears down bridge on `onPause`/`onStop`/disposal (`AND-GD-05`).
- **Build Concurrency & Memory Hygiene (`AGENTS.md`)**: Run Gradle with `--max-workers=1`, Cargo with `CARGO_BUILD_JOBS=2`, assemble R8 release variants sequentially, and immediately run daemon shutdown + `target/`/`dist/` cleanup after verification.

## 10. Failure modes and edge cases

1. **Android TLS `UnknownIssuer`**: Avoided by patching `reqwest` and `tokio-tungstenite` to `rustls-tls-webpki-roots` (never `rustls-tls-native-roots`) and installing `rustls::crypto::ring::default_provider()` at host init.
2. **`aws-lc-sys` NDK cross-compile failure**: Avoided by patching `inherited/node-agent-coordinator/Cargo.toml` to disable default `rustls` features and select `ring`.
3. **WS disconnects / duplicate command delivery**: `WsTransport` auto-reconnects with exponential backoff; while disconnected, `PhoneControlCoordinator` polls `GET /api/v1/computers/local/poll` every 4s. Every incoming `command_id` is claimed atomically via `try_claim_local_command_execution(&command_id)` so a command arriving via both WS and HTTP poll executes **at most once**.
4. **Approval timeout / cancellation race**: Server Phase-A window is 90s; on expiry/cancel, `UpdateEvent::ComputerCommandCancelled` arrives over WS and immediately dismisses `PendingPhoneControlApprovalBanner`. Late clicks fail gracefully without executing.
5. **AccessibilityService disabled or revoked on Android**: `PhoneControlExecutor` fails closed with structured `ACCESSIBILITY_SERVICE_DISABLED` error; Settings -> Phone Control surfaces a 1-tap `ACTION_ACCESSIBILITY_SETTINGS` deep link. Preserving `com.wangzan101.mika.a11y.MikaAccessibilityService` in the manifest prevents upgrade-induced revocation for v2.8.0 users.
6. **API 29 screenshot limitation**: `AccessibilityService.takeScreenshot` requires API 30+; on API 29 (`minSdk`), `CaptureScreen`/`CaptureFrame` honestly returns `ok=false, stderr="SCREENSHOT_REQUIRES_API_30"` instead of fabricating blank frames.
7. **Background / Doze restrictions**: `:phone-control` does not claim `SCHEDULE_EXACT_ALARM` or boot-start background services; scheduled tasks execute reliably on Fabushi Cloud (`FabushiScheduler`) and push notifications/results to the app.

## 11. Implementation strategy

Execute in 4 cleanly bounded waves with isolated parallel ownership where independent:
- **Wave 1 — Single Rust Kernel Sync & Thin JNI Host (R1, R2)**:
  - Write `scripts/sync_desktop_kernel.sh`, sync Desktop's 10-crate closure from `/tmp/gpui-fabushi` (`4af5cec6`), apply the 4 Android NDK patches, delete stale `magpie_gateway` & `fabushi_miniapp` vendor crates.
  - Rewrite `mobile/android/rust/mahayana_android_host` into a lean `<= 4,000 LOC` JNI bridge backed by `TelegramClient` + `opencode_core` + `fabushi_subscription`, with focused Rust unit/contract tests.
  - Verify `cargo test` + `bash scripts/build_rust_android.sh` (16KB ELF check for `arm64-v8a`, `x86_64`, and host JVM `.so`).
- **Wave 2 — `:phone-control` Extraction & Mika Stack Removal (R3)**:
  - Create `mobile/android/phone-control/` (`<= 1,500 LOC`) extracting AccessibilityService + `ScreenReader` + `UiTree`/`UiTreeJson` + `NodeIds` + `ClickFallback` + `PhoneControlExecutor` + `MikaAccessibilityService` shim + unit tests.
  - Update `mobile/android/settings.gradle` and `mobile/android/app/build.gradle` (`:phone-control` in, `:mika-core` & `:mika-agent` out, `useLegacyPackaging = false`, drop `noCompress += 'xz'`, version `3.0.0` / `30000`), delete `mobile/android/mika-core/` and `mobile/android/mika-agent/`.
- **Wave 3 — Slim 3-Tab `:app` Overhaul & Unified Phone-Control Wiring (R4, R5, R6, R7, R8, R9)**:
  - Delete all parallel/bloat `:app` files (`OpenBotWorkspaceScreens`, `CommunityScreens`, `ContentHubOrcaScreens`, `GlobalDharma*`, `TonWalletScreen`, `HermesMagpieComputerScreens`, `MuseInspectorSheet`, `FlowerFruitPlushAvatar`, `OpenBotAppearanceStudio`, `OpenBotBackdropCanvas`, `MarketplaceViewModel`, `TelegramMikaChannel*`, `TelegramViewModel` god class, etc.).
  - Build lean modular architecture (`KernelBridge`, `AuthViewModel`, `ChatListViewModel`, `ChatViewModel`, `TasksViewModel`, `SettingsViewModel`, `PhoneControlCoordinator`) and clean Telegram iOS 3-tab Compose screens (`消息`, `任务`, `设置`), unified Chat + Bot screen, mobile-first Workflows/Cron UI, Consolidated Settings, and `PendingPhoneControlApprovalBanner`.
  - Keep `MiniAppWebMcpSurface`, `MiniAppPlatformBridge`, `MiniAppWebMcpSurfaceTest`, `AndroidUpdateViewModel`, `AndroidMediaViewer`, `NativeVoiceRecorder`, `QrCodeEncoder`, and `RichMarkdownRenderer` intact and tested.
- **Wave 4 — CI, Packaging, Docs, Full Verification & v3.0.0 Release (R10, R11, R12)**:
  - Update `scripts/package_android_release.py`, `.github/workflows/{ci,release}.yml`, `AGENTS.md`, `docs/specs/spec-first-ai-development.md`, and E2E/verification scripts.
  - Run full verification suite (`cargo test`, `build_rust_android.sh`, `:phone-control:testDebugUnitTest`, `:app:testDebugUnitTest`, sequential `assembleDebug`/`assembleRelease`/`assembleGithubRelease`, `package_android_release.py` verification), perform mandatory post-test memory/daemon cleanup, update §17 Spec compliance table, commit, push, tag `v3.0.0`, and verify GitHub Actions + Release.

## 12. Verification / test strategy

1. **Rust Kernel & NDK 16KB Cross-Build**:
   - `CARGO_BUILD_JOBS=2 cargo test --manifest-path mobile/android/rust/mahayana_android_host/Cargo.toml`
   - `bash scripts/build_rust_android.sh` (verifies `arm64-v8a` + `x86_64` ELF `PT_LOAD p_align >= 0x4000` and builds `host-lib/libmahayana_app_host.so`).
   - Verify `Cargo.lock` contains **0** `aws-lc-sys`, `xcap`, `keyring`, `tantivy`, `gpui`, `axum`, `magpie_gateway`.
2. **Android Unit & Contract Tests**:
   - `cd mobile/android && ./gradlew --max-workers=1 :phone-control:testDebugUnitTest :app:testDebugUnitTest`
   - Explicitly verify `MiniAppWebMcpSurfaceTest` (`AND-GD-01..05`), `PhoneControlExecutorTest` (all `RemoteComputerOp` mappings, password redaction, irreversible-action guard, `ShellExec` fail-closed), `KernelBridge` & ViewModel tests (auth, chats/WS/PTS sync, bots, workflows/cron, phone-control approval lifecycle, OTA manifest validator).
3. **Sequential APK Assembly & Packaging Gate**:
   - `./gradlew --max-workers=1 :app:assembleDebug`
   - `./gradlew --max-workers=1 :app:assembleRelease`
   - `./gradlew --max-workers=1 :app:assembleGithubRelease`
   - Run `scripts/package_android_release.py` verification (16KB ELF check, `zipalign -P 16`, AXML/`aapt2` `3.0.0` / `30000` parity, zero Mika `rootfs.tar.xz`/`libproot*`/`libmikarun`, valid `fabushi-android-update.json`).
4. **LOC & Bloat Gate**:
   - Measure `wc -l` across `mahayana_android_host/src` (`<= 4,000`), `:phone-control/src/main` (`<= 1,500`), `:app/src/main` (`<= 22,000`), total main Kotlin (`<= 24,000`), and verify APK size drop (`>= 50 MB` smaller than v2.8.0).
5. **Mandatory Post-Test Memory Cleanup (`AGENTS.md`)**:
   - `(cd mobile/android && ./gradlew --stop) || true`
   - `jps -l | awk '/KotlinCompileDaemon|GradleDaemon/ {print $1}' | xargs -r kill || true`
   - `rm -rf mobile/android/rust/mahayana_android_host/target dist release-signing`
   - Confirm clean `jps -l` and `free -h`.

## 13. Acceptance criteria / Definition of Done

- **AC-1 (R1)**: `scripts/sync_desktop_kernel.sh` syncs the exact 10-crate closure from `bhrumom/gpui-fabushi@4af5cec6` into `mobile/android/rust/gpui_telegram_vendor/`; `magpie_gateway` & old `fabushi_miniapp` vendor dirs are deleted; `Cargo.lock` has zero `xcap`, `keyring`, `tantivy`, `aws-lc-sys`, `gpui`, or `axum`; `scripts/build_rust_android.sh` succeeds for `arm64-v8a`, `x86_64`, and host JVM with 16KB ELF alignment verified.
- **AC-2 (R2)**: `mobile/android/rust/mahayana_android_host/src/` is `<= 4,000 LOC`, delegates HTTP/WS/PTS/SQLite/Auth/Bots/Workflows/Computers/Billing/Marketplace/`opencode_core` to Desktop crates, deletes all 11+ parallel/duplicate Rust modules (`hermes.rs`, `magpie.rs`, `coding_agent.rs`, `resilience.rs`, `telegram_ext.rs`, etc.), and passes `cargo test`.
- **AC-3 (R3)**: `:mika-core` and `:mika-agent` (including `rootfs.tar.xz`, `libproot*`, `libmikarun`, MLKit, protobuf) and all `:app` Mika glue are completely deleted; `:phone-control` (`<= 1,500 LOC`, zero dangerous runtime permissions, preserves `MikaAccessibilityService` manifest shim) compiles and passes `:phone-control:testDebugUnitTest`.
- **AC-4 (R4)**: Android device registers via `computers.registerLocal`, receives `UpdateEvent::ComputerCommandDispatched` / `ComputerCommandCancelled` from Rust WS with At-Most-Once dedupe, enforces `ComputerRunPolicy` with `PendingPhoneControlApprovalBanner`, dispatches to `PhoneControlExecutor`, and reports via `computers.completeCommand` (verified by unit/integration tests).
- **AC-5 (R5)**: App navigation has strictly 3 primary tabs (`消息`, `任务`, `设置`), zero hamburger drawer, zero parallel agent/Mika/Orca/Community/ContentHub/TON/GlobalDharma screens, and `MiniAppWebMcpSurfaceTest` (`AND-GD-01..05`) passes unchanged.
- **AC-6 (R6)**: `任务` tab cleanly lists, toggles, previews schedules (`/schedules/preview`), creates/edits, triggers (`Run Now`), inspects run history, and resumes `HumanCheckpoint` approvals against Desktop's unified `/api/v1/fabushi/workflows*` + `/cron*` endpoints via Rust `TelegramClient`.
- **AC-7 (R7)**: Unified Chat screen & Composer handle humans, groups, channels, and AI bots (streaming replies, Markdown, inline keyboards, slash commands, model pill, media/polls/reactions/search) driven 100% by Rust `WsTransport` + `ClientSyncCoordinator` (zero Kotlin OkHttp WebSocket code).
- **AC-8 (R8)**: `设置` tab exposes consolidated single-entry Settings (Account/Profile, Appearance/Language, Privacy/Vault/Sessions, Notifications/Storage/Network, single AI Providers & Subscription page, Phone Control card, Bots & Connectors discovery, About/OTA Update).
- **AC-9 (R9)**: `:app` `src/main` `<= 22,000 LOC`, `:phone-control` `src/main` `<= 1,500 LOC`, total main Kotlin `<= 24,000 LOC` (`> 90%` reduction vs 257,352 LOC baseline), with no Kotlin god file `> 2,000 LOC`.
- **AC-10 (R10)**: Version is `3.0.0` / `versionCode = 30000`, `useLegacyPackaging = false`, `scripts/package_android_release.py` emits 16KB-aligned `Fabushi-Android-v3.0.0-*.apk` + valid `fabushi-android-update.json` (passing `AndroidUpdateValidator` tests), `.github/workflows/{ci,release}.yml` & `AGENTS.md` / `spec-first-ai-development.md` are updated cleanly.
- **AC-11 (R11)**: Full local verification (`cargo test`, `build_rust_android.sh`, `:phone-control:testDebugUnitTest`, `:app:testDebugUnitTest`, sequential `assembleDebug`/`assembleRelease`/`assembleGithubRelease`) passes, followed by mandatory daemon/target cleanup confirmed via `jps -l` and `free -h`.
- **AC-12 (R12)**: Changes are committed cleanly (no `jniLibs/*.so` or keystores), pushed to GitHub, tagged `v3.0.0`, and CI + Release workflows / GitHub Release succeed with verified artifacts.

## 14. Release / migration / rollback

- **v2.8.0 -> v3.0.0 Upgrade Continuity**:
  - Preserves `applicationId = "com.ombhrum.fabushi"` and signing keystore so Android treats `v3.0.0` (`30000 > 20800`) as an in-place upgrade.
  - Preserves `com.wangzan101.mika.a11y.MikaAccessibilityService` manifest component name so Accessibility permission survives upgrade.
  - Preserves `fabushi-android-update.json` schema (`schemaVersion: 1`) and `FileProvider` `${applicationId}.media` so v2.8.0 `githubRelease` users receive and install `Fabushi-Android-v3.0.0-githubRelease.apk` seamlessly.
  - Existing local Split-Key auth tokens/server URL stored in `SharedPreferences` are read cleanly by the new `AuthViewModel`; legacy `runtime.sqlite3` caches are replaced cleanly by Desktop `LocalStore` SQLite DB in `<filesDir>/fabushi_client/` (server remains authoritative source of truth for chat history, bots, and workflows).
- **Rollback**: Because v3.0.0 does not perform destructive server-side migrations and keeps Git tag history intact (`v2.8.0` at `0b3bdd1`), rollback is reverting the branch/tag or publishing a patch tag (`v3.0.1` / `30001`).

## 15. Observability / evidence

Before closing the task, record in §17:
- Exact output of `wc -l` before/after comparison for Rust (`mahayana_android_host/src`) and Kotlin (`:app`, `:phone-control`).
- Exact test counts & pass logs for `cargo test`, `build_rust_android.sh` (with 16KB `PT_LOAD` output), `:phone-control:testDebugUnitTest`, `:app:testDebugUnitTest` (incl. `MiniAppWebMcpSurfaceTest`), and sequential APK sizes (`debug`, `release`, `githubRelease`).
- Post-test cleanup proof (`jps -l` showing 0 `GradleDaemon`/`KotlinCompileDaemon`, `free -h`).
- Commit SHA, tag `v3.0.0`, GitHub Actions CI/Release run URLs, and GitHub Release URL.

## 16. References / provenance

- Canonical Desktop Repository: `bhrumom/gpui-fabushi@4af5cec6` (`v2.27.0`, 2026-12-08)
  - `AGENTS.md` (4-layer Single Kernel iron law)
  - `PRD/2026-12-04-fabushi-unified-agent-harness-fusion.md`
  - `PRD/2026-12-05-zero-token-durable-workflows.md`
  - `PRD/2026-12-08-fabushi-local-first-bot-runtime-and-dual-track-boundary.md`
- Local Governance & Contracts:
  - `AGENTS.md`
  - `docs/specs/spec-first-ai-development.md`
  - `docs/specs/SPEC_TEMPLATE.md`
  - `docs/specs/global-dandelion-miniapp-contract.md`
- Discovery Audits: Swarm board reports `#4`, `#5`, `#6`, `#10`, `#12`, `#14`.

## 17. Spec compliance record

| Requirement / AC | Status | Evidence / reason |
| --- | --- | --- |
| R1 | passed | `scripts/sync_desktop_kernel.sh` synced exact 10-crate closure from `bhrumom/gpui-fabushi@4af5cec6dd` (`v2.27.0`) into `mobile/android/rust/gpui_telegram_vendor/` with 4 Android NDK patches (`local-remote-engine` off, `rustls-tls-webpki-roots`, ring-only `node-agent-coordinator`, lean `tokio`); deleted `magpie_gateway` & `fabushi_miniapp`; `Cargo.lock` confirmed 0 `aws-lc-sys`/`xcap`/`gpui`/`keyring`/`tantivy`/`axum` (#41). |
| R2 | passed | Replaced 20 hand-rolled legacy Rust modules (31,679 LOC) with 6-file thin JNI adapter (`mahayana_android_host/src/` = **3,975 LOC** <= 4,000, 0 warnings) dispatching all 133 Section 18 RPCs + 15 `HostEvent`s directly to Desktop `TelegramClient` + `opencode_core`; 7/7 Rust contract tests & real JVM-JNI `MahayanaHostNativeJniSmokeTest` pass (#45, #49, #51). |
| R3 | passed | Deleted `mobile/android/mika-core/` & `mobile/android/mika-agent/` (-180,804 main LOC, -56 MB `rootfs.tar.xz`, `libproot*`/`libmikarun`/MLKit/protobuf) and `:app` Mika glue; created headless `:phone-control` (**1,491 LOC** <= 1,500, 0 dangerous permissions, preserves `com.wangzan101.mika.a11y.MikaAccessibilityService` manifest shim); 11/11 `:phone-control` unit tests pass (#23, #32, #51). |
| R4 | passed | Implemented `PhoneControlBridge` + `AndroidPhoneControlDriver` + `PendingPhoneControlApprovalBanner` + `PhoneControlSettingsScreen` wired to Desktop Phase-3 `computers.*` RPCs & WS `ComputerCommandDispatched`/`Cancelled` with At-Most-Once `claimCommand` dedupe and all 4 `PhoneRunPolicy` modes; verified by `PhoneControlBridgeTest`, `PhoneControlExecutorTest`, and `MahayanaHostNativeJniSmokeTest` (#26, #36, #45, #51). |
| R5 | passed | Strictly 3 primary bottom tabs (`MainTab.{CHATS,TASKS,SETTINGS}` in `FabushiAppShell.kt` + 3-item tablet rail), zero hamburger drawer, deleted 30 bloated `telegram/` screens + 8 legacy root files + `mika/`; preserved `MiniAppWebMcpSurface` & `MiniAppPlatformBridge` (`MiniAppWebMcpSurfaceTest` 1/1 + `MiniAppWebMcpSecurityContractTest` 4/4 pass) (#36, #51). |
| R6 | passed | Built mobile-first `TasksScreen.kt` (532L) + `TaskSheets.kt` (393L) + `TasksViewModel.kt` (294L) backed 100% by Desktop `/api/v1/fabushi/workflows*`, `/cron*`, `/schedules/preview`, and `HumanCheckpoint` resume; verified in `V3ViewModelsTest` (#26, #37, #51). |
| R7 | passed | Rebuilt `ChatsListScreen.kt` (639L), `ChatDetailScreen.kt` (769L), `ChatComposer.kt` (274L), `MarkdownText.kt` (218L), and `ChatsViewModel.kt` (766L) for unified humans & bots driven 100% by Rust `WsTransport`/`ClientSyncCoordinator` with 0 Kotlin OkHttp WS code (#26, #36, #51). |
| R8 | passed | Consolidated single-entry Settings (`SettingsScreen.kt`, `GeneralSettingsScreens.kt`, `AiBillingScreen.kt`, `PhoneControlSettingsScreen.kt`, `DiscoverConnectorsScreen.kt`, `SettingsViewModel.kt`) with 1 unified AI Providers/Subscription page, Phone Control node/policy card, Marketplace/Connectors, and OTA About page (#37, #51). |
| R9 | passed | Modularized 15,662L `TelegramViewModel.kt` into 4 focused ViewModels; `:app/src/main/java` = **14,730 LOC** (<= 22,000, -80.8%), `:phone-control/src/main/java` = **1,491 LOC** (<= 1,500), combined = **16,221 LOC** (<= 24,000, **-93.7%** vs 257,352 baseline), largest file 809 LOC << 2,000 (#39, #48, #51). |
| R10 | passed | Bumped version to `3.0.0` / `30000`, set `useLegacyPackaging = false`, updated `scripts/package_android_release.py` (`Fabushi-Android-{tag}-{variant}.apk`, fails closed on legacy Mika entries, 4/4 `--self-test` pass), updated `.github/workflows/{ci,release}.yml`, `AGENTS.md`, `spec-first-ai-development.md`, and purged obsolete Mika E2E harnesses (#32, #35, #51). |
| R11 | passed | All local verification passed: 7/7 Rust tests, `build_rust_android.sh` 16KB ELF OK (`arm64-v8a` 22M / `x86_64` 21M / host 21M), 29/29 Gradle+Real-JNI tests (9 suites) + `:app:compileDebugAndroidTestKotlin`, sequential `assembleDebug` (106.76 MiB) / `assembleRelease` (45.33 MiB) / `assembleGithubRelease` (45.34 MiB), signed `zipalign -P 16` + `apksigner v3` + OTA JSON dry-run, and mandatory `AGENTS.md` cleanup (`jps -l` 0 daemons, `free -h` 7.1Gi avail) (#49, #51). |
| R12 | passed | Committed `4a4be83` to `origin/main` and pushed annotated tag `v3.0.0`; all 3 GitHub Actions runs succeeded: Mini App contract (`https://github.com/fabushiandroid/fabushi-android/actions/runs/48137718712`), Android & Rust CI (`https://github.com/fabushiandroid/fabushi-android/actions/runs/48137718766`), and Release Android APKs (`https://github.com/fabushiandroid/fabushi-android/actions/runs/48137763735`); published official Release `https://github.com/fabushiandroid/fabushi-android/releases/tag/v3.0.0` with all 5 verified assets. |
| AC-1 | passed | `scripts/sync_desktop_kernel.sh` synced 10 crates @ `4af5cec6dd`; `Cargo.lock` verified clean; `build_rust_android.sh` exited 0 with `PT_LOAD p_align [#1..#4 = 0x4000]` on `arm64-v8a` & `x86_64` (#41, #49). |
| AC-2 | passed | `mahayana_android_host/src/` = 3,975 LOC (<= 4,000), 133/133 RPCs matched 1:1 with Kotlin after #48/#49 wire-contract fixes, 7/7 Rust tests pass (#44, #49). |
| AC-3 | passed | `:mika-core` & `:mika-agent` deleted; `:phone-control` = 1,491 LOC (0 `uses-permission`, preserves `MikaAccessibilityService`), 11/11 unit tests pass (#23, #32, #51). |
| AC-4 | passed | `PhoneControlBridgeTest` + `PhoneControlExecutorTest` + `MahayanaHostNativeJniSmokeTest` (`claimCommand` At-Most-Once over real JNI) all pass (#45, #51). |
| AC-5 | passed | 3-tab `MainTab` verified in `V3ViewModelsTest` & `FabushiAppShell.kt`; `MiniAppWebMcpSurfaceTest` (1/1) & `MiniAppWebMcpSecurityContractTest` (4/4) pass (#51). |
| AC-6 | passed | `TasksScreen`/`TaskSheets`/`TasksViewModel` wired 100% to `workflows.*` & `cron`; verified in `V3ViewModelsTest` & `KernelClientAndParsersTest` (#37, #51). |
| AC-7 | passed | Unified Chat & Composer driven by Rust `WsTransport`/`ClientSyncCoordinator`; 0 Kotlin OkHttp WS; streaming `isEdited` guard & flat media content mapping verified (#36, #49, #51). |
| AC-8 | passed | Consolidated Settings (`SettingsScreen` + 4 subpages + `SettingsViewModel`) verified in `V3ViewModelsTest` & release R8 build (#37, #51). |
| AC-9 | passed | Combined Android main Kotlin = 16,221 LOC (<= 24,000, -93.7%); max file 809 LOC (<= 2,000) (#39, #48). |
| AC-10 | passed | Signed `Fabushi-Android-v3.0.0-{githubRelease,release,debug}.apk` (3.0.0 / 30000, `STORED` 16KB `.so`, `legacy_mika_entries=[]`, valid `fabushi-android-update.json`) + `AndroidVersionTest` 5/5 pass (#32, #51). |
| AC-11 | passed | Full local Rust + 16KB NDK + 29/29 Gradle/JNI + sequential R8 APK + packaging verification passed; post-test cleanup confirmed (`jps -l` clean, `free -h` 7.1Gi avail, 0 `.so` in tree) (#49, #51). |
| AC-12 | passed | Clean commit `4a4be83` (0 committed `.so`/keystores), tag `v3.0.0`, CI runs `48137718712` / `48137718766` / `48137763735` all `success`, and GitHub Release `v3.0.0` (`https://github.com/fabushiandroid/fabushi-android/releases/tag/v3.0.0`) verified with `Fabushi-Android-v3.0.0-githubRelease.apk` (47,603,040 B), `Fabushi-Android-v3.0.0-release.apk` (47,586,656 B), `Fabushi-Android-v3.0.0-debug.apk` (112,007,567 B), `fabushi-android-update.json` (293 B), and `SHA256SUMS` (401 B). |

Allowed final statuses: `passed`, `blocked`, `not-applicable`.

---

## 18. Canonical v3 JNI RPC & Event Stream Contract

This section is the **single authoritative interface contract** shared between the Rust JNI adapter (`mobile/android/rust/mahayana_android_host`) and the Kotlin `:app` rewrite. All DTO field names use `snake_case` aligned 1:1 with `gpui_telegram_proto` and `gpui_telegram_client` (`bhrumom/gpui-fabushi@4af5cec6`).

### 18.1 JNI Entrypoint & Envelope

Native exports (`com.ombhrum.fabushi.core.MahayanaHost`):
- `nativeCreate(appDataDir: String): Long` — opens persistent host rooted at `appDataDir`, loads saved endpoint/session/preferences, installs `rustls::crypto::ring`, starts bounded 2-thread Tokio runtime.
- `nativeCreateTest(appDataDir: String): Long` — isolated test handle rooted at `appDataDir` (no cross-test static sharing).
- `nativeDispatch(handle: Long, requestJson: String): String` — synchronous JNI dispatch (concurrently safe under Kotlin `ReentrantReadWriteLock.readLock()`).
- `nativeDestroy(handle: Long)` — stops `WsTransport`, flushes SQLite WAL, releases handle.

Wire JSON envelopes:
- **Request**: `{"method": "<namespace>.<action>", "params": { ... }}` (`params` optional, defaults to `{}`).
- **Success**: `{"ok": true, "data": <JsonValue>}`.
- **Error**: `{"ok": false, "error": {"code": "<string>", "message": "<string>", "retryable": <bool>, "http_status"?: <u16>}}`, classified via `opencode_core::WireError` / `classify_http_response`. Secrets/tokens MUST NEVER appear in `error.message`.
- **Session Context**: The Rust host retains active `server_url`, `token`, `user_id`, and persistent `device_id` (`TailnetIdentity`) inside `TelegramClient` / `SessionPersistenceBridge`. Callers do not repeat `token` in params.

### 18.2 Event Stream Contract (`sync.pollEvents`)

Rust subscribes internally to `WsChannel::subscribe()` (`WsServerFrame`) and `WsTransport::subscribe_status()` (`ConnectionStatus`), runs `ClientSyncCoordinator::evaluate_update` on incoming `PtsPush` updates, persists deltas into `LocalStore`, and pushes normalized JSON events into a bounded ring buffer (`capacity = 512`).

`sync.pollEvents` (`params: { max_events?: u32 /* default 64 */, timeout_ms?: u64 /* 0..=10000, default 0 */ }`) returns:
```json
{
  "events": [ /* HostEvent[] */ ],
  "dropped_count": 0,
  "ws_status": "disconnected | connecting | connected | reconnecting"
}
```

Canonical `HostEvent` variants (`type`-tagged):
- `{"type": "ws_status", "status": "disconnected|connecting|connected|reconnecting", "detail"?: String}`
- `{"type": "message_new", "chat_id": i64, "pts": u64, "message": <HistoricalMessage>}`
- `{"type": "message_edit", "chat_id": i64, "pts": u64, "message": <HistoricalMessage>}`
- `{"type": "message_delete", "chat_id": i64, "pts": u64, "message_ids": [i64]}`
- `{"type": "typing", "chat_id": i64, "user_id": u64, "action": String}`
- `{"type": "read_history", "chat_id": i64, "max_id": i64, "outbox": bool}`
- `{"type": "reaction_updated", "chat_id": i64, "message_id": i64, "reactions": [ReactionDetailDto]}`
- `{"type": "pinned_changed", "chat_id": i64, "pinned_ids": [i64]}`
- `{"type": "poll_updated", "chat_id": i64, "message_id": i64, "poll": <PollCard>}`
- `{"type": "draft_updated", "chat_id": i64, "topic_id"?: i64, "draft"?: <DraftDto>}`
- `{"type": "pts_gap", "chat_id": i64, "local_pts": u64, "remote_pts": u64}`
- `{"type": "computer_command_dispatched", "command": <PendingComputerCommandDto>}` *(from `UpdateEvent::ComputerCommandDispatched`)*
- `{"type": "computer_command_cancelled", "command_id": String, "computer_id": String}` *(from `UpdateEvent::ComputerCommandCancelled`)*
- `{"type": "ws_ack", "client_nonce": u64, "message_id": i64, "pts": u64}`
- `{"type": "ws_error", "code": u16, "message": String}`

### 18.3 Complete RPC Inventory (10 Groups, 133 Methods)

#### 1. Auth & Accounts (`auth.*` — 20 methods)
| Method | Request Params (`params`) | Key Response (`data`) | Desktop Kernel Backing |
|---|---|---|---|
| `auth.status` | `{}` | `{ authenticated, server_url, user_id?, username?, device_id, passcode_enabled, ws_status }` | `TelegramClient` + `SessionPersistenceBridge` |
| `auth.setEndpoint` | `{ server_url: String }` | `{ server_url, reachable: bool, server_version?: String }` | `HttpClient::fetch_server_status` |
| `auth.kdfParams` | `{ username_or_email: String }` | `KdfParamsResponse { auth_version, auth_salt_b64, kdf_params }` | `HttpClient::get_auth_kdf_params` |
| `auth.login` | `{ username: String, password: String, two_fa_code?: String, device_name?: String }` | `{ status: "authenticated"|"2fa_required", session?: AuthResponse, challenge?: TwoFactorChallengeInfo }` *(auto Split-Key V2 Argon2id derivation via `kdfParams`, silent V1 fallback + `upgrade_split_key`)* | `HttpClient::login_split_key[_with_2fa]` / `login[_with_2fa]` |
| `auth.register` | `{ username: String, password: String, first_name?: String, last_name?: String, device_name?: String, auto_welcome?: bool }` | `AuthResponse { user_id, username, session_id, token, first_name, created_at, expires_at }` *(derives Split-Key V2 `auth_verifier_b64`, zero raw password)* | `HttpClient::register_split_key` |
| `auth.emailSendCode` | `{ email: String }` | `EmailSendCodeResponse { sent, retry_after_secs? }` | `HttpClient::email_send_code` |
| `auth.emailRegister` | `{ email: String, code: String, username: String, password: String, first_name?: String, last_name?: String, device_name?: String }` | `AuthResponse` *(Split-Key V2)* | `HttpClient::email_register_split_key` |
| `auth.alipayStart` | `{}` | `{ attempt_id, auth_url, qr_code?, expires_at_ms }` | `HttpClient::alipay_start` |
| `auth.alipayPoll` | `{ attempt_id: String }` | `{ status, session?: AuthResponse }` | `HttpClient::alipay_poll` |
| `auth.logout` | `{}` | `{ logged_out: true }` *(stops WS, clears active session token)* | `HttpClient::logout` + `WsTransport::stop` |
| `auth.me` | `{}` | `UserMeResponse / UserProfileDto { user_id, username, first_name, last_name?, bio?, avatar_url? }` | `HttpClient::get_my_profile` / `get_me` |
| `auth.updateProfile` | `{ first_name?: String, last_name?: String, username?: String, bio?: String }` | `UserProfileDto` | `HttpClient::update_user_profile` |
| `auth.accountsList` | `{}` | `{ active_account_id?: String, accounts: [AccountSessionRecord] }` | `SessionPersistenceBridge` |
| `auth.accountSwitch` | `{ account_id: String }` | `{ switched: true, active_account: AccountSessionRecord }` *(rebinds token & reconnects WS)* | `SessionPersistenceBridge` + `TelegramClient` |
| `auth.accountRemove` | `{ account_id: String }` | `{ removed: true, accounts: [AccountSessionRecord] }` | `SessionPersistenceBridge` |
| `auth.passcodeSet` | `{ passcode?: String /* null/empty clears */, current_passcode?: String }` | `{ passcode_enabled: bool }` *(Argon2id salted hash stored locally)* | Local host persistence (`argon2`) |
| `auth.passcodeVerify` | `{ passcode: String }` | `{ valid: bool }` | Local host persistence (`argon2`) |
| `auth.sessionsList` | `{}` | `{ sessions: [SessionDto] }` | `HttpClient::list_sessions` |
| `auth.sessionRevoke` | `{ session_id: String }` | `{ revoked: true }` | `HttpClient::revoke_session` |
| `auth.sessionsRevokeOthers` | `{}` | `{ revoked: true }` | `HttpClient::revoke_other_sessions` |

#### 2. Realtime WS & Sync (`sync.*` — 6 methods)
| Method | Request Params (`params`) | Key Response (`data`) | Desktop Kernel Backing |
|---|---|---|---|
| `sync.wsConnect` | `{}` | `{ status: "connecting"|"connected", device_id }` | `WsTransport::start` |
| `sync.wsDisconnect` | `{}` | `{ status: "disconnected" }` | `WsTransport::stop` |
| `sync.wsStatus` | `{}` | `{ status: "disconnected"|"connecting"|"connected"|"reconnecting", device_id }` | `WsTransport::status` |
| `sync.pollEvents` | `{ max_events?: u32, timeout_ms?: u64 }` | `{ events: [HostEvent], dropped_count: u64, ws_status }` | `WsChannel` + `ClientSyncCoordinator` |
| `sync.difference` | `{ chat_id: i64, pts?: u64, limit?: u32 }` | `SyncDifferenceResponse { chat_id, new_pts, has_more, messages, other_updates, snapshot_required }` *(advances `ClientSyncCoordinator` & caches in `LocalStore`)* | `HttpClient::sync_difference` + `ClientSyncCoordinator` |
| `sync.cachedSnapshot` | `{}` | `{ chats: [ChatSummary], folders: [ChatFolderDto], drafts: { [chat_id]: DraftDto }, contacts: [ContactDto] }` | `LocalStore::get_cached_dialog_summaries` / `get_folders` / `get_cached_contacts` |

#### 3. Chats, Folders & Contacts (`chats.*` — 26 methods)
| Method | Request Params (`params`) | Key Response (`data`) | Desktop Kernel Backing |
|---|---|---|---|
| `chats.list` | `{}` | `{ chats: [ChatSummary] }` *(hydrates `LocalStore`)* | `HttpClient::get_chats` + `LocalStore` |
| `chats.get` | `{ chat_id: i64 }` | `ChatDetailDto` | `HttpClient::get_chat` |
| `chats.createDirect` | `{ peer_user_id?: u64, username?: String }` | `CreateChatResponse { chat_id, title, creator_id }` | `HttpClient::create_chat` / `resolve_peer_typed` |
| `chats.createGroup` | `{ title: String, member_ids?: [u64], is_channel?: bool, description?: String }` | `CreateChatResponse { chat_id, title, creator_id }` | `HttpClient::create_group_with_options_token` |
| `chats.updateInfo` | `{ chat_id: i64, title?: String, description?: String }` | `ChatDetailDto` | `HttpClient::update_chat_info` |
| `chats.delete` | `{ chat_id: i64 }` | `{ deleted: true }` | `HttpClient::delete_chat` |
| `chats.clearHistory` | `{ chat_id: i64, revoke?: bool }` | `{ cleared: true }` | `HttpClient::clear_chat_history` |
| `chats.leave` | `{ chat_id: i64 }` | `{ left: true }` | `HttpClient::leave_or_delete_chat` |
| `chats.setPinned` | `{ chat_id: i64, pinned: bool }` | `{ chat_id, pinned }` | `HttpClient::set_chat_pinned` |
| `chats.setMuted` | `{ chat_id: i64, muted: bool, mute_until_ms?: i64 }` | `{ chat_id, muted }` | `HttpClient::set_chat_muted` |
| `chats.setArchived` | `{ chat_id: i64, archived: bool }` | `{ chat_id, archived }` | `HttpClient::set_chat_archived` |
| `chats.setTtl` | `{ chat_id: i64, ttl_seconds: u32 }` | `{ chat_id, ttl_seconds }` | `HttpClient::set_chat_ttl` |
| `chats.listFolders` | `{}` | `{ folders: [ChatFolderDto] }` | `HttpClient::list_folders` |
| `chats.saveFolder` | `{ folder_id?: i64, title: String, icon?: String, included_chat_ids: [i64], excluded_chat_ids?: [i64] }` | `ChatFolderDto` | `HttpClient::save_folder` / `update_folder` |
| `chats.deleteFolder` | `{ folder_id: i64 }` | `{ deleted: true }` | `HttpClient::delete_folder` |
| `chats.listMembers` | `{ chat_id: i64 }` | `{ members: [ChatMemberItem] }` | `HttpClient::get_chat_members` |
| `chats.addMember` | `{ chat_id: i64, user_ids: [u64] }` | `{ added: true }` | `HttpClient::add_chat_members` |
| `chats.removeMember` | `{ chat_id: i64, user_id: u64 }` | `{ removed: true }` | `HttpClient::remove_chat_member` |
| `chats.saveDraft` | `{ chat_id: i64, text: String, reply_to?: i64, topic_id?: i64 }` | `{ saved: true }` | `HttpClient::save_draft` |
| `chats.clearDraft` | `{ chat_id: i64 }` | `{ cleared: true }` | `HttpClient::clear_draft` |
| `chats.listContacts` | `{}` | `{ contacts: [ContactDto] }` | `HttpClient::list_contacts` |
| `chats.addContact` | `{ username?: String, user_id?: u64, first_name?: String, last_name?: String }` | `ContactDto` | `HttpClient::add_contact` |
| `chats.deleteContact` | `{ user_id: u64 }` | `{ deleted: true }` | `HttpClient::delete_contact` |
| `chats.resolvePeer` | `{ query: String }` | `{ user_id?, chat_id?, username?, title?, is_bot? }` | `HttpClient::resolve_peer_typed` |
| `chats.listBlocked` | `{}` | `{ blocked: [BlockedUserDto] }` | `HttpClient::list_blocked_users` |
| `chats.setBlocked` | `{ user_id: u64, blocked: bool }` | `{ user_id, blocked }` | `HttpClient::block_user` / unblock |

#### 4. Messages, Media, Polls, Scheduled & Side Chats (`messages.*` — 21 methods)
| Method | Request Params (`params`) | Key Response (`data`) | Desktop Kernel Backing |
|---|---|---|---|
| `messages.list` | `{ chat_id: i64, before_id?: i64, limit?: u32, topic_id?: i64, cache_only?: bool }` | `{ chat_id, messages: [HistoricalMessage], has_more: bool, from_cache: bool }` | `LocalStore::get_cached_chat_history` + `HttpClient::get_chat_messages[_in_topic]` |
| `messages.send` | `{ chat_id: i64, text?: String, content?: MessageContent, reply_to?: i64, topic_id?: i64, silent?: bool, forward_from_chat_id?: i64, forward_from_msg_id?: i64, scheduled_at_ms?: i64, ttl_seconds?: u32, client_nonce?: i64 }` | `SendMessageHttpResponse { message_id, id, pts, duplicate, date_ms, sender_id, chat_id, text, client_nonce, status }` *(Rust MUST generate a strict positive `i64` `client_nonce` in `1..=i64::MAX` whenever omitted or `<= 0`!)* | `HttpClient::send_message` / `SendMessageHttpRequest` |
| `messages.edit` | `{ chat_id: i64, message_id: i64, text: String, entities?: [MessageEntity] }` | `{ message_id, pts, text }` | `HttpClient::edit_message` |
| `messages.delete` | `{ chat_id: i64, message_ids: [i64], for_everyone?: bool }` | `{ deleted_ids: [i64], pts? }` | `HttpClient::delete_messages_scoped` / `delete_message` |
| `messages.react` | `{ chat_id: i64, message_id: i64, emoji: String, action?: "toggle"|"add"|"remove" }` | `ReactionHttpResponse { success, reactions: [ReactionDetailDto] }` | `HttpClient` reaction endpoint (`ReactionHttpRequest`) |
| `messages.pin` | `{ chat_id: i64, message_id: i64, silent?: bool }` | `{ pinned: true }` | `HttpClient::pin_message` |
| `messages.unpin` | `{ chat_id: i64, message_id: i64 }` | `{ unpinned: true }` | `HttpClient::unpin_message` |
| `messages.listPinned` | `{ chat_id: i64 }` | `{ pinned: [PinnedMessageDto] }` | `HttpClient::list_pinned_messages` |
| `messages.search` | `{ query: String, chat_id?: i64, limit?: u32 }` | `{ hits: [SearchHitDto] }` | `HttpClient` search endpoint |
| `messages.uploadMedia` | `{ file_path: String, file_name?: String, mime_type?: String }` | `MediaUploadCompleteResponse { file_id, url?, mime_type, size_bytes }` | `HttpClient::upload_media` |
| `messages.downloadMedia` | `{ file_id: String, dest_path?: String }` | `{ file_id, local_path, size_bytes }` *(uses `LocalStore` CAS cache)* | `HttpClient::download_media` + `LocalStore::get_media_cas` |
| `messages.createPoll` | `{ chat_id: i64, question: String, options: [String], is_anonymous?: bool, multiple_choice?: bool, is_quiz?: bool, correct_option_id?: u8 }` | `PollHttpResponse { success, pts, poll: PollCard }` | `HttpClient::create_poll` |
| `messages.votePoll` | `{ chat_id: i64, message_id: i64, option_ids: [u8] }` | `PollHttpResponse { success, pts, poll: PollCard }` | `HttpClient::vote_poll` |
| `messages.sendCallback` | `{ chat_id: i64, message_id: i64, data: String }` | `{ ok: bool, alert_text?: String, url?: String }` | `HttpClient::send_chat_callback` |
| `messages.inlineQuery` | `{ bot_username: String, query: String, chat_id?: i64, offset?: String }` | `{ results: [Value], next_offset?: String }` | `HttpClient` inline query endpoint |
| `messages.listScheduled` | `{ chat_id: i64 }` | `{ scheduled: [ScheduledMessageItem] }` | `HttpClient::list_scheduled_messages` |
| `messages.sendScheduled` | `{ chat_id: i64, scheduled_id: i64 }` | `{ sent: true }` | `HttpClient::send_scheduled_now` |
| `messages.deleteScheduled` | `{ chat_id: i64, scheduled_id: i64 }` | `{ deleted: true }` | `HttpClient::delete_scheduled_message` |
| `messages.listSideChats` | `{ chat_id: u64 }` | `{ threads: [PersistedSideChatThread] }` | `LocalStore::get_side_chat_threads` |
| `messages.createSideChat` | `{ chat_id: u64, title: String }` | `PersistedSideChatThread { chat_id, thread_id, title, sort_order, is_active, created_at_ms, updated_at_ms }` | `LocalStore` side-chat persistence |
| `messages.sendSideChatMessage` | `{ chat_id: u64, thread_id: String, text: String, sender_id?: u64 }` | `{ user_message: PersistedSideChatMessage, reply?: Value }` | `LocalStore` + `HermesClient::run_turn` (isolated `side:<thread_id>` session) |

#### 5. Bots (`bots.*` — 7 methods)
| Method | Request Params (`params`) | Key Response (`data`) | Desktop Kernel Backing |
|---|---|---|---|
| `bots.list` | `{}` | `{ fabushi_bots: [Value], my_bots: [Value] }` | `HttpClient::list_fabushi_bots` + `list_my_bots` |
| `bots.create` | `{ username: String, display_name: String, description?: String, title?: String, preferred_model?: String, thinking_level?: String, approval_mode?: String, toolset_preset?: String }` | `FabushiBotDto` | `HttpClient::create_fabushi_bot` |
| `bots.createFromNl` | `{ prompt: String, avatar_path?: String }` | `FabushiBotDto` | `HttpClient::create_from_natural_language[_with_avatar]` |
| `bots.patch` | `{ bot_id: u64, display_name?: String, description?: String, title?: String, preferred_model?: String, thinking_level?: String, approval_mode?: String, toolset_preset?: String, notify_on_agent_updates?: bool }` | `FabushiBotDto` | `HttpClient::patch_fabushi_bot` |
| `bots.profile` | `{ bot_id?: u64, username?: String }` | `BotPublicProfileDto` | `HttpClient::get_bot_public_profile` / `get_fabushi_bot` |
| `bots.setBotModel` | `{ bot_id: u64, preferred_model: String, thinking_level?: String }` | `FabushiBotDto` | `HttpClient::patch_fabushi_bot` |
| `bots.listModels` | `{}` | `{ hosted_models: [BillingModelCatalogEntry], byok_providers: [WorkspaceByokProvider] }` | `BillingClient::list_hosted_models` + `list_byok_providers` |

#### 6. Scheduled Tasks & Workflows (`workflows.*` — 15 methods)
| Method | Request Params (`params`) | Key Response (`data`) | Desktop Kernel Backing |
|---|---|---|---|
| `workflows.list` | `{ bot_id?: String, enabled_only?: bool }` | `{ workflows: [WorkflowDto], total, runtime }` | `FabushiClient::send_json(GET /api/v1/fabushi/workflows)` |
| `workflows.get` | `{ workflow_id: String }` | `WorkflowDto` | `GET /api/v1/fabushi/workflows/{id}` |
| `workflows.create` | `{ name: String, description?: String, owner_bot_id?: String, schedule?: ScheduleSpec|String, timezone?: String, misfire_policy?: "run_once_on_wake"|"skip", enabled?: bool, workflow?: Value }` | `WorkflowDto` | `POST /api/v1/fabushi/workflows` |
| `workflows.update` | `{ workflow_id: String, name?: String, description?: String, schedule?: ScheduleSpec|String, timezone?: String, misfire_policy?: String, enabled?: bool, workflow?: Value }` | `WorkflowDto` | `PATCH /api/v1/fabushi/workflows/{id}` |
| `workflows.delete` | `{ workflow_id: String }` | `{ deleted: true }` | `DELETE /api/v1/fabushi/workflows/{id}` |
| `workflows.pause` | `{ workflow_id: String }` | `WorkflowDto` | `POST /api/v1/fabushi/workflows/{id}/pause` |
| `workflows.resume` | `{ workflow_id: String }` | `WorkflowDto` | `POST /api/v1/fabushi/workflows/{id}/resume` |
| `workflows.run` | `{ workflow_id: String, dry_run?: bool, inputs?: Value }` | `WorkflowRunReport` | `POST /api/v1/fabushi/workflows/{id}/run` |
| `workflows.listRuns` | `{ workflow_id: String, limit?: usize }` | `{ runs: [WorkflowRunReport] }` | `GET /api/v1/fabushi/workflows/{id}/runs` |
| `workflows.resumeRun` | `{ run_id: String, approved: bool, note?: String, inputs?: Value }` | `WorkflowRunReport` *(HumanCheckpoint approval/takeover resume)* | `POST /api/v1/fabushi/workflows/runs/{run_id}/resume` |
| `workflows.previewSchedule` | `{ expression: String, timezone?: String, count?: u32 }` | `{ schedule: ScheduleSpec, count: usize, runs: [ScheduledFirePreview] }` | `POST /api/v1/fabushi/schedules/preview` |
| `workflows.listCron` | `{ bot_id?: u64 }` | `{ jobs: [HermesCronJobDto] }` | `HermesClient::list_cron_for_bot` |
| `workflows.saveCron` | `{ job_id?: String, name: String, schedule: String, prompt: String, chat_id?: i64, bot_id?: u64, enabled?: bool }` | `HermesCronJobDto` | `HermesClient::save_cron_for_bot` |
| `workflows.deleteCron` | `{ job_id: String, bot_id?: u64 }` | `{ deleted: true }` | `HermesClient::delete_cron_for_bot` |
| `workflows.runCron` | `{ job_id: String, bot_id?: u64 }` | `Value` | `HermesClient::run_cron_for_bot` |

#### 7. Unified Phone Control / Computers (`computers.*` — 7 methods)
| Method | Request Params (`params`) | Key Response (`data`) | Desktop Kernel Backing |
|---|---|---|---|
| `computers.registerLocal` | `{ display_name: String, ip_address?: String, os_name: String, resolution: String, device_id?: String }` | `ComputerNodeDto` | `HttpClient::register_local_computer` (`POST /api/v1/computers/local/register`) |
| `computers.list` | `{}` | `ComputerListResponse { computers: [ComputerNodeDto], pending_approvals: [PendingComputerCommandDto] }` | `HttpClient::list_computers` |
| `computers.updatePolicy` | `{ node_id: String, run_policy?: ComputerRunPolicy, add_controller?: AuthorizedControllerEntry, remove_controller_id?: String, display_name?: String }` | `ComputerNodeDto` | `HttpClient::update_computer_policy` |
| `computers.pollCommands` | `{}` | `{ commands: [PendingComputerCommandDto] }` *(fallback poll when WS disconnected)* | `HttpClient::poll_local_computer_commands` |
| `computers.approveCommand` | `{ command_id: String, approved: bool }` | `PendingComputerCommandDto` | `HttpClient::approve_computer_command` |
| `computers.completeCommand` | `{ command_id: String, node_id: String, ok: bool, exit_code: i32, stdout?: String, stderr?: String, entries?: [String], data_url?: String, duration_ms: u64 }` | `{ completed: true }` | `HttpClient::complete_computer_command` |
| `computers.claimCommand` | `{ command_id: String }` | `{ claimed: bool }` *(strict At-Most-Once execution fence across WS push + HTTP poll)* | `api_computers::try_claim_local_command_execution` |

#### 8. AI Providers, Billing & Marketplace (`billing.*` — 11 methods, `marketplace.*` — 7 methods)
| Method | Request Params (`params`) | Key Response (`data`) | Desktop Kernel Backing |
|---|---|---|---|
| `billing.plans` | `{}` | `BillingPlansCatalogResponse` | `BillingClient::get_plans` |
| `billing.summary` | `{}` | `BillingSummary` | `BillingClient::get_summary` |
| `billing.usage` | `{}` | `{ limits: UsageLimitsInfo, go_usage?: GoUsageResponse }` | `BillingClient::get_usage_limits` + `get_go_usage` |
| `billing.listByok` | `{}` | `ByokProvidersListResponse { providers: [WorkspaceByokProvider] }` | `BillingClient::list_byok_providers` |
| `billing.upsertByok` | `{ provider_id: String, display_name?: String, api_key: String, base_url?: String, models?: [String] }` | `WorkspaceByokProvider` | `BillingClient::upsert_byok_provider` |
| `billing.deleteByok` | `{ provider_id: String }` | `DeleteByokProviderResponse` | `BillingClient::delete_byok_provider` |
| `billing.listApiKeys` | `{}` | `ApiKeysListResponse { keys: [ScopedApiKey] }` | `BillingClient::list_api_keys` |
| `billing.createApiKey` | `CreateApiKeyRequest` | `{ key: ScopedApiKey, plaintext_key }` | `BillingClient::create_api_key` |
| `billing.revokeApiKey` | `{ key_id: String }` | `RevokeApiKeyResponse` | `BillingClient::revoke_api_key` |
| `billing.checkout` | `{ kind: "subscription"|"credits", plan_id?: String, amount_cents?: u64, payment_rail?: BillingPaymentRail }` | `CheckoutResponse` | `BillingClient::checkout_subscription` / `checkout_credits` |
| `billing.redeemCode` | `{ code: String }` | `RedeemCodeResponse` | `BillingClient::redeem_code` |
| `marketplace.catalog` | `{ category?: String, query?: String }` | `{ apps: [MarketplaceAppListingDto], ... }` | `HttpClient::get_marketplace_catalog` |
| `marketplace.listApps` | `{}` | `{ connections: [MarketplaceConnectionDto] }` | `HttpClient::list_marketplace_connections` |
| `marketplace.connectApp` | `{ app_id: String, config?: Value }` | `MarketplaceConnectionDto` | `HttpClient::connect_marketplace_app` |
| `marketplace.disconnectApp` | `{ connection_id: String }` | `{ disconnected: true }` | `HttpClient::disconnect_marketplace_app` |
| `marketplace.installAgent` | `{ agent_id: String }` | `Value` | `HttpClient::install_marketplace_agent` |
| `marketplace.installSkill` | `{ skill_id: String, bot_id?: u64 }` | `Value` | `HttpClient::install_marketplace_skill` |
| `marketplace.startOAuth` | `{ app_id: String, redirect_uri?: String }` | `{ attempt_id, authorize_url }` | `HttpClient::start_connector_oauth` |

#### 9. Vault & Resilience (`vault.*` — 3 methods, `resilience.*` — 6 methods)
| Method | Request Params (`params`) | Key Response (`data`) | Desktop Kernel Backing |
|---|---|---|---|
| `vault.getEnvelope` | `{}` | `UserVaultEnvelopeResponse { envelope?: UserVaultKeyEnvelopeDto }` | `HttpClient::get_user_vault_envelope` |
| `vault.initEnvelope` | `{ envelope: UserVaultKeyEnvelopeDto }` | `UserVaultEnvelopeResponse` | `HttpClient::put_user_vault_envelope` |
| `vault.requestDeviceSync` | `DeviceSyncRequestBody` | `DeviceSyncRequestResponse` | `HttpClient::device_sync_request` |
| `resilience.sanitizeError` | `{ status?: u16, body?: String, message?: String }` | `{ kind: WireKind, code, message, retryable: bool }` | `opencode_core::kernel::classify_http_response` / `WireError` |
| `resilience.nextAttempt` | `{ scope: String }` | `{ scope, attempt: u64 }` | `opencode_core::state_machine::AttemptCounter` |
| `resilience.checkAttempt` | `{ scope: String, attempt: u64 }` | `{ current: bool }` | `opencode_core::state_machine::AttemptCounter` |
| `resilience.draftSave` | `{ chat_id: i64, text: String, reply_to?: i64 }` | `{ saved: true }` | `opencode_core::draft_journal::DraftJournal` |
| `resilience.draftLoad` | `{ chat_id: i64 }` | `{ text?: String, reply_to?: i64, updated_at_ms?: i64 }` | `opencode_core::draft_journal::DraftJournal` |
| `resilience.draftDelete` | `{ chat_id: i64 }` | `{ deleted: true }` | `opencode_core::draft_journal::DraftJournal` |

#### 10. App Preferences & Storage (`app.*` — 4 methods)
| Method | Request Params (`params`) | Key Response (`data`) | Desktop Kernel Backing |
|---|---|---|---|
| `app.getPreferences` | `{}` | `{ theme_mode: "system"|"light"|"dark", language: "zh-CN"|"en", notifications_enabled: bool, phone_control_enabled: bool, phone_control_policy: ComputerRunPolicy, proxy?: ClientProxyConfig }` | Local host preferences (`0600` atomic JSON in `appDataDir`) |
| `app.setPreferences` | Partial patch of fields above (`proxy` null clears proxy & reconfigures `HttpClient`/`WsTransport`) | Updated preferences object | Local host preferences + `HttpClient`/`WsTransport::set_proxy` |
| `app.storageStats` | `{}` | `{ db_bytes: u64, media_cache_bytes: u64, total_bytes: u64, cached_chats: usize }` | `LocalStore` + `appDataDir` inspection |
| `app.clearCache` | `{ include_media?: bool }` | `{ cleared_bytes: u64 }` *(never deletes auth sessions or preferences)* | `LocalStore` + cache dir cleanup |
