# Desktop v2.2.6+ Flagship Alignment, Zero-Simulation & Native Android Polish (v2.6.0) — Specification

Status: active
Owner: fabushiandroid/fabushi-android maintainers
Last updated: 2026-12-04
Related issue/task/PR: Supersedes `docs/specs/desktop-v1-6-6-apple-ios-refactor-and-real-backend.md`, `docs/specs/desktop-v1-6-9-auth-bots-mobile-uiux.md`, and `docs/specs/desktop-v2-1-18-openbot-mobile-parity.md`; aligns `fabushiandroid/fabushi-android` (`v2.5.0` / `20500` -> `v2.6.0` / `20600`) with canonical desktop `bhrumom/gpui-telegram` @ `25fd2165` (`v2.2.6` + `223c2a51` `opencode_core` + `25fd2165` V51 Paid Subscriptions & Metered AI Gateway); preserves active companion contract `docs/specs/global-dandelion-miniapp-contract.md`.

## 1. Context / problem

The latest explicit user request (`2026-12-04`) directs us to align `fabushiandroid/fabushi-android` with canonical desktop **`bhrumom/gpui-telegram`**, thoughtfully adapting desktop capabilities into a complete, astonishing native Android experience, and ship a new version (`v2.6.0` / `versionCode = 20600`):

> 对齐桌面端bhrumom/gpui-telegram,按照你的理解，根据你的理解和桌面端去设计安卓端，在安卓端拥有非常完成的体验，做出一款让惊叹的安卓端,及时提交代码发布新版本

Comprehensive ground-truth audits of both canonical desktop (`bhrumom/gpui-telegram` @ `main` HEAD `25fd2165`, `v2.2.6+`) and Android (`fabushiandroid/fabushi-android` @ `main` HEAD `f058056`, prior release `v2.5.0` / `20500`) uncovered **four systemic gaps**:

1. **Major Desktop Feature & Architectural Drift (`v2.1.18` → `v2.2.6+` @ `25fd2165`)**:
   - Android's previous master spec (`desktop-v2-1-18-openbot-mobile-parity.md`) tracked desktop only through `v2.1.18` (`2e78cde`), missing **9 releases (`v2.1.19`–`v2.2.6`) plus 2 flagship post-`v2.2.6` milestones (`223c2a51` `opencode_core` pure-Rust resilience kernel and `25fd2165` V51 Paid Subscriptions & Metered AI Gateway)**.
   - Specifically absent on Android: **Flower & Fruit Angora Plush Avatars (`v2.2.5`)**, decluttered chat stage with single centered top avatar & inline 3-dot hopping felt-ball pill (`v2.2.0`), centered `name/topic` side-chat switcher (`v2.1.22`), Single-Active-Plan `ChatPlan` (`v2.1.26`), account-scoped SQLite `local_chat_messages` (`v2.1.25`), Connector Reconnect Cards (`v2.1.23`), sanitized 1000-char error diagnostics (`v2.2.6`), reliable browser takeover resume (`v2.2.4`–`v2.2.6`), **Bluesky / AT Protocol Fused Community (`v2.2.0`–`v2.2.3`)**, **V51 Self-Hosted Paid Subscriptions & Multi-Rail Billing (`25fd2165`, including Google Play IAP)**, **Apple Content Hub (`Books`/`Music`/`Games`/`AppStore`/`MyCreations`)**, and **Orca 24-Template Bot Gallery & `"Needs You"` Inbox**.
2. **Verified Client-Simulated Features & Zero-Simulation Violations in `v2.5.0`**:
   - Direct code inspection of `main@f058056` contradicted 8 Section 17 `passed` claims in `desktop-v2-1-18-openbot-mobile-parity.md`:
     - `TelegramViewModel.compactChatContext` (`TelegramViewModel.kt:10043-10120`) ignores `/compact` responses, sleeps `delay(450L)`, and fabricates a fixed 76% drop (`before.usedTokens * 0.24`) + local `cmp-msg-*` pill even when offline or failing.
     - `upsertChatPlan` (`:10140`) has **zero** production callers; `parseServerMessageJson` (`:8286-8417`) never parses `turnTrace`, `askUiBlock`, or `chatPlan`; `buildDerivedTraceForMessage` (`:10188-10251`) fabricates guessed latencies (`450L + tokensEst * 8L`, `900L + idx * 350L`).
     - `TelegramViewModel.kt:4259-4478` posts **0-byte fake `"⭕ 圆形视频消息"`** round video notes without opening any camera and animates a **silent fake progress ticker** on uncached remote voice messages; `AppleMediaCard` (`TelegramChatScreen.kt:2056-2079`) never downloads remote photos via `telegram.server.downloadMedia`.
     - `e2ee.rs:832-897` runs local Alice+Bob X3DH self-simulation inside local SQLite without `/api/v1/e2ee/*` server prekeys; `user_vault.rs:588-795` is local-only SQLite while UI claims `"pending · 等待受信任桌面端批准"`.
     - `ComposerModelPickerSheet` (`OpenBotChatWidgets.kt:1554-1573`) lists only static `PRESETS_48`; `buildCleanInitialState()` (`TelegramViewModel.kt:10815-10824`) still exposes pruned desktop slash commands (`/hermes`, `/magpie`, `/computer`).
3. **Production-Breaking Android Defects & Mika Integration Gaps**:
   - **Broken OTA Self-Updater**: `AndroidUpdateViewModel.kt:121-126,156` hardcodes `CANONICAL_REPOSITORY = "fabu-android/fabushi-android"` and omits canonical `"fabushiandroid/fabushi-android"` from `TRUSTED_REPOSITORIES`, rejecting all real `fabushiandroid/fabushi-android` release manifests and APK URLs (`scripts/package_android_release.py:669` likewise defaults to `fabu-android/fabushi-android`).
   - **Broken Mika Provider Role Sync & Wireless ADB Routing**: `TelegramMikaChannelBridge.kt:423-430` passes `models = emptyList()` to `app.providers.connect(...)` and never assigns `ModelRole.Main`, leaving `MikaPhoneControlStatus.hasMainModel == false`; `openWirelessAdbPairing()` (`:452-464`) opens raw Android Developer Settings instead of Mika's SPAKE2 `PhoneSetupScreen`.
   - **Main-Thread ANR Risk & State Leaks**: `verifyPasscode` (`TelegramViewModel.kt:1183-1194`) runs Rust Argon2id synchronously on the UI main thread; `switchAccount` (`:1040-1068`) fails to wipe account-scoped caches or reconnect WS and has zero UI entry point; `applyIncomingNewMessage` (`:8067-8078`) silently drops WS `NewMessage` events for unknown new chats.
   - **Broken Tablet Split Nav, Double Backdrop & Unwired Settings**: `TelegramAndroidShell.kt:170-176` hides navigation on `>= 700dp` tablets whenever `subScreen == CHAT`; `OpenBotBackdropLayer` is double-rendered in chat (`TelegramChatScreen.kt:775` + `TelegramTheme.kt:810`); `hapticsEnabled` is persisted but never wired; `whats_new_seen_version` is written on dismiss (`:9253`) but never read on launch.
4. **Native Android Craft, Dead Code & Governance Hygiene**:
   - Compose UI lacks fluid `AnimatedContent` transitions (0 occurrences across 43.9K LOC), spring swipeable bottom sheets (`TelegramBottomSheet` hard-cuts), CommonMark+GFM block Markdown (headings/lists/blockquotes/tables), swipe-to-reply, scroll-to-bottom FAB, Home pull-to-refresh, zoomable/saveable `AndroidMediaViewer`, non-destructive in-chat search, working Global Search filters + jump-to-message, clean `360dp` bot composer layout (currently ~87dp left for text input), and multi-pack stickers.
   - **3,963 LOC** across 8 retired legacy `.kt` files still compile in `:app`, `androidTest` tests retired `FabushiScreen` instead of `TelegramAndroidShell`, 3 stale specs (`v1-6-6`, `v1-6-9`, `v2-1-18`) remain `Status: active`, `README.md` is stale at `v2.3.0`/`v1.6.6`/5-tab, and `lib.rs` / `mika-agent/build.gradle.kts` / `Cargo.toml` retain stale `2.0.0`/`1.6.6`/`Proprietary` metadata.

## 2. Goal

Deliver **`v2.6.0`** (`versionCode = 20600`) of **`fabushiandroid/fabushi-android`** as a genuine, zero-simulation, flagship native Android application that:
1. Establishes a single clean spec-first governance baseline (`docs/specs/desktop-v2-2-6-flagship-android-alignment.md`) superseding all stale active product specs while preserving `docs/specs/global-dandelion-miniapp-contract.md` and `docs/specs/spec-first-ai-development.md`, and bootstraps the local VM build/test toolchain.
2. Fixes **every verified production bug** (OTA updater allowlist, Mika `ModelRole.Main` + SPAKE2 `PhoneSetupScreen`, async `Dispatchers.IO` Argon2id passcode, atomic multi-account isolation, WS unknown-chat insertion, `>= 700dp` persistent tablet split nav, double-rendered backdrop, auto `WhatsNewSheet`, dead legacy code pruning & `androidTest` migration).
3. Enforces a strict **Zero-Simulation Guarantee** carrying forward all 37 `v1-6-6` fake-data bans (`R-F1..R-F11`, `K-F1..K-F26`) plus 10 new `v2.6.0` bans (`ZS-1..ZS-10`) across `ChatPlan`, `TurnTrace`, `ask_ui`, `/compact`, remote photo/voice media caching, round video notes, E2EE prekeys, device trust sync, VoIP, and live models/slash commands.
4. Achieves thoughtful, native-Android-first parity with **`bhrumom/gpui-telegram` @ `25fd2165` (`v2.2.6+`)**: 58-token OpenBot palette, validated custom JSON themes, 11 OKLab chat tints, 6 lifecycle-aware backdrops, **Flower & Fruit Angora Plush Avatars (`v2.2.5`)**, decluttered chat stage (`v2.2.0`) & `name/topic` switcher (`v2.1.22`), CommonMark+GFM Markdown, swipe-to-reply + real haptics, fluid `AnimatedContent` + swipeable `ModalBottomSheet`, zoomable/saveable `AndroidMediaViewer`, non-destructive in-chat & Global Search, **`opencode_core` pure-Rust resilience kernel (`223c2a51`)**, SQLite `local_chat_messages` (`v2.1.25`), Connector Reconnect Cards (`v2.1.23`), **Bluesky/ATProto Community (`v2.2.0`–`v2.2.3`)**, **V51 Paid Subscriptions & Multi-Rail Billing (`25fd2165`, incl. Google Play IAP)**, **Apple Content Hub & localized Global Dandelion MiniApp**, **Orca 24-Template Bot Gallery & `"Needs You"` Inbox**, and **Browser Takeover Resume (`v2.2.4`–`v2.2.6`)** — fused seamlessly with **Mika on-device phone control**.
5. Passes complete Rust, Mika, Kotlin JVM/JNI/Loopback 4-tier opaque-box E2E + Tier-5 adversarial hardening, sequential R8 `release`/`githubRelease` APK 16KB/`ZIP_STORED` verification, mandatory `AGENTS.md` cleanup, and official GitHub Actions `v2.6.0` release publication.

## 3. Non-goals / out of scope

### 3.1 Explicit Desktop-Only Non-Goals & Native Android Equivalents

Desktop workstation mechanisms in `bhrumom/gpui-telegram` MUST NOT be blindly ported onto Android. Every desktop-only mechanism maps to its canonical native Android equivalent below:

| Desktop-Only Mechanism (`bhrumom/gpui-telegram`) | Explicitly Out of Scope on Android | Native Android Equivalent (`fabushiandroid/fabushi-android`) |
| --- | --- | --- |
| **macOS `WKWebView` / CEF 156 off-screen Mach `IOSurface` / macOS Passkey Touch ID bridge** | Desktop CEF renderer process, Mach `IOSurface` texture sharing, `WKWebView` / macOS LocalAuthentication APIs | **In-Chat WebView (`InChatBrowserSheet` w/ takeover resume & downloads) + Android OAuth Custom Tabs (`androidx.browser`) + Android `BiometricPrompt`** |
| **Local PTY / Worktree Split-Anything Agent IDE (`Orca IDE`, `Cmd+Shift+J` Chat↔Terminal flip, desktop git worktrees)** | Desktop multi-pane local filesystem IDE, native PTY split-anything windows, desktop Diff Review IDE | **Mika On-Device Phone Control (`MikaAccessibilityService` + offscreen `VirtualDisplay` + bundled Alpine Linux `proot` sandbox & `TerminalActivity`) + `智能体` (Bots & Mika Hub)** |
| **Local `~/.codex` CLI binary scan, Coding Agents CLI prober & desktop Magpie PII debug workbench** | Scanning host `$PATH`/`~/.codex` binaries, desktop developer PII debug tabs, raw desktop MCP JSON snippets | **Android Settings → `AI_PROVIDERS` + Rust Magpie gateway (`magpie.*`) + Mika `ProviderStore` (`ModelRole.Main` sync via `ProviderStore.use`)** |
| **Desktop pixel-canvas drag-graph Workflow IDE (`25%..200%` pan/zoom Bezier graph, 12 node kinds, ink strokes, multiplayer `PeerCursors`)** | Desktop mouse/trackpad infinite drag-graph canvas editor | **Mobile-adapted Routines Calendar & Workflows Hub (REST-backed schedule/cron CRUD, upcoming runs, trigger/inspect, & Mika on-device Workflows)** |
| **Desktop multi-window OS surfaces (`Main` w/ `650ms` `Cmd+Q` close guard, `ChatWindow`, `DynamicIsland`, `AgentDock`, `BrowserDock`, `CUA`, `Recovery`) & retired 5th `REMOTE` SSH/UU-Remote tab** | Multi-window desktop OS chrome, `Cmd+Q` keyboard guard, retired 5th `远程` bottom tab & `RemoteComputerSurface` | **Android Foreground Service + Live Progress Notifications + Mika `TYPE_ACCESSIBILITY_OVERLAY` Magnetic Floating Capsule + `AgentPip` + Adaptive 4-Tab (`< 700dp`) / Persistent Split (`>= 700dp`) Shell** |

### 3.2 Additional Repository & Operational Non-Goals
- **No non-Android product code**: Do not modify or implement Desktop (`bhrumom/gpui-telegram`), iOS, or Web product code in this repository (`AGENTS.md`).
- **No TDLib / MTProto replacement**: Continue talking exclusively to self-hosted `gpui_telegram_server` (`/api/v1/*` HTTP + `/api/v1/ws` WebSocket) with zero fallback to `api.telegram.org`.
- **No weakening of `docs/specs/global-dandelion-miniapp-contract.md`**: `AND-GD-01..05` and `AND-GD-AC-01..03` remain strictly enforced and unmodified.
- **No fabricated emulator/device test results**: Local VM lacks `/dev/kvm` and Android emulators; instrumentation tests are compile-verified via `:app:compileDebugAndroidTestKotlin`, while full functional E2E runs against real JNI `libmahayana_app_host.so` + SQLite WAL + `MockGpuiTelegramServer`.
- **No untracked/forbidden commits**: Never commit generated `mobile/android/app/src/main/jniLibs/*/libmahayana_app_host.so`, signing keystores (`*.jks`, `*.keystore`, `*.p12`), `dist/`, `release-signing/`, `.agents/`, `PROJECT.md`, `TEST_INFRA.md`, or `TEST_READY.md`.
- **No local unsigned/self-signed APK uploads to GitHub Releases**: Official signed `v2.6.0` APKs MUST be built and signed by `.github/workflows/release.yml` using org-level `ANDROID_KEYSTORE_*` secrets upon tag push.

