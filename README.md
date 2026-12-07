# Fabushi Android (全球法布施 · GPUI-Fabushi Android + Mika On-Device Phone Agent)

Canonical native Android repository (**`fabushiandroid/fabushi-android`**, **`v2.7.0`**, `versionCode = 20700`) fusing:

1. **[bhrumom/gpui-fabushi](https://github.com/bhrumom/gpui-fabushi) `@f4dbe5462d` (`v2.7.1`, formerly `bhrumom/gpui-telegram`) Flagship Parity — OpenBot Mobile-First UX, Security-Hardened Backend & Ecosystem**:
   - **OpenBot × Apple Messages Flagship UI/UX in Jetpack Compose**:
     - **Adaptive Mobile & Tablet Shell**: `< 700dp` phones use an edge-to-edge stack with a translucent 4-tab bottom bar (`信息` / `联系人` / `智能体` / `设置`) and slide-over **Workspace Drawer**; `>= 700dp` tablets/foldables unlock a persistent 2-column **Adaptive Split Layout** with a collapsible `76dp` plush avatar rail and continuously visible navigation across Home and Chat.
     - **58-Token OpenBot Palette, Custom JSON Themes & 6 Ambient Backdrops**: Unified monochrome OpenBot Dark (`#0d0d0d`/`#1a1a1a`/`#212121`) & Light (`#e8e8eb`/`#f5f5f6`/`#ffffff`) chrome across `Night`, `Tinted`, `Day`, and `Classic` modes + 8 accent swatches + WCAG 2.1 contrast compliance + validated 12-slot Custom JSON themes (CSS-injection guard) + 11 OKLab-balanced chat bubble tints + see-through frosted bubbles + 6 lifecycle-aware procedural ambient backdrops (`pond`, `jellyfish`, `sunset`, `snowfall`, `fireflies`, `coast`) with `reducedMotion` freeze (`t = 42s`, `0ms` transitions) and 4-tab **Appearance Studio**.
     - **Flower & Fruit Angora Plush Avatars, Borderless Floating Polish & Antigravity Composer Queue Tray (`v2.2.7`–`v2.4.9`)**: 14 silhouettes (6 flowers + 7 selectable fruits + fig), deterministic UTF-16 FNV-1a seeding, 17+Auto colors, 16 eye expressions, 7 `PlushState`s, borderless floating capsule polish, streaming verbatim finalization (`LineReveal` transient overlay flushed cleanly on completion/tool/error/switch), compact streaming session HUD, and an Antigravity-style collapsible Composer Queue Tray with single-line sanitization, semantic badges (`Workflow`/`Routine`/`Subagent`/`Running`), reorder, clear-all, direct idle dispatch, and automatic FIFO post-turn drain.
     - **Rich Native Android Chat Ergonomics & Self-Hosted tdesktop IM Parity (`v2.6.0`–`v2.6.2`)**: Full **CommonMark + GFM** Markdown rendering, explicit `Document`/`Audio` captions without filename fallbacks on captionless photos/videos, unified click-to-record + hold-to-record voice capture (`client_nonce` dedup, live 60ms timer & VU bars, short/silent guard), interactive Todo Checklists, poll voters, scheduled edit/delete, batch forward, join requests, member permissions/restrict/ownership transfer, channel comments & admin log, chat boosts, saved tags, mark-unread, content reports, shared media tabs, story replies, webpage link previews, `media_spoiler` tap-to-reveal, `HtmlWidget` sandboxed cards, live `@bot` inline queries, multi-account plush switcher, and post-update `WhatsNewSheet`.
   - **Zero-Simulation Real Backend, E2EE Lockdown & Canonical `/api/v1/fabushi/*` Host (`mahayana_android_host`)**:
     - Lock-free 16KB-aligned Rust JNI host (`libmahayana_app_host.so`) with SQLite WAL caching, bit-exact **Split-Key V2** Argon2id + HKDF auth parity, async `Dispatchers.IO` Argon2id passcode unlock + Android `BiometricPrompt`, atomic multi-account cache wipe & epoch fencing, OkHttp WebSocket `/api/v1/ws` handling all real-time `UpdateEvent` variants (`SecretChatUpdated`, `CallbackQueryAnswered`, `GroupCallUpdated`, `AdminLogEntryAdded`, `JoinRequestUpdated`, `community_event`, `UserCreationChanged`, `PublicCatalogChanged`, `MiniAppWebMcpCommand`, `MiniAppControlStatus`, `AgentWorkspaceUpdated`), canonical `/api/v1/fabushi/*` API routing (with 404/405 legacy fallback), and an **`opencode_core`-aligned `#![forbid(unsafe_code)]` resilience kernel**.
     - **E2EE Secret-Chat Full Lifecycle & Confidentiality Lockdown (`v2.6.0`)**: Server-backed `init`/`accept`/`rekey`/`destroy`/`get` lifecycle, `/api/v1/e2ee/prekeys/count`, persistent SQLite destroyed-chat tombstones + local ratchet/plaintext scrubbing, and fail-closed client cleartext guards across send/edit/draft/forward/schedule/todo (`NoForwards` & `403 e2ee_plaintext_forbidden` parity).
     - Strict **Zero-Simulation Guarantee**: real server-parsed Single-Active-Plan `ChatPlan`, real `TurnTrace` spans, validated/secret-masked `ask_ui`, real `/compact` with guaranteed spinner cleanup, honest fail-closed VoIP gating, fail-closed APK binary manifest/tag version parity verification in `scripts/package_android_release.py`, and OTA self-updater wired to canonical **`fabushiandroid/fabushi-android`**.
   - **Desktop `v2.7.1` Super-App Surfaces**:
     - **Unified Internal Workflows, Pure-Script Schedules & Official Remote MCP Connectors (`v2.7.0`–`v2.7.1`, V55/V56)**: `/api/v1/fabushi/workflows*` CRUD/validate/run/pause/resume/runs + `HumanCheckpoint` resume, 5-field Cron/`@monthly`/IANA timezone schedule previews, `/api/v1/fabushi/cron/{id}/history`, V55 script/workflow payloads, and account-scoped Remote MCP grants with `allowed_connector_ids` + `connectors:read`/`connectors:use` scopes.
     - **Installable Offline `.fapp` Mini-Apps, WebView SDK Reliability & Global Dandelion MiniApp (`v2.5.0`–`v2.6.1`)**: `/api/v1/fabushi/apps/{catalog,packages,installed,sync}`, `FabushiFappHost` (`FabushiAppManifestV1`, Permission Diff Gate, `fabushi.host.v1`), deferred `/launch` `tgWebAppData` navigation, `Telegram.WebView.receiveEvent`, non-clobbering `__GPUI_WEBMCP__`, `NavigationFailed` reload CTA, and preserved **`MiniAppWebMcpSurface` `AND-GD-01..05`** invariants.
     - **Bluesky / AT Protocol Fused Community (`v2.4.7`–`v2.4.10`)**: Light/Dim/Dark themes, `tab=communities`, live WS `community_event` refresh, `/api/v1/community/{algo-prefs,trending}`, `b:{bot_user_id}` bot-authored attribution badges, all 10 ATProto embeds with depth-2 quote guard, Ozone `ContentHider`, and Bot Studio.
     - **Multi-Rail Billing, OpenCode Integrations, Session Controls & Chrome Extension PKCE Approval**: 5 plans (`Free`, `Go`, `Go Plus`, `Go Teams`, `Credits`), Billing Portal (`POST /api/v1/billing/portal`), live Go usage (`GET /api/v1/inference/go/v1/usage`), synchronous **Google Play Billing IAP** (`FabushiPayBilling` → `/api/v1/billing/iap/verify`), `/api/v1/integrations*` + `/api/v1/credentials*`, `/api/v1/fabushi/sessions/{id}/*` (fork/diff/revert/share), and mobile 3-choice number-matching Chrome Extension PKCE Sign-In approval (`/api/v1/fabushi/extension-sign-in/requests*`).
2. **[wangzan101/Mika](https://github.com/wangzan101/Mika) Full On-Device Android Phone Control Fusion (`:mika-core` + `:mika-agent`)**:
   - **Multi-Display Accessibility Engine (`MikaAccessibilityService`)**: UI tree extraction, bundled offline **MLKit Chinese + Latin OCR** fusion, element actions, per-app speed pacing (`快 Fast / 标准 Balanced / 像人 HumanLike` + `carefulApps`), and self-protection.
   - **On-Device Wireless ADB + Standalone `UID 2000` `IMikaShell` Binder Daemon + Root Shell**: SPAKE2/TLS 1.3 Wireless Debugging pairing (`PhoneSetupScreen` + `NsdAdbServiceFinder` + `PairingCoordinator`), offscreen **`VirtualDisplay` (`AgentDisplay`)** background app execution without hijacking the main screen, silent clipboard, call audio PCM bridge, and `BootRestoreReceiver` self-healing.
   - **Floating Capsule & Live `AgentPip`**: Zero-`SYSTEM_ALERT_WINDOW` magnetic `TYPE_ACCESSIBILITY_OVERLAY` Floating Capsule + Quick Settings `CapsuleTileService` + spring-snapping in-app Picture-in-Picture viewport.
   - **Safety Guardrails & Human Handover**: One-shot `ConfirmationGate` (`IrreversibleDetector`) + `TakeoverActivity` / `WebTakeoverActivity` for payments, logins, and 2FA.
   - **Teach/Record/Replay, Workflows, Checklists, Schedules, Web CDP & Linux Sandbox**: User demonstration recording & zero-LLM `Replayer`, fill-in task templates, sequential `Workflows`, `SavedChecklists`, `AlarmManager` global schedules, multi-tab headless WebView + Chrome DevTools Protocol (`WebDevtools` + `PageKeeper`), bundled `arm64-v8a` Alpine Linux `proot` sandbox (`rootfs.tar.xz` + `TerminalActivity`), Hold-to-Talk ASR, `MikaInCallService`, `NoticeListenerService`, 12-point `SelfCheck`, and WeChat/MCP/Relay connectors.
   - **Native Telegram ↔ Mika HostChannel (`TelegramMikaChannel` + `TelegramMikaChannelBridge`)**: Registered via `MikaApp.registerHostChannel`, surfaced seamlessly inside **`智能体` (Bots & Mika Hub)**, the **Workspace Drawer**, `/mika <goal>` chat turns, and the Floating Capsule, with real-time task dispatch, steering, inline **`ConfirmationGate` Approve (`批准`) / Decline (`拒绝`)** cards, `ModelRole.Main` provider key sync (`ProviderStore.use`), and direct SPAKE2 `PhoneSetupScreen` pairing.

## Repository Layout

- `docs/specs/desktop-v2-7-1-fabushi-android-parity.md` — Authoritative active master specification for **`v2.7.0`** (`bhrumom/gpui-fabushi@f4dbe5462d` `v2.7.1` parity; `No Spec, No Code`)
- `docs/specs/global-dandelion-miniapp-contract.md` — Active companion contract for Global Dandelion MiniApp (`MiniAppWebMcpSurface`, `AND-GD-01..05`)
- `docs/specs/spec-first-ai-development.md` — Active spec-first AI development governance policy (`fabushiandroid/fabushi-android`)
- `mobile/android/rust/mahayana_android_host` — Self-contained Rust JNI & C FFI runtime (`libmahayana_app_host.so`, 16KB page-aligned, `opencode_core` resilience kernel)
- `mobile/android/mika-core` — Pure-JVM Mika agent core, multi-provider LLM clients, OTLP trace schemas & bundled skills/knowledge
- `mobile/android/mika-agent` — Android library housing Mika Accessibility, `IMikaShell` AIDL, VirtualDisplay, Capsule, OCR, Web CDP, `proot` sandbox & Compose screens
- `mobile/android/app` — `com.ombhrum.fabushi` unified OpenBot × Apple Messages × Fabushi × Mika Android application (`minSdk 29`, `compileSdk 37`, `targetSdk 37`)
- `scripts/build_rust_android.sh` — Cross-compiles 16KB-aligned `libmahayana_app_host.so` for `arm64-v8a`, `x86_64`, and host JVM tests
- `scripts/package_android_release.py` — Signs, verifies 16KB ELF alignment, embedded APK manifest version/tag parity & `ZIP_STORED` `rootfs.tar.xz`, and emits `fabushi-android-update.json` + `SHA256SUMS`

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
  -PversionName=2.7.0 -PversionCode=20700 -PgitHash=v2.7.0 :app:assembleRelease --stacktrace
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  ./mobile/android/gradlew -p mobile/android --max-workers=1 \
  -PversionName=2.7.0 -PversionCode=20700 -PgitHash=v2.7.0 :app:assembleGithubRelease --stacktrace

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
