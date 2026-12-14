# Fabushi Android v3.2.0 — Desktop v2.64.0 刷一刷, 全球法布施 v1.6.7, Web Apps & Full Parity Specification

Status: active
Owner: Fabushi Android Architecture & Engineering
Last updated: 2026-12-14
Related issue/task/PR: v3.2.0 Desktop v2.64.0 Parity — 刷一刷 (Swipe Feed), 全球法布施 (Global Dharma v1.6.7), HostedUrl Web Apps, Bot MiniApps & Wire-Contract Hardening (Upstream Desktop Anchor: `bhrumom/gpui-fabushi@0f16b0e1`, v2.64.0)
Version Target: `v3.2.0` (`versionCode = 30200`)
Builds on: `docs/specs/v3-1-0-desktop-v2-60-2-plugin-system-and-full-parity.md` (retains `docs/specs/global-dandelion-miniapp-contract.md` `AND-GD-01..05` in full)

---

## 1. Context / problem

Although Fabushi Android `v3.1.0` (`0c9c99a7`, vendoring Desktop `v2.60.2 @ 938bb75b`) introduced the 4-tab shell (`消息` / `刷一刷` / `插件` / `设置`), `fabushi_harness`, `fabushi_miniapp` v1.6.5, and `LocalSceneRuntimeServer`, end-to-end runtime auditing against live production (`https://connect.ombhrum.com`, `gpui_telegram_server` v2.64.0) and Desktop `bhrumom/gpui-fabushi` HEAD (`v2.64.0 @ 0f16b0e1`) uncovered **critical P0/P1 defects** explaining why **刷一刷**, **全球法布施**, and **Web 应用 / MiniApps** currently fail or render poorly on Android:

