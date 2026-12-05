# Fabushi Android (全球法布施 · GPUI-Telegram Android + Mika On-Device Phone Agent)

Canonical native Android repository (**`fabushiandroid/fabushi-android`**, **`v2.6.0`**, `versionCode = 20600`) fusing:

1. **[bhrumom/gpui-telegram](https://github.com/bhrumom/gpui-telegram) `@25fd2165` (`v2.2.6+`) Flagship Parity — OpenBot Mobile-First UX, Zero-Simulation Backend & Ecosystem**:
   - **OpenBot × Apple Messages Flagship UI/UX in Jetpack Compose**:
     - **Adaptive Mobile & Tablet Shell**: `< 700dp` phones use an edge-to-edge stack with a translucent 4-tab bottom bar (`信息` / `联系人` / `智能体` / `设置`) and slide-over **Workspace Drawer**; `>= 700dp` tablets/foldables unlock a persistent 2-column **Adaptive Split Layout** with a collapsible `76dp` plush avatar rail and continuously visible navigation across Home and Chat.
     - **58-Token OpenBot Palette, Custom JSON Themes & 6 Ambient Backdrops**: Unified monochrome OpenBot Dark (`#0d0d0d`/`#1a1a1a`/`#212121`) & Light (`#e8e8eb`/`#f5f5f6`/`#ffffff`) chrome across `Night`, `Tinted`, `Day`, and `Classic` modes + 8 accent swatches + WCAG 2.1 contrast compliance + validated 12-slot Custom JSON themes (CSS-injection guard) + 11 OKLab-balanced chat bubble tints + see-through frosted bubbles + 6 lifecycle-aware procedural ambient backdrops (`pond`, `jellyfish`, `sunset`, `snowfall`, `fireflies`, `coast`) with `reducedMotion` freeze (`t = 42s`, `0ms` transitions) and 4-tab **Appearance Studio**.
     - **Flower & Fruit Angora Plush Avatars (`v2.2.5`) & Decluttered Chat Stage (`v2.2.0` / `v2.1.22`)**: 14 silhouettes (6 flowers + 7 selectable fruits + fig), deterministic UTF-16 FNV-1a seeding, 17+Auto colors, 16 eye expressions, 7 `PlushState`s, cutout rings, single centered top avatar + inline 3-dot hopping felt-ball thinking pill (`Working3Balls`, zero duplicate bottom avatar), centered `name/topic` side-chat switcher sheet, and `> 20,000`-char auto-collapse.
     - **Rich Native Android Chat Ergonomics**: Full **CommonMark + GFM** Markdown rendering (headings, lists, blockquotes, tables, strikethrough, code blocks), definite-width media captions, real remote photo & voice download/playback (`5`-bit waveform + `0.75x..2.0x`), swipe-to-reply + `hapticsEnabled`-gated haptics, double-tap quick react + long-press frosted reaction pill & action sheet, fluid `AnimatedContent` + spring swipeable `ModalBottomSheet`, Home pull-to-refresh, scroll-to-bottom FAB with unread counter, decluttered `360dp` bot composer + multi-pack stickers + expanded emoji picker + `> 4,000`-char paste-to-attachment, pinch-to-zoom/pan/MediaStore-saveable `AndroidMediaViewer`, non-destructive in-chat search (`▲`/`▼` match jump), working Global Search filters + jump-to-message, multi-account plush switcher, and post-update `WhatsNewSheet`.
   - **Zero-Simulation Real Backend & Pure-Rust Resilience Kernel (`mahayana_android_host`)**:
     - Lock-free 16KB-aligned Rust JNI host (`libmahayana_app_host.so`) with SQLite WAL caching, bit-exact **Split-Key V2** Argon2id + HKDF auth parity, async `Dispatchers.IO` Argon2id passcode unlock + Android `BiometricPrompt`, atomic multi-account cache wipe & epoch fencing, OkHttp WebSocket `/api/v1/ws` + PTS gap recovery + instant unknown-chat insertion, and an **`opencode_core`-aligned `#![forbid(unsafe_code)]` resilience kernel (`223c2a51`)** (`Attempt`/`Ticket`, `QueueMachine`, `FollowMachine`, `LineReveal`, `TurnTpsCalculator`, crash-safe `DraftJournal`, 1000-char sanitized error redactor).
     - Strict **Zero-Simulation Guarantee**: real server-parsed Single-Active-Plan `ChatPlan` (`v2.1.26`, `>= 3` milestones), real `TurnTrace` spans (zero fabricated latencies), validated/secret-masked `ask_ui`, real/honest `/compact` with tool-call preservation, account-scoped SQLite `local_chat_messages` (`v2.1.25`), Connector Reconnect Cards (`v2.1.23`), live model discovery + reasoning effort levels, honest fail-closed E2EE/VoIP gating (zero 0-byte fake round video notes or silent voice tickers), and OTA self-updater wired to canonical **`fabushiandroid/fabushi-android`**.
   - **Desktop `v2.2.6+` Super-App Surfaces**:
     - **Bluesky / AT Protocol Fused Community (`v2.2.0`–`v2.2.3`)**: Light/Dim/Dark themes, Saved Feeds, all 10 ATProto embeds with depth-2 quote guard, UTF-8 facets, Composer + Threadgate, Notifications, Search, Profile, Bookmarks, Ozone `ContentHider` (`no_override` for `!suspend`/`!takedown`/`!hide`), and Bot Studio.
     - **V51 Paid Subscriptions & Multi-Rail Billing (`25fd2165`)**: 5 plans (`Free`, `Go`, `Go Plus`, `Go Teams`, `Credits`), 5h/weekly/monthly Go allowance rings, **Google Play Billing IAP** (`FabushiPayBilling` → `/api/v1/billing/iap/verify`), Alipay/WeChat/Stripe checkout, Redeem codes, Extra Usage/Auto-Recharge, Workspace Budgets, scoped `fb_sk_*` API keys, BYOK providers, and CSV export.
     - **Apple Content Hub & Global Dandelion MiniApp**: Books Reader, Music + persistent mini Now-Playing bar, Games, App Store + localized **Global Dandelion MiniApp** (`concap.csv`, Zen Room, Sutras, preserving **`MiniAppWebMcpSurface` `AND-GD-01..05`**), and My Creations + Publish/Review queue.
     - **Orca Bots, Unified Marketplace, Browser Takeover & TON Wallet**: 24-template Bot Gallery, priority-folded `"Needs You"` Inbox, mobile-adapted Routines Calendar & Workflows Hub, `InChatBrowserSheet` with sticky `"I'm done — Resume Bot"` takeover CTA + OAuth Custom Tabs + download safeguards (`v2.2.4`–`v2.2.6`), multi-bot floor orchestration, Stories/Forum Topics hooks, and Ed25519 `v4r2` TON Wallet + pure-Kotlin ISO-18004 `QrCodeEncoder`.
2. **[wangzan101/Mika](https://github.com/wangzan101/Mika) Full On-Device Android Phone Control Fusion (`:mika-core` + `:mika-agent`)**:
   - **Multi-Display Accessibility Engine (`MikaAccessibilityService`)**: UI tree extraction, bundled offline **MLKit Chinese + Latin OCR** fusion, element actions, per-app speed pacing (`快 Fast / 标准 Balanced / 像人 HumanLike` + `carefulApps`), and self-protection.
   - **On-Device Wireless ADB + Standalone `UID 2000` `IMikaShell` Binder Daemon + Root Shell**: SPAKE2/TLS 1.3 Wireless Debugging pairing (`PhoneSetupScreen` + `NsdAdbServiceFinder` + `PairingCoordinator`), offscreen **`VirtualDisplay` (`AgentDisplay`)** background app execution without hijacking the main screen, silent clipboard, call audio PCM bridge, and `BootRestoreReceiver` self-healing.
   - **Floating Capsule & Live `AgentPip`**: Zero-`SYSTEM_ALERT_WINDOW` magnetic `TYPE_ACCESSIBILITY_OVERLAY` Floating Capsule + Quick Settings `CapsuleTileService` + spring-snapping in-app Picture-in-Picture viewport.
   - **Safety Guardrails & Human Handover**: One-shot `ConfirmationGate` (`IrreversibleDetector`) + `TakeoverActivity` / `WebTakeoverActivity` for payments, logins, and 2FA.
   - **Teach/Record/Replay, Workflows, Checklists, Schedules, Web CDP & Linux Sandbox**: User demonstration recording & zero-LLM `Replayer`, fill-in task templates, sequential `Workflows`, `SavedChecklists`, `AlarmManager` global schedules, multi-tab headless WebView + Chrome DevTools Protocol (`WebDevtools` + `PageKeeper`), bundled `arm64-v8a` Alpine Linux `proot` sandbox (`rootfs.tar.xz` + `TerminalActivity`), Hold-to-Talk ASR, `MikaInCallService`, `NoticeListenerService`, 12-point `SelfCheck`, and WeChat/MCP/Relay connectors.
   - **Native Telegram ↔ Mika HostChannel (`TelegramMikaChannel` + `TelegramMikaChannelBridge`)**: Registered via `MikaApp.registerHostChannel`, surfaced seamlessly inside **`智能体` (Bots & Mika Hub)**, the **Workspace Drawer**, `/mika <goal>` chat turns, and the Floating Capsule, with real-time task dispatch, steering, inline **`ConfirmationGate` Approve (`批准`) / Decline (`拒绝`)** cards, `ModelRole.Main` provider key sync (`ProviderStore.use`), and direct SPAKE2 `PhoneSetupScreen` pairing.

## Repository Layout

- `docs/specs/desktop-v2-2-6-flagship-android-alignment.md` — Authoritative active master specification for **`v2.6.0`** (`bhrumom/gpui-telegram@25fd2165` `v2.2.6+` parity; `No Spec, No Code`)
- `docs/specs/global-dandelion-miniapp-contract.md` — Active companion contract for Global Dandelion MiniApp (`MiniAppWebMcpSurface`, `AND-GD-01..05`)
- `docs/specs/spec-first-ai-development.md` — Active spec-first AI development governance policy (`fabushiandroid/fabushi-android`)
- `mobile/android/rust/mahayana_android_host` — Self-contained Rust JNI & C FFI runtime (`libmahayana_app_host.so`, 16KB page-aligned, `opencode_core` resilience kernel)
- `mobile/android/mika-core` — Pure-JVM Mika agent core, multi-provider LLM clients, OTLP trace schemas & bundled skills/knowledge
- `mobile/android/mika-agent` — Android library housing Mika Accessibility, `IMikaShell` AIDL, VirtualDisplay, Capsule, OCR, Web CDP, `proot` sandbox & Compose screens
- `mobile/android/app` — `com.ombhrum.fabushi` unified OpenBot × Apple Messages × Fabushi × Mika Android application (`minSdk 29`, `compileSdk 37`, `targetSdk 37`)
- `scripts/build_rust_android.sh` — Cross-compiles 16KB-aligned `libmahayana_app_host.so` for `arm64-v8a`, `x86_64`, and host JVM tests
- `scripts/package_android_release.py` — Signs, verifies 16KB ELF alignment & `ZIP_STORED` `rootfs.tar.xz`, and emits `fabushi-android-update.json` + `SHA256SUMS`

## Building & Testing Locally

Follow `AGENTS.md` bounded concurrency, explicit JDK 17 (`JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64`), sequential R8 release builds, and immediate post-test JVM daemon/artifact cleanup:

```bash
# 1. Run full Rust workspace tests and cross-compile 16KB-aligned native host libraries
CARGO_BUILD_JOBS=2 cargo test --manifest-path mobile/android/rust/Cargo.toml --workspace -- --nocapture
ANDROID_NDK_HOME=/opt/android-sdk/ndk/27.2.12479018 ANDROID_API_LEVEL=29 CARGO_BUILD_JOBS=2 \
  bash scripts/build_rust_android.sh

# 2. Run Mika & App JVM/JNI unit tests, AndroidTest compilation, and Debug APK (bounded worker)
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  ./mobile/android/gradlew -p mobile/android --max-workers=1 \
  :mika-core:test :mika-core:knowledgeIndex :mika-agent:testDebugUnitTest \
  :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:assembleDebug --stacktrace

# 3. Assemble R8-minified release APKs sequentially (never in parallel on memory-bounded hosts)
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  ./mobile/android/gradlew -p mobile/android --max-workers=1 \
  -PversionName=2.6.0 -PversionCode=20600 -PgitHash=v2.6.0 :app:assembleRelease --stacktrace
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  ./mobile/android/gradlew -p mobile/android --max-workers=1 \
  -PversionName=2.6.0 -PversionCode=20600 -PgitHash=v2.6.0 :app:assembleGithubRelease --stacktrace

# 4. Mandatory immediate post-test daemon & artifact cleanup (AGENTS.md)
# IMPORTANT: NEVER delete mobile/android/mika-agent/src/main/jniLibs/ or assets/runtime/rootfs.tar.xz!
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./mobile/android/gradlew -p mobile/android --stop || true
jps -l | awk '/KotlinCompileDaemon|GradleDaemon/ {print $1}' | xargs -r kill || true
rm -rf mobile/android/rust/mahayana_android_host/target \
       mobile/android/rust/target \
       mobile/android/rust/host-lib \
       mobile/android/app/src/main/jniLibs \
       dist release-signing
jps -l
free -h
```

## License

Apache License 2.0 (see [LICENSE](LICENSE), [NOTICE](NOTICE), and [licenses/THIRD_PARTY_NOTICES.md](licenses/THIRD_PARTY_NOTICES.md)).
