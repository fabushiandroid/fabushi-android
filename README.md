# Fabushi Android (全球法布施 · Single Desktop Kernel Mobile Edition)

Canonical native Android repository (**`fabushiandroid/fabushi-android`**, **`v3.2.0`**, `versionCode = 30200`).

## Architecture Highlights (`v3.2.0`)

1. **Single Desktop Rust Client Kernel (`单一内核`, anchored at `bhrumom/gpui-fabushi@0f16b0e1`, `v2.64.0`)**:
   - Directly vendors Desktop's canonical **15-crate client & plugin closure** (`gpui_telegram_client`, `gpui_telegram_proto`, `gpui_telegram_core`, `gpui_telegram_community[sqlite]`, `gpui_telegram_media`, `fabushi_harness`, `fabushi_miniapp` **`v1.6.7`**, `atproto_core`, `opencode_core`, `fabushi_subscription`, `fabushi-messaging-core`, `mahayana-node-agent-coordinator`, plus Android-adapted `bot-browser` stubs) via repeatable `scripts/sync_desktop_kernel.sh` with Android NDK patches (`ring 0.17`, `rustls-tls-webpki-roots`, zero `aws-lc-sys`, lean `tokio`).
   - Wrapped by a razor-thin 16KB-aligned JNI bridge (`mobile/android/rust/mahayana_android_host`) handling HTTP, Split-Key V2 Argon2id auth, native Rust `WsTransport`/`WsChannel` real-time push + bounded event queue, `ClientSyncCoordinator` PTS sync, `LocalStore` WAL SQLite caching, `LocalSceneRuntimeServer` (complete 32-file Three.js r180 bundle, WebGL2 Governor, single-RTT ephemeral hydration & `SceneDiskCache` under `app_data_dir`), `HostBridgeDispatcher` (`fabushi.host.v1`, `HostAuthPaymentDelegate`, `ApproveOnce`, drained shell actions), unified workflows/cron, billing/BYOK, marketplace connectors, and remote device control. Zero hand-rolled Kotlin WebSocket code.

2. **Headless `:phone-control` Module (Zero Separate Mika App / Zero 56 MB Linux Rootfs)**:
   - Focused headless Accessibility library (`mobile/android/phone-control/`, `< 1,500 LOC`, zero dangerous runtime permissions, preserving `com.wangzan101.mika.a11y.MikaAccessibilityService` for seamless Accessibility permission continuity).
   - Registers the phone as a `LocalDevice` node (`POST /api/v1/computers/local/register`), consumes Desktop Phase-3 real-time `UpdateEvent::ComputerCommandDispatched` / `ComputerCommandCancelled` pushes with At-Most-Once execution fencing (`try_claim_local_command_execution`), enforces `ComputerRunPolicy` (`AskEveryTime` / `AllowReadOnly` / `AlwaysAllowAuthorized` / `Disabled`) via a global top approval banner, and executes `RemoteComputerOp` actions natively for unified Fabushi Bots.

3. **Desktop-Aligned 4-Tab Mobile-First UI/UX (Guest-First Boot)**:
   - **4 primary bottom tabs** on phone (`< 700dp`) and compact 4-item rail on tablet (`>= 700dp`):
     - **`消息` (Chats)**: Unified humans, groups, channels, and cloud Fabushi AI bots with Telegram iOS styling, CommonMark/GFM bubbles, replies, edits, message forwarding, inline photo thumbnails, reactions, polls, inline keyboards, slash commands, bot model switcher, live bot activity/handoff indicators, Hermes Bot Inspector (`SOUL.md`, `MEMORY.md`, Skills CRUD/approval, Toolsets, 2-level Activity timeline), side-chats, and media preview.
     - **`刷一刷` (Swipe Feed)**: Non-occluding vertical showcase feed for **全球法布施 (`com.fabushi.global-dharma` `v1.6.7`)**, 3D WebGL2 worlds & interactive `.fapp` games via single-RTT ephemeral hydration (`scenes.prepareSwipeItem`), `HostedUrl` Web Apps, and Code Scenes, with `__FABUSHI_SCENE_HOST__` Tour/Mute/Suspend control, WebGL2 Governor tier cycle, cover shimmer, and Like/Bookmark/Comments/Report.
     - **`插件` (Plugins Hub)**: Unified `插件` / `应用` / `助手` / `技能` Hub supporting local `.zip`/`.tar.gz`/`.tgz`/`.fapp` SAF import with Preflight Permission Diff Gate, A/B rollback, `HostedUrl` Web Apps (e.g., `梵音宝典`), Personal Web Shortcuts CRUD, MCP connectors, and OAuth apps.
     - **`设置` (Settings)**: Consolidated single-entry Settings covering Profile/Multi-Account, Appearance & Language (Android 13+ per-app locale sync), Privacy/Passcode/Split-Key Vault/Sessions, Notifications/Storage/Proxy, unified AI Providers & Multi-Rail Billing (`Stripe` / `支付宝` / `微信支付`), Plugins Manager, Scheduled Tasks & Workflows (with guest sign-in CTA), Phone Control status & policy, Discover Connectors, and GitHub OTA updates (`Fabushi-Android-v3.2.0-githubRelease.apk`).
   - Preserves `MiniAppWebMcpSurface` + `MiniAppPlatformBridge` (`AND-GD-01..05`) and enforces strict 4-track WebView isolation (`FAPP_LOOPBACK`, `CODE_SCENE`, isolated `HOSTED_WEB_GAME`, `MINIAPP_ONLINE`), `.imePadding()`, native file chooser, and `onRenderProcessGone` circuit breaker.