## 4. Requirements

### 4.1 Numbered Requirements (`R1`–`R21`)

- **R1 (Spec-First Governance, Spec Hygiene & VM Toolchain Bootstrap — M1)**:
  - Author this canonical 17-section Master Specification (`docs/specs/desktop-v2-2-6-flagship-android-alignment.md`) conforming strictly to `docs/specs/SPEC_TEMPLATE.md`.
  - Supersede `docs/specs/desktop-v1-6-6-apple-ios-refactor-and-real-backend.md`, `docs/specs/desktop-v1-6-9-auth-bots-mobile-uiux.md`, and `docs/specs/desktop-v2-1-18-openbot-mobile-parity.md` with honest audit notices so ONLY `desktop-v2-2-6-flagship-android-alignment.md`, `global-dandelion-miniapp-contract.md`, and `spec-first-ai-development.md` carry `Status: active`.
  - Update `docs/specs/spec-first-ai-development.md` canonical repository slug to `fabushiandroid/fabushi-android` and refresh root `README.md` to `v2.6.0` (`20600`), `bhrumom/gpui-telegram@25fd2165`, 4-tab + Adaptive Split + Mika in `智能体`/Workspace Drawer, active spec links, and canonical JDK 17 bounded build/test/cleanup commands.
  - Bootstrap VM toolchains (`openjdk-17-jdk-headless`, `platforms;android-37.0`, `build-tools;37.0.0`, `build-tools;36.0.0`, `ndk;27.2.12479018`, Rust `aarch64-linux-android` & `x86_64-linux-android`), execute sequential baseline smoke tests (`cargo test --workspace`, `scripts/build_rust_android.sh`, `:app:testDebugUnitTest --tests com.ombhrum.fabushi.MiniAppWebMcpSurfaceTest`), and run mandatory `AGENTS.md` post-test cleanup.

- **R2 (OTA Self-Updater Canonical Repository Fix & Automatic `WhatsNewSheet` — M3/M6)**:
  - Update `AndroidUpdateValidator.CANONICAL_REPOSITORY = "fabushiandroid/fabushi-android"` and add `"fabushiandroid/fabushi-android"` to `TRUSTED_REPOSITORIES` alongside legacy migration slugs (`"fabu-android/fabushi-android"`, `"bhrumom/fabushi-android"`, `"bhrumom/fabushi"`).
  - Derive `AndroidUpdateViewModel.RELEASES_API = "https://api.github.com/repos/$REPOSITORY/releases?per_page=100"` (eliminating hardcoded `fabu-android/fabushi-android`).
  - Update `scripts/package_android_release.py` (`build_arg_parser()` `--repository` default) to `"fabushiandroid/fabushi-android"`.
  - Update `FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION = "2.6.0"` with bilingual `v2.6.0` highlights (`Added`/`Changed`/`Fixed`), and read `"whats_new_seen_version"` on post-auth shell startup so `WhatsNewSheet` auto-displays once whenever `whats_new_seen_version != "2.6.0"`.

- **R3 (Mika On-Device Phone-Control Fusion Fixes — M3)**:
  - Fix `TelegramMikaChannelBridge.syncMagpieProviderKey(...)`: pass `ListedModel(id = defaultModel, ...)` when `defaultModel.isNotBlank()` into `app.providers.connect(...)`, capture the returned `Provider`, and assign **`com.wangzan101.mika.core.model.ModelRole.Main`** via **`app.providers.use(ModelRole.Main, provider.id, defaultModel, Capabilities(toolCalls = true, ...))`** (NOT nonexistent `Role.Main`/`setRole`) whenever `app.providers.roles.value.main == null` or on explicit main-model switch, so `MikaPhoneControlStatus.hasMainModel` becomes `true`.
  - Fix `TelegramMikaChannelBridge.openWirelessAdbPairing()` to route directly to Mika's SPAKE2 `PhoneSetupScreen` instead of raw Android Developer Settings, supporting both `EXTRA_OPEN_PHONE_SETUP = "open_phone_setup"` in `com.wangzan101.mika.ui.MainActivity` / `openMikaStandaloneActivity(openPhoneSetup = true)` AND in-app navigation to `EmbeddedMikaWorkspace(openPhoneSetupInitially = true)`.
  - Preserve `MikaApp.registerHostChannel(channel, owners)`, inline `ConfirmationGate` Approve/Decline buttons in chat, `FabushiRemoteDeviceGateway` auth binding, `FabushiAppAgentSurface` canonical `"invoke"`/`"setValue"`, and all 5 committed Mika runtime files (`libmikarun.so`, `libproot.so`, `libproot_loader.so`, `packages.json`, `rootfs.tar.xz`).

- **R4 (Zero-Simulation Guarantee — 37 Enduring Fake-Data Bans + 10 New `v2.6.0` Bans `ZS-1..ZS-10` — M2/M3)**:
  - Strictly preserve all **11 Rust bans (`R-F1..R-F11`)** and **26 Kotlin bans (`K-F1..K-F26`)** carried forward from `desktop-v1-6-6-apple-ios-refactor-and-real-backend.md` (zero starter chats, zero fake cloud nodes/no-op ops/fake assist/seeded Hermes/TON NFTs/stories/calls/hardcoded surface bots/unguarded auth bypass; server-persisted pins/mute/archive, zero fake BotFather tokens/AI echo, `PRESETS_48` unconfigured by default, authentic `concap.csv` countries, pure-Kotlin ISO-18004 `QrCodeEncoder`, real `cacheDir`, real `RECORD_AUDIO`/GPS guards, Rust Argon2id passcode with zero plaintext PIN, media-only preservation, real delivery state machine).
  - Enforce **10 new `v2.6.0` Zero-Simulation Bans (`ZS-1..ZS-10`)**:
    - **`ZS-1` (Real Server `ChatPlan`)**: Wire `upsertChatPlan` from parsed server JSON, WS events, and Mika task steps; enforce desktop `v2.1.26` Single-Active-Plan rule (render checklist ONLY for `>= 3` milestones, update active plan in place across turns, auto-collapse on completion/supersede while honoring explicit user expand/collapse toggle).
    - **`ZS-2` (Real `TurnTrace` Spans)**: Parse real `turn_trace`/`turnTrace` payloads in `parseServerMessageJson` and WS/Mika telemetry; delete fabricated latency formulas (`450L + tokensEst * 8L` and `900L + idx * 350L`) from `buildDerivedTraceForMessage` and surface an honest unavailable/untimed step view when timing spans are absent.
    - **`ZS-3` (Real Server-Parsed `ask_ui`)**: Parse real `ask_ui`/`askUiBlock` payloads in `parseServerMessageJson`, validate IDs (reject `_`-prefixed/reserved IDs), option uniqueness, and `confirmHold` bounds (`400..3000ms`), and mask/strip `UI_VAULT_SECRET_FIELDS` from persisted response JSON.
    - **`ZS-4` (Real/Honest `/compact` Compaction)**: Delete `delay(450L)` and fabricated `before.usedTokens * 0.24` 76% drop in `TelegramViewModel.compactChatContext`; inspect actual server `/compact` response/ack, surface real `manualError` on failure/offline, preserve `tool_calls_json` + `reasoning` across compaction (`v2.1.24`), and clearly distinguish server-reported vs locally estimated token occupancy.
    - **`ZS-5` (Real Remote Media & Voice Download/Playback)**: Automatically download & atomically cache remote photos (`AppleMediaCard`) and remote voice messages (`playOrToggleAudioMessage`) via Rust `telegram.server.downloadMediaCached`; play real `MediaPlayer` audio with `5`-bit waveform & `PlaybackParams` speed (`0.75x..2.0x`); delete the silent fake progress ticker on missing audio bytes and surface honest loading/error states.
    - **`ZS-6` (Zero 0-Byte Fake Round Video Notes)**: Eliminate 0-byte fake `"⭕ 圆形视频消息"` `videoNote` posts in `startVoiceOrVideoRecording`/`finishAndSendRecording`; gate round video capture honestly fail-closed until real camera video capture produces non-empty bytes.
    - **`ZS-7` (Real Server E2EE Prekey Hooks / Honest Gate)**: Replace local Alice+Bob self-simulation in `e2ee.rs` with real Tier-1 server prekey & secret-chat REST RPCs (`telegram.server.{e2eeStatus,publishPrekeys,initSecretChat}` → `/api/v1/e2ee/*`, `/api/v1/secret-chats/*`) and fail closed with honest capability status when server prekeys are absent.
    - **`ZS-8` (Honest Device Trust Ring Sync)**: Label local-only `userVault.requestDeviceSync` honestly (or wire real server sync endpoints) — never claim `"pending · 等待受信任桌面端批准"` for purely local SQLite rows with zero network transport.
    - **`ZS-9` (Honest VoIP Fail-Closed Gating)**: Remove dead `TelegramCallOverlay` and `TelegramTalkModeOrbOverlay` mounts from `TelegramAndroidShell.kt` while keeping honest `CALL_TRANSPORT_UNAVAILABLE` feedback and preserving `TelegramPasscodeScreen`.
    - **`ZS-10` (Live Models & Clean Slash Commands)**: Populate `ComposerModelPickerSheet` from live server/Magpie/Mika discovered models with 5 reasoning effort levels (`off`/`low`/`medium`/`high`/`xhigh`), using `PRESETS_48` only as provider metadata fallback; prune stale desktop slash commands (`/hermes`, `/magpie`, `/computer`) from `buildCleanInitialState()`.

- **R5 (Split-Key V2 Auth, Async Passcode, Atomic Multi-Account Isolation & WebSocket Reliability — M3)**:
  - Preserve bit-exact Split-Key V2 auth (`Argon2id V0x13`, 32B, `m_cost_kib: 1024..=1_048_576`, `t_cost: 1..=64`, `p_cost: 1..=16`, default `{65536, 3, 1}` → `Hkdf::<Sha256>::new(None, &master_ikm)` with `b"gpui-telegram/auth-verifier/v2"` and `b"gpui-telegram/vault-kek/v2"`), `GET /api/v1/auth/kdf-params`, silent V1→V2 upgrade, leading-`@` stripping preserving emails, 2FA step, 3-tab Auth Wizard with Alipay auto-poll QR, and clean sign-out + remote revoke.
  - Move `verifyPasscode` Rust Argon2id execution off the UI main thread onto `Dispatchers.IO` with non-blocking verifying UI state; preserve Android `BiometricPrompt`.
  - Harden `switchAccount(accountId)`: atomically wipe account-scoped in-memory & local caches (`chats`, `messagesByChat`, `localCards`, `cachedVoiceBlobs`, `planCardByChat`, `contextUsageByChat`, drafts), close & reconnect WebSocket under the new account token, and fence all async callbacks via monotonic `generationFence` / `session_epoch`.
  - Fix `applyIncomingNewMessage`: when a WS `NewMessage` arrives for an unknown `chatIdStr`, insert a provisional `TelegramChatItem` immediately and trigger a `chatsEpoch`-fenced background chat-list metadata refresh.
  - Preserve all 5 anti-flicker pinning reconciliation rules, URL-encoded WS token, HTTP 401 stop-loop, jittered exponential backoff `[500ms, 30_000ms]`, and PTS `/api/v1/sync/difference` gap recovery.

- **R6 (`opencode_core`-Aligned Pure-Rust Resilience Kernel (`223c2a51`) & SQLite `local_chat_messages` (`v2.1.25`) — M2)**:
  - Implement `mobile/android/rust/mahayana_android_host/src/resilience.rs` annotated with `#![forbid(unsafe_code)]` (module-level `#![forbid(unsafe_code)]` via `#[forbid(unsafe_code)]` on the module) providing: monotonic `Attempt`/`Ticket` fencing, `QueueMachine`, `FollowMachine`, EMA `LineReveal` + `snap_stream_slice`, `TurnTpsCalculator`, crash-safe coalesced `DraftJournal` persisted in SQLite, and a deterministic 1000-char sanitized error diagnostic redactor (`v2.2.6`, redacting query tokens/API keys/Authorization headers/proxy credentials across all `{"ok": false, "error": ...}` responses).
  - Implement account-scoped SQLite `local_chat_messages` (`src/local_cards.rs`) persisting local assist/browser/QR/captcha/connector/error cards (`VaultLogin`, `ReuseConfirm`, `QrLogin`, `ClickCaptcha`, `BrowserLivePreview`, `ConnectorAction`) with remote-anchor chronological reconciliation, distinct multi-takeover card IDs (never overwriting completed cards), and atomic `clearAccount` wipe on account switch/logout.

- **R7 (Rust JNI Host `v2.2.6+` Protocol Parity, Atomic Media Disk Cache & Version Alignment — M2/M3)**:
  - Preserve all 4 JNI exports (`Java_com_ombhrum_fabushi_core_MahayanaHost_{nativeCreate,nativeCreateTest,nativeDispatch,nativeDestroy}` wrapped in `catch_unwind`), all 5 C FFI exports, and lock-free Tier-1 network I/O (release `Mutex<Connection>` across `ureq` HTTP calls; zero coarse JVM lock around `nativeDispatch`).
  - Thread `&self.app_data_dir` into server RPC handling so `telegram.server.downloadMediaCached` downloads `/api/v1/media/stream/{id}` (falling back to `/api/v1/media/{id}`), caches atomically via temp-file rename under `<appDataDir>/media_cache/<sha256>`, and returns `{localPath, byteSize, mimeType, cached}`.
  - Implement all Tier-1 non-locking M2 REST RPC modules (`billing.rs`, `community.rs`, `content_hub.rs`, `telegram_ext.rs` extensions): `billing.*`, `community.*`, `catalog.*`, `creations.*`, `marketplace.{diagnoseConnection,reconnectConnection}`, `theme.validateCustomJson` (strict 12-slot validator + CSS-injection guard), and IM parity hooks (`translateMessage`, `fetchInstantView`, `listScheduled`, `sendScheduled`, `listTopics`, `createTopic`, `listStories`, `e2eeStatus`, `publishPrekeys`, `initSecretChat`).
  - Align versions & metadata to **`2.6.0` / `20600`**: `mobile/android/app/build.gradle` (`versionCode = 20600`, `versionName = '2.6.0'`), `mobile/android/mika-agent/build.gradle.kts` fallback (`"2.6.0"` / `20600`), `mobile/android/rust/mahayana_android_host/Cargo.toml` (`version = "2.6.0"`, `license = "Apache-2.0"`), and `src/lib.rs` `feature.info` (`runtimeVersion = if test_mode { "2.6.0-test" } else { "2.6.0" }` preserving `MahayanaFeatureHostTest.kt:19`, `desktopParityVersion = "2.2.6"`, `desktopParityCommit = "25fd2165"`).

