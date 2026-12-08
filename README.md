# Fabushi Android (全球法布施 · Single Desktop Kernel Mobile Edition)

Canonical native Android repository (**`fabushiandroid/fabushi-android`**, **`v3.0.0`**, `versionCode = 30000`).

## Architecture Highlights (`v3.0.0`)

1. **Single Desktop Rust Client Kernel (`单一内核`, anchored at `bhrumom/gpui-fabushi@4af5cec6dd`, `v2.27.0`)**:
   - Directly vendors Desktop's canonical **10-crate client closure** (`gpui_telegram_client`, `gpui_telegram_proto`, `gpui_telegram_core`, `gpui_telegram_community[sqlite]`, `gpui_telegram_media`, `atproto_core`, `opencode_core`, `fabushi_subscription`, `fabushi-messaging-core`, `mahayana-node-agent-coordinator`) via repeatable `scripts/sync_desktop_kernel.sh` with Android NDK patches (`local-remote-engine` off, `rustls-tls-webpki-roots`, ring-only `rustls`, lean `tokio`).
   - Wrapped by a razor-thin 16KB-aligned JNI bridge (`mobile/android/rust/mahayana_android_host`, `<= 4,000 LOC`) handling HTTP, Split-Key V2 Argon2id auth, native Rust `WsTransport`/`WsChannel` real-time push + bounded event queue, `ClientSyncCoordinator` PTS sync, `LocalStore` WAL SQLite caching, `opencode_core` resilience, unified workflows/cron, billing/BYOK, marketplace connectors, and remote device control. Zero hand-rolled Kotlin WebSocket code.

2. **Headless `:phone-control` Module (Zero Separate Mika App / Zero 56 MB Linux Rootfs)**:
   - Replaced the legacy parallel `:mika-core` / `:mika-agent` app stack (`-180K` LOC, `-56 MB` `rootfs.tar.xz`, `libproot*`/`libmikarun`/MLKit/protobuf) with a focused headless Accessibility library (`mobile/android/phone-control/`, `< 1,500 LOC`, zero dangerous runtime permissions, preserving `com.wangzan101.mika.a11y.MikaAccessibilityService` for seamless v2.8 → v3.0 Accessibility permission continuity).
   - Registers the phone as a `LocalDevice` node (`POST /api/v1/computers/local/register`), consumes Desktop Phase-3 real-time `UpdateEvent::ComputerCommandDispatched` / `ComputerCommandCancelled` pushes with At-Most-Once execution fencing (`try_claim_local_command_execution`), enforces `ComputerRunPolicy` (`AskEveryTime` / `AllowReadOnly` / `AlwaysAllowAuthorized` / `Disabled`) via a global top approval banner, and executes `RemoteComputerOp` actions natively for unified Fabushi Bots.

3. **Radical 3-Tab Mobile-First UI/UX (Telegram iOS × Desktop Triad)**:
   - Strictly **3 primary bottom tabs** on phone (`< 700dp`) and compact 3-item rail on tablet (`>= 700dp`):
     - **`消息` (Chats)**: Unified humans, groups, channels, and cloud Fabushi AI bots with Telegram iOS styling, CommonMark/GFM bubbles, replies, edits, reactions, polls, inline keyboards, slash commands, bot model switcher, side-chats, and media preview.
     - **`任务` (Tasks / Workflows)**: Mobile-first Scheduled Tasks & Workflows backed 100% by Desktop's unified `/api/v1/fabushi/workflows*`, `/api/v1/fabushi/cron*`, and `/api/v1/fabushi/schedules/preview` with preset schedule pickers, live next-run previews, run history, and interactive `HumanCheckpoint` approvals.
     - **`设置` (Settings)**: Consolidated single-entry Settings covering Profile/Multi-Account, Appearance & Language, Privacy/Passcode/Split-Key Vault/Sessions, Notifications/Storage/Proxy, single unified AI Providers & Subscription page, Phone Control status & policy, Marketplace Connectors & Create Bot, and GitHub OTA updates (`Fabushi-Android-v3.0.0-githubRelease.apk`).
   - Preserves `MiniAppWebMcpSurface` + `MiniAppPlatformBridge` (`AND-GD-01..05`) and cuts total Android main Kotlin by **>93%** (`257K → ~16K LOC`) and signed release APK size to **~45 MiB** (`useLegacyPackaging = false`, 16KB ELF `PT_LOAD` aligned).

## Repository Layout

- `docs/specs/v3-0-0-single-kernel-unification-and-mobile-overhaul.md` — Authoritative active master specification for **`v3.0.0`** (`No Spec, No Code`)
- `docs/specs/global-dandelion-miniapp-contract.md` — Active companion contract for Global Dandelion MiniApp (`MiniAppWebMcpSurface`, `AND-GD-01..05`)
- `docs/specs/spec-first-ai-development.md` — Active spec-first AI development governance policy (`fabushiandroid/fabushi-android`)
- `scripts/sync_desktop_kernel.sh` — Repeatable sync & Android NDK patch script for Desktop's 10-crate single-kernel closure
- `mobile/android/rust/gpui_telegram_vendor` — Canonical synced Desktop Rust client kernel (`bhrumom/gpui-fabushi@4af5cec6dd`)
- `mobile/android/rust/mahayana_android_host` — Razor-thin Rust JNI & C FFI bridge (`libmahayana_app_host.so`, 16KB page-aligned)
- `mobile/android/phone-control` — Headless Android Accessibility phone-control library implementing Desktop's `RemoteComputerOp` contract
- `mobile/android/app` — `com.ombhrum.fabushi` slim 3-tab Jetpack Compose application (`minSdk 29`, `compileSdk 37`, `targetSdk 37`)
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
  -PversionName=3.0.0 -PversionCode=30000 -PgitHash=v3.0.0 :app:assembleRelease
./mobile/android/gradlew -p mobile/android --no-daemon --max-workers=1 -x ensureRustHostLibs \
  -PversionName=3.0.0 -PversionCode=30000 -PgitHash=v3.0.0 :app:assembleGithubRelease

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