## Repository Layout

- `docs/specs/v3-2-0-desktop-v2-64-0-swipe-global-dharma-webapp-parity.md` — Authoritative active specification for **`v3.2.0`** (`No Spec, No Code`)
- `docs/specs/v3-1-0-desktop-v2-60-2-plugin-system-and-full-parity.md` — Prior plugin system & parity baseline specification
- `docs/specs/global-dandelion-miniapp-contract.md` — Active companion contract for Global Dandelion MiniApp (`MiniAppWebMcpSurface`, `AND-GD-01..05`)
- `docs/specs/spec-first-ai-development.md` — Active spec-first AI development governance policy (`fabushiandroid/fabushi-android`)
- `scripts/sync_desktop_kernel.sh` — Repeatable sync & Android NDK patch script for Desktop's 15-crate single-kernel closure (`v2.64.0 @ 0f16b0e1`)
- `mobile/android/rust/gpui_telegram_vendor` — Canonical synced Desktop Rust client kernel (`bhrumom/gpui-fabushi@0f16b0e1`, Global Dharma `v1.6.7`)
- `mobile/android/rust/mahayana_android_host` — Razor-thin Rust JNI & C FFI bridge (`libmahayana_app_host.so`, 16KB page-aligned)
- `mobile/android/phone-control` — Headless Android Accessibility phone-control library implementing Desktop's `RemoteComputerOp` contract
- `mobile/android/app` — `com.ombhrum.fabushi` 4-tab Jetpack Compose application (`minSdk 29`, `compileSdk 37`, `targetSdk 37`)
- `scripts/build_rust_android.sh` — Cross-compiles 16KB-aligned `libmahayana_app_host.so` for `arm64-v8a`, `x86_64`, and host JVM tests
- `scripts/package_android_release.py` — Signs, verifies 16KB ELF alignment, `zipalign -P 16`, AXML version/tag parity, zero legacy Mika entries, and emits `Fabushi-Android-{tag}-{variant}.apk`, `fabushi-android-update.json`, and `SHA256SUMS`

## Building & Testing Locally

Follow `AGENTS.md` bounded concurrency, sequential R8 release builds, and immediate post-test JVM daemon/artifact cleanup:

```bash
# 1. Run Rust contract tests and cross-compile 16KB-aligned native host libraries
CARGO_BUILD_JOBS=2 cargo test --manifest-path mobile/android/rust/mahayana_android_host/Cargo.toml -- --nocapture
ANDROID_NDK_HOME=/opt/android-sdk/ndk/27.2.12479018 ANDROID_API_LEVEL=29 CARGO_BUILD_JOBS=2 \
  bash scripts/build_rust_android.sh

# 2. Run :phone-control & :app JVM/real-JNI unit tests, AndroidTest compilation, and Debug APK
./mobile/android/gradlew -p mobile/android --no-daemon --max-workers=1 -x ensureRustHostLibs \
  :phone-control:testDebugUnitTest :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:assembleDebug

# 3. Assemble R8-minified release APKs sequentially (never in parallel on memory-bounded hosts)
./mobile/android/gradlew -p mobile/android --no-daemon --max-workers=1 -x ensureRustHostLibs \
  -PversionName=3.2.0 -PversionCode=30200 -PgitHash=v3.2.0 :app:assembleRelease
./mobile/android/gradlew -p mobile/android --no-daemon --max-workers=1 -x ensureRustHostLibs \
  -PversionName=3.2.0 -PversionCode=30200 -PgitHash=v3.2.0 :app:assembleGithubRelease

# 4. Mandatory immediate post-test daemon & artifact cleanup (AGENTS.md)
(cd mobile/android && ./gradlew --stop) || true
jps -l | awk '/KotlinCompileDaemon|GradleDaemon/ {print $1}' | xargs -r kill || true
rm -rf mobile/android/rust/mahayana_android_host/target \
       mobile/android/rust/target \
       mobile/android/rust/host-lib \
       mobile/android/app/src/main/jniLibs/*/libmahayana_app_host.so \
       dist release-signing
jps -l
free -h
```

## License

Apache License 2.0 (see [LICENSE](LICENSE), [NOTICE](NOTICE), and [licenses/THIRD_PARTY_NOTICES.md](licenses/THIRD_PARTY_NOTICES.md)).