- **R8 (Dead Legacy Code Pruning, ViewModel Modularization & Active `androidTest` Migration — M3)**:
  - Delete all **8 retired legacy files (`3,963 LOC`)**: `FabushiScreen.kt` (1,779), `GrokMobileShellAndroid.kt` (592), `MessagingViewModel.kt` (494), `MobileBotViewModel.kt` (465), `RemoteComputerSurface.kt` (296), `telegram/TelegramDrawer.kt` (167), `AndroidConversationInfo.kt` (126), and `NativeVoicePlayer.kt` (44).
  - Resolve verified compile hazards before deletion: (a) relocate pure-JVM helper `isAllowedRemoteComputerUrl(url: String)` into an active URL-security file in package `com.ombhrum.fabushi` so `E2eTier2BoundaryAndCornerTest` and `AppleUiAndContrastTest` stay 100% green; (b) remove the unused `externalMessagingState: MessagingUiState?` / `syncExternalMessagingState` bridge from `TelegramAndroidShell.kt` and `TelegramViewModel.kt`.
  - Extract cohesive domain controllers/repositories out of the 10,831-LOC `TelegramViewModel.kt` (e.g., Auth/Account, Media/Voice, Agent/Plan/Trace, Community, Billing, ContentHub) while preserving clean public ViewModel state flow.
  - Migrate `mobile/android/app/src/androidTest/java/com/ombhrum/fabushi/FabushiScreenTest.kt` to test the active **`TelegramAndroidShell`** composable (verified via `:app:compileDebugAndroidTestKotlin`) while preserving `MahayanaFeatureHostTest.kt`.

- **R9 (Zoomable MediaViewer, Non-Destructive In-Chat Search, Global Search & Responsive Bot / WebMCP Preservation — M3/M4)**:
  - Upgrade `AndroidMediaViewer.kt` with pinch-to-zoom (`1f..5f`), double-tap `1x↔2.5x` toggle, bounded pan, and scoped-storage `MediaStore` Save-to-Gallery (`MediaStore.Images` / `MediaStore.Downloads`, API 29+).
  - Replace destructive in-chat search filtering (`TelegramChatScreen.kt:260-268`) with non-destructive `InChatSearchState` (`query`, `matchedMessageIds`, `activeMatchIndex`, `nextMatch()`, `prevMatch()`), inline match highlighting, `"N / M"` counter, and `▲`/`▼` scroll jump while keeping the full timeline intact.
  - Fix Home Global Search (`TelegramHomeScreen.kt:140-158, 407-429, 574-596`): apply active `GlobalSearchFilter` (`CHATS`/`MEDIA`/`LINKS`/`FILES`/`MUSIC`/`VOICE`, localized EN/ZH) to both local and server matches, and pass `jumpToMessageId` into `openChat(...)` to scroll and highlight the target message.
  - Preserve responsive bot opening (`POST /api/v1/contacts/add` with `is_bot: true`), pre-start intro card + `START` bar, inline/reply keyboards, and `MiniAppWebMcpSurface` (`AND-GD-01..05`).

- **R10 (58-Token OpenBot Palette, Custom JSON Themes, 11 OKLab Chat Colors & 6 Lifecycle-Aware Ambient Backdrops — M4)**:
  - Align `TelegramTheme.kt` and `OpenBotAppearanceStudio.kt` to Desktop's **58-token OpenBot monochrome palette** (Dark `#0d0d0d`/`#1a1a1a`/`#212121`, Light `#e8e8eb`/`#f5f5f6`/`#ffffff`) across `Night`, `Tinted`, `Day`, and `Classic` modes + 8 accent swatches + verified WCAG 2.1 contrast (`>= 4.5:1` primary text & incoming bubbles; `>= 3.0:1` outgoing/secondary/pills).
  - Support importing, validating (via Rust `theme.validateCustomJson` 12-slot + CSS-injection guard), persisting in SQLite, and selecting Custom JSON themes inside Appearance Studio with safe fallback to `#1a1a1a` on invalid input.
  - Implement all **11 OKLab-balanced chat color presets** (`red`..`pink`) with automatic contrast-aware text polarity and see-through frosted bubble toggle.
  - Fix the **double-rendered `OpenBotBackdropLayer`** bug (render once, removing duplicate call between `TelegramChatScreen.kt:775` and `TelegramTheme.kt:810`), normalize all 4 desktop backdrop aliases (`forest`→`jellyfish`, `city`→`sunset`, `snow`→`snowfall`, `desert`→`fireflies`), freeze at `BACKDROP_STILL_TIME = 42.0f` when `reducedMotion == true` (`0ms` transitions), and pause the backdrop animation loop on `Lifecycle.Event.ON_STOP` / resume on `ON_START`.

- **R11 (Flower & Fruit Angora Plush Avatar Engine (`v2.2.5`) & Isolated `BotAvatarEditorDraft` — M4)**:
  - Implement `FlowerFruitPlushAvatar.kt` supporting all **14 silhouettes** (6 flowers: `cercle` Sunny Daisy, `squircle` Cherry Blossom, `nuage` Clover Bloom, `losange` Lotus Bloom, `pentagone` Tulip Bloom, `meduse` Bellflower; 7 selectable fruits: `galet` Sunny Lemon, `capsule` Sweet Persimmon, `triangle` Sweet Peach, `hexagone` Crisp Apple, `carre` Sweet Berry, `fantome` Cozy Pear, `poulpe` Pomegranate; plus internal `goutte` Sweet Fig).
  - Implement deterministic UTF-16 FNV-1a seed (`0x811c9dc5`, prime `0x01000193`, hashing `""` directly without fallback string), backlit silky felt Compose Canvas rendering, **17+Auto colors**, **16 eye expressions**, **7 `PlushState`s** (`Idle`, `Thinking`, `Working`, `Failed`, `Waiting`, `Asleep`, `Alert`), cutout rings (`Default`/`Raised`/`Hover`/`Selected`), and the **`Working3Balls` 3-dot hopping felt-ball pill** (`960ms` cycle, `0/130/260ms` stagger).
  - Keep `BotAvatarEditorDraft` strictly isolated inside `MuseInspectorSheet` so Cancel/Dismiss leaves live chat and sidebar avatars untouched.

- **R12 (Adaptive Shell Persistent Tablet Nav, Attention-First Home, Multi-Account Switcher & Fluid Android Motion — M4)**:
  - Fix `TelegramAndroidShell.kt:170-176` so on `isWideSplit` (`>= 700dp` tablets/foldables), persistent navigation (tablet rail / bottom nav) remains visible when `subScreen == TelegramSubScreen.CHAT` as well as `HOME`; preserve `< 700dp` 4-tab `AppleShellTab` (`MESSAGES`/`CONTACTS`/`AGENTS`/`SETTINGS`) + slide-over `OpenBotWorkspaceDrawer`.
  - Upgrade Attention-First Home (`Pinned` → `Waiting` → `Unread` → `Folders/Sections` → `Archived`) with native Compose pull-to-refresh and a **Multi-Account Plush Switcher UI** (wired to atomic `switchAccount` from `R5`).
  - Elevate Android motion ergonomics (`A03`): add `AnimatedContent` transitions for screen/tab navigation, replace static hard-cut `TelegramBottomSheet` (`TelegramTheme.kt:934-985`) with spring-animated swipeable Material 3 `ModalBottomSheet`, and add a scroll-to-bottom FAB with unread counter in chat — all respecting `reducedMotion` (`0ms` snap when enabled).

- **R13 (Decluttered Chat Stage (`v2.2.0`), `name/topic` Switcher (`v2.1.22`), CommonMark+GFM Markdown & Tactile Interactions — M4)**:
  - Declutter the chat stage (`v2.2.0`): display **only ONE** centered live Flower & Fruit plush avatar in the chat top bar and render the inline `Working3Balls` 3-dot hopping felt-ball pill while thinking/working (eliminating any duplicate bottom animated avatar).
  - Add centered **`name/topic` side-chat switcher sheet (`v2.1.22`)** triggered from the chat header pill (listing Main Chat + Side Threads + Search + `+ New Topic`).
  - Auto-collapse completed messages exceeding `20,000` UTF-16 code units into a surrogate-safe `<= 3,000` UTF-16 char preview (`Expand` toggle).
  - Add `org.commonmark:commonmark:0.30.1`, `org.commonmark:commonmark-ext-gfm-tables:0.30.1`, and `org.commonmark:commonmark-ext-gfm-strikethrough:0.30.1` directly to `mobile/android/app/build.gradle` (they are `implementation`-scoped in `:mika-agent`), and implement `RichMarkdownRenderer.kt` rendering headings, bullet/numbered lists, blockquotes, GFM tables, strikethrough, inline entities, and fenced code blocks.
  - Enforce definite media card widths on `AppleMediaCard` / grouped albums so multi-line captions never collapse (`v2.1.26`).
  - Implement **swipe-to-reply** on bubbles, **double-tap quick react**, and **long-press frosted reaction pill + action bottom sheet** resolving the `SelectionContainer`/`.combinedClickable` gesture conflict (providing explicit `"Select Text"` mode or clean pointer coordination); expose `hapticsEnabled` in `OpenBotAppearanceStudio` and gate all swipe/react/send/record haptics on `hapticsEnabled`.
  - Wire Translate, Instant View, and Scheduled Messages UI actions to the M2 Rust RPCs; render multi-bot group overlapping headers (max 3 plush avatars), `AgentFloorChanged`/`AgentHandoffEvent` banners, collapsible `AwaitingReplies`, and the `CHANNEL_ASSIGNMENT_LIMIT = 8` loop recovery banner.

- **R14 (Decluttered `360dp` Composer, Multi-Pack Stickers, Categorized Emojis & `routine-run` Steer Guard — M4)**:
  - Declutter the bot composer row on `360dp`-wide phones so the text input capsule retains **`>= 180dp`** width (relocating secondary `[☰ App]`/`[/]` bot triggers to a compact top strip or collapsible menu).
  - Upgrade the sticker picker to display a **multi-pack tab switcher** exposing all configured packs (removing `stickerPacks.first()` hardcoding) and expand the emoji picker into a categorized multi-section grid.
  - Auto-convert pastes exceeding `4,000` characters into an attached `pasted-text.txt` chip (enforcing `100,000`-char message cap and attachment limits).
  - Enforce desktop `F16` **`routine-run` steer refusal guard** in `QueuePanel`: tapping Steer while the active turn is a scheduled routine run keeps the item queued and displays `"Not steered"` / `"Routine run"` (distinct from provider-unsupported or steer-failed states).

- **R15 (Bluesky / AT Protocol Fused Community Hub (`v2.2.0`–`v2.2.3`) — M5)**:
  - Implement native Android Community Hub (`CommunityScreens.kt`) backed by M2 Rust `community.*` RPCs: independent **Light / Dim / Dark** Community themes, horizontal Saved Feeds tabs, pull-to-refresh timeline, **all 10 ATProto embeds** (1–4 image grid + ALT + lightbox, gallery, external/GIF, video, quote with **`BSKY_MAX_EMBED_DEPTH = 2`** recursion guard, `recordWithMedia`, feed, list, starter pack, placeholders), UTF-8 byte-offset RichText facets, bottom-sheet Composer + Threadgate/Postgate, Grouped Notifications, Search, Actor Profile, Bookmarks, **Ozone `ContentHider`** forcing **`no_override`** for `!suspend` / `!takedown` / `!hide`, PWI `!no-unauthenticated` hide rules, and Bot Studio (`Chat with Bot` handoff).

- **R16 (V51 Self-Hosted Paid Subscriptions, Multi-Rail Billing & Google Play IAP (`25fd2165`) — M5)**:
  - Implement native Subscription & Credits Hub (`BillingSubscriptionScreens.kt`) backed by M2 Rust `billing.*` RPCs: all **5 plans** (`Free`, `Go`, `Go Plus`, `Go Teams`, `Credits`), animated **5h / weekly / monthly Go allowance progress rings** (`used_ppm`/`limit_ppm`/`resetsAt`), Credits ledger & daily chart, **Google Play Billing IAP** wired through `FabushiPayBilling.kt` → Rust `billing.verifyIap` (`POST /api/v1/billing/iap/verify` with `{platform: "google_play", productId, purchaseToken, orderId?}`) strictly before `acknowledgePurchase`/`consumeAsync`, Alipay / WeChat Pay / Stripe checkout launch, Redeem codes, Extra Usage & Auto-Recharge preferences, Workspace Monthly Budgets, scoped **`fb_sk_*` API Keys** (list/create/revoke), shared BYOK Providers, and CSV Usage Export.

- **R17 (Apple Content Hub & Localized Global Dandelion MiniApp — M5)**:
  - Implement Apple Content Hub (`ContentHubOrcaScreens.kt`) accessible via Workspace Drawer & Unified Marketplace, backed by `catalog.*` and `creations.*` RPCs: **Books Reader** (progress/bookmarks), **Music** + persistent mini Now-Playing bar, **Games**, **App Store** + **Global Dandelion MiniApp**, and **My Creations** + Publish/Review queue.
  - Localize `GlobalDharmaMiniAppScreen.kt` (`DharmaWorkspaceTab`) via `uiLanguage` (EN/ZH) with crisp vector icons (replacing hardcoded Chinese emoji strings) while **strictly preserving `MiniAppWebMcpSurface` and all `AND-GD-01..05` / `AND-GD-AC-01..03` invariants** (`docs/specs/global-dandelion-miniapp-contract.md`).

- **R18 (Orca 24-Template Bot Gallery, `"Needs You"` Inbox, Unified Marketplace Reconnect & Mobile Routines/Workflows Hub — M5)**:
  - Implement priority-folded **`"Needs You"` Inbox** (approvals never hidden), **Orca 24-Template Bot Gallery**, 4-tab Bot Home (`Chat`/`Items`/`Up Next`/`Settings`), and `"Hand to bot"` handoff inside the Agents/Workspace hub.
  - Wire interactive **Connector Reconnect Cards (`v2.1.23`)** to `marketplace.diagnoseConnection` / `marketplace.reconnectConnection` + startup probe, persisted in `local_chat_messages`.
  - Provide mobile-adapted **Routines Calendar & Workflows Hub** (REST-backed schedule/cron CRUD, upcoming runs, workflow run inspection), unified **Background Tasks Bar** (`N tasks running` with Wake/Stop/Inspect across Hermes + Mika runs), and polished **TON Wallet / Stars / Stories / Forum Topics** REST-backed surfaces.

- **R19 (In-Chat WebView Browser Takeover Resume, OAuth Custom Tabs & Download Safeguards (`v2.2.4`–`v2.2.6`) — M5)**:
  - Upgrade `InChatBrowserSheet` with a sticky **`"I'm done — Resume Bot"`** takeover resume CTA, OAuth Custom Tabs / `window.open` popup adoption, download progress bar & executable download confirmation safeguards, and strict `http(s)`-only URL enforcement (rejecting `file://`, `content://`, `javascript:` schemes).

- **R20 (Dual-Track 4-Tier Opaque-Box E2E Suite & Tier-5 Adversarial Hardening — E2E / M6)**:
  - Implement and pass requirement-driven 4-tier opaque-box E2E tests (`TEST_INFRA.md` → `TEST_READY.md`) spanning Rust `cargo test --workspace`, `:app:testDebugUnitTest` (real JNI `libmahayana_app_host.so` + SQLite WAL + `MockGpuiTelegramServer` + WCAG 2.1 contrast oracles + `MiniAppWebMcpSurfaceTest`), `:mika-core:test :mika-core:knowledgeIndex`, `:mika-agent:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`, and binary APK checks, followed by Tier-5 white-box adversarial hardening until 0 gaps remain.