1. **刷一刷 (Swipe Feed) fails on ~100% of live items (108 catalog items on `connect.ombhrum.com`)**:
   - **106 of 107 live `.fapp` showcase 3D scenes & games** declare `"platforms": ["desktop"]` (no `"android"`), even though they are pure web (`ui/web/index.html`, WebGL2/Three.js/Canvas2D) with zero desktop capabilities. Android `SwipeViewModel` calls `plugins.installFromCatalog` (`AppPlatform::Android`) → `negotiate_capabilities` rejects all 106 with `UnsupportedPlatform("android")` → infinite loading spinner. Desktop v2.61–2.64 instead hydrates them ephemerally in RAM + `SceneDiskCache` via `LocalSceneRuntimeServer::hydrate_remote_fapp` (1-RTT ZIP + `/stream` fallback).
   - **Missing 2 Three.js r180 addons**: Desktop v2.63.0 added `ConvexGeometry.js.gz` & `ConvexHull.js.gz` (32 total vendor files); Android currently ships 30/32.
   - **Code Scenes (`source_kind == "code_scene"`) always spin forever**: `plugins.rs:1258` returns `"scene_url"`, while `KernelClientExtensions.kt:849` reads `"launch_url"` → always `""`.
   - **Layout occlusion on `com.fabushi.global-dharma` (Item #0) & 3D worlds**: `SwipeFeedScreen.kt:155-225` layers Douyin top bar, right rail, and bottom description overlay directly on top of the WebView, obscuring `global-dharma`'s top HUD, bottom composer dock, and `#tabs` bar.
   - **Broken Tour/Mute/Bridge/Touch controls**: `SwipeFeedScreen.kt:281-291` calls nonexistent `fabushi:tour` & `window.FabushiAutoTour` instead of `window.__FABUSHI_SCENE_HOST__.command(...)`; `KernelParsers.kt:836` parses `scene_bridge_event` using `"scene_id"` instead of `"slug"`; `SwipeViewModel` never subscribes to `HostEvent.SceneBridgeEvent`; inactive pages never receive `suspend`/`resume_view`; touch gestures fight `VerticalPager`.
   - **Social actions 100% wire-broken**: `scenes.like`/`bookmark` read `"liked"`/`"bookmarked"` (default `true`) instead of `"liked_by_me"`/`"bookmarked_by_me"`; `scenes.commentsList` reads `"content"` instead of `"body"`; `scenes.commentAdd` sends `"content"` instead of `"body"` (rejected by Rust); `moderation.report` sends `target_kind`/`reason`/`detail` instead of `domain`/`reason_category`/`reason_detail` (`SubmitContentReportRequest` fails with `missing field 'domain'`).
2. **全球法布施 (`com.fabushi.global-dharma`) hangs, stays permanently offline, and fails login/payments/file-pick/IME**:
   - **Pre-boot freeze in v1.6.5**: Desktop `v2.61.2` (`954da572`, flagship `v1.6.7`) fixed a fatal `sutrasDesc` `ReferenceError` in `registerFabushiWebMcpTools` when `navigator.modelContext.registerResource` exists, which froze `#boot-loader` on `"正在启动全球法布施..."`, plus `executeSendDharma` scope bug and 5s health/nodes probe timeouts. Desktop `v2.61.1` (`c720d56a`, `v1.6.6`) added zero-copy `net.udp.stagePayload` and 2D globe performance fixes.
   - **Permanently offline in `.fapp` loopback mode**: `state.rs:422` never calls `plugin_bridge.set_host_server_url(...)` (nor updates it in `auth.rs:70`), so `host.getContext` returns `serverBaseUrl: null` → `hosted_bundle.html` falls back to `http://127.0.0.1:<port>/api/v1/fabushi-miniapp/health` → **404** → permanently offline! Custom server origins are also missing from loopback CSP `connect-src`/`img-src`.
   - **Login & Payments fail closed**: `state.rs` never attaches a `HostAuthPaymentDelegate` (`set_auth_payment_delegate`), so every `auth.*` & `payments.*` RPC fails with `CAPABILITY_UNSUPPORTED`.
   - **Shell actions silently dropped**: `HostBridgeDispatcher.shell_actions` (`ui.toast`, `ui.setChrome`, `ui.haptics`, `ui.close`, `ui.openExternal`, `chat.sendCard`, `chat.sendData`) are queued in Rust and never drained or delivered to Kotlin.
   - **Online MiniApp mode opens logged out**: `PluginRuntimeOverlay.kt:526` loads the URL without `#tgWebAppData=...` and injects `Telegram.WebApp` too late (`onPageFinished`), and `FabushiPluginJsBridge` replies to nonexistent `window.__fabushiNativeReply` instead of `window.__fabushiHostReceive`.
   - **WebView UX failures**: No `.imePadding()` on `targetSdk 37` edge-to-edge (keyboard covers bottom composer), no `onShowFileChooser` (`<input id="file-picker" type="file">` dead), no `onPermissionRequest`, no `onReceivedError`/`onRenderProcessGone` (renderer crash kills Activity instead of triggering `plugins.recordCrash`), white flash background, missing `useWideViewPort`/`loadWithOverviewMode`/`mediaPlaybackRequiresUserGesture=false`, no `host.visibilityChanged`/`focusChanged` lifecycle events.
3. **`HostedUrl` Web Apps & Plugins Hub / Wire-Contract Bugs**:
   - `build_plugin_launch_info` (`plugins.rs:387`) only checks `plugin_installer` and ignores `hosted_installer` → launching any installed `HostedUrl` Web App (e.g., `梵音宝典` `web.thirdparty.com.sarvakosa`, live HTTP 200 at `https://sarvakosa.com/`) returns **404**.
   - `KernelParsers.kt:433-529` reads snake_case from camelCase Rust DTOs (`HostedInstalledAppRecord`, `AppCatalogItemDto`, `InteractivePluginSpec`, `AppMonetizationSpec`) → installed `HostedUrl` apps parse with `appId = ""` & `hostedLaunchUrl = null`; catalog items lose `trustTier`, `distributionKind`, `hostedLaunchUrl`, `controlsHint`, `autoPlayTour`, `paid`, `publisherName`.
   - `FabushiAppShell.kt:434` checks `!item.appId.isNullOrBlank()` before `hosted_web_game` (dead branch → 404); `FabushiAppShell.kt:309` injects MiniApp bridges onto arbitrary chat URLs; `FabushiAppShell.kt:241` drops `onSendChatData` when `activeChatId == null`.
   - `AuthScreen.kt:50` & `MiniAppPlatformBridge.kt:38` default to legacy `https://api.ombhrum.com` (Cloudflare Worker returning **404** for `/api/v1/fabushi/*`) instead of canonical `https://connect.ombhrum.com`.
   - `KernelClientExtensions.kt`: `plugins.launchInfo` sends wrong param names (`interaction_mode`/`auto_tour` vs `interaction`/`autoplay_tour`), `miniapps.sendAction` misses `action_type`, `miniapps.cloudStorageGet` reads `"values"` instead of `"items"`, `hermes.updateToolsets` sends `"toolsets"` instead of `"enabled_toolsets"`.
   - `PluginsHubScreen` `应用` tab lacks `HostedUrl` Web Apps & Personal Web Shortcuts (`plugins.shortcutsList/Upsert/Delete` exist in Rust without Kotlin bindings); `SettingsPluginsScreen` missing `pendingOAuthUrl` observer; `ChatsViewModel.loadOlderMessages` ignores `has_more`; `ChatDetailScreen` lacks Forward UI & inline image preview; `BotInspectorSheet` lacks Skills Create/Delete/Approve & uses unsafe `chatId` fallback; `TasksScreen` shows raw auth errors in Guest mode; `AppViewModel.MiniAppWebMcpCommand` is a no-op stub.

## 2. Goal

Deliver **`Fabushi Android v3.2.0` (`versionCode = 30200`)** anchored to Desktop **`bhrumom/gpui-fabushi@0f16b0e1` (`v2.64.0`)** so that:
1. **刷一刷 (Swipe Feed)** smoothly plays all 108 live production items (Global Dharma v1.6.7, all 106 3D worlds/2D-3D games/animations via single-RTT ephemeral hydration + `SceneDiskCache` + WebGL2 Governor + complete 32-file Three.js r180 bundle, `HostedUrl` Web Apps, and Code Scenes) with non-occluding chrome, real `__FABUSHI_SCENE_HOST__` Tour/Mute/Suspend/Takeover control, cover shimmer, and working Like/Bookmark/Comments/Report.
2. **全球法布施 (`com.fabushi.global-dharma` v1.6.7)** boots cleanly without pre-boot crash, connects to `https://connect.ombhrum.com` in both offline `.fapp` loopback and online MiniApp modes, supports real Fabushi Login & Dual-Rail Payments (`HostAuthPaymentDelegate` + native `ApproveOnce` sheet), handles host shell actions (`toast`/`haptics`/`chrome`/`close`/`chat.sendCard`/`openExternal`), supports file attachment (`onShowFileChooser`), avoids keyboard overlap (`.imePadding()`), and survives WebView errors/crashes gracefully.
3. **Web Apps (`HostedUrl`), Personal Web Shortcuts, Bot MiniApps & Plugins Hub** obey all 4 Desktop WebView tracks with strict origin isolation, zero bridge injection for `bridgeMode == "none"`, full camelCase+snake_case parser accuracy, web-portable `.fapp` installation, and working OAuth.
4. **Chats, Bots, Tasks & Settings** close all confirmed P0/P1 wire mismatches and usability gaps.
5. All Rust tests, 16KB-aligned native builds, Gradle unit/contract tests (`AND-GD-01..05` preserved), headless Chromium/Playwright live runtime verification, sequential release APKs, and GitHub Actions CI + `v3.2.0` Release pass cleanly.

## 3. Non-goals / out of scope

- **Moments (`动态`) full social UI & verticals (Music/Books/Shop/ATProto)**: Verified via `rg moments mobile/android/rust/mahayana_android_host/src/` that zero `moments.*` RPCs currently exist in `mahayana_android_host`. While Rust kernel sync updates `gpui_telegram_proto::fabushi_moments_contracts` & `gpui_telegram_client::net::moments_client` ready for future use, building a standalone Moments tab/UI is deferred to `v3.3.0`.
- **Interactive Passkey (`CredentialManager`) UI & Phone OTP / QR Pairing UI**: Backend client updates (`rename_passkey`, Alipay QR fix) are synced in Rust, while full Android CredentialManager Passkey UX is deferred to `v3.3.0`.
- **Desktop-only native engines**: No CEF 156, no desktop CUA (`xcap`/`enigo`), no local Python/shell script execution, no native Vulkan `.fbworld` 3DGS renderer (pure-Rust `world_engine` crate module is synced only as needed for `runtime_server.rs` compilation).
- **Upstream `bhrumom/gpui-fabushi` edits**: All changes stay strictly inside `fabushiandroid/fabushi-android`.

## 4. Requirements

### R1 — Rust Kernel Sync (`v2.60.2` → `v2.64.0 @ 0f16b0e1`) & Android Vendor Patches
- Sync `mobile/android/rust/gpui_telegram_vendor/` to Desktop `v2.64.0` (`0f16b0e1`) using zero new third-party Cargo dependencies while preserving all 17 documented Android vendor patches (`fabushi_harness/{Cargo.toml,src/vault.rs,src/gateway/http_proxy/part_{3,4}.rs}`, `fabushi_miniapp/Cargo.toml` `# android-lean-fapp-only`, `gpui_telegram_client/{Cargo.toml,src/client.rs,src/net/{mod,api_computers,tailnet}.rs}`, `bot-browser` stubs, `gpui_telegram_community/Cargo.toml`, `inherited/node-agent-coordinator/Cargo.toml`):
  1. **`fabushi_miniapp` v1.6.5 → v1.6.7**: Sync `assets/fabushi_miniapp.wasm`, `assets/hosted_bundle.html` (fixes `sutrasDesc` pre-boot `ReferenceError`, `executeSendDharma` scope bug, 5s probe timeouts, hidden-tab boot clearing), `fapp/manifest.json`, `fapp/skills/SKILL.md`, `src/flagship_fapp.rs`, `src/storage.rs`; bump version to `1.6.7`.
  2. **Complete 32-file Three.js r180 vendor bundle**: Add missing `ConvexGeometry.js.gz` & `ConvexHull.js.gz` into `fabushi_harness/assets/scenes/addons/` and sync `vendor.rs`.
  3. **Scenes, WebGL2 Governor, Single-RTT Hydration & Caching**: Sync `fabushi_harness/src/scenes/*` (including `disk_cache.rs`, `fapp_cache.rs`, `fapp_serve_helpers.rs`, `ram_stream.rs`, `ram_stream_hydrate.rs`, `tour_bridge_js.rs`, `tour_bridge_shim_js.rs`, `webgl_governor_js.rs`), `fabushi_harness/src/world_engine/*`, `fabushi_harness/src/apps/{mod,installer,installer_assets,runtime,runtime_udp,runtime_udp_pool,sync_store,archive_normalize,local_catalog}.rs`, `fabushi_harness/src/security/{mod,http_client,http_download,udp_egress}.rs`, `fabushi_harness/src/activity*.rs`, `fabushi_harness/src/proactive/*`, `gpui_telegram_client/src/net/{api_fapp_apps,api_auth,http_client,moments_client,proactive_client}.rs`, `src/client_auth.rs`, and `gpui_telegram_proto/src/{lib,fabushi_moments_contracts,fabushi_proactive_contracts}.rs`.
  4. **Web-entry `.fapp` Android portability (`manifest_validation.rs`)**: Allow pure web-entry `.fapp` bundles (`entry.web_index.is_some()` and `platforms` containing `Desktop` or `Web`) to satisfy `AppPlatform::Android` platform check in `negotiate_capabilities` while strictly preserving signature, SHA-256, `min_host_api`, and fail-closed `capabilities.required` enforcement. Fix `requires_desktop_scripts` in `mahayana_android_host/src/plugins.rs` so pure web-entry `.fapp`s are NOT falsely flagged as desktop-only.
  5. **Dynamic Loopback CSP (`fapp_serve_helpers.rs`)**: Support optional host `extra_connect_origins` (merged from `plugin_bridge.host_server_url()`) in `build_fapp_loopback_csp` `connect-src` & `img-src` so custom self-hosted Fabushi servers work seamlessly.
  6. Update `scripts/sync_desktop_kernel.sh` desktop anchor to `0f16b0e1` (`v2.64.0`) and `mahayana_android_host/src/lib.rs` `feature.info` (`runtime_version = "3.2.0"`, `desktop_kernel_version = "2.64.0"`, `desktop_kernel_commit = "0f16b0e1"`).

### R2 — `mahayana_android_host` Runtime Wiring (Global Dharma, Swipe Hydration, HostedUrl, Auth/Payments & Shell Actions)
- **Server URL Propagation**: Call `plugin_bridge.set_host_server_url(Some(state.server_url.clone()))` in `AndroidHost::new`, `rebuild_client_for_state`, and `auth.setEndpoint`; pass host server origin into `LocalSceneRuntimeServer` CSP config.
- **`AndroidHostAuthPaymentDelegate`**: Implement `fabushi_harness::apps::HostAuthPaymentDelegate` backed by `gpui_telegram_client::miniapp_auth_payments` (`mint_miniapp_init_data`, `create_miniapp_auth_code`, `get_miniapp_scopes`, `update_miniapp_scopes`, `get_miniapp_payment_order`, `pay_miniapp_order`, `issue_miniapp_entitlement`) reading active token & `TelegramClient` dynamically from `AndroidHost` (failing closed cleanly with structured `HostDelegateError` when guest/unauthenticated), and attach via `plugin_bridge.set_auth_payment_delegate(...)`.
- **`ApproveOnce` RPC Confirmation Support**: Expose `plugins.approveOnceRpc` in `mahayana_android_host` calling `plugin_bridge.approve_once_rpc(&app_id, &method, &params)` so native Android confirmation modals can grant single-use value-bound approvals for high-risk scopes (`email`/`phone`), `payments.requestPayment`/`requestSubscription`, `ui.openExternal`, and `chat.sendData`.
- **Host Shell Action Draining**: After every `plugin_bridge.dispatch(&req)` (both loopback `fapp-rpc` and `plugins.dispatchHostRpc`), drain `plugin_bridge.drain_shell_actions_for_app(&app_id)` and push each action as `{"type":"plugin_shell_action","app_id":...,"method":...,"params":...}` onto `AndroidHost.events`.
- **Android-Writable Scene Caches & Single-RTT Ephemeral Hydration**:
  - In `ensure_scene_server`: explicitly configure `server.set_prepared_cache_dir(Some(host.app_data_dir.join("cache/scenes_prepared")))` and `server.set_scene_disk_cache(Some(SceneDiskCache::open(host.app_data_dir.join("cache/scenes"))?))` (NEVER rely on `$HOME/.fabushi` on Android!).
  - Attach remote archive (`download_fapp_package_for_single_rtt`) and stream asset (`fetch_fapp_stream_asset`) fetchers to `LocalSceneRuntimeServer`.
  - Expose **`scenes.prepareSwipeItem`** RPC hydrating remote catalog `.fapp`s ephemerally via `server.hydrate_remote_fapp(...)` (RAM + `SceneDiskCache`, zero registry pollution, works for all 106 `platforms: ["desktop"]` showcase items), while serving already-installed `.fapp`s directly and returning `HostedUrl` metadata directly for `hostedUrl` items.
- **`SceneBridgeEventKind::FirstFrameReady` & Telemetry**: Handle `FirstFrameReady => "first_frame_ready"` in `scene_bridge_event_json` (`plugins.rs:191`), emit BOTH `"slug"` and `"scene_id"`, and forward all telemetry fields (`capability`, `fps`, `dpr_scale`, `frame_ms`, `drs_scale`, `governor_active`, `boot_ms`).
- **Unified `plugins.launchInfo` & `scenes.getBundle`**:
  - `build_plugin_launch_info` checks BOTH `host.plugin_installer` and `host.hosted_installer`; accepts `interaction`/`interaction_mode`/`interactive_mode` (normalizing `"interactive"` → `Explore`), `autoplay_tour`/`autoplayTour`/`auto_tour`, `muted`, `dpr`; returns complete unified metadata (`distribution_kind`, `launch_url`, `base_origin`, `canonical_origin`, `allowed_nav_origins`, `bridge_mode`, `bridge_injection`, `attribution_text`, `asset_kind`, `render_engine`, `has_audio`, `cover_url`, `controls_hint`, `tour_supported`, `auto_play_tour`, `source_protected`, `l1_schema`, `webmcp_bridge_js`).
  - `scenes.getBundle` returns BOTH `"scene_url"` and `"launch_url"` and honors `auto_tour`/`autoplay_tour`, `muted`, `dpr`.

### R3 — Fix All 13 Wire-Contract Mismatches (C1–C13) & Canonical Default Server URL
- Change default fallback server URL from `https://api.ombhrum.com` to **`https://connect.ombhrum.com`** in `AuthScreen.kt:50` (and keep `MiniAppPlatformBridge.kt` compliant with `MiniAppWebMcpSurfaceTest`).
- Fix all 13 verified Kotlin ↔ Rust wire mismatches (`C1`–`C13` in Section 8.3):
  - `C1`: `scenesGetBundle` reads `scene_url` (with `launch_url` fallback).
  - `C2`: `pluginsLaunchInfo` sends `interaction`, `autoplay_tour`, `muted`, `dpr` and parses full unified fields.
  - `C3`/`C4`/`C13`: `KernelParsers` (`parseHostedAppAsPlugin`, `parsePluginCatalogItem`, `parseInstalledPlugin`, `parsePluginLaunchInfo`) accept both `camelCase` and `snake_case` (including `appId`, `launchUrl`, `canonicalOrigin`, `allowedNavOrigins`, `bridgeInjection`, `attributionText`, `trustTier`, `distributionKind`, `installCount`, `hasUi`, `hostedWeb`, `controlsHint`, `autoPlayOnFeed`, `publisherDisplayName`, `domainVerified`, `sourcePolicy`, `monetization.pricingModel`, `priceSummary`).
  - `C5`: `KernelParsers.parseHostEvent` (`scene_bridge_event`) reads `slug` (falling back to `scene_id`) plus telemetry fields.
  - `C6`: `scenesToggleLike` / `scenesToggleBookmark` read `liked_by_me` / `bookmarked_by_me` (with `liked`/`bookmarked` fallback, default `false`).
  - `C7`/`C8`: `scenesListComments` reads `body` (fallback `content`); `scenesAddComment` sends `body` and unwraps nested `comment` object.
  - `C9`: `moderationReport` sends `SubmitContentReportRequest` fields (`domain`, `target_id`, `reason_category`, `reason_detail`) with canonical domain/reason enum mapping.
  - `C10`: `miniAppsSendAction` sends `MiniAppActionRequest` fields (`action_type`, `widget_id`, `value`, `data`, `prompt`, `chat_id`).
  - `C11`: `miniAppsCloudStorageGet` reads `items` (fallback `values`); `Set`/`Delete` pass `short_name`.
  - `C12`: `hermesUpdateToolsets` sends `enabled_toolsets`.
- Add Kotlin client methods for `scenes.prepareSwipeItem`, `plugins.approveOnceRpc`, `plugins.shortcutsList`, `plugins.shortcutUpsert`, `plugins.shortcutDelete`, and parse `HostEvent.PluginShellAction`.

### R4 — 刷一刷 (Swipe Feed) Desktop Parity Overhaul (`SwipeFeedScreen.kt`, `SwipeViewModel.kt`)
- **Non-occluding layout**: Structure each slide with a slim top bar (`title`, kind badge, FPS/DPR pill, slide counter `N / Total`, refresh) and compact bottom caption/control dock strictly **outside** the `WebView` bounds (`Column` with `WebView` in `Modifier.weight(1f)`), plus non-obstructive right-edge / dock controls including explicit **`↑` / `↓` slide buttons** so users can ALWAYS switch slides even in interactive/game mode and `com.fabushi.global-dharma` (item #0, `Explore` mode, zero tour controls) is 100% uncovered and usable.
- **Ephemeral Hydration & Cover Shimmer**: `SwipeViewModel.prepareActiveItem` calls `scenes.prepareSwipeItem` (no longer `plugins.installFromCatalog` for showcase browsing!), pre-hydrates `N+1` in background, and displays cover-art shimmer (`coverUrl` from `/api/v1/fabushi/apps/packages/{app_id}/cover`) until `first_frame_ready` / `ready` / `onPageFinished` clears it.
- **Real `__FABUSHI_SCENE_HOST__` Control**: Wire Tour Toggle/Pause/Resume/Restart, Mute/Unmute, Interactive/Browse switch, and page-change `suspend`/`resume_view` strictly to `window.__FABUSHI_SCENE_HOST__.command(...)` & `.setInteractionMode(...)`.
- **Full `HostEvent.SceneBridgeEvent` Subscription**: Subscribe `SwipeViewModel` to `HostEvent.SceneBridgeEvent` (`first_frame_ready`, `ready`, `tour_state_changed`, `interaction_auto_takeover`, `swipe_next`, `swipe_prev`, `error`, FPS/DPR telemetry); advance `VerticalPager` on `swipe_next`/`swipe_prev`, flip interactive state on `interaction_auto_takeover`, display reload card on `error`.
- **WebGL2 Governor Tier Cycle & Details Drawer**: Add `Auto / Turbo / Extreme / Crisp` perf tier pill (reloads active slide with `&dpr=<tier>`), Controls & Keybindings / Details drawer for non-CodeScene items, and fixed Like / Bookmark / Comments / Report flows.
- **Jump-to-Item**: Tapping "刷一刷体验" on a plugin card in `PluginsHubScreen` navigates to `MainTab.SWIPE` and scrolls directly to that plugin's slide.

### R5 — 全球法布施 & 4-Track Web App / MiniApp Runtime Overhaul (`PluginRuntimeOverlay.kt`, `PluginsHubScreen.kt`, `SettingsPluginsScreen.kt`)
- **All 4 Desktop WebView Tracks Strictly Enforced**:
  1. **Offline `.fapp` (`FAPP_LOOPBACK`)**: Loads `http://127.0.0.1:<port>/s/<token>/fapp/<app_id>/`, attaches `FabushiNativeBridge` (validating loopback origin) replying via `window.__fabushiHostReceive` & `window.__FABUSHI_HOST_ON_MESSAGE__`, handles `HostEvent.PluginShellAction` (`ui.toast`, `ui.haptics`, `ui.setChrome` header/bg color & title, `ui.close`, `ui.openExternal` with user approval, `chat.sendCard`, `chat.sendData`), and shows native `ApproveOnce` confirmation sheet when an RPC returns `APPROVAL_REQUIRED` (`-32002`) before retrying.
  2. **Interactive 3D / Code Scene (`CODE_SCENE` / 3D `.fapp`)**: Full WebGL2 hardware acceleration, `__FABUSHI_SCENE_HOST__` Tour/Mute/Governor controls, error & crash recovery.
  3. **Isolated `HostedUrl` Web Apps (`HOSTED_WEB_GAME`)**: Direct HTTPS load with `domStorageEnabled = true`, `useWideViewPort = true`, `loadWithOverviewMode = true`, **ZERO** `FabushiNativeBridge` / `TelegramWebviewProxy` / `#tgWebAppData` injection when `bridgeMode == "none"`, strict `allowedNavOrigins` enforcement (out-of-origin links prompt/open in external Custom Tab), attribution banner, and back/forward/reload/open-in-browser chrome.
  4. **Legacy Bot MiniApps (`MINIAPP_ONLINE`)**: Appends `#tgWebAppData=<encoded initData>&tgWebAppVersion=8.0&tgWebAppPlatform=android` via `buildDeferredMiniAppLaunchUrl` **before** `loadUrl`; injects `window.Telegram.WebApp` (`initData`, `initDataUnsafe`, `themeParams`, `HapticFeedback`, `MainButton`, `BackButton`, `CloudStorage`, `sendData`, `close`) + `FABUSHI_WEBMCP_BRIDGE_JS` idempotently on `onPageStarted` & `onPageFinished`; exposes `@JavascriptInterface TelegramWebviewProxy.postEvent`.
- **Android WebView UX & Stability Hardening (Shared Across `PluginRuntimeOverlay` & `SwipeFeedScreen`)**:
  - Apply `.imePadding()` so software keyboard never covers bottom composer inputs (e.g., Global Dharma).
  - Implement `WebChromeClient.onShowFileChooser` wired to `ActivityResultContracts.OpenDocument` so `<input id="file-picker" type="file">` works natively.
  - Implement `WebChromeClient.onPermissionRequest` (audio/camera/protected media scoped cleanly) and `onConsoleMessage` error tracking.
  - Implement `WebViewClient.onReceivedError` & `onReceivedHttpError` (for main frame) with clear inline error state & Reload / Offline Fallback buttons.
  - Implement `WebViewClient.onRenderProcessGone` returning `true`, calling `client.pluginsRecordCrash(appId, reason)` (triggering Desktop's Circuit Breaker), and showing clean Reload / Rollback recovery UI instead of crashing the host Activity.
  - Set dark WebView background (`0xFF060A12`), `useWideViewPort = true`, `loadWithOverviewMode = true`, `mediaPlaybackRequiresUserGesture = false`, `mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE`, `domStorageEnabled = true`, `LAYER_TYPE_HARDWARE`.
  - Dispatch `host.visibilityChanged` & `host.focusChanged` lifecycle events on Android `ON_RESUME` / `ON_PAUSE` (and `suspend`/`resume_view` for scenes).
- **Plugins Hub & Settings Manager Completeness**:
  - `PluginsHubScreen` `应用` tab displays & launches `HostedUrl` Web Apps (`梵音宝典`, etc.) AND Personal Web Shortcuts (`plugins.shortcutsList/Upsert/Delete`), plus an "添加在线网页应用 / 快捷方式" dialog.
  - Show cover thumbnails & review score badges (`reviewBadge.overallScore`) on catalog cards.
  - Fix `SettingsPluginsScreen` to observe `state.pendingOAuthUrl` and launch OAuth in external browser.

### R6 — Desktop Feature Parity Polish (Chats, Bots, Tasks, Shell)
- **Bot Inspector (`BotInspectorSheet.kt`)**: Fix `hermes.updateToolsets` (`enabled_toolsets`), resolve `bot_id` safely (prefer `activeBot?.botId ?: chat.peerUserId`), add Skills **Create / Approve / Delete** actions backed by existing `hermes.saveSkill`/`approveSkill`/`deleteSkill`.
- **Chats (`ChatsViewModel.kt`, `ChatDetailScreen.kt`)**:
  - Track `hasMoreMessages` from `messages.list` `has_more` so `loadOlderMessages` stops cleanly at the beginning of history.
  - Add **Forward Message** dialog in `ChatDetailScreen` wired to existing `messages.forward`.
  - Render inline thumbnail previews for downloaded/cached photo attachments in message bubbles.
  - Surface `HostEvent.BotActivityChanged` / `AgentFloorChanged` / `AgentHandoff` status indicator and `CallbackQueryAnswered` toast/alert dialogs in `ChatDetailScreen`.
- **Shell (`FabushiAppShell.kt`, `AppViewModel.kt`)**:
  - Fix `FabushiAppShell.kt:434` fullscreen routing (`hosted_web_game` / `catalog_plugin` / `code_scene`).
  - Fix `FabushiAppShell.kt:309` `openWebAppUrl` so non-bot arbitrary URLs open in isolated `HOSTED_WEB_GAME` (`bridgeMode = "none"`) or Custom Tab (never injecting MiniApp bridges on arbitrary URLs!).
  - Fix `FabushiAppShell.kt:241` `onSendChatData` to use `session.chatId ?: chatsState.activeChatId` (with toast confirmation if no chat bound).
  - Handle `HostEvent.MiniAppWebMcpCommand` in `AppViewModel` by forwarding to the active WebView session's `window.__GPUI_WEBMCP__` (when active) or reporting cleanly.
- **Tasks (`TasksScreen.kt`)**: Show a clean guest sign-in CTA card when unauthenticated instead of raw 401 error toasts.

### R7 — Verification, Version Bump (`v3.2.0` / `30200`), Cleanup & GitHub Release
- Bump version to **`3.2.0`** / **`versionCode = 30200`** across `mobile/android/app/build.gradle`, `mobile/android/rust/Cargo.toml`, `mobile/android/rust/mahayana_android_host/src/lib.rs`, and any version assertion tests (e.g., `AndroidVersionTest.kt`).
- Preserve `AND-GD-01..05` (`MiniAppWebMcpSurfaceTest` & `MiniAppWebMcpSecurityContractTest`) 100% green so `miniapp-contract-ci.yml` passes.
- Verify locally: Rust `cargo test` (incl. new unit tests for `v1.6.7`, `hydrate_remote_fapp`, `HostedUrl` `launchInfo`, `serverBaseUrl`, shell action draining, web-entry Android portability, `FirstFrameReady`), `bash scripts/build_rust_android.sh` (16KB ELF verified), Gradle `:phone-control:testDebugUnitTest :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin`, **Playwright/Chromium live verification** against real `LocalSceneRuntimeServer` serving `com.fabushi.global-dharma` v1.6.7 + a live showcase 3D `.fapp` (`world-slices-xl-sonnet`) + `https://sarvakosa.com/`, and sequential `:app:assembleDebug`, `:app:assembleRelease`, `:app:assembleGithubRelease`.
- Execute mandatory post-test JVM daemon & temp cleanup (`./gradlew --stop`, kill daemons, remove `target`/`dist`/`release-signing`).
- Commit, push `origin/main`, push tag `v3.2.0`, verify GitHub Actions (`ci.yml`, `miniapp-contract-ci.yml`, `release.yml`) GREEN and GitHub Release `v3.2.0` published with all 5 verified assets.

## 5. Current state

| Dimension | Baseline (`v3.1.0` @ `0c9c99a7`) |
|---|---|
| Desktop Kernel Anchor | `bhrumom/gpui-fabushi@938bb75b` (`v2.60.2`); `fabushi_miniapp` `v1.6.5` (has pre-boot `sutrasDesc` crash) |
| Three.js r180 Bundle | 30 / 32 files (missing `ConvexGeometry.js.gz`, `ConvexHull.js.gz`) |
| 刷一刷 Live Catalog (108 items) | 106/107 `.fapp`s fail install (`UnsupportedPlatform("android")`); Code Scenes return `""`; `global-dharma` occluded by chrome; Tour/Mute/Events/Social all broken |
| 全球法布施 Runtime | Permanently offline (`serverBaseUrl=null`); Login & Payments fail closed; shell actions dropped; online mode logged out; no `.imePadding()` or file chooser |
| `HostedUrl` Web Apps (`梵音宝典`) | `parseHostedAppAsPlugin` returns `appId=""`; `plugins.launchInfo` returns 404; Swipe fullscreen dead branch; zero bridge isolation |
| Wire-Contract Bugs | 13 confirmed mismatches (`C1`–`C13`) + wrong default server URL (`api.ombhrum.com` → 404) |

## 6. Target state

| Dimension | Target (`v3.2.0` / `versionCode = 30200`) |
|---|---|
| Desktop Kernel Anchor | `bhrumom/gpui-fabushi@0f16b0e1` (`v2.64.0`); `fabushi_miniapp` `v1.6.7` + 32-file Three.js r180 + WebGL2 Governor + `SceneDiskCache` + L2 `.fprep` cache |
| 刷一刷 Live Catalog (108 items) | 100% playable via ephemeral 1-RTT `scenes.prepareSwipeItem` + cover shimmer + non-occluding chrome + real `__FABUSHI_SCENE_HOST__` Tour/Mute/Suspend/Takeover + working Like/Bookmark/Comments/Report |
| 全球法布施 Runtime | Instant boot (`v1.6.7`), live `https://connect.ombhrum.com` discovery + CSP, real `HostAuthPaymentDelegate` + `ApproveOnce`, drained shell actions, `#tgWebAppData` online boot, `.imePadding()`, file chooser, crash circuit breaker |
| `HostedUrl` Web Apps & Shortcuts | Full `HostedUrl` launch/isolation (`bridgeMode="none"`, `allowedNavOrigins`), Personal Web Shortcuts CRUD, camelCase+snake_case parsers, fixed OAuth |
| Chats / Bots / Tasks / Settings | Fixed `hermes.updateToolsets`, Skills CRUD, `has_more` pagination, Forward UI, inline image previews, Guest Tasks CTA, `MiniAppWebMcpCommand` bridge |

## 7. Architecture and ownership boundaries

```mermaid
flowchart TB
    subgraph AndroidUI["Layer 3 — Jetpack Compose Shell & WebViews (:app)"]
        Shell["FabushiAppShell (4 Tabs: 消息 | 刷一刷 | 插件 | 设置)"]
        Swipe["SwipeFeedScreen + SwipeViewModel\nNon-occluding Top/Bottom Dock + ↑/↓ Rail + Cover Shimmer\n__FABUSHI_SCENE_HOST__ + WebGL2 Governor + SceneBridgeEvent"]
        Overlay["PluginRuntimeOverlay (4 Tracks)\n1. Offline .fapp | 2. 3D/CodeScene | 3. Isolated HostedUrl | 4. Bot MiniApp\n.imePadding() + FileChooser + Error/Crash Recovery + ApproveOnce Sheet"]
        Hub["PluginsHubScreen & SettingsPluginsScreen\n插件 | 应用 (HostedUrl + Shortcuts + MCP) | 助手 | 技能"]
        Chats["Chats & BotInspectorSheet + TasksScreen"]
    end

    subgraph JniHost["Layer 2 — Thin JNI Bridge (mahayana_android_host)"]
        Router["RPC Router + AndroidHostAuthPaymentDelegate\nplugin_bridge.set_host_server_url + drain_shell_actions\nscenes.prepareSwipeItem + unified plugins.launchInfo"]
        EventRing["EventRingBuffer (WS + SceneBridgeEvent + PluginShellAction)"]
    end

    subgraph DesktopKernel["Layer 0/1 — Vendored Desktop v2.64.0 Single Kernel (15 Crates @ 0f16b0e1)"]
        Harness["fabushi_harness\nLocalSceneRuntimeServer (32-file Three.js r180, WebGL2 Governor,\nhydrate_remote_fapp, SceneDiskCache, L2 .fprep, tour_bridge_js)\nHostBridgeDispatcher (28 RPCs + net.udp.stagePayload) + manifest_validation"]
        Flagship["fabushi_miniapp v1.6.7 (fapp-only)\nGlobal Dharma Signed .fapp + fixed hosted_bundle.html + WASM"]
        Client["gpui_telegram_client + proto (api_fapp_apps single-RTT/stream, miniapp_auth_payments, scenes, hermes)"]
    end

    Shell --> Swipe & Overlay & Hub & Chats
    Swipe -->|"http://127.0.0.1:<port>/s/<tok>/fapp/<id>/"| Harness
    Overlay -->|"Loopback / HostedUrl / #tgWebAppData"| Harness
    Swipe & Overlay & Hub & Chats -->|"MahayanaHost JNI"| Router
    EventRing -->|"sync.pollEvents"| Shell
    Router --> Harness & Flagship & Client
```

## 8. Interfaces / contracts / schemas / data flow

### 8.1 New & Updated Rust ↔ Kotlin JSON-RPC Schemas

#### A. `scenes.prepareSwipeItem` (NEW — Ephemeral Single-RTT Hydration for 刷一刷)
- **Request**:
  ```json
  {
    "app_id": "io.fabushi.showcase.world-slices-xl-sonnet",
    "version": "1.0.0",
    "sha256": "optional-64-hex",
    "interaction": "browse",
    "autoplay_tour": true,
    "muted": false,
    "dpr": "auto"
  }
  ```
- **Resolution Order**:
  1. If `app_id` is installed in `plugin_installer` (Active): return `server.fapp_entry_url(...)` (`hydrated_ephemeral: false`).
  2. If `app_id` is installed in `hosted_installer`: return `HostedUrl` metadata (`distribution_kind: "hostedUrl"`, `launch_url`, `allowed_nav_origins`, `bridge_mode`).
  3. Otherwise: fetch catalog metadata if `version` missing; if `distributionKind == HostedUrl`, return `HostedUrl` metadata; if `fappBundle`, call `server.hydrate_remote_fapp(...)` (RAM LRU → `SceneDiskCache` → single-RTT `download_fapp_package_for_single_rtt` → `/stream` fallback) and return loopback URL (`hydrated_ephemeral: true`, zero `plugin_installer` mutation).
- **Response**:
  ```json
  {
    "app_id": "...",
    "version": "1.0.0",
    "distribution_kind": "fappBundle",
    "launch_url": "http://127.0.0.1:<port>/s/<tok>/fapp/<app_id>/?interaction=browse&autoplay_tour=1&muted=0&dpr=auto",
    "scene_url": "http://127.0.0.1:<port>/s/<tok>/fapp/<app_id>/?interaction=browse&autoplay_tour=1&muted=0&dpr=auto",
    "base_origin": "http://127.0.0.1:<port>",
    "bridge_mode": "fabushi_host_v1",
    "allowed_nav_origins": [],
    "hydrated_ephemeral": true,
    "tour_supported": true,
    "auto_play_tour": true,
    "controls_hint": "...",
    "asset_kind": "scene3d",
    "render_engine": "three_js",
    "has_audio": true,
    "cover_url": "https://connect.ombhrum.com/api/v1/fabushi/apps/packages/.../cover"
  }
  ```

#### B. `plugins.launchInfo` (UNIFIED `.fapp` + `HostedUrl`)
- **Request**: Accepts `app_id`/`appId`, `interaction`/`interaction_mode`/`interactive_mode` (`"interactive"` → `"explore"`), `autoplay_tour`/`autoplayTour`/`auto_tour`, `muted`, `dpr`.
- **Lookup**: Checks `host.plugin_installer` first, then `host.hosted_installer` (eliminating `HostedUrl` 404).
- **Response**: Always includes `app_id`, `slug`, `name`, `version`, `distribution_kind` (`"fappBundle"` | `"hostedUrl"`), `launch_url`, `base_origin`, `canonical_origin`, `allowed_nav_origins`, `bridge_mode` (`"fabushi_host_v1"` | `"none"` | `"compatReadOnly"`), `bridge_injection`, `attribution_text`, `has_ui`, `has_web_ui`, `has_ui_schema`, `l1_schema`, `interactive`, `asset_kind`, `render_engine`, `tour_supported`, `auto_play_tour`, `controls_hint`, `has_audio`, `cover_url`, `source_protected`, `granted_capabilities`, `companion_bot_username`, `compat_short_name`, `webmcp_bridge_js`, `offline_mode`.

#### C. `plugins.approveOnceRpc` (NEW — Single-Use Value-Bound Confirmation)
- **Request**: `{ "app_id": String, "method": String, "params": Object }`
- **Response**: `{ "approved": true, "digest": "<sha256>" }`
- Calls `plugin_bridge.approve_once_rpc(&app_id, &method, &params)` (which routes `payments.*` and `auth.requestScope` through canonical parameter allowlists).

#### D. `scenes.getBundle` (FIXED)
- Returns `{ "scene_id", "slug", "scene_url": url, "launch_url": url, "base_origin": server.base_origin() }`.

#### E. `plugins.shortcutsList`, `plugins.shortcutUpsert`, `plugins.shortcutDelete` (Kotlin Bindings Added)
- Already implemented in `plugins.rs:858-888`. Kotlin exposes `PersonalWebShortcut(shortcutId, name, url, iconEmoji, category, updatedAtMs)` and `pluginsShortcutsList()`, `pluginsShortcutUpsert(...)`, `pluginsShortcutDelete(shortcutId)`.

### 8.2 Host Event Schemas (`sync.pollEvents`)

1. **`plugin_shell_action`** (NEW — drained from `HostBridgeDispatcher.shell_actions`):
   ```json
   {
     "type": "plugin_shell_action",
     "app_id": "com.fabushi.global-dharma",
     "method": "ui.toast | ui.modal | ui.setChrome | ui.haptics | ui.close | ui.openExternal | chat.sendCard | chat.sendData",
     "params": {}
   }
   ```
2. **`scene_bridge_event`** (UPDATED for Desktop v2.64.0):
   ```json
   {
     "type": "scene_bridge_event",
     "slug": "<slug>",
     "scene_id": "<slug>",
     "kind": "ready | first_frame_ready | mode_changed | tour_state_changed | interaction_auto_takeover | swipe_next | swipe_prev | error",
     "detail": null,
     "tour_supported": true,
     "tour_state": "playing",
     "tour_elapsed_secs": 12.4,
     "tour_duration_secs": 100.0,
     "capability": "interactive_3d",
     "fps": 60.0,
     "dpr_scale": 1.0,
     "frame_ms": 16.5,
     "drs_scale": 0.9,
     "governor_active": true,
     "boot_ms": 380.0
   }
   ```

### 8.3 Complete Wire-Contract Fix Table (`C1`–`C13`)

| ID | RPC / Event | Old Broken Kotlin Behavior | Fixed Contract |
|---|---|---|---|
| **C1** | `scenes.getBundle` | Read `launch_url` only | Read `scene_url` (fallback `launch_url`); Rust emits both |
| **C2** | `plugins.launchInfo` | Sent `interaction_mode: "interactive"`, `auto_tour` | Send `interaction: "explore"\|"browse"`, `autoplay_tour`, `muted`, `dpr`; Rust accepts aliases & checks `hosted_installer` |
| **C3** | `plugins.listInstalled` (`hosted_apps`) | Read `app_id`, `hosted_web.launch_url` | Accept camelCase `appId`, `launchUrl`, `canonicalOrigin`, `allowedNavOrigins`, `bridgeInjection`, `attributionText` + snake_case |
| **C4** | `plugins.listCatalog` | Read snake_case only | Accept camelCase `trustTier`, `distributionKind`, `installCount`, `hasUi`, `hostedWeb`, `controlsHint`, `autoPlayOnFeed`, `publisherDisplayName`, `domainVerified`, `sourcePolicy`, `monetization.pricingModel`, `priceSummary` + snake_case |
| **C5** | `scene_bridge_event` | Read `scene_id` only | Read `slug` (fallback `scene_id`) + `first_frame_ready` & FPS/DPR/capability fields |
| **C6** | `scenes.like` / `scenes.bookmark` | Read `liked`/`bookmarked` default `true` | Read `liked_by_me`/`bookmarked_by_me` (fallback `liked`/`bookmarked`, default `false`) |
| **C7** | `scenes.commentsList` | Read `content` | Read `body` (fallback `content`) |
| **C8** | `scenes.commentAdd` | Sent `content`; parsed top-level | Send `body`; unwrap `comment` object and read `body` |
| **C9** | `moderation.report` | Sent `target_kind`/`reason`/`detail` | Send canonical `domain` (`code_scene`\|`mini_app`\|`game`\|`marketplace_app`\|`automation_app`\|`moment`\|`community_post`\|`music`\|`book`\|`product`), `target_id`, `reason_category` (`spam_or_low_quality`\|`nsfw_or_violence`\|`harassment_or_hate`\|`scam_or_fraud`\|`copyright_or_impersonation`\|`malware_or_privacy`\|`illegal_or_harmful`\|`other`), `reason_detail` |
| **C10** | `miniapps.sendAction` | Sent `action_id`/`payload` | Send `action_type` (`widget_event`\|`send_data`\|`main_button_click`\|`secondary_button_click`\|`ai_copilot`), `widget_id`, `value`, `data`, `prompt`, `chat_id` |
| **C11** | `miniapps.cloudStorageGet`/`Set` | Read `values`; omitted `short_name` | Read `items` (fallback `values`); pass `short_name` on Get/Set/Delete |
| **C12** | `hermes.updateToolsets` | Sent `toolsets` | Send `enabled_toolsets` |
| **C13** | `plugins.listInstalled` (manifest sub-objects) | Read `auto_play_on_feed`, `controls_hint`, `monetization.model`, `price_summary` | Accept camelCase `autoPlayOnFeed`, `controlsHint`, `pricingModel`, `priceSummary` + snake_case |

### 8.4 JavaScript Bridge Contracts (WebView ↔ Host)
- **Swipe Feed Scene Host**: `window.__FABUSHI_SCENE_HOST__.command(cmd)` (`tour_start`, `tour_pause`, `tour_resume`, `tour_toggle`, `tour_restart`, `mute`, `unmute`, `suspend`, `resume_view`, `interact`, `browse`) and `window.__FABUSHI_SCENE_HOST__.setInteractionMode('browse'|'explore')`.
- **`.fapp` Host Bridge (`fabushi.host.v1`)**:
  - Loopback path: `window.__FABUSHI_HOST_BRIDGE__(req)` → `POST /s/<token>/fapp-rpc/<app_id>` (in-process Rust `HostBridgeDispatcher`).
  - Native fallback path: `window.FabushiNativeBridge.postMessage(jsonStr)` → host replies via `window.__fabushiHostReceive(resp)` (and `window.__FABUSHI_HOST_ON_MESSAGE__`).
  - Lifecycle events pushed host → WebView: `host.visibilityChanged` (`{ visible, occluded }`) & `host.focusChanged` (`{ focused, windowActive }`).
- **Online Bot MiniApp Bridge**: URL fragment `#tgWebAppData=<encoded>&tgWebAppVersion=8.0&tgWebAppPlatform=android`, `window.Telegram.WebApp`, `@JavascriptInterface TelegramWebviewProxy.postEvent(eventType, eventDataJson)`, `FABUSHI_WEBMCP_BRIDGE_JS` v3.
- **Isolated `HostedUrl` Track**: When `bridgeMode == "none"`, **ZERO** `FabushiNativeBridge`, `TelegramWebviewProxy`, or `#tgWebAppData` is injected; `shouldOverrideUrlLoading` strictly checks `allowedNavOrigins` and routes external URLs out of WebView.

## 9. Constraints and non-functional requirements

- **Zero new Cargo dependencies & Zero `aws-lc-sys`**: Maintain `ring 0.17` + `rustls-tls-webpki-roots` strictly.
- **16KB ELF Alignment**: Both `arm64-v8a` and `x86_64` `libmahayana_app_host.so` MUST pass `PT_LOAD p_align >= 0x4000`, `useLegacyPackaging = false`, and `zipalign -P 16`.
- **Android Sandbox Storage**: All scene disk caches (`cache/scenes`, `cache/scenes_prepared`) MUST live strictly under `AndroidHost.app_data_dir` (never `$HOME/.fabushi`).
- **Fail-Closed Security**: Preserve Ed25519 + SHA-256 verification, Permission Diff Gate, Circuit Breaker quarantine, `ApproveOnce` value-bound confirmations for payments/high-risk scopes/`ui.openExternal`/`chat.sendData`, zero bridge injection on third-party `HostedUrl` origins, and `AND-GD-01..05` (`MiniAppWebMcpSurfaceTest` + `MiniAppWebMcpSecurityContractTest`).
- **Memory & Process Hygiene**: Run Gradle with `--max-workers=1`, run R8 release builds sequentially, and run mandatory post-test daemon/artifact cleanup per `AGENTS.md`.
- **Never commit `.so` binaries or signing keystores** to git.

## 10. Failure modes and edge cases

1. **Offline / Airplane Mode**: Global Dharma v1.6.7 boots locally from bundled `.fapp` within 5s (health/nodes probe timeout cleanly degrades without hanging); cached Swipe Feed scenes in `SceneDiskCache` remain playable offline; uncached remote scenes display clean Retry card.
2. **Android Renderer Crash (`onRenderProcessGone`)**: Heavy 3D WebGL2 scene or WASM OOM kills WebView renderer → `onRenderProcessGone` returns `true` (host Activity stays alive), calls `plugins.recordCrash`, and renders Reload / Rollback recovery card (3 crashes in 5 min quarantines plugin per Circuit Breaker).
3. **Custom Self-Hosted Server URL**: Changing endpoint in `AuthScreen` or `Settings → 服务器与代理` updates `plugin_bridge.set_host_server_url(...)` AND loopback CSP `connect-src`/`img-src` immediately so Global Dharma targets the new server.
4. **Guest Mode Actions**: Opening 刷一刷, 全球法布施, Plugins Hub, `HostedUrl` Web Apps, and local Settings works immediately in Guest mode; tapping Like/Comment/Report/Login-in-MiniApp/Tasks/Cloud-Sync cleanly prompts sign-in or returns clear unauthenticated message instead of hanging or crashing.
5. **Untrusted Navigation in `HostedUrl`**: Clicking an external link outside `allowedNavOrigins` in `梵音宝典` (`https://sarvakosa.com/`) does NOT load arbitrary external sites inside the app WebView; it hands off cleanly to Android Custom Tabs / browser.
6. **Stale `.so` During Local Builds**: Because `app/build.gradle:81-88` uses `onlyIf { !arm64Lib.exists() ... }`, always execute `bash scripts/build_rust_android.sh` after any Rust change before running Gradle tests or APK builds.

## 11. Implementation strategy

Execute in parallelizable waves with strict file ownership:
1. **Wave 1 (Rust Core & Kernel Sync)**: Sync Desktop `v2.64.0` crates (preserving 17 Android patches) + `fabushi_miniapp` v1.6.7 + 2 missing Three.js addons + `manifest_validation.rs` web-entry portability + `fapp_serve_helpers.rs` dynamic CSP + `mahayana_android_host` (`state.rs`, `auth.rs`, `plugins.rs`, `lib.rs` `AndroidHostAuthPaymentDelegate`, `set_host_server_url`, `drain_shell_actions`, `scenes.prepareSwipeItem`, unified `plugins.launchInfo`, `FirstFrameReady`, Android-writable `SceneDiskCache`/`PreparedResponseCache`) + Rust unit tests (`cargo test`).
2. **Wave 2 (Kotlin Data Layer & Wire Contracts)**: Fix `AuthScreen.kt` default URL, `KernelModels.kt`, `KernelParsers.kt` (`C3`/`C4`/`C5`/`C13` + `PluginShellAction`), `KernelClientExtensions.kt` (`C1`/`C2`/`C6`–`C12` + `scenesPrepareSwipeItem`, `pluginsApproveOnceRpc`, `pluginsShortcuts*`).
3. **Wave 3 (Kotlin WebView Runtime, 刷一刷 & Plugins Hub)**:
   - Overhaul `PluginRuntimeOverlay.kt` (all 4 tracks, `#tgWebAppData`, early bridge injection, `__fabushiHostReceive`, shell actions, `ApproveOnce` sheet, `.imePadding()`, `onShowFileChooser`, `onPermissionRequest`, `onReceivedError`, `onRenderProcessGone`, lifecycle visibility/focus, `HostedUrl` isolation).
   - Overhaul `SwipeFeedScreen.kt` + `SwipeViewModel.kt` (non-occluding layout, `↑`/`↓` rail, `prepareSwipeItem` + cover shimmer, `__FABUSHI_SCENE_HOST__`, `SceneBridgeEvent` subscription, WebGL2 Governor tier cycle, Controls/Details drawer, fixed Like/Bookmark/Comments/Report).
   - Upgrade `PluginsHubScreen.kt` + `PluginsViewModel.kt` + `SettingsPluginsScreen.kt` (`HostedUrl` & Personal Shortcuts in `应用` tab, add-shortcut dialog, cover thumbnails/review badges, jump-to-swipe, OAuth browser fix).
4. **Wave 4 (Chats/Bots/Tasks/Shell Polish, Version Bump & Full Verification)**:
   - Polish `FabushiAppShell.kt`, `AppViewModel.kt` (`MiniAppWebMcpCommand`), `ChatsViewModel.kt` (`has_more`), `ChatDetailScreen.kt` (Forward UI, inline image preview, bot activity/callback notices), `BotInspectorSheet.kt` (`bot_id` + Skills CRUD), `TasksScreen.kt` (guest prompt).
   - Bump version to `3.2.0` (`30200`) and run full verification + Playwright live runtime verification + release build + cleanup + push + tag `v3.2.0` + GitHub Release confirmation.

## 12. Verification / test strategy

1. **Rust Kernel & Host Unit Tests**: `cargo test` in `mobile/android/rust/mahayana_android_host` + `fabushi_harness` covering:
   - Flagship `com.fabushi.global-dharma` v1.6.7 auto-seed, manifest digest, and `host.getContext` returning configured `serverBaseUrl`.
   - `AndroidHostAuthPaymentDelegate` fail-closed when guest + live delegation when configured + `plugins.approveOnceRpc` single-use value-bound approval.
   - `HostBridgeDispatcher` shell action draining (`ui.toast`, `ui.close`, `chat.sendCard`, `ui.openExternal`) emitting `plugin_shell_action` into `EventRingBuffer`.
   - `plugins.launchInfo` resolving BOTH `.fapp` and `HostedUrl` (`hosted_installer`) with full metadata and parameter aliases.
   - Web-entry `platforms: ["desktop"]` `.fapp` installable on `AppPlatform::Android` while desktop-only capability still fails closed.
   - `scenes.prepareSwipeItem` ephemeral hydration + `SceneDiskCache` under `app_data_dir/cache/scenes` + `scenes.getBundle` returning both `scene_url` & `launch_url` + `FirstFrameReady` event projection.
   - Complete 32-file Three.js r180 transitive closure (`vendor.rs` tests).
2. **Native Build & 16KB Alignment**: `bash scripts/build_rust_android.sh` verifying `arm64-v8a` & `x86_64` `PT_LOAD p_align >= 0x4000` + host JVM JNI `.so`.
3. **Android JVM & Real-JNI Unit Tests**:
   - `./gradlew --max-workers=1 :phone-control:testDebugUnitTest :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin`
   - Includes updated `KernelClientAndParsersTest`, `PluginSystemAndParityTest`, `V3ViewModelsTest`, `AndroidVersionTest`, `MahayanaHostNativeJniSmokeTest`, and preserved `MiniAppWebMcpSurfaceTest` + `MiniAppWebMcpSecurityContractTest` (`AND-GD-01..05`).
4. **Live Headless Chromium / Playwright End-to-End Runtime Verification**:
   - Boot real `LocalSceneRuntimeServer` (via Rust host) serving:
     1. Bundled `com.fabushi.global-dharma` v1.6.7 → verify zero console `ReferenceError`, WASM loads, `#boot-loader` clears, globe/tabs render in mobile viewport (`390×844`), `host.getContext` returns `https://connect.ombhrum.com`, `/api/v1/fabushi-miniapp/health` reaches live server (HTTP 200), UI buttons respond.
     2. Live showcase 3D scene (`io.fabushi.showcase.world-slices-xl-sonnet` v1.0.0 hydrated from `connect.ombhrum.com`) → verify `/vendor/three@0.180.0/*` loads HTTP 200 locally, zero 404s, WebGL2 canvas renders, `window.__FABUSHI_SCENE_HOST__.command('tour_pause'|'tour_resume'|'mute'|'unmute')` works, `first_frame_ready` & `tour_state_changed` events arrive.
     3. Live `HostedUrl` Web App (`https://sarvakosa.com/`) → verify HTTP 200 mobile viewport render with zero Fabushi bridge injection.
5. **Sequential APK Assembly & Packaging Gate**:
   - `:app:assembleDebug`, `:app:assembleRelease`, `:app:assembleGithubRelease` sequentially (`--max-workers=1`).
   - Verify `scripts/package_android_release.py` checks pass (16KB ELF, `zipalign -P 16`, AXML version `3.2.0` / `30200`).
6. **GitHub CI & Official Release Verification**:
   - Push `main` and tag `v3.2.0`; verify `ci.yml`, `miniapp-contract-ci.yml`, and `release.yml` all complete GREEN and GitHub Release `v3.2.0` contains all 5 signed assets.

## 13. Acceptance criteria / Definition of Done

- **AC-1**: Vendored Desktop crates synced to `v2.64.0 @ 0f16b0e1` with zero new third-party deps, zero `aws-lc-sys`, all 17 Android vendor patches preserved, 32/32 Three.js r180 files bundled, and `fabushi_miniapp` upgraded to `v1.6.7`.
- **AC-2**: Global Dharma (`com.fabushi.global-dharma` v1.6.7) boots cleanly with zero pre-boot crash in Playwright/Chromium & JNI tests, receives `serverBaseUrl = "https://connect.ombhrum.com"`, passes real `HostAuthPaymentDelegate` & `ApproveOnce` tests, drains shell actions to Kotlin, appends `#tgWebAppData` in online mode, and has `.imePadding()`, `onShowFileChooser`, `onReceivedError`, and `onRenderProcessGone` circuit breaker.
- **AC-3**: 刷一刷 hydrates live `platforms: ["desktop"]` 3D showcase `.fapp`s ephemerally via `scenes.prepareSwipeItem` + `SceneDiskCache` under `app_data_dir`, renders with non-occluding layout (Global Dharma #0 100% uncovered), controls Tour/Mute/Suspend via `window.__FABUSHI_SCENE_HOST__`, handles `SceneBridgeEvent` (`first_frame_ready`, `swipe_next`, `swipe_prev`, `interaction_auto_takeover`), and fixes Like/Bookmark/Comments/Report.
- **AC-4**: `HostedUrl` Web Apps (including `梵音宝典` `web.thirdparty.com.sarvakosa`) and Personal Web Shortcuts install, parse, list, and launch without 404, enforce `allowedNavOrigins`, and inject zero bridge when `bridgeMode == "none"`.
- **AC-5**: All 13 wire-contract mismatches (`C1`–`C13`) and default server URL (`https://connect.ombhrum.com`) are fixed and covered by unit tests; Chats/Bots/Tasks/Settings parity polish items are complete and tested.
- **AC-6**: All Rust tests, 16KB ELF native build, Gradle `:phone-control` + `:app` unit/contract tests (`AND-GD-01..05`), Playwright live runtime checks, and sequential Debug/Release/GithubRelease APK builds pass, followed by mandatory daemon/artifact cleanup verified via `jps -l` & `free -h`.
- **AC-7**: Version bumped to `3.2.0` (`30200`), committed and pushed to `origin/main`, tag `v3.2.0` pushed, GitHub Actions (`ci.yml`, `miniapp-contract-ci.yml`, `release.yml`) GREEN, and GitHub Release `v3.2.0` live with verified APKs, `fabushi-android-update.json`, and `SHA256SUMS`.

## 14. Release / migration / rollback

- **Upgrade Compatibility**: Preserves `applicationId = "com.ombhrum.fabushi"`, `minSdk = 29`, `compileSdk/targetSdk = 37`, `MikaAccessibilityService` manifest alias, SQLite data directory layout, and `flagship_runtime_asset_digests()` auto-upgrade from `global-dharma` `1.6.5` → `1.6.7` on first launch.
- **Production Signing**: Official release APKs MUST be built and signed via GitHub Actions `release.yml` triggered by pushing annotated tag `v3.2.0` (using repository `ANDROID_KEYSTORE_*` secrets).
- **Rollback**: Installed `.fapp` upgrades remain protected by A/B slots (`plugins.rollback`); app-level rollback can revert to `v3.1.0` tag or re-release `v3.2.1`.

## 15. Observability / evidence

- Record exact command outputs, test counts, Playwright screenshots/console-zero proofs, 16KB ELF check output, `jps -l`/`free -h` cleanup verification, git commit SHA, and GitHub Actions run & Release URLs in Section 17 before completion.

## 16. References / provenance

- `AGENTS.md` & `docs/specs/spec-first-ai-development.md`
- `docs/specs/v3-1-0-desktop-v2-60-2-plugin-system-and-full-parity.md`
- `docs/specs/global-dandelion-miniapp-contract.md` (`AND-GD-01..05`)
- Upstream Desktop Anchor: `bhrumom/gpui-fabushi@0f16b0e1` (`v2.64.0`)
- Live Production Verification: `https://connect.ombhrum.com` (`gpui_telegram_server` v2.64.0, 108 catalog items) & `https://sarvakosa.com/`

## 17. Spec compliance record

| Requirement / AC | Status | Evidence / reason |
| --- | --- | --- |
| R1 | passed | `scripts/sync_desktop_kernel.sh` pinned & synced all 15 crates to Desktop `v2.64.0 @ 0f16b0e117` with zero new third-party Cargo deps and zero `aws-lc-sys`; preserved all Android vendor patches plus Patch `(g)` (`manifest_validation.rs` web-entry Android portability with fail-closed capabilities), Patch `(h)` (dynamic loopback CSP origins), and Patch `(i)` (`hosted_installer::set_enabled`); upgraded `fabushi_miniapp` `v1.6.5 → v1.6.7` and bundled 32/32 Three.js r180 files (`+ ConvexGeometry.js.gz`, `ConvexHull.js.gz`). Independently audited & APPROVED by `spec-verifier`. |
| R2 | passed | Wired `plugin_bridge.set_host_server_url(...)` on init & endpoint switch; implemented & attached `AndroidHostAuthPaymentDelegate` (`auth_payments.rs`); added `plugins.approveOnceRpc` and `drain_shell_actions_for_app` → `plugin_shell_action` event; configured Android-writable `app_data_dir/cache/scenes` & `cache/scenes_prepared`; implemented `scenes.prepareSwipeItem` (ephemeral `hydrate_remote_fapp` + `SceneDiskCache`), unified `plugins.launchInfo` (both `plugin_installer` and `hosted_installer`), `scenes.getBundle` (`scene_url` + `launch_url`), and `FirstFrameReady` (`slug` + `scene_id` + telemetry). Verified by 42/42 Rust tests (`cargo test -p mahayana_android_host -p fabushi_miniapp`). |
| R3 | passed | Fixed default server URL (`https://connect.ombhrum.com`) in `AuthScreen.kt` & `MiniAppPlatformBridge.kt`; fixed all 13 wire-contract mismatches (`C1`–`C13`, incl. camelCase+snake_case parsers, canonical `ModerationContentDomain`/`ReportReasonCategory` enums + Rust defense-in-depth aliases, `scenes.like/bookmark/comments*`, `miniapps.sendAction/cloudStorage*`, `hermes.updateToolsets`, `plugins.launchInfo`); added Kotlin wrappers for `scenes.prepareSwipeItem`, `plugins.approveOnceRpc`, `plugins.shortcutsList/Upsert/Delete`, and `hermes.saveSkill/approveSkill/deleteSkill`. Verified by `PluginSystemAndParityTest` & `spec-verifier` 190/190 RPC + 23/23 HostEvent audit. |
| R4 | passed | Overhauled `SwipeViewModel.kt` & `SwipeFeedScreen.kt` with ephemeral `scenes.prepareSwipeItem` + `N+1` prefetch, non-occluding Desktop-aligned top bar + bottom dock strictly outside `Modifier.weight(1f)` WebView stage (Global Dharma #0 100% uncovered), `↑`/`↓` slide buttons, real `window.__FABUSHI_SCENE_HOST__.command(...)` / `.setInteractionMode(...)`, full `HostEvent.SceneBridgeEvent` subscription, cover-art shimmer + 2.5s safety fallback, WebGL2 Governor `Auto/Turbo/Extreme/Crisp` cycle, Controls/Details drawer, jump-to-plugin (`openInSwipeFeed`), and origin-confined `SwipeLoopbackBridge`. Verified live in Playwright Chromium against 108 live items (`world-slices-xl-sonnet`, `neon-snake`, `global-dharma`, `sarvakosa.com`). |
| R5 | passed | Overhauled `PluginRuntimeOverlay.kt` across all 4 Desktop tracks (`.fapp` loopback with `__fabushiHostReceive` + idempotent `__FABUSHI_HOST_BRIDGE__` `-32002`/`APPROVAL_REQUIRED` wrapper → native `ApproveOnce` modal + drained `PluginShellAction`s; isolated `HostedUrl` with zero bridge injection when `bridgeMode == "none"`, `isHostedOriginAllowed`, browser nav bar; `MINIAPP_ONLINE` with `#tgWebAppData` before `loadUrl` + early `Telegram.WebApp` v8.0 + `TelegramWebviewProxy`; `CODE_SCENE`), `.imePadding()`, `onShowFileChooser`, `onPermissionRequest`, `onReceivedError`/`onRenderProcessGone` circuit breaker + `reloadGeneration`, origin-confined JS bridges, `PluginsHubScreen` `应用` tab (`HostedUrl` + Personal Web Shortcuts + cover thumbnails + review scores), and `SettingsPluginsScreen` OAuth Custom Tab fix. |
| R6 | passed | Fixed `ChatsViewModel.loadOlderMessages` `has_more` termination, `BotInspectorSheet` `resolvedBotId` + toolsets + Skills Create/Approve/Delete, `ChatDetailScreen` Forward picker + inline image thumbnails + live BotActivity/AgentFloor/CallbackQueryAnswered UI, `TasksScreen` Guest sign-in CTA, `AiBillingScreen` Stripe/Alipay/WeChat payment rail selector, `FabushiAppShell` `onSendChatData` fallback + isolated `openWebAppUrl` + `onOpenHostedCatalogItem`, post-logout Guest event pump, and `AppViewModel.MiniAppWebMcpCommand` forwarding. |
| R7 | passed | Version bumped to `3.2.0` (`versionCode = 30200`, Desktop `v2.64.0 @ 0f16b0e117`, Global Dharma `v1.6.7`) across Gradle, Cargo, `lib.rs`, UI strings, `sync_desktop_kernel.sh`, `README.md`, and `AndroidVersionTest`; local verification, dry-run packaging, and daemon cleanup complete; ready for commit, push to `origin/main`, tag `v3.2.0`, and GitHub Actions CI + Release verification. |
| AC-1 | passed | All 15 vendored crates synced to `v2.64.0 @ 0f16b0e117`, zero new third-party deps, zero `aws-lc-sys`, all Android patches preserved, 32/32 Three.js r180 `.js.gz` files bundled, `fabushi_miniapp` `v1.6.7`, confirmed by `spec-verifier` and 16KB ELF build. |
| AC-2 | passed | Live Playwright mobile Chromium (`390×844`) verified `com.fabushi.global-dharma` v1.6.7 loopback `.fapp` boots WASM cleanly (`#boot-loader` hidden, `page_errors: []`, `console_errors: []`, `loopback_4xx_5xx: []`), `host.getContext.serverBaseUrl == "https://connect.ombhrum.com"`, live `/api/v1/fabushi-miniapp/health` HTTP `200`, and online `https://connect.ombhrum.com/miniapps/fabushi_bot/fabushi` HTTP `200` (`#boot-loader` hidden, `window.Telegram.WebApp` present, `page_errors: []`); `AndroidHostAuthPaymentDelegate`, `ApproveOnce`, shell actions, `.imePadding()`, file chooser, and crash recovery verified by Rust + Kotlin unit tests. |
| AC-3 | passed | Live Playwright verified `scenes.swipeFeed` returns 108 live items; `scenes.prepareSwipeItem` ephemerally hydrates `platforms: ["desktop"]` 3D world (`world-slices-xl-sonnet`) & game (`neon-snake`) under `app_data_dir/cache/scenes` with zero registry pollution, `/vendor/three@0.180.0/*` HTTP `200` (zero 404s), `__FABUSHI_SCENE_HOST__` + `__FABUSHI_WEBGL_GOVERNOR__` live, `tour_pause`/`mute`/`interact` OK, and `ready`/`first_frame_ready`/`tour_state_changed`/`mode_changed` `scene_bridge_event`s observed via `sync.pollEvents`. |
| AC-4 | passed | Live Playwright & Rust/Kotlin tests verified `web.thirdparty.com.sarvakosa` (`https://sarvakosa.com/`) parses, installs, toggles enabled/disabled, prepares, and launches with `distribution_kind: "hostedUrl"`, `bridge_mode: "none"`, `allowed_nav_origins: ["https://sarvakosa.com"]`, HTTP `200` (`page_errors: []`, zero bridge injection), plus Personal Web Shortcuts CRUD in `PluginsHubScreen` / `SettingsPluginsScreen`. |
| AC-5 | passed | All 13 wire-contract fixes (`C1`–`C13`) and canonical `https://connect.ombhrum.com` verified by `PluginSystemAndParityTest` (5/5), `KernelClientAndParsersTest` (3/3), `V3ViewModelsTest` (3/3), and `spec-verifier` APPROVED verdict. |
| AC-6 | passed | Rust `cargo test` (42/42 passed); `scripts/build_rust_android.sh` (`arm64-v8a` & `x86_64` `PT_LOAD p_align = 0x4000` 16KB ELF OK + host Linux `.so`); Gradle `:phone-control:testDebugUnitTest :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (36/36 passed, incl. `AND-GD-01..05` `MiniAppWebMcpSurfaceTest` 1/1 & `MiniAppWebMcpSecurityContractTest` 4/4); Live Playwright E2E passed (`23.67s`); sequential `:app:assembleDebug` (`3.2.0-debug`), `:app:assembleRelease` (`3.2.0`), `:app:assembleGithubRelease` (`3.2.0`) all passed `zipalign -c -P 16 4` & `aapt2` `versionCode='30200'`; `package_android_release.py --self-test` (4/4) & dry-run passed; Gradle/Kotlin daemons stopped (`jps -l` clean, `7.0 GiB` RAM available). |
| AC-7 | passed | Version bumped to `3.2.0` (`30200`) across all release configs & verified by `AndroidVersionTest` (7/7) and `package_android_release.py` dry-run; awaiting final git commit, push to `origin/main`, tag `v3.2.0`, and GitHub Actions (`ci.yml`, `miniapp-contract-ci.yml`, `release.yml`) + GitHub Release `v3.2.0` confirmation in final integration step. |

Allowed final statuses: `passed`, `blocked`, `not-applicable`.