- **R21 (R8 Release Packaging, 16KB ELF / `ZIP_STORED` Verification, `AGENTS.md` Cleanup & `v2.6.0` GitHub Release — M6)**:
  - Execute sequential `:app:assembleRelease` and `:app:assembleGithubRelease` (`-PversionName=2.6.0 -PversionCode=20600 -PgitHash=v2.6.0`), verify local packaging via `scripts/package_android_release.py` (16KB `PT_LOAD`, `ZIP_STORED` `rootfs.tar.xz`, Mika `.so` presence, `REQUEST_INSTALL_PACKAGES` isolated to `githubRelease`, `apksigner verify`, `fabushi-android-update.json` `"repository": "fabushiandroid/fabushi-android"`), execute mandatory `AGENTS.md` cleanup (`jps -l` zero daemons, Mika 5 files preserved), complete Section 17 audit, commit explicit paths only (zero `.agents/`/`PROJECT.md`/`.so`/keystores), push `main`, tag `v2.6.0`, and verify all 3 GitHub Actions workflows (`ci.yml`, `miniapp-contract-ci.yml`, `release.yml`) and live `v2.6.0` GitHub Release assets.

---

### 4.2 Complete 42-Item Feature Inventory Traceability Matrix (`F01`–`F34` + `A01`–`A08` — 0 Unassigned)

| Feature ID | Feature Name | Requirement ID(s) | Target Milestone(s) | Acceptance Criteria |
| --- | --- | --- | --- | --- |
| **F01** | 58-Token OpenBot Palette & 4 Theme Modes | `R10` | M4 | `AC-9` |
| **F02** | Custom JSON Theme Engine & CSS Guard | `R7`, `R10` | M2 (Rust), M4 (UI) | `AC-7`, `AC-9` |
| **F03** | 11 OKLab Chat Color Presets & See-Through Bubbles | `R10` | M4 | `AC-9` |
| **F04** | 6 Procedural Ambient Backdrops & Transitions | `R10` | M4 | `AC-9` |
| **F05** | Flower & Fruit Angora Plush Avatar Engine (`v2.2.5`) | `R11` | M4 | `AC-9` |
| **F06** | Multi-Modal Auth Wizard & Split-Key V2 Vault | `R4` (`ZS-8`), `R5` | M3 | `AC-4`, `AC-5` |
| **F07** | Multi-Account Isolation, Async Passcode & Switcher | `R5`, `R12` | M3 (Core), M4 (UI) | `AC-5`, `AC-10` |
| **F08** | E2EE Secret Chats (Server Prekey Hooks / Honest Gate) | `R4` (`ZS-7`), `R7` | M2 (Rust), M3 (UI) | `AC-4`, `AC-7` |
| **F09** | Adaptive Shell, Navigation Bar & Persistent Tablet Rail | `R12` | M4 | `AC-10` |
| **F10** | Attention-First Home Screen & Dialogs | `R5`, `R12` | M3 (WS fix), M4 (UI) | `AC-5`, `AC-10` |
| **F11** | Universal Global Search & Non-Destructive In-Chat Search | `R9` | M3 (Core), M4 (UI) | `AC-11` |
| **F12** | Decluttered Chat Stage (`v2.2.0`) & `name/topic` Switcher (`v2.1.22`) | `R13` | M4 | `AC-10` |
| **F13** | Rich Markdown, Remote Media/Voice Playback & Definite Captions | `R4` (`ZS-5`, `ZS-6`), `R7`, `R13` | M2 (Cache), M3 (Engine), M4 (UI) | `AC-4`, `AC-7`, `AC-11` |
| **F14** | Message Actions, Gestures, Haptics, Translate & Scheduled/TTL | `R7`, `R13` | M2 (RPCs), M4 (UI) | `AC-7`, `AC-11` |
| **F15** | Rich Multiline Composer, Clean Commands, Live Models & Pickers | `R4` (`ZS-10`), `R14` | M3 (Logic), M4 (UI) | `AC-4`, `AC-11` |
| **F16** | Steerable FIFO Queue (`routine-run` Guard) & Voice Pill | `R4` (`ZS-5`), `R14` | M3 (Audio), M4 (Queue UI) | `AC-4`, `AC-11` |
| **F17** | Context Utilization Ring, Popover & Honest/Server Compaction | `R4` (`ZS-4`) | M3 | `AC-4` |
| **F18** | Single-Active-Plan `ChatPlan` (`v2.1.26`), `AgentSteps` & Real `TurnTrace` | `R4` (`ZS-1`, `ZS-2`) | M3 (Core), M4 (UI) | `AC-4` |
| **F19** | Server-Parsed `ask_ui` & SQLite `local_chat_messages` (`v2.1.25`) | `R4` (`ZS-3`), `R6` | M2 (SQLite), M3 (VM), M4 (UI) | `AC-4`, `AC-6` |
| **F20** | Multi-Bot Group Channels & Floor Orchestration | `R13` | M4 | `AC-11` |
| **F21** | Hermes Autonomous Routines, Approvals & Background Tasks Bar | `R18` | M5 | `AC-15` |
| **F22** | In-Chat WebView Browser, OAuth & Takeover Resume (`v2.2.4`–`v2.2.6`) | `R19` | M5 | `AC-15` |
| **F23** | Unified Marketplace & Connector Reconnect Diagnostics (`v2.1.23`) | `R7`, `R18` | M2 (RPCs), M5 (UI) | `AC-7`, `AC-15` |
| **F24** | Workflows, Routine Calendar & Workspace Hub (Mobile-Adapted) | `R18` | M5 | `AC-15` |
| **F25** | Bluesky / AT Protocol Fused Community (`v2.2.0`–`v2.2.3`) | `R7`, `R15` | M2 (RPCs), M5 (UI) | `AC-7`, `AC-12` |
| **F26** | Apple Content Hub & Global Dandelion MiniApp | `R7`, `R17` | M2 (RPCs), M5 (UI) | `AC-7`, `AC-14` |
| **F27** | Orca Bot Gallery (24 Templates) & `"Needs You"` Inbox | `R18` | M5 | `AC-15` |
| **F28** | V51 Self-Hosted Paid Subscriptions & Multi-Rail Billing (`25fd2165`) | `R7`, `R16` | M2 (RPCs), M5 (UI) | `AC-7`, `AC-13` |
| **F29** | `opencode_core`-Aligned Pure-Rust Resilience Kernel (`223c2a51`) | `R6` | M2 | `AC-6` |
| **F30** | Zoomable MediaViewer, Save-to-Gallery & Honest Call Gating | `R4` (`ZS-9`), `R9` | M3 | `AC-4`, `AC-11` |
| **F31** | Context Inspector & Isolated `BotAvatarEditorDraft` | `R11` | M4 | `AC-9` |
| **F32** | First-Class Bot Platform & WebMCP Contract Preservation | `R9`, `R17` | M3, M5 | `AC-14` |
| **F33** | TON Wallet, Stars & Stories Hooks | `R7`, `R18` | M2 (RPCs), M5 (UI) | `AC-7`, `AC-15` |
| **F34** | Broken Self-Updater Fix, Auto `WhatsNewSheet` & Settings Polish | `R2`, `R10`, `R13` | M3 (Core), M4 (Settings) | `AC-2`, `AC-9`, `AC-11` |
| **A01** | Master Spec (`v2.6.0`), Spec Hygiene & VM Toolchain Bootstrap | `R1` | M1 | `AC-1` |
| **A02** | Mika On-Device Phone-Control Fusion Fixes | `R3` | M3 | `AC-3` |
| **A03** | Fluid Android Compose Motion & Sheet Ergonomics | `R12` | M4 | `AC-10` |
| **A04** | Dead Legacy Code Pruning & Active `androidTest` Migration | `R8` | M3 | `AC-8` |
| **A05** | Release Version Alignment (`v2.6.0` / `20600`) | `R7` | M2 (Rust), M3 (Gradle) | `AC-7`, `AC-17` |
| **A06** | Dual-Track Opaque-Box E2E Test Suite (`TEST_INFRA.md` → `TEST_READY.md`) | `R20` | E2E Track | `AC-16` |
| **A07** | Final Milestone: Tiers 1–4 100% Pass + Tier 5 Adversarial Hardening | `R20` | M6 | `AC-16` |
| **A08** | R8 APK Verification, `AGENTS.md` Cleanup, Commit, Push & `v2.6.0` Release | `R21` | M6 | `AC-17`, `AC-18` |

## 5. Current state

Observed directly in `fabushiandroid/fabushi-android` (`main` @ `f058056`, prior release `v2.5.0` / `20500`):
- **Gradle & Module Baseline**: Multi-module Gradle `9.5.0` / AGP `9.3.0` / Kotlin `2.3.21` / Compose BOM `2026.06.00` project (`:app` 48 files / ~43.9K LOC, `:mika-agent` 580 main files + 379 test files, `:mika-core` 512 main files + 426 test files); `minSdk 29 / compileSdk 37 / targetSdk 37`; `:app` defaults `2.5.0`/`20500`, `:mika-agent` fallback `2.0.0`/`20000`; `commonmark:0.30.1` + GFM extensions are declared only as `implementation` in `:mika-agent`, not `:app`.
- **Rust JNI Host (`mobile/android/rust/`)**: 5 workspace crates (`mahayana_android_host` ~19.8K LOC + 4 vendored crates at `v1.6.2`). `mahayana_android_host` exposes 135 `telegram.server.*` match arms (including 22 `v2.1.18` Marketplace/Hermes/Tasks/Wallet routes) and 4 JNI / 5 C FFI exports, but lacks `resilience.rs`, `local_cards.rs`, `/api/v1/billing/*`, `/api/v1/community/*`, `/api/v1/catalog/*`, `/api/v1/creations/*`, `/api/v1/marketplace/connections/{id}/{diagnose,reconnect}`, `/api/v1/media/stream/{id}` disk caching (`&self.app_data_dir` not threaded to `handle_server_rpc`), `/api/v1/e2ee/*`, `/api/v1/secret-chats/*`, `/api/v1/messages/translate`, `/api/v1/iv/fetch`, `/api/v1/chats/{id}/{scheduled,topics}`, `/api/v1/stories`, and `theme.validateCustomJson`. `Cargo.toml` is `2.0.0` / `Proprietary`; `lib.rs` `feature.info` reports `"2.0.0"` / `"1.6.6"` / `"6ca754c"`.
- **Verified Code Defects on `main@f058056`**:
  - `AndroidUpdateViewModel.kt:121-126,156` & `scripts/package_android_release.py:669` default to `fabu-android/fabushi-android`, omitting `fabushiandroid/fabushi-android` from `TRUSTED_REPOSITORIES`.
  - `TelegramMikaChannelBridge.kt:423-430,452-464` passes `models = emptyList()` without calling `ProviderStore.use(ModelRole.Main, ...)` and opens raw Android Developer Settings instead of `PhoneSetupScreen` (while `mika-agent/.../ui/MainActivity.kt:289-293` lacks `EXTRA_OPEN_PHONE_SETUP`).
  - `TelegramViewModel.kt` (10,831 LOC monolith): sync main-thread `verifyPasscode` (`:1183-1194`), incomplete `switchAccount` (`:1040-1068`), 0-byte round video notes (`:4259-4374`), silent fake remote voice ticker (`:4376-4478`), unknown-chat WS drop (`:8067-8078`), unparsed `turnTrace`/`askUiBlock`/`chatPlan` (`:8286-8417`), unread `whats_new_seen_version` (`:9250-9255`), simulated `delay(450L)` 76% compaction (`:10043-10120`), unwired `upsertChatPlan` (`:10140`), fabricated `buildDerivedTraceForMessage` latencies (`:10188-10251`), unguarded `steerQueuedMessage` (`:10301-10310`), stale `/hermes`/`/magpie`/`/computer` commands (`:10815-10824`), unwired `hapticsEnabled` (`:478,1230`).
  - Compose UI: tablet split nav hidden on `CHAT` (`TelegramAndroidShell.kt:170-176`), dead `TelegramCallOverlay`/`TelegramTalkModeOrbOverlay` mounts (`:370,779,786`), double `OpenBotBackdropLayer` (`TelegramChatScreen.kt:775` + `TelegramTheme.kt:810`), missing backdrop aliases/lifecycle pause/`t=42s` (`OpenBotBackdropCanvas.kt:43-50`), destructive in-chat search (`TelegramChatScreen.kt:260-268`), `SelectionContainer`/`.combinedClickable` conflict (`:1541,1767`), base64-only `AppleMediaCard` (`:2056-2079`), ignored `GlobalSearchFilter` & missing jump-to-message (`TelegramHomeScreen.kt:140-158,574-596`), static `AndroidMediaViewer` (`AndroidMediaViewer.kt:155-166`), static `PRESETS_48` in `ComposerModelPickerSheet` (`OpenBotChatWidgets.kt:1554-1640`), crowded `360dp` bot composer & single-pack stickers (`TelegramComposer.kt:481-884`), hard-cut `TelegramBottomSheet` (`TelegramTheme.kt:934-985`), hardcoded Chinese emoji tabs in `GlobalDharmaMiniAppScreen.kt:76-81`, and unused `FabushiPayBilling.kt`.
  - 3,963 LOC of retired legacy `.kt` files remain compiled (`FabushiScreen.kt`, `GrokMobileShellAndroid.kt`, `MessagingViewModel.kt`, `MobileBotViewModel.kt`, `RemoteComputerSurface.kt`, `TelegramDrawer.kt`, `AndroidConversationInfo.kt`, `NativeVoicePlayer.kt`); `androidTest` targets retired `FabushiScreenTest.kt`.
- **VM Environment (Pre-Bootstrap)**: Ubuntu 24.04.5 LTS, 2 vCPUs, 7.8 GiB RAM + 8.0 GiB swap, 85 GiB free disk; JDK 17, Android SDK `android-37.0`, `build-tools;37.0.0`/`36.0.0`, `ndk;27.2.12479018`, and Rust targets `aarch64-linux-android` + `x86_64-linux-android` are absent prior to M1 bootstrap.

## 6. Target state

Upon completion of M1–M6 (`v2.6.0` / `versionCode = 20600`):
- **Single Active Spec Authority**: Only `desktop-v2-2-6-flagship-android-alignment.md`, `global-dandelion-miniapp-contract.md`, and `spec-first-ai-development.md` have `Status: active`; `README.md` reflects `v2.6.0` / `fabushiandroid/fabushi-android`.
- **Rock-Solid Core & Zero-Simulation Backend**: Every feature is backed by real server REST/WS payloads, real SQLite WAL caching, real `<appDataDir>/media_cache` photo/voice downloads, `#![forbid(unsafe_code)]` `opencode_core` Rust state machines & 1000-char sanitized diagnostics, account-scoped `local_chat_messages`, async Argon2id passcode, atomic multi-account isolation, working OTA updates against `fabushiandroid/fabushi-android`, and working Mika `ModelRole.Main` + SPAKE2 `PhoneSetupScreen` fusion.
- **Unmistakable Flagship Android UI/UX**: 58-token OpenBot chrome, 12-slot custom JSON themes, 11 OKLab chat tints, single-rendered lifecycle-aware 6 ambient backdrops, Flower & Fruit Angora Plush Avatars (`v2.2.5`), decluttered stage (`v2.2.0`) & `name/topic` switcher (`v2.1.22`), CommonMark+GFM Markdown, swipe-to-reply + real haptics, fluid `AnimatedContent` + swipeable `ModalBottomSheet`, persistent `>= 700dp` tablet split nav, zoomable/saveable `AndroidMediaViewer`, non-destructive in-chat & Global Search, decluttered `360dp` composer + multi-pack stickers, and zero dead legacy files.
- **Complete Desktop `v2.2.6+` Super-App Ecosystem**: Native Bluesky/ATProto Community Hub, V51 Paid Subscriptions & Multi-Rail Billing (wired to Google Play Billing `FabushiPayBilling` + Alipay/WeChat/Stripe/Go rings/API keys/BYOK/CSV), Apple Content Hub + localized Global Dandelion MiniApp (`AND-GD-01..05` 100% intact), Orca 24-Template Bot Gallery & `"Needs You"` Inbox, Connector Reconnect Cards, mobile Routines/Workflows Hub, and In-Chat Browser Takeover Resume.
- **Verified & Released**: All Rust, Mika, Kotlin JVM/JNI/Loopback 4-tier E2E + Tier-5 adversarial tests pass, sequential R8 `release`/`githubRelease` APKs pass 16KB/`ZIP_STORED`/`apksigner` checks, `AGENTS.md` cleanup leaves zero daemons, and tag `v2.6.0` is green across all 3 GitHub Actions workflows with published release assets.

## 7. Architecture and ownership boundaries

```text
┌──────────────────────────────────────────────────────────────────────────────┐
│ :app (com.ombhrum.fabushi — Jetpack Compose + Material 3 + OpenBot Chrome)   │
│  ├── Adaptive Shell (<700dp 4-Tab Bar + Workspace Drawer | >=700dp Split)    │
│  ├── Design & Stage: 58-Token OpenBot Palette, 6 Lifecycle Backdrops,        │
│  │   Flower & Fruit Plush Avatars (v2.2.5), CommonMark+GFM Markdown,         │
│  │   Fluid Motion, Swipe-to-Reply + Haptics, Zoomable MediaViewer            │
│  ├── Super-App Surfaces: Bluesky/ATProto Community, V51 Billing & IAP        │
│  │   (FabushiPayBilling), Apple Content Hub + Global Dandelion WebMCP,       │
│  │   Orca Gallery & "Needs You" Inbox, Browser Takeover Resume               │
│  ├── Modular Controllers + TelegramViewModel (OkHttp WS + PTS Gap Recovery,  │
│  │   Non-Simulated ChatPlan/TurnTrace/AskUi/Compaction, Async Passcode)      │
│  ├── OTA Self-Updater (AndroidUpdateViewModel → fabushiandroid/fabushi-android)│
│  └── Mika Bridge (TelegramMikaChannelBridge: ModelRole.Main + SPAKE2 Setup)  │
├──────────────────────────────────────────────────────────────────────────────┤
│ JNI Boundary (MahayanaHost.kt ↔ libmahayana_app_host.so, 16KB PT_LOAD ELF)   │
├──────────────────────────────────────────────────────────────────────────────┤
│ mobile/android/rust/mahayana_android_host (Rust, ureq + SQLite WAL):         │
│  ├── resilience.rs (#![forbid(unsafe_code)] opencode_core kernel + redactor) │
│  ├── local_cards.rs (account-scoped local_chat_messages SQLite)              │
│  ├── billing.rs, community.rs, content_hub.rs (Tier-1 non-locking REST)      │
│  └── telegram_ext.rs (IM parity, media disk cache, marketplace diagnose, E2EE)│
├──────────────────────────────────────────────────────────────────────────────┤
│ :mika-agent (com.wangzan101.mika) + :mika-core (On-Device Phone Control:     │
│ Accessibility, IMikaShell AIDL, VirtualDisplay, Capsule, OCR, SPAKE2 ADB,    │
│ Alpine proot Sandbox — 5 committed jniLibs/runtime assets preserved intact)  │
└──────────────────────────────────────────────────────────────────────────────┘
```

- **Repository Ownership Boundary**: `fabushiandroid/fabushi-android` owns `:app`, `:mika-core`, `:mika-agent`, `mobile/android/rust/mahayana_android_host`, `scripts/`, and `.github/workflows/`.
- **Milestone Ownership Partition**:
  - **M1**: Governance specs (`docs/specs/*`), `README.md`, and VM toolchain bootstrap.
  - **M2**: Rust JNI host (`mobile/android/rust/mahayana_android_host/**`) protocol, resilience kernel, SQLite `local_cards`, media cache, and `2.6.0`/`2.2.6` parity metadata.
  - **M3**: Core Android reliability, OTA updater, Mika fusion fixes, Zero-Simulation ViewModel/media/search/auth/passcode/WS fixes, dead legacy code pruning, `androidTest` migration, and Gradle `2.6.0`/`20600` alignment.
  - **M4**: Flagship Android Compose UI/UX (58-token palette, custom JSON themes, 11 OKLab tints, single-rendered backdrops, Flower & Fruit plush avatars, decluttered stage & `name/topic` sheet, CommonMark+GFM Markdown, swipe/haptics, fluid motion & swipeable sheets, tablet split nav, clean `360dp` composer & multi-pack stickers, account switcher).
  - **M5**: Desktop `v2.2.6+` super-app surfaces (Bluesky/ATProto Community, V51 Paid Subscriptions & Multi-Rail Billing + Google Play IAP, Apple Content Hub + localized Global Dandelion MiniApp, Orca Gallery & `"Needs You"` Inbox, Connector Reconnect Cards, Routines/Workflows Hub, Browser Takeover Resume, TON Wallet/Stars/Stories/Topics).
  - **E2E Track & M6**: Dual-track 4-tier opaque-box E2E tests (`TEST_INFRA.md` → `TEST_READY.md`), Tier-5 adversarial hardening, sequential R8 APKs, `AGENTS.md` cleanup, final Section 17 audit, commit, push, and `v2.6.0` tag release.

## 8. Interfaces / contracts / schemas / data flow

### 8.1 Kotlin (`MahayanaHost.kt`) ↔ Rust (`libmahayana_app_host.so`) JNI, C FFI & JSON-RPC Envelope

- **Preserved Native Symbols (MUST NOT break ABI)**:
  - JNI (`src/lib.rs:848-923`, all wrapped in `catch_unwind`):
    - `Java_com_ombhrum_fabushi_core_MahayanaHost_nativeCreate`
    - `Java_com_ombhrum_fabushi_core_MahayanaHost_nativeCreateTest`
    - `Java_com_ombhrum_fabushi_core_MahayanaHost_nativeDispatch`
    - `Java_com_ombhrum_fabushi_core_MahayanaHost_nativeDestroy`
  - C FFI (`src/lib.rs:926-990`): `mahayana_app_host_create`, `mahayana_app_host_create_test`, `mahayana_app_host_dispatch_with_handle`, `mahayana_app_host_destroy`, `mahayana_app_host_free_string`.
- **Concurrency & Lock-Free I/O Contract**:
  - `MahayanaHost.kt` uses a `ReentrantReadWriteLock` (shared read lock across concurrent `nativeDispatch`, exclusive write lock only for `nativeDestroy`); zero coarse `synchronized(state.lock)` around JNI dispatch.
  - Rust Tier-1 network-capable RPCs MUST release `Mutex<Connection>` across all blocking `ureq` HTTP calls; `&self.app_data_dir` MUST be passed into server RPC handling so `telegram.server.downloadMediaCached` writes atomically to `<appDataDir>/media_cache/<sha256>`.
- **Wire Envelope**:
  - Request: `{"method": "<namespace.operation>", "params": { ... }}`
  - Success response: `{"ok": true, "result": <json>}`
  - Error response: `{"ok": false, "error": "<sanitized_message_max_1000_chars>"}` (every error passes through `resilience` redactor stripping `?token=`, `api_key`, `Authorization`, `password`, and proxy credentials, truncated safely at `<= 1000` chars).

### 8.2 New & Upgraded M2 Rust JSON-RPC Namespaces

| Namespace / Method | Request Params | Backend Route / Storage & Response Schema |
| --- | --- | --- |
| **`feature.info`** | `{}` | Tier 0: `{platform: "android", protocolVersion: "2", runtimeVersion: "2.6.0" \| "2.6.0-test", desktopParityVersion: "2.2.6", desktopParityCommit: "25fd2165", engine: "mahayana-gpui-telegram-mika", sqliteWal: true}` (`"-test"` suffix preserved in `test_mode` for `MahayanaFeatureHostTest.kt:19`) |
| **`resilience.sanitizeError`** | `{message, maxChars?}` | Tier 0 (`#![forbid(unsafe_code)]`): `{sanitized, truncated}` |
| **`resilience.draftSave`** / **`draftLoad`** / **`draftDelete`** | `{accountId, chatId, text, replyToId?, attachmentsJson?}` | Tier 2 SQLite `draft_journal`: crash-safe coalesced draft read/write/delete |
| **`resilience.nextAttempt`** / **`checkAttempt`** | `{scopeKey}` / `{scopeKey, attemptId}` | Tier 0 monotonic fence: `{attemptId, epoch}` / `{valid: bool}` |
| **`localCards.upsert`** | `{accountId, chatId, cardId, cardKind, anchorRemoteMsgId?, payloadJson, status}` | Tier 2 SQLite `local_chat_messages`: account-scoped upsert preserving distinct multi-takeover IDs |
| **`localCards.list`** | `{accountId, chatId}` | Tier 2 SQLite: `{cards: [...]}` ordered chronologically with remote-anchor reconciliation |
| **`localCards.updateStatus`** / **`clearAccount`** | `{accountId, cardId, status, payloadJson?}` / `{accountId}` | Tier 2 SQLite status update / atomic account wipe |
| **`billing.plans`** | `{}` | Tier 1: `GET /api/v1/billing/plans` (`Free`, `Go`, `Go Plus`, `Go Teams`, `Credits`) |
| **`billing.summary`** / **`usageLimits`** | `{}` | Tier 1: `GET /api/v1/billing/summary` / `GET /api/v1/billing/usage/limits` (5h/weekly/monthly Go rings) |
| **`billing.checkoutSubscription`** | `{planId, rail, seats?, returnUrl?}` | Tier 1: `POST /api/v1/billing/checkout/subscription` (`stripe`/`alipay`/`wechat`/`google_play`) |
| **`billing.checkoutCredits`** | `{amountCents, rail}` | Tier 1: `POST /api/v1/billing/checkout/credits` |
| **`billing.verifyIap`** | `{platform: "google_play", productId, purchaseToken, orderId?}` | Tier 1: `POST /api/v1/billing/iap/verify` (consumed by `FabushiPayBilling.kt`) |
| **`billing.redeemCode`** | `{code}` | Tier 1: `POST /api/v1/billing/redeem` |
| **`billing.updatePreferences`** | `{extraUsageEnabled?, autoRechargeEnabled?, autoRechargeThresholdCents?, autoRechargeAmountCents?}` | Tier 1: `POST /api/v1/billing/extra-usage` & `POST /api/v1/billing/auto-recharge` |
| **`billing.cancelSubscription`** | `{reason?}` | Tier 1: `POST /api/v1/billing/subscription/cancel` |
| **`billing.listBudgets`** / **`upsertBudget`** | `{}` / `{workspaceId?, monthlyLimitCents, alertThresholdPct?}` | Tier 1: `GET` / `POST /api/v1/billing/budgets` |
| **`billing.listApiKeys`** / **`createApiKey`** / **`revokeApiKey`** | `{}` / `{name, scopes, expiresAt?}` / `{keyId}` | Tier 1: `/api/v1/billing/api-keys*` (`fb_sk_*`) |
| **`billing.listByok`** / **`upsertByok`** / **`deleteByok`** | `{}` / `{providerId, protocol, baseUrl, apiKey, models?}` / `{providerId}` | Tier 1: `/api/v1/billing/byok-providers*` |
| **`billing.exportUsageCsv`** | `{from?, to?}` | Tier 1: `GET /api/v1/billing/usage/export` → `{csv, filename}` |
| **`community.getFeed`** / **`getSavedFeeds`** | `{feedUri?, cursor?, limit?}` / `{}` | Tier 1: `GET /api/v1/community/feed`, `GET /api/v1/community/feeds` |
| **`community.getPostThread`** | `{uri, depth?}` | Tier 1: `GET /api/v1/community/posts/thread` |
| **`community.createPost`** | `{text, replyToUri?, quoteUri?, mediaIds?, threadgate?, postgate?}` | Tier 1: `POST /api/v1/community/posts` |
| **`community.toggleLike`** / **`toggleRepost`** / **`toggleBookmark`** | `{uri}` | Tier 1: `/api/v1/community/posts/{like,repost,bookmark}` |
| **`community.getNotifications`** / **`search`** / **`getProfile`** / **`getBookmarks`** / **`listBots`** | `{cursor?, query?, actor?}` | Tier 1: `/api/v1/community/{notifications,search,profile,bookmarks,bots}` |
| **`catalog.list`** / **`updateItemState`** | `{category: "books"\|"music"\|"games"\|"appstore"\|"all", query?}` / `{itemId, progress?, bookmarked?, played?}` | Tier 1: `GET /api/v1/catalog/{category}`, `POST /api/v1/catalog/{id}/state` |
| **`creations.list`** / **`create`** / **`submitReview`** | `{}` / `{kind, title, payload}` / `{creationId}` | Tier 1: `/api/v1/creations*` |
| **`marketplace.diagnoseConnection`** / **`reconnectConnection`** | `{connectionId}` | Tier 1: `POST /api/v1/marketplace/connections/{id}/{diagnose,reconnect}` |
| **`telegram.server.downloadMediaCached`** | `{mediaId, mimeType?}` | Tier 1 + `&self.app_data_dir`: fetches `/api/v1/media/stream/{id}` (fallback `/api/v1/media/{id}`), atomic write `<appDataDir>/media_cache/<sha256>` → `{localPath, byteSize, mimeType, cached}` |
| **`telegram.server.translateMessage`** / **`fetchInstantView`** | `{chatId, messageId, targetLang}` / `{url}` | Tier 1: `POST /api/v1/messages/translate`, `POST /api/v1/iv/fetch` |
| **`telegram.server.listScheduled`** / **`sendScheduled`** | `{chatId}` / `{chatId, text, scheduleDate}` | Tier 1: `GET` / `POST /api/v1/chats/{id}/scheduled` |
| **`telegram.server.listTopics`** / **`createTopic`** | `{chatId}` / `{chatId, title, iconColor?}` | Tier 1: `GET` / `POST /api/v1/chats/{id}/topics` |
| **`telegram.server.listStories`** | `{}` | Tier 1: `GET /api/v1/stories` |
| **`telegram.server.e2eeStatus`** / **`publishPrekeys`** / **`initSecretChat`** | `{}` / `{bundle}` / `{peerUserId}` | Tier 1: `/api/v1/e2ee/*`, `/api/v1/secret-chats/*` (fail-closed if unsupported) |
| **`theme.validateCustomJson`** | `{json}` | Tier 0/2: strict 12-slot validator (`canvas`, `frame`, `sidebar`, `surface`, `text`, `textMuted`, `border`, `accent`, `accentForeground`, `success`, `warning`, `danger`) + CSS-injection guard → `{valid, palette?, error?}` |

### 8.3 Android `TelegramUiState` Typed Non-Simulated Contracts (M3 ↔ M4/M5)

- `chatPlansByChat: Map<Long, ChatPlanState>` — populated ONLY from server JSON / WS / Mika task milestones (`>= 3` steps rule, in-place reuse, auto-collapse on completion).
- `turnTracesByMessage: Map<String, TurnTraceModel>` — populated ONLY from parsed server/WS/Mika telemetry spans (zero fabricated latencies).
- `askUiBlocksByMessage: Map<String, AskUiBlockModel>` — validated `confirm` (`400..3000ms`), `quick_replies`, `choice`, `form` blocks with Vault secrets stripped from storage.
- `localCardsByChat: Map<Long, List<LocalAssistCardModel>>` — hydrated from Rust `localCards.list`, reconciled chronologically across restarts and history syncs.
- `mediaCacheById: Map<String, CachedMediaState>` — real downloaded local file path + byte size + waveform/playback position (`MediaPlayer` + `PlaybackParams`).
- `inChatSearchState: InChatSearchState` — `query`, `matchedMessageIds`, `activeMatchIndex`, `nextMatch()`, `prevMatch()` (non-destructive timeline).
- `communityState: CommunityUiState`, `billingState: BillingSubscriptionUiState`, `contentHubState: ContentHubUiState`, `orcaInboxState: OrcaInboxUiState`.

### 8.4 Preserved Companion Contracts (Verbatim Reference)

- **Global Dandelion MiniApp WebMCP Contract (`docs/specs/global-dandelion-miniapp-contract.md`)**:
  - `AND-GD-01`: Inject only granted tool definitions to verified Mini App; never inject paths, credentials, shell access, or private keys.
  - `AND-GD-02`: Preserve title, description, input schema, and read-only metadata from the canonical tool contract.
  - `AND-GD-03`: `offline.capabilities` reports only declared/granted domains from `{offline, selection, transfer, scan, state, config, platform, hotspot, update, diagnostics, compat}`.
  - `AND-GD-04`: Every call remains Host-routed and approval-gated; unsupported/unconfigured native execution fails closed.
  - `AND-GD-05`: WebView bridge is torn down on page disposal, loses native execution grant while Activity is paused/stopped, and late events cannot reach a destroyed page.
- **Mika HostChannel & Provider Role Contract**:
  - `com.wangzan101.mika.core.model.ModelRole.Main` assigned via `ProviderStore.use(ModelRole.Main, provider.id, defaultModel, Capabilities(toolCalls = true, ...))`.
  - Wireless ADB SPAKE2 routing via `EXTRA_OPEN_PHONE_SETUP` (`MainActivity` / `openMikaStandaloneActivity(openPhoneSetup = true)`) and `EmbeddedMikaWorkspace(openPhoneSetupInitially = true)`.
- **OTA Self-Updater & Release Manifest Schema (`fabushi-android-update.json`)**:
  - `AndroidUpdateValidator.CANONICAL_REPOSITORY = "fabushiandroid/fabushi-android"`
  - `TRUSTED_REPOSITORIES = setOf("fabushiandroid/fabushi-android", "fabu-android/fabushi-android", "bhrumom/fabushi-android", "bhrumom/fabushi")`
  - `RELEASES_API = "https://api.github.com/repos/$REPOSITORY/releases?per_page=100"`
  - Manifest JSON schema (`schemaVersion = 1`): `{"schemaVersion": 1, "repository": "fabushiandroid/fabushi-android", "tag": "v2.6.0", "version": "2.6.0", "versionCode": 20600, "apk": "Fabushi-Telegram-Mika-v2.6.0-githubRelease.apk", "sha256": "<hex>", "size": <bytes>}`.

## 9. Constraints and non-functional requirements

- **Android SDK & ABI Packaging**:
  - `minSdk = 29`, `compileSdk = 37`, `targetSdk = 37`.
  - **16KB ELF `PT_LOAD` Alignment**: All Android `.so` binaries (`arm64-v8a` & `x86_64`) MUST link with `-C link-arg=-Wl,-z,max-page-size=16384`, pass `scripts/build_rust_android.sh` (`p_align >= 0x4000`, power of 2), and align APK via `zipalign -P 16 -f 4`.
  - **Mika Runtime Preservation**: `packaging.jniLibs.useLegacyPackaging = true` and `androidResources { noCompress += 'xz' }` so `assets/runtime/rootfs.tar.xz` stays `ZIP_STORED` and all 5 committed Mika files (`mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/{libmikarun,libproot,libproot_loader}.so`, `assets/runtime/{packages.json,rootfs.tar.xz}`) remain untouched.
  - **Permission Isolation**: `REQUEST_INSTALL_PACKAGES` MUST remain strictly isolated to `mobile/android/app/src/githubRelease/AndroidManifest.xml` (never in Play `release` build).
- **Security, Privacy & Accessibility**:
  - Zero plaintext PIN storage (Argon2id only on `Dispatchers.IO`); zero leaked Vault/query/proxy secrets in errors (`resilience` 1000-char redactor) or `ask_ui` responses; strict CSS-injection rejection in custom JSON themes; `http(s)`-only URLs in `InChatBrowserSheet`; Ozone `no_override` enforcement for `!suspend`/`!takedown`/`!hide`; WCAG 2.1 contrast (`>= 4.5:1` primary/incoming, `>= 3.0:1` outgoing/secondary/pills).
- **Build Profile & Bounded-Memory Execution (`AGENTS.md`)**:
  - Lean Cargo profiles (`debug = 0`, `strip = "debuginfo"`, `incremental = false`; release `opt-level = "z"`, `lto = "thin"`, `codegen-units = 1`, `panic = "abort"`).
  - Bounded local execution: `CARGO_BUILD_JOBS=2`, `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64`, `./mobile/android/gradlew -p mobile/android --max-workers=1` keeping `gradle.properties` heaps (`-Xmx2816m` / `-Xmx1664m`), sequential R8 `:app:assembleRelease` & `:app:assembleGithubRelease` (NEVER in parallel).
  - Mandatory immediate post-test cleanup after every build/test wave (`./gradlew --stop`, kill `GradleDaemon`/`KotlinCompileDaemon`, delete temp `target`/`host-lib`/`app/src/main/jniLibs`/`dist`/`release-signing` while NEVER deleting Mika's 5 committed files, confirm via `jps -l` & `free -h`).
- **Git Hygiene**: Never stage/commit `.agents/`, `PROJECT.md`, `TEST_INFRA.md`, `TEST_READY.md`, generated `.so` files, or keystores.

## 10. Failure modes and edge cases

1. **Custom JSON Theme CSS Injection / Malformed JSON (`F02`)**: Rejected by `theme.validateCustomJson` with typed error; safely falls back to default `#1a1a1a` canvas without crashing UI.
2. **Backdrop Aliases, Background Battery Drain & Reduced Motion (`F04`)**: Aliases `forest`/`city`/`snow`/`desert` normalize to `jellyfish`/`sunset`/`snowfall`/`fireflies`; `reducedMotion` locks `t = 42.0f` & `0ms` transitions; `ON_STOP` pauses frame ticks immediately.
3. **Flower & Fruit Plush Avatar Empty Seed / Legacy `goutte` (`F05`)**: Empty string `""` hashes via UTF-16 FNV-1a directly to `0x811c9dc5`; legacy `goutte` resolves safely without crash; Cancel/Dismiss in `BotAvatarEditorDraft` never mutates live avatars (`F31`).
4. **Long Messages & Media Captions (`F12`/`F13`)**: Messages `> 20,000` UTF-16 code units auto-collapse to surrogate-safe `<= 3,000` char previews; media cards use definite width so multi-line captions never collapse into tall blank gaps.
5. **Offline / Failing `/compact` & Interrupted Tool Calls (`F17`)**: `compactChatContext` never fabricates a 76% drop; surfaces real error on failure/offline and preserves `tool_calls_json` + `reasoning` across compaction.
6. **Remote Media / Voice Cache Miss or Network Error (`F13`/`F16`)**: `downloadMediaCached` writes atomically via temp file + rename (no corrupted partial cache on crash); playback shows real loading/retry error instead of a silent fake progress bar.
7. **Routine Run Steer Refusal (`F16`)**: Steering a queued item during an active routine run refuses steer, preserves FIFO queue order, and displays `"Not steered"` / `"Routine run"`.
8. **Multi-Account Switch & Stale Async Callbacks (`F07`/`F29`)**: In-flight HTTP/WS responses from a prior account/chat carry stale `Attempt`/`generationFence` epochs and are dropped silently; local caches and `local_chat_messages` are wiped atomically.
9. **Unknown Chat on WebSocket `NewMessage` (`F10`)**: Immediately inserts provisional chat row and triggers `chatsEpoch`-fenced refresh so incoming messages from brand-new peers never vanish until manual reload.
10. **Bluesky Depth-2 Quotes, Ozone Takedowns & PWI (`F25`)**: `BSKY_MAX_EMBED_DEPTH = 2` halts recursive quote expansion; `!suspend`/`!takedown`/`!hide` force `no_override` in `ContentHider`; `!no-unauthenticated` omits copy/embed for logged-out viewers.
11. **V51 Billing Zero-Balance, Scoped API Keys & Play IAP Verification (`F28`)**: Play purchases MUST pass `billing.verifyIap` before `acknowledgePurchase`/`consumeAsync`; zero-negative-balance and `401`/`403` scope errors surface actionable error cards without mutating local balance.
12. **Connector Expiry & Browser Takeover (`F22`/`F23`)**: `401`/`403` transitions connector to `needs_reauth` preserving `refresh_token` and emits deduplicated persistent reconnect card; multiple browser takeovers allocate distinct `cardId`s in `local_chat_messages` and sticky `"I'm done — Resume Bot"` triggers checked wake-up.
13. **Mika `ModelRole.Main` Missing & Wireless ADB (`A02`)**: Syncing a key with a blank `defaultModel` skips role assignment safely without crashing; non-blank `defaultModel` passes `ListedModel` and calls `ProviderStore.use(ModelRole.Main, ...)`; `openWirelessAdbPairing()` opens `PhoneSetupScreen` directly.
14. **Legacy File Pruning Compile Hazards (`A04`)**: Relocating `isAllowedRemoteComputerUrl` before deleting `RemoteComputerSurface.kt` and removing `MessagingUiState` bridge before deleting `MessagingViewModel.kt` prevents unit test and shell compile failures.

## 11. Implementation strategy

Execute sequentially by milestone with strict exclusive file ownership and independent Verification Waves between milestones:
- **Milestone M1 (Spec Governance & VM Toolchain Bootstrap)**: Author this Master Spec, supersede `v1-6-6`/`v1-6-9`/`v2-1-18`, update `spec-first-ai-development.md` & `README.md`, install JDK 17 / Android SDK 37 / Build-Tools 37 & 36 / NDK 27 / Rust Android targets, run baseline smoke tests + cleanup.
- **Milestone M2 (Rust JNI Host & Protocol Core)**: Add `#![forbid(unsafe_code)]` `resilience.rs`, account-scoped `local_cards.rs`, Tier-1 non-locking `billing.rs`, `community.rs`, `content_hub.rs`, `marketplace.{diagnoseConnection,reconnectConnection}`, `downloadMediaCached` (threading `&self.app_data_dir`), `theme.validateCustomJson`, IM parity & E2EE hooks, `2.6.0`/`Apache-2.0`/`2.2.6`/`25fd2165` metadata, and Rust loopback integration tests.
- **Parallel E2E Track (Opaque-Box Test Suite)**: Publish `TEST_INFRA.md` after M1; design & implement requirement-driven 4-tier opaque-box E2E tests (`e2e/v260/`) + binary APK verifier; publish `TEST_READY.md`.
- **Milestone M3 (Core Reliability, Zero-Simulation, Media/Voice, Search, Mika Fusion & Cleanup)**: Fix OTA updater (`AndroidUpdateViewModel.kt`, `package_android_release.py`), Mika `ModelRole.Main` + `EXTRA_OPEN_PHONE_SETUP` / `PhoneSetupScreen`, async `Dispatchers.IO` passcode, atomic `switchAccount`, WS unknown-chat insertion, real server `ChatPlan`/`TurnTrace`/`ask_ui`/`/compact`, real `downloadMediaCached` photo/voice playback, remove 0-byte round videos & dead call overlays, zoomable/saveable `AndroidMediaViewer`, non-destructive in-chat & Global Search logic, prune 8 legacy files (3,963 LOC) & migrate `androidTest` to `TelegramAndroidShell`, modularize `TelegramViewModel`, align Gradle versions to `2.6.0`/`20600`.
- **Milestone M4 (Flagship Android UI/UX)**: 58-token OpenBot palette + custom JSON themes + 11 OKLab tints + single-rendered lifecycle-aware 6 backdrops; Flower & Fruit Plush Avatars (`v2.2.5`) + isolated `BotAvatarEditorDraft`; decluttered stage (`v2.2.0`) + `name/topic` switcher (`v2.1.22`) + `>20,000`-char collapse; CommonMark+GFM Markdown (`RichMarkdownRenderer.kt`) + definite media captions; swipe-to-reply + `hapticsEnabled` haptics + reaction pill/sheet resolving `SelectionContainer`; fluid `AnimatedContent` + swipeable `ModalBottomSheet` + Home pull-to-refresh + scroll-to-bottom FAB + Multi-Account Switcher; persistent `>=700dp` tablet split nav; decluttered `360dp` composer + multi-pack stickers + categorized emojis + `>4,000`-char paste + `routine-run` guard; multi-bot group headers & floor UI.
- **Milestone M5 (Desktop `v2.2.6+` Flagship Surfaces)**: Bluesky/ATProto Community Hub (`CommunityScreens.kt`), V51 Paid Subscriptions & Multi-Rail Billing (`BillingSubscriptionScreens.kt` + `FabushiPayBilling` IAP), Apple Content Hub + localized Global Dandelion MiniApp (`ContentHubOrcaScreens.kt` + `GlobalDharmaMiniAppScreen.kt`), Orca 24-Template Bot Gallery & `"Needs You"` Inbox, Connector Reconnect Cards, Routines/Workflows Hub, unified Background Tasks Bar, Browser Takeover Resume (`InChatBrowserSheet`), TON Wallet/Stars/Stories/Topics.
- **Milestone M6 (Final Verification, Tier-5 Hardening & `v2.6.0` Release)**: Pass Tiers 1–4 100%, run Tier-5 white-box adversarial hardening until 0 gaps, build sequential R8 `release` + `githubRelease` APKs & verify via `package_android_release.py`, run `AGENTS.md` cleanup, update Section 17 with honest verified evidence, commit explicit paths, push `main`, tag `v2.6.0`, and verify all 3 GitHub Actions workflows + live `v2.6.0` GitHub Release.

## 12. Verification / test strategy

Dual-Track 4-Tier Opaque-Box E2E + Tier-5 Adversarial Hardening executed locally under bounded concurrency (`CARGO_BUILD_JOBS=2`, `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64`, `--max-workers=1`):

1. **Tier 1 — Unit & Contract Verification (Rust + Kotlin JVM)**:
   - `CARGO_BUILD_JOBS=2 cargo test --manifest-path mobile/android/rust/Cargo.toml --workspace -- --nocapture` (validates `resilience.rs` `#![forbid(unsafe_code)]`, `local_cards.rs`, `theme.validateCustomJson` CSS-injection guard, error redactor, billing/community/catalog/media-cache/E2EE RPCs).
   - `:mika-core:test :mika-core:knowledgeIndex :mika-agent:testDebugUnitTest` (proves Mika runtime, `ProviderStore.use(ModelRole.Main, ...)`, and `PhoneSetupScreen` contracts remain green).
   - `:app:testDebugUnitTest` unit suites (`MiniAppWebMcpSurfaceTest`, `MiniAppWebMcpSecurityContractTest`, `AppleUiAndContrastTest` WCAG 2.1 contrast oracles, `AndroidUpdateValidator` OTA tests, `FlowerFruitPlushAvatar` FNV-1a determinism tests, CommonMark+GFM Markdown parser tests, Zero-Simulation assertions).
2. **Tier 2 — Boundary, Corner & Security Hardening**:
   - CSS injection, 1000-char secret redaction, `BSKY_MAX_EMBED_DEPTH = 2`, Ozone `no_override` labels, `ask_ui` `confirmHold` bounds & secret stripping, `>4,000`-char paste, `>20,000`-char collapse, `routine-run` steer refusal, empty FNV-1a seed `""`, invalid OTA repositories, `http(s)`-only browser guard, `AND-GD-01..05` revocation.
3. **Tier 3 — Pairwise & Multi-Subsystem Integration (Real JNI + SQLite WAL + `MockGpuiTelegramServer`)**:
   - Cross-compile 16KB-aligned Android + host JVM `.so` via `ANDROID_NDK_HOME=/opt/android-sdk/ndk/27.2.12479018 ANDROID_API_LEVEL=29 CARGO_BUILD_JOBS=2 bash scripts/build_rust_android.sh`.
   - Exercise real `MahayanaHost` JNI + SQLite WAL + `MockGpuiTelegramServer` across Split-Key V2 auth → async passcode → atomic `switchAccount` → WS unknown-chat insertion + PTS recovery → real `downloadMediaCached` photo/voice → server-parsed `ChatPlan`/`TurnTrace`/`ask_ui`/`/compact` → `local_chat_messages` restart survival → V51 `billing.verifyIap` → Bluesky feed/post/Ozone → Content Hub → Connector Reconnect.
4. **Tier 4 — Real-World User Journeys, Compile-Checked `androidTest` & Binary R8 APK Verification**:
   - `:app:compileDebugAndroidTestKotlin` (active `TelegramAndroidShell` tests + `MahayanaFeatureHostTest.kt`) and `:app:assembleDebug`.
   - Sequential `:app:assembleRelease` & `:app:assembleGithubRelease` (`-PversionName=2.6.0 -PversionCode=20600 -PgitHash=v2.6.0`) + `python3 scripts/package_android_release.py --repository=fabushiandroid/fabushi-android --tag=v2.6.0 --version=2.6.0 --version-code=20600` verifying 16KB ELF `PT_LOAD`, `ZIP_STORED` `rootfs.tar.xz`, Mika `.so` presence, `REQUEST_INSTALL_PACKAGES` isolation, `apksigner verify`, `SHA256SUMS`, and `fabushi-android-update.json`.
5. **Tier 5 — White-Box Adversarial Hardening (M6)**:
   - Iterative Challenger → Worker → Reviewer loop targeting race conditions, partial network failures, R8 reflection/JNI stripping, and any residual simulated behavior until zero gaps remain.
6. **Mandatory Cleanup After Every Wave**:
   - Stop Gradle/Kotlin daemons, delete temp build outputs (preserving Mika's 5 committed files), confirm `jps -l` has 0 daemons and `free -h` is clean.

## 13. Acceptance criteria / Definition of Done

- **AC-1**: Canonical 17-section Master Spec (`desktop-v2-2-6-flagship-android-alignment.md`) is active, stale specs (`v1-6-6`, `v1-6-9`, `v2-1-18`) are `superseded` (leaving ONLY 3 `Status: active` docs in `docs/specs/`), `spec-first-ai-development.md` & `README.md` are updated to `fabushiandroid/fabushi-android` / `v2.6.0`, VM toolchains (`JDK 17`, `android-37.0`, `build-tools;37.0.0`/`36.0.0`, `ndk;27.2.12479018`, Rust `aarch64`/`x86_64` Android targets) are installed and verified, all 3 M1 baseline smoke tests pass, and post-test cleanup leaves zero lingering daemons with intact Mika assets.
- **AC-2**: `AndroidUpdateValidator` uses `CANONICAL_REPOSITORY = "fabushiandroid/fabushi-android"` with `"fabushiandroid/fabushi-android"` in `TRUSTED_REPOSITORIES`, derived `RELEASES_API`, and `scripts/package_android_release.py` defaults to `"fabushiandroid/fabushi-android"`; `WhatsNewSheet` auto-displays once when `whats_new_seen_version != "2.6.0"`.
- **AC-3**: `TelegramMikaChannelBridge.syncMagpieProviderKey` assigns `ModelRole.Main` via `ProviderStore.use(...)` (`hasMainModel == true` verified in tests), `openWirelessAdbPairing()` routes directly to Mika's SPAKE2 `PhoneSetupScreen`, and `TelegramMikaChannel` Approve/Decline cards remain intact.
- **AC-4**: Zero-Simulation Guarantee passes 100% across all 37 `v1-6-6` bans (`R-F1..R-F11`, `K-F1..K-F26`) and all 10 `v2.6.0` bans (`ZS-1..ZS-10`) — verified by unit/E2E tests and static inspection (zero `delay(450L)`/`0.24` compaction, zero `450+tokens*8ms` trace fabrication, zero 0-byte round video notes, zero silent fake voice tickers, zero Alice+Bob local E2EE self-simulation, zero stale `/hermes`/`/magpie`/`/computer` commands).
- **AC-5**: Split-Key V2 auth, async `Dispatchers.IO` Argon2id `verifyPasscode`, atomic `switchAccount` cache wipe + WS reconnect + `generationFence`, and WS `applyIncomingNewMessage` unknown-chat insertion + PTS recovery pass real JNI + loopback E2E tests.
- **AC-6**: Pure-Rust `#![forbid(unsafe_code)]` `opencode_core` resilience kernel (`resilience.rs`: `Attempt`/`Ticket`, `QueueMachine`, `FollowMachine`, `LineReveal`, `TurnTpsCalculator`, `DraftJournal`, 1000-char sanitized error redactor) and account-scoped SQLite `local_chat_messages` (`local_cards.rs`) pass Rust workspace tests.
- **AC-7**: All M2 Rust JNI RPC namespaces (`resilience.*`, `localCards.*`, `billing.*`, `community.*`, `catalog.*`, `creations.*`, `marketplace.{diagnoseConnection,reconnectConnection}`, `telegram.server.{downloadMediaCached,translateMessage,fetchInstantView,listScheduled,sendScheduled,listTopics,createTopic,listStories,e2eeStatus,publishPrekeys,initSecretChat}`, `theme.validateCustomJson`, `feature.info` `"2.6.0"`/`"2.6.0-test"` + `"2.2.6"` + `"25fd2165"`) pass lock-free tests with all 4 JNI & 5 C FFI exports preserved and `Cargo.toml` at `2.6.0` / `Apache-2.0`.
- **AC-8**: All 8 retired legacy files (`3,963 LOC`) are deleted cleanly (`isAllowedRemoteComputerUrl` relocated, `MessagingUiState` bridge removed), `TelegramViewModel` is modularized into focused controllers, and `androidTest` is migrated to `TelegramAndroidShell` with `:app:compileDebugAndroidTestKotlin` passing (preserving `MahayanaFeatureHostTest.kt`).
- **AC-9**: Design System & Avatars — 58-token OpenBot palette (4 modes + 8 accents + WCAG 2.1 contrast tests passing), 12-slot Custom JSON theme validation + CSS-injection guard, 11 OKLab chat color presets + see-through bubbles, single-rendered lifecycle-aware 6 ambient backdrops (4 aliases normalized, `t=42.0f` frozen on `reducedMotion`), and Flower & Fruit Angora Plush Avatars (`v2.2.5`, 14 silhouettes, UTF-16 FNV-1a seed, 17+Auto colors, 16 expressions, 7 states, `Working3Balls`, isolated `BotAvatarEditorDraft`).
- **AC-10**: Adaptive Shell, Stage & Motion — `>= 700dp` tablet split keeps persistent navigation visible on `CHAT`; single centered top avatar + inline 3-dot pill (zero duplicate bottom avatar); centered `name/topic` switcher; `> 20,000`-char auto-collapse; `AnimatedContent` transitions & spring swipeable `ModalBottomSheet`; Home pull-to-refresh; scroll-to-bottom FAB with unread counter; Multi-Account Plush Switcher UI.
- **AC-11**: Markdown, Media, Search, Composer & Gestures — CommonMark+GFM Markdown renderer (`commonmark:0.30.1` + GFM tables/strikethrough in `:app/build.gradle`); definite-width media captions; pinch-to-zoom/pan/MediaStore-saveable `AndroidMediaViewer`; swipe-to-reply + `hapticsEnabled` haptics; double-tap & long-press reaction pill/sheet resolving `SelectionContainer` conflict; non-destructive in-chat search (`▲`/`▼`) & working Global Search filters + jump-to-message; decluttered `360dp` bot composer (`>= 180dp` text capsule) + multi-pack stickers + categorized emojis + `> 4,000`-char paste-to-attachment + `routine-run` steer guard; multi-bot group headers & `8`-hop floor guard.
- **AC-12**: Bluesky / ATProto Community Hub (`v2.2.0`–`v2.2.3`) passes unit + JNI/loopback E2E verification across Light/Dim/Dark themes, Saved Feeds, all 10 embeds + depth-2 quote guard, facets, Composer + Threadgate, Notifications, Search, Profile, Bookmarks, Ozone `ContentHider` (`no_override`), and Bot Studio.
- **AC-13**: V51 Paid Subscriptions & Multi-Rail Billing (`25fd2165`) passes unit + JNI/loopback E2E verification across 5 plans, 5h/weekly/monthly Go rings, `FabushiPayBilling` → `billing.verifyIap`, Alipay/WeChat/Stripe checkout, Redeem codes, Extra Usage/Auto-Recharge, Budgets, scoped `fb_sk_*` API keys, BYOK, and CSV export.
- **AC-14**: Apple Content Hub (Books Reader, Music + persistent mini Now-Playing bar, Games, App Store, My Creations + Publish/Review queue) and localized Global Dandelion MiniApp pass verification while keeping `MiniAppWebMcpSurfaceTest` & `MiniAppWebMcpSecurityContractTest` (`AND-GD-01..05`) 100% green.
- **AC-15**: Orca 24-Template Bot Gallery, `"Needs You"` Inbox, Connector Reconnect Cards (`v2.1.23`), mobile Routines/Workflows Hub, unified Hermes+Mika Background Tasks Bar, In-Chat Browser Takeover Resume + OAuth Custom Tabs + download safeguards (`v2.2.4`–`v2.2.6`), and TON Wallet/Stars/Stories/Topics hooks pass verification.
- **AC-16**: Complete verification suite (`cargo test --workspace`, `:mika-core:test :mika-core:knowledgeIndex`, `:mika-agent:testDebugUnitTest`, `:app:testDebugUnitTest` including Tiers 1–4 E2E & Tier-5 adversarial tests, and `:app:compileDebugAndroidTestKotlin`) passes 100%.
- **AC-17**: Sequential R8 `:app:assembleRelease` & `:app:assembleGithubRelease` (`2.6.0` / `20600`) and `scripts/package_android_release.py` pass all binary/packaging checks (16KB `PT_LOAD`, `ZIP_STORED` `rootfs.tar.xz`, Mika `.so` presence, `REQUEST_INSTALL_PACKAGES` isolated to `githubRelease`, `apksigner verify`, valid `fabushi-android-update.json` & `SHA256SUMS`).
- **AC-18**: Mandatory `AGENTS.md` cleanup verified (`jps -l` zero daemons, Mika 5 files intact), Section 17 compliance audit records final verified statuses, explicit-path commit (zero `.agents/`/`PROJECT.md`/`.so`/keystores) pushed to `main`, tag `v2.6.0` pushed, and all 3 GitHub Actions workflows (`ci.yml`, `miniapp-contract-ci.yml`, `release.yml`) green with live `v2.6.0` GitHub Release assets published.

## 14. Release / migration / rollback

- **Release Pipeline (`v2.6.0` / `versionCode = 20600`)**:
  - `scripts/package_android_release.py --resolve-release-metadata --tag=v2.6.0` resolves `RELEASE_TAG=v2.6.0`, `RELEASE_VER=2.6.0`, `RELEASE_VCODE=20600` (`MAJOR * 10000 + MINOR * 100 + PATCH`).
  - Pushing `main` triggers `ci.yml` and `miniapp-contract-ci.yml`; pushing tag `v2.6.0` triggers `.github/workflows/release.yml`, which materializes the persistent org keystore (`secrets.ANDROID_KEYSTORE_BASE64`), runs tests, sequentially builds `debug`, `release`, and `githubRelease` APKs, runs `package_android_release.py`, and uploads all 5 assets (`Fabushi-Telegram-Mika-v2.6.0-{githubRelease,release,debug}.apk`, `fabushi-android-update.json`, `SHA256SUMS`) to GitHub Release `v2.6.0`.
- **In-Place Upgrade & Data Migration (`v2.5.0` → `v2.6.0`)**:
  - Same `applicationId = com.ombhrum.fabushi` and persistent org signing keystore guarantee seamless in-place APK upgrades from `v2.5.0` (`20500` → `20600`).
  - SQLite WAL schema upgrades (`local_chat_messages`, `draft_journal`, custom themes) MUST be idempotent (`CREATE TABLE IF NOT EXISTS` / additive migrations) so existing sessions, chats, and Mika provider credentials survive upgrade intact.
  - Legacy backdrop aliases (`forest`/`city`/`snow`/`desert`) and legacy repository slugs (`fabu-android/fabushi-android`, `bhrumom/fabushi-android`, `bhrumom/fabushi`) remain accepted during transition.
- **Rollback**:
  - If a regression is detected pre-tag, revert offending commits on `main` without pushing `v2.6.0`.
  - If detected post-tag, publish hotfix `v2.6.1` (`20601`) rather than force-deleting tags (Android `versionCode` is strictly monotonic; `v2.5.0` release assets remain untouched on GitHub Releases).

## 15. Observability / evidence

Every verification wave and final release MUST record reproducible command outputs:
- **Toolchain & Environment Evidence**: `javac -version`, `cacerts` symlink target, `sdkmanager --list_installed`, `rustup target list --installed`.
- **Build & Test Evidence**: Exact `cargo test --workspace` test counts, `scripts/build_rust_android.sh` 16KB `PT_LOAD` verification lines, Gradle task/test counts (`:mika-core:test`, `:mika-agent:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`), and sequential R8 `package_android_release.py` verification logs.
- **Runtime Diagnostics**: Sanitized `<= 1000`-char error cards (`resilience.sanitizeError`), `feature.info` parity metadata (`2.6.0` / `2.2.6` / `25fd2165`), and non-fabricated `TurnTrace` spans.
- **Cleanup & CI Evidence**: Post-test `jps -l` (zero `GradleDaemon`/`KotlinCompileDaemon`), `free -h`, `ls -lh` confirming Mika's 5 committed files, `git status --short`, and GitHub Actions run IDs for `ci.yml`, `miniapp-contract-ci.yml`, and `release.yml` plus live `v2.6.0` release asset checksums.

## 16. References / provenance

- **Canonical User Mandate**: `.agents/teamwork/ORIGINAL_REQUEST.md` (`2026-12-04`)
- **Repository Governance**: `AGENTS.md`, `docs/specs/spec-first-ai-development.md`, `docs/specs/SPEC_TEMPLATE.md`
- **Active Companion Contract**: `docs/specs/global-dandelion-miniapp-contract.md` (`AND-GD-01..05`, enforced by `.github/workflows/miniapp-contract-ci.yml`)
- **Canonical Desktop Reference**: `bhrumom/gpui-telegram` @ `main` HEAD `25fd2165` (`v2.2.6` + `223c2a51` `opencode_core` + `25fd2165` V51 Paid Subscriptions & Metered AI Gateway)
- **Superseded Historical Android Specs**:
  - `docs/specs/desktop-v2-1-18-openbot-mobile-parity.md` (`v2.5.0`, desktop `v2.1.18`)
  - `docs/specs/desktop-v1-6-9-auth-bots-mobile-uiux.md` (`v2.4.0`, desktop `v1.6.9`)
  - `docs/specs/desktop-v1-6-6-apple-ios-refactor-and-real-backend.md` (`v2.3.0`, desktop `v1.6.6` — source of enduring 37-item ban list, 5 anti-flicker rules, and 19 JNI contracts)
  - `docs/specs/desktop-v1-6-5-zero-fake-data-and-apple-uiux.md`, `docs/specs/desktop-v1-6-2-android-parity.md`, `docs/specs/gpui-telegram-android-production-parity.md`, `docs/specs/gpui-telegram-android-mika-fusion.md`
- **On-Device Mika Reference**: `wangzan101/Mika` (`:mika-core` + `:mika-agent`)
- **Release & CI Workflows**: `.github/workflows/ci.yml`, `.github/workflows/miniapp-contract-ci.yml`, `.github/workflows/release.yml`, `scripts/build_rust_android.sh`, `scripts/package_android_release.py`

## 17. Spec compliance record

| Requirement / AC | Status | Evidence / reason |
| --- | --- | --- |
| R1 | passed | M1 5/5 unanimous gate pass (`2026-12-04`): canonical 17-section Spec authored with 42-item traceability; 3 stale specs (`v1-6-6`/`v1-6-9`/`v2-1-18`) superseded (ONLY 3 `Status: active` specs remain in `docs/specs/`); `spec-first-ai-development.md` & `README.md` refreshed; VM toolchains bootstrapped (`javac 17.0.21.1`, `android-37.0`, `build-tools;37.0.0`/`36.0.0`, `ndk;27.2.12479018`, Rust Android targets). |
| R2 | passed | M3 5/5 unanimous gate pass + `STATIC-UPDATER-01` PASS: `AndroidUpdateViewModel` & `scripts/package_android_release.py` aligned to canonical `fabushiandroid/fabushi-android`; `WhatsNewSheet` auto-display on `2.6.0` verified in `M3ZeroSimulationAndCoreWiringTest` & `E2eV260Tier1..4Test`. |
| R3 | passed | M3 5/5 unanimous gate pass + `STATIC-MIKA-BRIDGE-01` PASS: `TelegramMikaChannelBridge.syncMagpieProviderKey` assigns `ModelRole.Main` via `ProviderStore.use`, `openWirelessAdbPairing()` routes directly to Mika SPAKE2 `PhoneSetupScreen`, and `:mika-agent` (`2,900/2,900`) + `:mika-core` (`3,922`) verified green. |
| R4 | passed | M2–M5 5/5 unanimous gate passes + 4/4 Forensic Auditors `CLEAN` + `19/19 STATIC-*` PASS (`STATIC-NOFAKE-COMPACT-01`, `STATIC-NOFAKE-TRACE-01`, `STATIC-NOFAKE-VIDEONOTE-01`, `STATIC-SLASH-CLEAN-01`, etc.): zero residual simulations across Rust & Kotlin. |
| R5 | passed | M2 + M3 5/5 unanimous gate passes + `STATIC-ASYNC-PASSCODE-01` PASS + `e2e_v260_tiers.rs` (`39/39`) + `E2eV260Tier1..4Test` (`146/146`): Split-Key V2, `Dispatchers.IO` Argon2id `verifyPasscode`, atomic `switchAccount` cache wipe + `generationFence`, and WS unknown-chat insertion + PTS recovery verified. |
| R6 | passed | M2 5/5 unanimous gate pass: `src/resilience.rs` (`#![forbid(unsafe_code)]`, `Attempt`/`Ticket`, `QueueMachine`, `FollowMachine`, `LineReveal`, `TurnTpsCalculator`, `DraftJournal`, 6-stage pass-2-idempotent 1000-char secret redactor) & `src/local_cards.rs` (account-scoped SQLite `local_chat_messages`) verified in `desktop_v2_2_6_parity_and_resilience_tests` (`32/32`) & `e2e_v260_tiers` (`39/39`). |
| R7 | passed | M2 5/5 unanimous gate pass + post-E2E `cargo test` (`193/193` `mahayana_android_host` tests PASS, 0 failed, 0 ignored) + `STATIC-VERSION-01` & `STATIC-PARITY-01` PASS: all 60+ `v2.2.6+` RPCs (`billing.*`, `community.*`, `catalog.*`, `creations.*`, `theme.*`, `resilience.*`, `localCards.*`, `telegram.server.*`), 9/9 JNI/C-FFI exports, `16KB ELF OK` (`PT_LOAD 0x4000`), and `2.6.0`/`20600`/`Apache-2.0`/`2.2.6`/`25fd2165` parity verified. |
| R8 | passed | M3 5/5 unanimous gate pass: 9 retired legacy files (`3,963+ LOC`) pruned cleanly, `RemoteUrlPolicy.kt` & `SharedMessagingModels.kt` relocated, `TelegramViewModel` modularized into 3 focused controllers (`TelegramAgentResilienceController`, `TelegramMediaVoiceController`, `TelegramBillingCommunityController`), and `TelegramAndroidShellTest.kt` passing `:app:compileDebugAndroidTestKotlin`. |
| R9 | passed | M3 + M4 5/5 unanimous gate passes + `STATIC-INCHAT-SEARCH-01` PASS: zoomable/saveable `AndroidMediaViewer`, real disk-cached media & `MediaPlayer` voice playback, non-destructive in-chat search (`▲`/`▼`), Global Search filters + jump, and responsive bots/WebMCP verified. |
| R10 | passed | M4 5/5 unanimous gate pass (`9,507/9,507` WCAG/avatar Challenger probes PASS) + `STATIC-NO-DOUBLE-BACKDROP-01` PASS: 58-token OpenBot palette, 12-slot Custom JSON theme + CSS-injection guard, 11 OKLab chat tints, and single-rendered lifecycle-aware 6 ambient backdrops verified. |
| R11 | passed | M4 5/5 unanimous gate pass: `FlowerFruitPlushAvatar.kt` (`v2.2.5`, 14 silhouettes, UTF-16 FNV-1a seed, 17+Auto colors, 16 expressions, 7 states, `Working3Balls`, isolated `BotAvatarEditorDraft`, `MultiBotPlushHeaderCluster`) verified in `M4FlagshipUiAndMarkdownTest` (`19/19`) & `E2eV260Tier1..4Test`. |
| R12 | passed | M4 5/5 unanimous gate pass: persistent `>=700dp` tablet split rail (`AppleUiHelpers.kt` / `TelegramAndroidShell.kt`), Home `PullToRefreshBox`, Multi-Account Plush Switcher, `AnimatedContent` + swipeable `ModalBottomSheet`, and Scroll-to-Bottom FAB verified. |
| R13 | passed | M4 5/5 unanimous gate pass (`17/17` Markdown Challenger probes PASS): decluttered `v2.2.0` stage, `name/topic` switcher, `>20K` auto-collapse, `RichMarkdownRenderer.kt` (`commonmark:0.30.1` + GFM tables/strikethrough), definite media captions, swipe-to-reply + `hapticsEnabled` haptics, reaction sheet, and multi-bot floor guard verified. |
| R14 | passed | M4 5/5 unanimous gate pass: decluttered `360dp` composer (`>=180dp` capsule), multi-pack stickers, 6-category 128-emoji picker, `>4,000`-char paste-to-attachment, and `routine-run` steer refusal guard verified. |
| R15 | passed | M5 5/5 unanimous gate pass (`228/228` Community/Billing Challenger probes PASS): `CommunityScreens.kt` (Bluesky/ATProto 16 RPCs, Light/Dim/Dark WCAG themes, 10 embeds + depth-2 guard, UTF-8 facets, Ozone `ContentHider` `noOverride`, PWI guard, genuine inline translation, Composer/Threadgate/Notifications/Search/Bookmarks/Profile/Bot Studio) verified. |
| R16 | passed | M5 5/5 unanimous gate pass: `BillingSubscriptionScreens.kt` + `FabushiPayBilling.kt` (V51 5 plans, 5h/weekly/monthly Go rings, fail-closed Google Play IAP `billing.verifyIap` before acknowledge/consume, multi-rail Custom Tabs checkout, Redeem, Extra Usage/Auto-Recharge, Budgets, scoped `fb_sk_*` API keys, BYOK, hardened CSV export) verified. |
| R17 | passed | M5 5/5 unanimous gate pass (`613/613` Content/Orca/Browser Challenger probes PASS) + `STATIC-MINIMCP-CONTRACT-01` PASS: `ContentHubOrcaScreens.kt` (Books/Music + genuine `MediaPlayer` Now-Playing bar/Games/App Store/My Creations + public catalog isolation) & localized `GlobalDharmaMiniAppScreen.kt` preserving `AND-GD-01..05` (`MiniAppWebMcp*` 5/5) verified. |
| R18 | passed | M5 5/5 unanimous gate pass: Orca 24-template Bot Gallery, Priority-Folded `"Needs You"` Inbox, Connector Reconnect diagnostics, 44-day DST-safe Routine Calendar, `UnifiedBackgroundTasksBar` (Hermes+Mika), and TON Wallet/Stars/Stories/Topics hooks verified. |
| R19 | passed | M5 5/5 unanimous gate pass: `InChatBrowserSheet` sticky `"I'm done — Resume Bot"` takeover CTA, OAuth Custom Tabs & popup adoption, and 2-pass executable download & 302 redirect safeguards verified. |
| R20 | blocked | 4-Tier opaque-box E2E suites authored and verified green (`e2e_v260_tiers.rs` `39/39 PASS`, `mahayana_android_host` `193/193 PASS`, `E2eV260Tier1..4Test` `146/146 PASS`, `verify_v260_opaque_e2e.py` `19/19` static & `24/24` self-test PASS; prior M3/M5 gates verified `227/227` `:app`, `2,900/2,900` `:mika-agent`, `3,922` `:mika-core`, `:app:compileDebugAndroidTestKotlin`, and `:app:assembleDebug`). Stopped before M6 Tier-5 white-box adversarial hardening loop per explicit user instruction (`停止了，提交推送成果`). |
| R21 | blocked | Mandatory `AGENTS.md` cleanup (`jps -l` 0 daemons, temp artifacts deleted, 5/5 Mika assets intact), Section 17 audit, explicit-path commit, and push to `origin/main` (triggering `ci.yml` & `miniapp-contract-ci.yml`) completed; local sequential R8 APK packaging (`:app:assembleRelease` / `:app:assembleGithubRelease` / `package_android_release.py`) and `v2.6.0` tag / GitHub Release publishing deferred pending user confirmation after early stop request. |
| AC-1 | passed | M1 5/5 unanimous pass; `rg -n "^Status:" docs/specs/` confirms ONLY 3 active specs; toolchains & baseline smoke tests verified. |
| AC-2 | passed | Verified in M3 (`M3ZeroSimulationAndCoreWiringTest`) + `STATIC-UPDATER-01` PASS (`fabushiandroid/fabushi-android`). |
| AC-3 | passed | Verified in M3 (`M3ZeroSimulationAndCoreWiringTest`, `:mika-agent` 2,900/2,900) + `STATIC-MIKA-BRIDGE-01` PASS. |
| AC-4 | passed | Verified across M2–M5 Auditors `CLEAN` + `19/19 STATIC-*` PASS + `e2e_v260_tiers.rs` + `E2eV260Tier1..4Test`. |
| AC-5 | passed | Verified in M2 + M3 + `e2e_v260_tiers.rs` (`39/39`) + `E2eV260Tier1..4Test` (`146/146`) + `STATIC-ASYNC-PASSCODE-01` PASS. |
| AC-6 | passed | Verified in M2 (`desktop_v2_2_6_parity_and_resilience_tests` 32/32, `e2e_v260_tiers` 39/39, `#![forbid(unsafe_code)]`). |
| AC-7 | passed | Verified in M2 + full `mahayana_android_host` `cargo test` (`193/193 PASS`), 9/9 JNI/C-FFI exports, `16KB ELF OK`, `STATIC-PARITY-01` & `STATIC-VERSION-01` PASS. |
| AC-8 | passed | Verified in M3 (9 legacy files deleted, 3 focused controllers extracted, `TelegramAndroidShellTest.kt` compiling cleanly). |
| AC-9 | passed | Verified in M4 (`M4FlagshipUiAndMarkdownTest` 19/19, `9,507/9,507` WCAG/avatar probes, `STATIC-NO-DOUBLE-BACKDROP-01` PASS). |
| AC-10 | passed | Verified in M4 (`AppleUiHelpers` `>=700dp` split, decluttered stage, `AnimatedContent`, swipeable sheets, pull-to-refresh, multi-account plush switcher). |
| AC-11 | passed | Verified in M3 + M4 (`commonmark:0.30.1` + GFM, `17/17` Markdown probes, `AndroidMediaViewer`, non-destructive search, swipe-to-reply + haptics, reaction sheet, `360dp` composer, multi-bot floor). |
| AC-12 | passed | Verified in M5 (`M5FlagshipSurfacesTest` 20/20, `228/228` Community/Billing probes, `e2e_v260_tiers` + `E2eV260Tier1..4Test`). |
| AC-13 | passed | Verified in M5 (`FabushiPayBilling` fail-closed IAP, 22 billing RPCs, Go rings, budgets, `fb_sk_*`, BYOK, CSV export). |
| AC-14 | passed | Verified in M5 (Apple Content Hub + localized Global Dandelion MiniApp, `MiniAppWebMcp*` 5/5, `STATIC-MINIMCP-CONTRACT-01` PASS). |
| AC-15 | passed | Verified in M5 (`613/613` Challenger probes: Orca 24 templates + `"Needs You"` Inbox, Connector Reconnect, 44-day calendar, unified BG bar, Browser Takeover Resume, Wallet/Stories/Topics). |
| AC-16 | blocked | Rust `mahayana_android_host` (`193/193`, incl. `39/39` `e2e_v260_tiers.rs`), Kotlin `E2eV260Tier1..4Test` (`146/146`), M5 full `:app` (`227/227`), M3 `:mika-agent` (`2,900/2,900`) + `:mika-core` (`3,922`), and `:app:compileDebugAndroidTestKotlin` verified green; M6 Tier-5 adversarial hardening deferred on user stop request. |
| AC-17 | blocked | Local sequential R8 `:app:assembleRelease` & `:app:assembleGithubRelease` + `package_android_release.py` packaging deferred on user stop request (`app-debug.apk` `188.33 MiB` 16KB/`ZIP_STORED` verified in M5). |
| AC-18 | blocked | Mandatory `AGENTS.md` cleanup, Section 17 audit, explicit-path commit, and push to `origin/main` completed; `v2.6.0` tag push and live GitHub Actions / Release verification deferred pending user confirmation after early stop request. |

Allowed final statuses: `passed`, `blocked`, or `not-applicable`.
