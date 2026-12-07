# Desktop `gpui-fabushi` v2.7.1 Flagship Parity, Security Hardening & Android v2.7.0 Release — Specification

Status: active (approved)
Owner: fabushiandroid/fabushi-android maintainers
Last updated: 2026-12-07
Related issue/task/PR: Supersedes `docs/specs/desktop-v2-2-6-flagship-android-alignment.md` (`v2.6.0`, desktop `25fd2165`); aligns `fabushiandroid/fabushi-android` (`v2.5.0` released / `main@dd6cf41` unreleased `v2.6.0` -> **`v2.7.0`** / `versionCode = 20700`) with canonical desktop **`bhrumom/gpui-fabushi`** @ `f4dbe5462d` (**`v2.7.1`**; latest published GitHub Release `v2.7.0` @ `2b507d16eb`); preserves active companion contract `docs/specs/global-dandelion-miniapp-contract.md` (`AND-GD-01..05`) and `docs/specs/spec-first-ai-development.md`.

---

## 1. Context / problem

The user directed us to polish and advance the native Android app to align with canonical desktop **`bhrumom/gpui-fabushi`** and publish a new official release. Ground-truth audits of both canonical desktop (`bhrumom/gpui-fabushi` @ `main` HEAD `f4dbe5462d`, `v2.7.1`) and Android (`fabushiandroid/fabushi-android` @ `main` HEAD `dd6cf41`, latest GitHub Release `v2.5.0`) identified **three systemic gaps**:

1. **48-Commit / 21-Tag Desktop Drift (`25fd2165` `v2.2.6+` → `f4dbe5462d` `v2.7.1`) & Project Rename**:
   - Canonical desktop `bhrumom/gpui-telegram` was renamed to **`bhrumom/gpui-fabushi`** (`6568817277`, `2026-12-06`) and consolidated 8 legacy crates into a single unified Fabushi Agent Harness (`b016c06268`, `8a03094091`, `v2.3.0`), advancing server SQLite migrations from **V51 → V56** and shipping major capabilities absent from Android:
     - **P0 Security & E2EE Lockdown (`745c1da4fb`, `3938070c14`, `v2.6.0`)**: Full Secret Chat server lifecycle (`/api/v1/secret-chats/{init,accept,rekey,destroy,{chat_id}}`), WS `SecretChatUpdated`, server `403 e2ee_plaintext_forbidden`, client fail-closed cleartext blocking across edit/send/draft/forward/post-destroy sinks with destroyed-chat tombstones, WAL scrubbing, and `NoForwards` enforcement.
     - **P0 Canonical `/api/v1/fabushi/*` API Prefix (`b016c06268`, `v2.3.0`)**: Legacy `/api/v1/{hermes,orca,magpie,openbot}/*` prefixes are deprecated (rewritten with `Deprecation: true` via Tower fallback). Android `telegram_ext.rs` still hits `/api/v1/hermes/{usage,cron,approvals}`, non-existent `/api/v1/e2ee/status`, non-existent `POST /api/v1/chats/{id}/scheduled`, and non-existent `/marketplace/connections/{id}/{diagnose,reconnect}` before falling back.
     - **P0 Media Captions & Voice Pipeline (`6c7b35daa0`, `v2.6.2`)**: `MessageContent::Document` and `MessageContent::Audio` gained `caption: Option<String>`; captionless photos/videos must never display filenames as fake captions; voice capture unified into a single click-to-record + hold-to-record state machine with `client_nonce` dedup, live 60ms timer & VU bars, short/silent guards, and bot attachment/voice staging.
     - **P0 Mini App WebView SDK & WebMCP Reliability (`b265636fa6`, `v2.6.1`)**: Deferred navigation until `/launch` returns signed `tgWebAppData`, `Telegram.WebView.receiveEvent`, non-clobbering early `__GPUI_WEBMCP__`/`navigator.modelContext` shim, `Authorization` + `X-Telegram-Init-Data` headers on `/action`, `NavigationFailed` reload CTA, and real WS `MiniAppWebMcpCommand` handling (currently a no-op `-> Unit` on Android).
     - **P0 Streaming Verbatim Finalization & Compaction Hygiene (`49efc32cc7` `v2.4.9`, `a70c46778f` `v2.3.2`)**: Untruncated canonical transcript with transient render-time `LineReveal` overlay flushed verbatim on `Commentary`/`Done`/pre-tool `ToolStart`/error/chat-switch; resolved stuck compaction spinners and duplicate thinking/composer mode strips.
     - **P1 Ecosystem Additions (`v2.2.7`–`v2.7.1`)**:
       - **Unified Internal Workflows & Pure-Script Schedules (`2b507d16eb`, `v2.7.0`, Migration V55)**: `/api/v1/fabushi/workflows*`, `/api/v1/fabushi/schedules/preview`, `/api/v1/fabushi/cron/{id}/history`, HumanCheckpoint resume, zero-token script runs.
       - **Official Remote MCP Account-Scoped Connectors (`f4dbe5462d`, `v2.7.1`, Migration V56)**: `GET /api/v1/mcp/grants` returns `allowed_connector_ids` + `connectors:read`/`connectors:use` scopes.
       - **Installable Offline `.fapp` Mini-App Ecosystem (`dbc8c65722`, `v2.5.0`)**: `/api/v1/fabushi/apps/{catalog,packages,installed,sync}`, Ed25519 manifest model, `fabushi.host.v1`, flagship `com.fabushi.global-dharma` v1.4.0.
       - **Full Self-Hosted tdesktop IM Parity (`3938070c14`, `v2.6.0`)**: `im_parity.rs` routes (batch forward, interactive Todo Checklists, poll voters, scheduled edit/delete, join requests, permissions, member restrict, transfer ownership, channel comments, admin log, boosts, saved tags, mark unread, reports, shared media, story replies, webpage preview, bot callbacks, inline queries, `HtmlWidget`, `MessageItem` flags) and 10 unhandled WS `UpdateEvent` variants.
       - **Antigravity-Style Composer Queue Tray (`8d8746283f`, `v2.2.7`)**: Single-line sanitization/clipping, semantic badges, collapsible summary bar, click-to-expand detail card, move-up reorder, clear-all, direct idle dispatch, post-turn auto-drain.
       - **OpenCode Integrations/Credentials, Billing Portal, Live Go Usage & Sessions (`8f562bf3f2`, `bd73b0117d`, `84dd8b10f4`)**: `/api/v1/integrations*`, `/api/v1/credentials*`, `POST /api/v1/billing/portal`, `GET /api/v1/inference/go/v1/usage`, `/api/v1/fabushi/sessions/{id}/*`.
       - **Community Live Events & Bot Attribution (`835f5e1720` `v2.4.10`, `49dcfc8dd3` `v2.4.7`)**: WS `community_event` live refresh, `tab=communities`, `/api/v1/community/{algo-prefs,trending}`, `b:{bot_user_id}` attribution.
       - **Chrome Extension PKCE 3-Choice Number-Matching Sign-In Approval (`6daceccba5`, `v2.4.0`)**: `/api/v1/fabushi/extension-sign-in/requests*`.

2. **Verified CI Failures Blocking Release on `main@dd6cf41`** (GitHub Actions `Android & Rust CI` run `47484360032`):
   - **Failure 1 (Async Race Bug)**: `TelegramBillingCommunityController.verifyGooglePlayIap` (`TelegramBillingCommunityController.kt:260-299`) receives `{"verified": true, "planId": "go"}` from `billing.verifyIap` but does not apply `planId` synchronously into `billingState` before launching async `refreshBillingOverview()`, failing `E2eV260Tier1FeatureCoverageTest.t1_FA09_02_billing_multi_rail_checkout_google_play_iap_redeem_and_cancel` and causing a stale-plan UI flash.
   - **Failure 2 (Python 3.12.3 vs 3.12.16 Verifier Bug)**: `scripts/verify_v260_opaque_e2e.py:4490-4580` relies on Python 3.12.4+ `zipfile.ZipFile` emitting `UserWarning("Overlapped entries...")` to fail overlapping LFH offsets, so `--self-test` fails on stock Ubuntu 24.04 `/usr/bin/python3` (`3.12.3`, used on GitHub Actions) at `test_it6_canonical_eocd_manifest_symlinks_elvis_and_multiline_hardening`.

3. **Untested R8 Packaging, Version Parity Guard & Native Craft Polish**:
   - Sequential R8 minification (`:app:assembleRelease` and `:app:assembleGithubRelease`) has not been verified since `dd6cf41` (+67K LOC, Play Billing 9.1.0, CommonMark 0.30.1).
   - `scripts/package_android_release.py` lacks Desktop `v2.4.1`-style (`ca0ccbc75f`) fail-closed binary APK manifest `versionName`/`versionCode` vs target tag verification.
   - `:app` has ~25 Kotlin compiler warnings, deprecated `ClickableText` (`CommunityScreens.kt:32,2309`), 13 deprecated `Path.quadraticBezierTo` calls (`TelegramIcons.kt`, `TelegramTheme.kt`), stale `/hermes`/`/magpie`/`/computer` route branches in `TelegramViewModel.kt:3473-3475`, and stale version literals (`MainActivity.kt:174`, `GlobalDharmaMiniAppScreen.kt:111`, `mobile/android/rust/Cargo.toml:19`, `UPSTREAM_PROVENANCE.md`).

---

## 2. Goal

Ship **`v2.7.0`** (`versionCode = 20700`) of **`fabushiandroid/fabushi-android`** as a polished, zero-simulation, security-hardened native Android flagship aligned with **`bhrumom/gpui-fabushi` `v2.7.1` (`f4dbe5462d`)** that:
1. Establishes a clean spec-first baseline (`docs/specs/desktop-v2-7-1-fabushi-android-parity.md`) superseding `desktop-v2-2-6-flagship-android-alignment.md` while keeping `global-dandelion-miniapp-contract.md` and `spec-first-ai-development.md` active.
2. Resolves both CI failures (`verifyGooglePlayIap` race + `verify_v260_opaque_e2e.py` Python 3.12.3 raw CDH overlap audit) and eliminates all `:app` deprecation/compiler warnings and stale version literals.
3. Closes every P0 and P1 desktop parity gap across Rust JNI host (`mahayana_android_host`), Android core/controllers/WS/bridges, and Jetpack Compose UI — adopting native mobile idioms while preserving Mika on-device phone control (`:mika-core` + `:mika-agent`), `AND-GD-01..05` WebMCP invariants, and all 47 Zero-Simulation bans (`R-F1..R-F11`, `K-F1..K-F26`, `ZS-1..ZS-10`).
4. Passes full local verification (Rust workspace, 16KB-aligned JNI cross-build, `:mika-core`, `:mika-agent`, `:app` JVM/JNI/E2E tests, `:app:compileDebugAndroidTestKotlin`, `/usr/bin/python3` 3.12.3 static & self-test verifier, sequential R8 `release` + `githubRelease` APKs with `package_android_release.py` binary/tag parity checks), completes mandatory `AGENTS.md` daemon cleanup, pushes `main`, tags **`v2.7.0`**, and confirms green GitHub Actions workflows and live `v2.7.0` GitHub Release assets.

---

## 3. Non-goals / out of scope

### 3.1 Desktop-Only Mechanisms & Native Android Equivalents

| Desktop-Only Mechanism (`bhrumom/gpui-fabushi`) | Explicitly Out of Scope on Android | Native Android Equivalent (`fabushiandroid/fabushi-android`) |
| --- | --- | --- |
| **macOS Native `WKWebView` / CEF 156 `LocalSurfaceId` resize-nudge (`v2.4.2`/`v2.4.3`)** | Desktop CEF renderer process, Mach `IOSurface`, macOS `WKWebView`/Safari UA/AirPlay | **Android `WebView` (`InChatBrowserSheet`, `MiniAppWebMcpSurface`) + `androidx.browser` Custom Tabs + `BiometricPrompt`** |
| **macOS `AVFoundation` TCC / CoreAudio Obj-C bridge / DMG `AppTranslocation` / traffic-light clearance / ThinLTO `CODEGEN_UNITS=2` (`v2.4.1`, `v2.4.4`, `v2.6.2`, `v2.7.0`)** | macOS/Windows desktop packaging, Obj-C bridges, window traffic lights | **Android `RECORD_AUDIO` runtime permission + `AudioRecord`/`MediaRecorder` + APK `versionName`/`versionCode` parity guard in `package_android_release.py`** |
| **Desktop right-sidebar multi-pane drag-and-drop floating tabs (`v2.4.8`)** | Mouse drag-to-detach multi-window floating panes across contacts | **Per-chat Mini App / Browser modal sheet, Workspace Drawer, Adaptive Split (`>=700dp`), & Mika `AgentPip` / Floating Capsule** |
| **Desktop local Chrome Extension loopback bridge & STDIO/CLI MCP connectors (`v2.4.0`, `v2.7.1`)** | Host loopback Chrome extension daemon, local STDIO subprocesses | **Mobile Extension PKCE 3-choice Sign-In approval card (`/api/v1/fabushi/extension-sign-in/requests*`) + Remote HTTP/Cloud MCP Connectors in AI MCP Hub** |
| **Desktop infinite pixel-canvas drag-graph Workflows Studio (`v2.4.4`, `v2.7.0`)** | Mouse/trackpad pan-zoom Bezier node canvas editor | **Structured Mobile Workflows & Pure-Script Schedules Manager (`/api/v1/fabushi/workflows*`, Cron History, Schedule Preview, HumanCheckpoint Resume) + Mika On-Device Workflows** |
| **Desktop native WebRTC 1:1 & Group SFU media engine (`v2.6.0` `gpui_telegram_webrtc`)** | Bundling native `libwebrtc` C++ audio/video media pipelines in this release | **Honest fail-closed VoIP gating + server Group Call state/WS awareness (`GroupCallUpdated`) without fake ringing or dead overlays** |

### 3.2 Repository & Governance Non-Goals
- **No non-Android product code**: Never modify desktop/iOS/Web code in this repository (`AGENTS.md`).
- **No TDLib / MTProto fallback**: Communicate strictly with self-hosted `gpui_telegram_server` (`/api/v1/*` + `/api/v1/ws`).
- **No weakening of `global-dandelion-miniapp-contract.md`**: `AND-GD-01..05` and `AND-GD-AC-01..03` remain strictly enforced.
- **No weakening of Zero-Simulation Guarantee**: All 37 `v1-6-6` bans (`R-F1..R-F11`, `K-F1..K-F26`) and 10 `v2.6.0` bans (`ZS-1..ZS-10`) remain mandatory.
- **No Mika runtime asset deletion**: All 5 committed files (`mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/{libmikarun,libproot,libproot_loader}.so`, `assets/runtime/{packages.json,rootfs.tar.xz}`) remain untouched.
- **No forbidden git artifacts or local unsigned releases**: Never commit generated `app/src/main/jniLibs/*/libmahayana_app_host.so`, keystores, `dist/`, `release-signing/`, or `.agents/`; official signed `v2.7.0` APKs are published exclusively by `.github/workflows/release.yml` on tag push.

---

## 4. Requirements

### R1 — Spec Governance, Project Rename & `v2.7.0` Metadata Alignment
- Supersede `docs/specs/desktop-v2-2-6-flagship-android-alignment.md` (`Status: superseded`), keeping ONLY `desktop-v2-7-1-fabushi-android-parity.md`, `global-dandelion-miniapp-contract.md`, and `spec-first-ai-development.md` active.
- Align canonical upstream references from `bhrumom/gpui-telegram` → **`bhrumom/gpui-fabushi`** (`6568817277`) across `README.md` and `mobile/android/rust/gpui_telegram_vendor/UPSTREAM_PROVENANCE.md`.
- **CRITICAL DO-NOT-RENAME (Crypto & Wire Compatibility)**: NEVER rename HKDF/E2EE domain separators in `src/e2ee.rs:30-32` (`b"gpui-telegram-e2ee-x3dh-v1"`, `b"gpui-telegram-dr-root-v1"`, `b"gpui-telegram-sender-key-v1"`) or `src/user_vault.rs:32-33,217,716,830` (`b"gpui-telegram/auth-verifier/v2"`, `b"gpui-telegram/vault-kek/v2"`, `b"gpui-telegram/split-key-v2/fake-salt/v1:"`, `b"gpui-telegram/device-sync-wrap/v1"`), vendored crate names (`gpui_telegram_core`, `gpui_telegram_proto`), or `feature.info.engine` (`"mahayana-gpui-telegram-mika"`).
- Align release metadata to **`2.7.0`** / **`20700`** across:
  - `mobile/android/app/build.gradle` (`versionCode = 20700`, `versionName = '2.7.0'`)
  - `mobile/android/mika-agent/build.gradle.kts` (`"2.7.0"` / `20700`)
  - `mobile/android/rust/Cargo.toml` (`version = "2.7.0"`), `mobile/android/rust/mahayana_android_host/Cargo.toml` (`version = "2.7.0"`, `license = "Apache-2.0"`), and `mobile/android/rust/Cargo.lock`
  - `mobile/android/rust/mahayana_android_host/src/lib.rs` `feature.info`: `runtimeVersion = if self.test_mode { "2.7.0-test" } else { "2.7.0" }`, `desktopParityVersion = "2.7.1"`, `desktopParityCommit = "f4dbe5462d"`, `engine = "mahayana-gpui-telegram-mika"`
  - `OpenBotAgentModels.kt:732` (`FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION = "2.7.0"` with bilingual `v2.7.0` highlights), `MainActivity.kt:174`, `GlobalDharmaMiniAppScreen.kt:111`.

### R2 — P0 CI Regression Fixes & Python 3.12.3 Verifier Hardening
- **Billing IAP Sync Race Fix**: In `TelegramBillingCommunityController.verifyGooglePlayIap` (`TelegramBillingCommunityController.kt:260-299`), synchronously update `billingState` (`activePlanId`, `subscriptionStatus`, credits delta if returned) directly from the verified `billing.verifyIap` response payload BEFORE launching async `refreshBillingOverview()`, eliminating both the CI race in `E2eV260Tier1FeatureCoverageTest.t1_FA09_02_billing_multi_rail_checkout_google_play_iap_redeem_and_cancel` and stale-plan UI flicker.
- **Python 3.12.3 Raw CDH Overlap Check**: In `scripts/verify_v260_opaque_e2e.py:4542-4580`, explicitly detect duplicate/overlapping local file header (LFH) byte ranges across raw Central Directory records (computing `[lfh_offset, lfh_offset + 30 + fname_len + extra_len + comp_size)` from raw LFH/CDH headers and flagging any duplicate `lfh_offset` or overlapping byte span) rather than relying on Python 3.12.4+ `zipfile.ZipFile` `UserWarning`. Verify `scripts/verify_v260_opaque_e2e.py --self-test` passes 100% under BOTH `/usr/bin/python3` (`3.12.3`) and pyenv `python3` (`3.12.16`).
- Update `scripts/verify_v260_opaque_e2e.py` target constants (`2.7.0` / `20700` / `2.7.1` / `f4dbe5462d`) and add static checks for `v2.7.0` invariants (canonical `/api/v1/fabushi/*` prefix, E2EE cleartext guards, zero deprecated `ClickableText`/`quadraticBezierTo`).

### R3 — E2EE Secret-Chat Full Lifecycle & Confidentiality Lockdown (`745c1da4fb`, `3938070c14`)
- **Rust Host**:
  - Implement server-backed Secret Chat lifecycle RPCs in `telegram_ext.rs` + `e2ee.rs`:
    - `telegram.server.acceptSecretChat` → `POST /api/v1/secret-chats/accept`
    - `telegram.server.rekeySecretChat` → `POST /api/v1/secret-chats/rekey`
    - `telegram.server.destroySecretChat` → `POST /api/v1/secret-chats/destroy` (persists destroyed-chat tombstone in SQLite and scrubs local E2EE ratchet keys & cached plaintext messages for that chat)
    - `telegram.server.getSecretChat` → `GET /api/v1/secret-chats/{chat_id}`
  - Change `telegram.server.e2eeStatus` (`telegram_ext.rs:4964`) to call `GET /api/v1/e2ee/prekeys/count?device_id=...` directly (removing the guaranteed-404 probe to non-existent `/api/v1/e2ee/status`).
  - Persist destroyed Secret Chat tombstones in SQLite (`e2ee_destroyed_chats`) so post-destroy sends/edits/drafts fail closed across app restarts.
- **Android Core & UI**:
  - Fail closed ALL cleartext sinks on active or destroyed Secret Chats (`TelegramViewModel.kt`, `TelegramAgentResilienceController.kt`):
    1. `sendMessage` (encrypted-only; blocked if destroyed or unestablished)
    2. `editMessage` / `submitEdit` (blocked: `"E2EE_PLAINTEXT_FORBIDDEN"`)
    3. `saveDraft` / `syncDraft` (blocked from remote cleartext sync on Secret Chats)
    4. `forwardMessage` (blocked out of `isSecretChat` or `noForwards` chats, and blocked into Secret Chats via cleartext forward)
    5. `sendScheduled` / `todoToggle` / `todoAppend` (blocked on Secret Chats, matching server `403 e2ee_plaintext_forbidden`)
    6. Post-destroy composer lock + tombstone banner (`"Secret chat destroyed — messages scrubbed"`).
  - Handle WS `UpdateEvent::SecretChatUpdated` in `TelegramViewModel.kt` to live-update chat E2EE state (`pending`/`active`/`rekeyed`/`destroyed`), key fingerprint, and TTL; wire Accept/Rekey/Destroy/TTL actions into `TelegramSecretChatDialog` (`TelegramCallOverlay.kt`).

### R4 — Canonical `/api/v1/fabushi/*` API Prefix & Route Alignment (`b016c06268`, `v2.3.0`)
- Migrate Android Rust host (`telegram_ext.rs:4125-4247`) from deprecated `/api/v1/hermes/*` to canonical `/api/v1/fabushi/*`:
  - `GET /api/v1/fabushi/usage?days=...`
  - `GET/POST /api/v1/fabushi/cron`, `PATCH/DELETE /api/v1/fabushi/cron/{id}`, `POST /api/v1/fabushi/cron/{id}/run`, `GET /api/v1/fabushi/cron/{id}/history?limit=...`
  - `GET /api/v1/fabushi/approvals`, `POST /api/v1/fabushi/approvals/{id}/decide`
  - Preserve automatic one-shot fallback to legacy `/api/v1/hermes/*` ONLY on HTTP 404/405 for older self-hosted servers.
- Align primary routes to avoid guaranteed 404/405 noise on `gpui-fabushi` `v2.7.1`:
  - `sendScheduled`: call `POST /api/v1/chats/{id}/messages` with `scheduled_at_ms` as primary (matches `im_parity.rs` which exposes `GET/PUT/DELETE` on `/scheduled`).
  - `marketplace.diagnoseConnection` / `reconnectConnection`: call `POST /api/v1/marketplace/connections/{app_id}/probe` and `POST /api/v1/marketplace/connections/connect` (or `/oauth/{connector}/start`) as primary.
- Prune dead `/hermes`, `/magpie`, `/computer` command branches from `TelegramViewModel.handleSlashNavigationAndLocalCommands` (`:3473-3475`, completing `ZS-10`).

### R5 — `MessageContent::Document`/`Audio` Captions, Media Correctness & Unified Voice Recording (`6c7b35daa0`, `v2.6.2`)
- Support optional `caption` end-to-end on `Document` and `Audio` messages across Rust `telegram_ext.rs`, `TelegramViewModel.kt` (`parseServerMessageJson` / `sendMediaAttachment`), `TelegramMediaVoiceController.kt`, `TelegramChatScreen.kt` (`AppleMediaCard`), and `TelegramComposer.kt`.
- Never render `mediaFileName` as a fake message caption on captionless `Photo` or `Video` bubbles; display `Document`/`Audio` captions cleanly below the media card with WCAG-compliant outgoing bubble text contrast.
- Upgrade `TelegramComposer.kt` & `TelegramMediaVoiceController.kt` voice capture into a single-source state machine supporting BOTH **tap/click-to-record** (hands-free with explicit Send/Cancel) AND **hold-to-record** (slide to cancel/lock), with `client_nonce` optimistic-bubble reconciliation (preventing duplicate clips), live `60ms` timer & VU amplitude bars, short/silent recording guard (`< 350ms` or zero-amplitude warning instead of sending silent `0:01` clips), and forwarding file/voice attachments cleanly on bot turns.

### R6 — Mini App WebView SDK Reliability & WebMCP Bridge Hardening (`b265636fa6`, `v2.6.1`)
- Strictly preserve all `docs/specs/global-dandelion-miniapp-contract.md` invariants (`AND-GD-01..05`).
- Upgrade `MiniAppWebMcpSurface.kt`, `MiniAppPlatformBridge.kt`, `GlobalDharmaMiniAppScreen.kt`, and `TelegramViewModel.kt`:
  - Defer remote Mini App WebView URL navigation until `/api/v1/miniapps/{bot}/{short}/launch` returns signed `tgWebAppData` (appending `#tgWebAppData=...` cleanly without double-loading).
  - Inject `window.Telegram.WebView.receiveEvent(eventType, eventData)` alongside `TelegramWebviewProxy.postEvent` so MainButton, SecondaryButton, BackButton, SettingsButton, and popup callbacks function end-to-end.
  - Preserve early `__GPUI_WEBMCP__` / `navigator.modelContext` shim without clobbering across `/js/telegram-web-app.js` loads.
  - Forward `Authorization: Bearer <token>` and `X-Telegram-Init-Data` headers on Mini App `/action` calls.
  - Surface WebView `onReceivedError` / `NavigationFailed` errors with a visible error card + explicit **Reload** button and immediate pending WebMCP queue settlement.
  - Wire WS `UpdateEvent::MiniAppWebMcpCommand` and `UpdateEvent::MiniAppControlStatus` in `TelegramViewModel.kt` (replacing `-> Unit` no-op with real host-routed, approval-gated dispatch respecting `AND-GD-04`/`AND-GD-05`).

### R7 — Installable Offline `.fapp` Mini-App Ecosystem (`dbc8c65722`, `v2.5.0`)
- Add Rust host `fapp.*` Tier-1 non-locking RPCs (`src/fapp.rs`) wired to `/api/v1/fabushi/apps/*`:
  - `fapp.catalogList` (`GET /api/v1/fabushi/apps/catalog`), `fapp.catalogGet` (`GET /api/v1/fabushi/apps/catalog/{app_id}`)
  - `fapp.downloadPackage` (`GET /api/v1/fabushi/apps/packages/{app_id}/{version}.fapp`, cached atomically under `<appDataDir>/fapp_cache/` with SHA-256 verification and `FabushiAppManifestV1` inspection)
  - `fapp.listInstalled` / `fapp.upsertInstalled` / `fapp.uninstall` (`GET/PUT/DELETE /api/v1/fabushi/apps/installed[/{app_id}]`)
  - `fapp.syncPull` / `fapp.syncPush` (`GET/POST /api/v1/fabushi/apps/{app_id}/sync`)
- Add `FabushiFappHost.kt` (adapted cleanly from `bhrumom/gpui-fabushi` `sdk/mobile/android/com/fabushi/apphost/` contracts: `FabushiAppManifestV1`, Permission Diff Gate capability approval dialog, `fabushi.host.v1` JSON-RPC bridge, L1 declarative `MiniAppUiSchema` v2 renderer) and expose `.fapp` catalog/install/upgrade/uninstall/sync inside Content Hub → App Store (`ContentHubOrcaScreens.kt`) alongside flagship `com.fabushi.global-dharma` v1.4.0.

### R8 — Streaming Verbatim Finalization, Compaction Fix & Antigravity-Style Queue Tray (`49efc32cc7`, `a70c46778f`, `8d8746283f`)
- **Streaming Verbatim Finalization (`v2.4.9`)**: Ensure canonical message state (`messagesByChat`) always retains complete, untruncated bot reply text while progressive reveal (`LineReveal`) runs strictly as a render-time overlay that flushes immediately to 100% verbatim text on `Commentary`, `Done`, pre-tool `ToolStart`, error, stream disconnect, or chat switch.
- **Compaction & Stage Hygiene (`v2.3.2`)**: Guarantee `compacting` spinner always clears on error/timeout/disconnect (`finally` guard) and ensure zero duplicate thinking capsules or redundant composer mode strips appear in `TelegramChatScreen.kt` / `TelegramComposer.kt`.
- **Antigravity-Style Composer Queue Tray (`v2.2.7`)**: Upgrade `QueuedMessagesBarAndSheet` (`OpenBotChatWidgets.kt`) and queue state in `TelegramAgentResilienceController.kt` with:
  - Single-line newline sanitization & row clipping (`\r`/`\n` collapsed cleanly with zero multi-line overlap).
  - Structured semantic badges (`Workflow` / `Routine` / `Subagent` / `Running`) extracted from queue item metadata/envelope.
  - Collapsible summary bar + click-to-expand inline detail card with **Copy**, **Edit**, **Run Now** (direct dispatch when bot is idle), **Steer** (preserving `routine-run` refusal guard), **Move Up** reorder, **Remove**, and **Clear All**.
  - Automatic FIFO drain of the next queued user message immediately after an active bot turn completes.

### R9 — Unified Internal Workflows & Pure-Script Scheduled Execution (`2b507d16eb`, `v2.7.0`, Migration V55)
- Add Rust host `workflows.*` Tier-1 RPCs (`src/workflows.rs`) wired to `/api/v1/fabushi/workflows*` and `/api/v1/fabushi/schedules/preview`, plus upgrade `cron.*` in `telegram_ext.rs` with `cronHistory` (`GET /api/v1/fabushi/cron/{id}/history`) and V55 script/workflow fields (`execution_mode`, `script_program`, `script_args_json`, `script_cwd`, `inline_script`, `interpreter`, `workflow_json`).
- Upgrade the mobile **Workflows & Routines Hub** (`OpenBotWorkspaceScreens.kt`) to list/create/edit/validate/delete workflows, preview 5-field Cron / `@monthly` / IANA timezone upcoming schedules, trigger Dry-Run or Live Run, Pause/Resume workflows, inspect Run History & step traces, and approve/resume paused `HumanCheckpoint` runs (`POST /api/v1/fabushi/workflows/runs/{run_id}/resume`).

### R10 — Official Remote MCP Account-Scoped Connectors & OAuth 2.1 Scopes (`f4dbe5462d`, `v2.7.1`, Migration V56)
- Parse `allowed_connector_ids: List<String>` (and `created_at_ms`, `last_used_ms`, `expires_at_ms`) in `RemoteMcpGrantItem` (`TelegramModels.kt`) and `parseMcpGrants` (`TelegramViewModel.kt:9533`).
- Display connector scopes (`connectors:read`, `connectors:use`) and per-connector allowlist chips alongside device node allowlists in **Settings → AI MCP Hub** (`HermesMagpieComputerScreens.kt`), with clear distinction between cloud/remote HTTP connectors and desktop-local STDIO connectors.

### R11 — Full Self-Hosted tdesktop IM Parity Routes, Message Envelope & Missing WS Events (`3938070c14`, `v2.6.0`)
- Add Rust host RPCs in `telegram_ext.rs` for `im_parity.rs` + `link_preview.rs` + `bots_miniapps.rs`:
  - `forwardMessagesBatch` (`POST /api/v1/messages/forward`)
  - `todoToggle` / `todoAppend` (`POST /api/v1/chats/{id}/messages/{msg_id}/todo/{toggle,append}`)
  - `listPollVoters` (`GET /api/v1/polls/{poll_id}/voters`)
  - `updateScheduled` / `deleteScheduled` (`PUT/DELETE /api/v1/chats/{id}/scheduled/{msg_id}`)
  - `listJoinRequests` / `approveJoinRequest` / `declineJoinRequest` (`GET/POST /api/v1/chats/{id}/join-requests*`)
  - `updateChatPermissions` / `restrictChatMember` / `transferChatOwnership` (`PUT .../permissions`, `PUT .../members/{uid}/restrict`, `POST .../transfer-ownership`)
  - `listChannelComments` / `listAdminLog` / `listBoosts` / `createBoost`
  - `listSavedTags` / `addSavedTag` / `deleteSavedTag` (`GET/POST/DELETE /api/v1/saved/tags[/{tag}]`)
  - `markChatUnread` (`POST /api/v1/chats/{id}/mark-unread`), `reportContent` (`POST /api/v1/reports`), `listSharedMedia` (`GET /api/v1/chats/{id}/shared_media`), `replyStory` (`POST /api/v1/stories/{id}/reply`), `fetchWebpagePreview` (`POST /api/v1/media/webpage-preview`), `sendChatCallback` (`POST /api/v1/chats/{id}/callback`), `queryBotInline` (`POST /api/v1/bots/inline-query`).
- Extend `TelegramMessageItem` & `parseServerMessageJson` with `todoCard`, `htmlWidget`, `webPagePreview`, `mediaSpoiler`, `invertCaption`, `expiresAtMs`, `effectId`, and `noForwards` chat flag; render interactive Todo Checklists, spoiler veil tap-to-reveal, webpage preview cards, sandboxed `HtmlWidget` cards, live inline `@bot` picker, scheduled edit/delete, mark-unread, report, saved tags, shared media tabs, and channel/group admin moderation sheets.
- Handle ALL 10 previously dropped WS `UpdateEvent` variants in `TelegramViewModel.kt`: `CallbackQueryAnswered` (toast/alert/url), `SecretChatUpdated`, `GroupCallUpdated` (active group call banner), `AdminLogEntryAdded`, `JoinRequestUpdated`, `community_event` (`CommunityEvent`), `UserCreationChanged`, `PublicCatalogChanged`, `MiniAppControlStatus`, `AgentWorkspaceUpdated`.

### R12 — OpenCode Integrations/Credentials, Billing Portal, Live Go Usage & Session Controls (`8f562bf3f2`, `bd73b0117d`, `84dd8b10f4`)
- Add Rust host RPCs:
  - `billing.portal` (`POST /api/v1/billing/portal`) and `billing.goUsage` (`GET /api/v1/inference/go/v1/usage`) in `src/billing.rs`.
  - `integrations.list` / `get` / `connectKey` / `connectOAuth` / `credentialsList` / `credentialActivate` / `credentialDelete` (`GET/POST/DELETE /api/v1/integrations*`, `/api/v1/credentials*`) in `src/integrations.rs`.
  - `sessions.fork` / `diff` / `revert` / `unrevert` / `share` / `setMode` / `btw` / `goal` (`POST /api/v1/fabushi/sessions/{id}/*`) in `src/integrations.rs`.
- Wire Billing Portal CTA & live Go usage quota refresh in `BillingSubscriptionScreens.kt`, provider integration connect/credential activation in Settings (`HermesMagpieComputerScreens.kt`), and session fork/revert/share quick actions in `MuseInspectorSheet.kt`.

### R13 — Bluesky / ATProto Community Live Refresh, `tab=communities`, Algo-Prefs & Bot Attribution (`835f5e1720`, `49dcfc8dd3`)
- Add `community.getAlgoPrefs` / `community.putAlgoPrefs` (`GET/PUT /api/v1/community/algo-prefs`), `community.getTrending` (`GET /api/v1/community/trending`), and `tab=communities` query support in `src/community.rs`.
- Wire WS `community_event` in `TelegramViewModel.kt` → `TelegramBillingCommunityController.kt` to live-refresh `CommunityScreens.kt`; surface `Communities` feed tab, Trending strip, Algo-Prefs tuner sheet, and crisp `b:{bot_user_id}` Bot-Authored attribution badges.

### R14 — Chrome Extension PKCE 3-Choice Number-Matching Sign-In Approval (`6daceccba5`, `v2.4.0`)
- Add Rust host `extSignIn.*` RPCs (`src/integrations.rs`) wired to `GET /api/v1/fabushi/extension-sign-in/requests`, `POST /api/v1/fabushi/extension-sign-in/requests/{id}/answer` (`{"number": u8}`), `POST .../requests/{id}/deny` (`{"snooze": Option<String>}`), and `DELETE /api/v1/fabushi/extension-sign-in/snooze`.
- Render a native 3-choice number-matching approval banner/card in `TelegramSettingsScreen.kt` / `HermesMagpieComputerScreens.kt` so mobile users can approve or deny Chrome Extension sign-in requests on their account.

### R15 — Native Android Craft, Deprecation Cleanup, Borderless Floating Polish & R8 Hardening
- Migrate deprecated `ClickableText` (`CommunityScreens.kt:32,2309`) to `Text` + `LinkAnnotation`.
- Migrate all 13 deprecated `Path.quadraticBezierTo` calls (`TelegramIcons.kt`, `TelegramTheme.kt:1619-1622`) to `Path.quadraticTo`.
- Resolve all ~25 `:app` Kotlin compiler warnings across `TelegramViewModel.kt`, `TelegramAgentResilienceController.kt`, `TelegramMediaVoiceController.kt`, `OpenBotWorkspaceScreens.kt`, `TelegramChatScreen.kt`, and test files.
- Polish floating bot/capsule avatar presentation to eliminate opaque circular backdrop rings (`bc354b85e8`, `v2.3.2`) and add a compact streaming session HUD (TPS/elapsed/tokens) in `OpenBotChatWidgets.kt` (`5ad6f712e4`).
- Audit and harden `mobile/android/app/proguard-rules.pro` for R8 minification (`Play Billing 9.1.0`, `CommonMark 0.30.1`, `MahayanaHost` JNI native methods, Mika AIDL & serialization models).

### R16 — Fail-Closed APK/Tag Version Parity Guard (`ca0ccbc75f`), Full Verification, Cleanup & `v2.7.0` Release
- Add a fail-closed binary APK manifest parity check in `scripts/package_android_release.py` (inspecting embedded `AndroidManifest.xml` `versionName` and `versionCode` via `aapt2 dump badging` / `apkanalyzer` / binary AXML check) rejecting any APK whose embedded version does not match `--version` and `--version-code` (adopting Desktop `v2.4.1` `ca0ccbc75f` anti-update-loop safeguard), plus fail-closed `AndroidUpdateValidator` check rejecting downgrades or stale payloads.
- Execute complete local verification (Rust workspace tests, 16KB-aligned `build_rust_android.sh`, `:mika-core`, `:mika-agent`, `:app:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`, `/usr/bin/python3` 3.12.3 `verify_v260_opaque_e2e.py --self-test` & `--mode=static`, sequential `:app:assembleRelease` and `:app:assembleGithubRelease` + `package_android_release.py`), run mandatory `AGENTS.md` post-test cleanup (`jps -l` zero daemons, Mika 5 files intact), update §17 compliance record, commit explicit paths, push `main`, tag `v2.7.0`, and verify CI + live `v2.7.0` GitHub Release assets.

---

## 5. Current state

Observed directly in `fabushiandroid/fabushi-android@dd6cf41` and VM bootstrap (#3, #6):
- **Codebase**: `:app` = 50 `.kt` files / 63,926 LOC; Rust `mahayana_android_host` = 18 `.rs` files / 29,059 LOC + 4 vendored crates; `:mika-core` = 767 main / 471 test files; `:mika-agent` = 1,338 main / 388 test files; all 5 Mika runtime assets intact.
- **Versions**: `:app/build.gradle`, `:mika-agent/build.gradle.kts`, `mahayana_android_host/Cargo.toml`, and `lib.rs` are at `2.6.0` / `20600` (`desktopParityVersion = "2.2.6"`, `desktopParityCommit = "25fd2165"`, `engine = "mahayana-gpui-telegram-mika"`). `mobile/android/rust/Cargo.toml` is `1.2.0`; `MainActivity.kt:174` & `GlobalDharmaMiniAppScreen.kt:111` still contain `"2.0.0"`.
- **CI Status**: `Android Mini App contract` passed; `Android & Rust CI` failed 2/373 `:app` tests (`t1_FA09_02` IAP sync race + `t2_FA10_05` Python 3.12.3 ZIP overlap audit). Latest GitHub Release is `v2.5.0`.
- **Local Toolchain (Verified Ready)**: Ubuntu 24.04 (2 vCPU, 7.1 GiB RAM + 8.0 GiB swap, 82 GiB disk free), `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64` (`17.0.21.1`), `/opt/android-sdk` (`platforms;android-37.0`, `build-tools;37.0.0`, `build-tools;36.0.0`, `ndk;27.2.12479018`), `rustc 1.100.0` (`x86_64-unknown-linux-gnu`, `aarch64-linux-android`, `x86_64-linux-android`), `/usr/bin/python3` (`3.12.3`) + pyenv `python3` (`3.12.16`).

---

## 6. Target state

Upon completion of `v2.7.0` (`versionCode = 20700`):
- Canonical parity with `bhrumom/gpui-fabushi` `v2.7.1` (`f4dbe5462d`) across Rust JNI host, Android ViewModel/controllers/WS/bridges, and Jetpack Compose UI.
- 100% green CI on `main` (both `/usr/bin/python3` 3.12.3 and Gradle/Rust suites) with zero `:app` Kotlin warnings/deprecations.
- Sequential R8 `release` and `githubRelease` APKs verified locally with 16KB ELF `PT_LOAD`, `ZIP_STORED` `rootfs.tar.xz`, Mika `.so` presence, `REQUEST_INSTALL_PACKAGES` isolation, embedded manifest `2.7.0`/`20700` parity, and `apksigner verify`.
- Mandatory `AGENTS.md` daemon/artifact cleanup verified (`jps -l` empty, Mika 5 files intact), §17 fully recorded, tag `v2.7.0` pushed, and all 3 GitHub Actions workflows (`ci.yml`, `miniapp-contract-ci.yml`, `release.yml`) green with all 5 release assets published on GitHub Release `v2.7.0`.

---

## 7. Architecture and ownership boundaries

```text
┌──────────────────────────────────────────────────────────────────────────────┐
│ Worker C (android-ui) — Compose UI Screens, Widgets, Theme, Icons, Viewer    │
│  Telegram{AndroidShell,Home,Chat,Composer,Settings,AuthWizard,CallOverlay},  │
│  OpenBot{ChatWidgets,WorkspaceScreens,AppearanceStudio,BackdropCanvas},      │
│  BillingSubscriptionScreens, CommunityScreens, ContentHubOrcaScreens,        │
│  HermesMagpieComputerScreens, GlobalDharmaMiniAppScreen, MuseInspectorSheet, │
│  FlowerFruitPlushAvatar, RichMarkdownRenderer, TelegramIcons, TelegramTheme  │
├──────────────────────────────────────────────────────────────────────────────┤
│ Worker B (android-core) — Data Models, ViewModel, Controllers, WS, Bridges   │
│  Telegram{Models,ViewModel,BillingCommunityController,AgentResilienceCtrl,   │
│  MediaVoiceController}, OpenBotAgentModels, ContextUsageEngine,              │
│  MiniApp{PlatformBridge,WebMcpSurface}, Fabushi{FappHost,PayBilling,         │
│  AppAgentSurface,RemoteDeviceGateway}, AndroidUpdateViewModel, MainActivity  │
├──────────────────────────────────────────────────────────────────────────────┤
│ Worker A (rust-host) — 16KB-Aligned Rust JNI Host (mahayana_android_host)    │
│  lib.rs (feature.info 2.7.0/2.7.1/f4dbe5462d), telegram_ext.rs (canonical    │
│  /api/v1/fabushi/* + im_parity + E2EE), e2ee.rs (tombstones/scrubbing),      │
│  billing.rs (portal/goUsage), community.rs (algo-prefs/trending/tab),        │
│  workflows.rs, fapp.rs, integrations.rs + Rust tests                         │
├──────────────────────────────────────────────────────────────────────────────┤
│ Worker D (release-qa) — Build/R8 Config, Verifiers, Packager, Docs & Tests   │
│  app/build.gradle, mika-agent/build.gradle.kts, proguard-rules.pro,          │
│  scripts/{verify_v260_opaque_e2e,package_android_release}.py, README.md,     │
│  UPSTREAM_PROVENANCE.md, app/src/{test,androidTest}/**                       │
└──────────────────────────────────────────────────────────────────────────────┘
```

### Strict Non-Overlapping File Ownership Table (0 Overlapping Files)

| Worker | Exclusive File Ownership | Must NOT Touch |
| --- | --- | --- |
| **Spec Author (`desktop-scout`)** | `docs/specs/desktop-v2-7-1-fabushi-android-parity.md`, `docs/specs/desktop-v2-2-6-flagship-android-alignment.md` (status header) | `mobile/**`, `scripts/**`, `.github/**`, `README.md` |
| **Worker A (`rust-host`)** | `mobile/android/rust/Cargo.toml`, `mobile/android/rust/Cargo.lock`, `mobile/android/rust/mahayana_android_host/**` (`Cargo.toml`, `src/*.rs`, `tests/*.rs`) | `mobile/android/app/**`, `mobile/android/mika-*/**`, `scripts/**`, `docs/**`, `README.md`, `gpui_telegram_vendor/UPSTREAM_PROVENANCE.md` |
| **Worker B (`android-core`, 24 existing + new `FabushiFappHost.kt`)** | `mobile/android/app/src/main/java/com/ombhrum/fabushi/{AndroidUpdateViewModel.kt,FabushiAppAgentSurface.kt,FabushiApplication.kt,FabushiCiBootstrap.kt,FabushiFappHost.kt,FabushiPayBilling.kt,FabushiRemoteDeviceGateway.kt,GlobalDharmaHostShell.kt,MainActivity.kt,MarketplaceViewModel.kt,MiniAppPlatformBridge.kt,MiniAppWebMcpSurface.kt,NativeVoiceRecorder.kt,RemoteUrlPolicy.kt,SharedMessagingModels.kt}`, `.../core/MahayanaHost.kt`, `.../mika/{TelegramMikaChannel.kt,TelegramMikaChannelBridge.kt}`, `.../telegram/{ContextUsageEngine.kt,OpenBotAgentModels.kt,TelegramAgentResilienceController.kt,TelegramBillingCommunityController.kt,TelegramMediaVoiceController.kt,TelegramModels.kt,TelegramViewModel.kt}` | All Worker C Compose UI files, `mobile/android/rust/**`, `scripts/**`, `build.gradle*`, `app/src/test/**`, `docs/**` |
| **Worker C (`android-ui`, 26 files)** | `mobile/android/app/src/main/java/com/ombhrum/fabushi/{AndroidMediaViewer.kt,GlobalDharmaCommercePanel.kt}`, `.../telegram/{AppleUiHelpers.kt,BillingSubscriptionScreens.kt,CommunityScreens.kt,ContentHubOrcaScreens.kt,FlowerFruitPlushAvatar.kt,GlobalDharmaMiniAppScreen.kt,HermesMagpieComputerScreens.kt,MuseInspectorSheet.kt,OpenBotAppearanceStudio.kt,OpenBotBackdropCanvas.kt,OpenBotChatWidgets.kt,OpenBotWorkspaceScreens.kt,QrCodeEncoder.kt,RichMarkdownRenderer.kt,TelegramAndroidShell.kt,TelegramAuthWizardScreen.kt,TelegramCallOverlay.kt,TelegramChatScreen.kt,TelegramComposer.kt,TelegramHomeScreen.kt,TelegramIcons.kt,TelegramSettingsScreen.kt,TelegramTheme.kt,TonWalletScreen.kt}` | All Worker B models/VM/controllers/bridges, `mobile/android/rust/**`, `scripts/**`, `build.gradle*`, `app/src/test/**`, `docs/**` |
| **Worker D (`release-qa`)** | `mobile/android/app/build.gradle`, `mobile/android/mika-agent/build.gradle.kts`, `mobile/android/app/proguard-rules.pro`, `scripts/verify_v260_opaque_e2e.py`, `scripts/package_android_release.py`, `README.md`, `mobile/android/rust/gpui_telegram_vendor/UPSTREAM_PROVENANCE.md`, `mobile/android/app/src/test/**`, `mobile/android/app/src/androidTest/**` | Production `.rs` / `.kt` sources owned by Workers A/B/C, `mobile/android/mika-agent/src/main/**` |

---

## 8. Interfaces / contracts / schemas / data flow

### 8.1 Preserved JNI/C-FFI ABI & Updated `feature.info` Contract

- **Preserved JNI Exports (`src/lib.rs`, `catch_unwind` wrapped)**: `nativeCreate`, `nativeCreateTest`, `nativeDispatch`, `nativeDestroy` under `Java_com_ombhrum_fabushi_core_MahayanaHost_*` + 5 C FFI exports (`mahayana_app_host_*`).
- **Lock-Free Tier-1 Network I/O**: Every network-capable RPC MUST release `Mutex<Connection>` across blocking HTTP calls.
- **Updated `feature.info` Response**:
  ```json
  {
    "platform": "android",
    "protocolVersion": "2",
    "runtimeVersion": "2.7.0",
    "desktopParityVersion": "2.7.1",
    "desktopParityCommit": "f4dbe5462d",
    "engine": "mahayana-gpui-telegram-mika",
    "sqliteWal": true
  }
  ```
  (In `test_mode`, `"runtimeVersion": "2.7.0-test"` to preserve `MahayanaFeatureHostTest.kt`.)

### 8.2 Rust JSON-RPC ↔ `bhrumom/gpui-fabushi` (`f4dbe5462d`) HTTP Wire Contracts

Every HTTP method, path, request key, and response key below was verified directly against `bhrumom/gpui-fabushi` @ `f4dbe5462d`:

| Rust JSON-RPC Method | Server HTTP Route | Verified Request JSON / Query Keys | Verified Response Keys |
| --- | --- | --- | --- |
| **`telegram.server.e2eeStatus`** | `GET /api/v1/e2ee/prekeys/count?device_id={id}` | `deviceId?` | `{user_id, device_id, remaining_one_time_prekeys, has_signed_prekey, supported, serverBacked, localSimulation: false}` |
| **`telegram.server.acceptSecretChat`** | `POST /api/v1/secret-chats/accept` | `{chat_id, public_key_b64, device_id?, key_fingerprint?}` | Secret chat record (`chat_id`, `state: "active"`, `key_fingerprint`, `ttl_seconds`) |
| **`telegram.server.rekeySecretChat`** | `POST /api/v1/secret-chats/rekey` | `{chat_id, public_key_b64, key_fingerprint?}` | Secret chat record (`chat_id`, `state`, `key_fingerprint`) |
| **`telegram.server.destroySecretChat`** | `POST /api/v1/secret-chats/destroy` | `{chat_id}` (also writes local SQLite tombstone & scrubs keys/plaintext) | `{destroyed: true, chat_id}` |
| **`telegram.server.getSecretChat`** | `GET /api/v1/secret-chats/{chat_id}` | `{chatId}` | `{chat_id, state, peer_user_id, key_fingerprint, ttl_seconds, ...}` |
| **`telegram.server.hermesUsage`** | `GET /api/v1/fabushi/usage?days={n}` (404 fb: `/api/v1/hermes/usage`) | `{days?}` | Usage summary JSON |
| **`telegram.server.hermesCronList`** | `GET /api/v1/fabushi/cron[?bot_id=...]` (404 fb: `/api/v1/hermes/cron`) | `{botId?}` | `{jobs: [{id, schedule, execution_mode, script_program, script_args_json, script_cwd, inline_script, interpreter, workflow_json, enabled, last_run_ms, next_run_ms, ...}]}` |
| **`telegram.server.hermesCronCreate`** | `POST /api/v1/fabushi/cron` | `{name?, prompt?, schedule, timezone?, enabled?, execution_mode?, script_program?, script_args_json?, script_cwd?, inline_script?, interpreter?, workflow_json?, bot_id?, chat_id?}` | Created job/workflow JSON |
| **`telegram.server.hermesCronUpdate`** / **`Delete`** / **`Run`** | `PATCH`/`DELETE` `/api/v1/fabushi/cron/{id}`, `POST .../run` | `{jobId, ...}` | Updated/deleted/run result JSON |
| **`telegram.server.hermesCronHistory`** | `GET /api/v1/fabushi/cron/{id}/history?limit={n}` | `{jobId, limit?}` | `{job_id, history: [{id, run_id, status, started_at_ms, finished_at_ms, output, error, ...}]}` |
| **`telegram.server.hermesApprovalsList`** / **`Decide`** | `GET /api/v1/fabushi/approvals`, `POST .../approvals/{id}/decide` | `{approvalId, decision, note?}` | Approval list / decision JSON |
| **`workflows.list`** / **`create`** | `GET` / `POST /api/v1/fabushi/workflows` | List query: `bot_id?, enabled_only?`; Create body: workflow spec JSON | `{workflows: [...], total, runtime}` / created workflow |
| **`workflows.get`** / **`update`** / **`delete`** | `GET`/`PUT`/`DELETE /api/v1/fabushi/workflows/{id}` | `{workflowId, workflow?}` | Workflow detail / `{deleted, workflow_id}` |
| **`workflows.validate`** | `POST /api/v1/fabushi/workflows/validate` | `{workflow}` | Validation diagnostics JSON |
| **`workflows.run`** / **`pause`** / **`resume`** | `POST /api/v1/fabushi/workflows/{id}/{run,pause,resume}` | Run: `{dry_run?, inputs?}` | Run record / workflow status JSON |
| **`workflows.listRuns`** / **`getRun`** | `GET /api/v1/fabushi/workflows/{id}/runs?limit={n}`, `GET .../runs/{run_id}` | `{workflowId, limit?}` / `{runId}` | `{workflow_id, runs: [...], total}` / run detail + step traces |
| **`workflows.resumeRun`** | `POST /api/v1/fabushi/workflows/runs/{run_id}/resume` | `{runId, approved?, decision?, inputs?, note?}` | Resumed run record JSON |
| **`workflows.previewSchedule`** | `POST /api/v1/fabushi/schedules/preview` | `{schedule, timezone?, count?}` | `{schedule, count, runs: [iso_or_ms...]}` |
| **`fapp.catalogList`** / **`catalogGet`** | `GET /api/v1/fabushi/apps/catalog[/{app_id}]` | `{q?, category?, limit?}` / `{appId}` | Catalog apps array (`FabushiAppManifestV1` summaries) / single app detail |
| **`fapp.downloadPackage`** | `GET /api/v1/fabushi/apps/packages/{app_id}/{version}.fapp` | `{appId, version}` | Atomic cached `{localPath, sha256, byteSize, manifest}` |
| **`fapp.listInstalled`** / **`upsertInstalled`** / **`uninstall`** | `GET`/`PUT` `/api/v1/fabushi/apps/installed`, `DELETE .../{app_id}` | `{apps: [...]}` / `{appId}` | User installed `.fapp` sync records |
| **`fapp.syncPull`** / **`syncPush`** | `GET`/`POST /api/v1/fabushi/apps/{app_id}/sync` | Pull: `cursor?, limit?`; Push: `{deltas: [...]}` | `{cursor, deltas: [...]}` |
| **`billing.portal`** | `POST /api/v1/billing/portal` | `{}` | `{url, expires_at_ms}` (or `503 stripe_not_configured`) |
| **`billing.goUsage`** | `GET /api/v1/inference/go/v1/usage` | `{}` | `{usage: {five_hour, weekly, monthly, ...}}` (or `403 EntitlementError`) |
| **`integrations.list`** / **`get`** | `GET /api/v1/integrations[/{id}]` | `{integrationId?}` | Integration views + auth methods |
| **`integrations.connectKey`** / **`connectOAuth`** / **`oauthStatus`** | `POST /api/v1/integrations/{id}/connect/{key,oauth}`, `GET .../oauth/{attempt_id}` | `{integrationId, apiKey?, baseUrl?, attemptId?}` | Connection/attempt JSON |
| **`integrations.listCredentials`** / **`activateCredential`** / **`deleteCredential`** | `GET /api/v1/credentials`, `POST .../credentials/{id}/activate`, `DELETE .../credentials/{id}` | `{credentialId?}` | Credentials list / activated credential |
| **`sessions.fork`** / **`diff`** / **`revert`** / **`unrevert`** / **`share`** / **`setMode`** / **`btw`** / **`goal`** | `POST /api/v1/fabushi/sessions/{id}/{fork,diff,revert,unrevert,share,mode,btw,goal}` | `{sessionId, payload?}` | Session operation result JSON |
| **`extSignIn.listRequests`** / **`answer`** / **`deny`** / **`clearSnooze`** | `GET /api/v1/fabushi/extension-sign-in/requests`, `POST .../requests/{id}/{answer,deny}`, `DELETE .../snooze` | Answer: `{requestId, number: u8}`; Deny: `{requestId, snooze?}` | `{requests: [{id, choices: [u8;3], platform?, created_at, expires_at}], snoozed_until}` / `{ok, status}` |
| **`community.getAlgoPrefs`** / **`putAlgoPrefs`** / **`getTrending`** | `GET`/`PUT /api/v1/community/algo-prefs`, `GET /api/v1/community/trending` | Prefs JSON / `{limit?}` | Algo preferences / trending topics & posts |
| **`telegram.server.forwardMessagesBatch`** | `POST /api/v1/messages/forward` | `{from_chat_id, to_chat_id, message_ids: [i64]}` | Forwarded message items |
| **`telegram.server.todoToggle`** / **`todoAppend`** | `POST /api/v1/chats/{chat_id}/messages/{msg_id}/todo/{toggle,append}` | Toggle: `{item_id}`; Append: `{items: [{text}]}` or `{text}` | `{success, pts, todo, item_completers?}` |
| **`telegram.server.listPollVoters`** | `GET /api/v1/polls/{poll_id}/voters` | `{pollId, option_id?, limit?, offset?}` | `{poll_id, voters: [...], total}` |
| **`telegram.server.updateScheduled`** / **`deleteScheduled`** | `PUT`/`DELETE /api/v1/chats/{chat_id}/scheduled/{msg_id}` | `{chatId, messageId, scheduled_at_ms?, text?}` | Updated / deleted scheduled row |
| **`telegram.server.listJoinRequests`** / **`approveJoinRequest`** / **`declineJoinRequest`** | `GET /api/v1/chats/{id}/join-requests[?status=...]`, `POST .../{user_id}/{approve,decline}` | `{chatId, userId?, status?}` | Join request list / status |
| **`telegram.server.updateChatPermissions`** / **`restrictChatMember`** / **`transferChatOwnership`** | `PUT /api/v1/chats/{id}/permissions`, `PUT .../members/{uid}/restrict`, `POST .../transfer-ownership` | `{chatId, permissions?, banned_rights?, until_date_ms?, new_owner_id?, password?}` | Updated chat/member JSON |
| **`telegram.server.listChannelComments`** / **`listAdminLog`** / **`listBoosts`** / **`createBoost`** | `GET .../messages/{msg_id}/comments`, `GET .../admin-log`, `GET/POST .../boosts` | `{chatId, msgId?, limit?, q?, slot_id?}` | `{comments, total}` / `{entries, total, has_more}` / `{boost_count, level, next_level_boosts, my_boosts, boosts}` |
| **`telegram.server.listSavedTags`** / **`addSavedTag`** / **`deleteSavedTag`** | `GET/POST /api/v1/saved/tags`, `DELETE /api/v1/saved/tags/{tag}` | `{chat_id?, message_id?, tag, title?}` | `{tags: [...]}` / `{saved, tag, title}` / `{deleted, removed, tag}` |
| **`telegram.server.markChatUnread`** / **`reportContent`** / **`listSharedMedia`** / **`replyStory`** | `POST /api/v1/chats/{id}/mark-unread`, `POST /api/v1/reports`, `GET /api/v1/chats/{id}/shared_media`, `POST /api/v1/stories/{id}/reply` | `{chatId, unread?, reason?, target_type?, media_type?, before_id?, limit?, text?}` | `{marked_unread}` / `{report_id, status}` / `{items, has_more, total}` |
| **`telegram.server.fetchWebpagePreview`** / **`sendChatCallback`** / **`queryBotInline`** | `POST /api/v1/media/webpage-preview`, `POST /api/v1/chats/{id}/callback`, `POST /api/v1/bots/inline-query` | `{url}` / `{chat_id, message_id, callback_data}` / `{bot_username, query, chat_id?, offset?}` | WebPage preview / callback ack / inline results |

### 8.3 WebSocket `UpdateEvent` Contracts (to Wire in `TelegramViewModel.kt`)

1. `CallbackQueryAnswered { query_id, chat_id, message_id, text?, show_alert, url? }` → show toast or alert dialog (or open safe `http(s)` URL).
2. `SecretChatUpdated { chat_id, state, peer_public_key_b64?, key_fingerprint?, ttl_seconds? }` → update chat E2EE state; if `state == "destroyed"`, persist local tombstone, scrub local messages, lock composer.
3. `GroupCallUpdated { chat_id, room_id, participants: [{user_id, muted, video_enabled, hand_raised, ...}], active_speakers, screen_sharer? }` → update active group call banner state (read-only/honest VoIP gate).
4. `AdminLogEntryAdded { chat_id, entry_id }` → mark admin log stale/refresh if open.
5. `JoinRequestUpdated { chat_id, user_id, status }` → update pending join-request badge/list for chat admins.
6. `community_event` (`CommunityEvent { event_kind, community_id?, post_id?, comment_id?, actor_id?, payload_json, timestamp_ms }`) → trigger debounced Community feed/thread refresh in `TelegramBillingCommunityController`.
7. `UserCreationChanged { creation_id, owner_user_id, kind, review_status, cloud_revision }` & `PublicCatalogChanged { creation_id, kind, action }` → refresh Content Hub / My Creations state.
8. `MiniAppWebMcpCommand(...)` & `MiniAppControlStatus { bot_username, short_name, chat_id, bot_user_id, app_title, mode, status_text, active_tool? }` → route host-gated WebMCP command to active `MiniAppWebMcpSurface` (`AND-GD-04`/`AND-GD-05`) and surface control banner.
9. `AgentWorkspaceUpdated { chat_id, revision, key, value, updated_by }` → update shared multi-bot workspace snapshot.

### 8.4 Shared Kotlin Contract (`Worker B android-core` ↔ `Worker C android-ui`)

To ensure Worker B and Worker C compile together cleanly on first integration:
- **`RemoteMcpGrantItem`** (`TelegramModels.kt`):
  ```kotlin
  data class RemoteMcpGrantItem(
      val familyId: String,
      val clientName: String,
      val scopes: List<String>,
      val allowedNodeIds: List<String>,
      val allowedConnectorIds: List<String> = emptyList(),
      val createdAtMs: Long = 0L,
      val lastUsedMs: Long = 0L,
      val expiresAtMs: Long = 0L,
  )
  ```
- **`TelegramMessageItem`** (`TelegramModels.kt`) additive optional fields (defaulted so existing callers never break):
  - `val mediaCaption: String? = null` (explicit caption for `Document`/`Audio`/`Photo`/`Video`, never populated from `mediaFileName`)
  - `val todoItems: List<TelegramTodoItem> = emptyList()` / `val todoTitle: String? = null`
  - `val htmlWidgetUrl: String? = null` / `val htmlWidgetTitle: String? = null` / `val htmlWidgetHeightPx: Int? = null`
  - `val webPagePreview: TelegramWebPagePreview? = null`
  - `val mediaSpoiler: Boolean = false` / `val invertCaption: Boolean = false` / `val expiresAtMs: Long? = null` / `val effectId: Long? = null`
- **`TelegramChatItem`** (`TelegramModels.kt`) additive optional fields:
  - `val secretChatState: String? = null` (`"pending"` | `"active"` | `"rekeyed"` | `"destroyed"`)
  - `val secretChatFingerprint: String? = null`
  - `val noForwards: Boolean = false`
  - `val markedUnread: Boolean = false`
  - `val activeGroupCallParticipants: Int = 0`
  - `val pendingJoinRequestsCount: Int = 0`
- **`QueuedMessageItem`** (`OpenBotAgentModels.kt`) additive optional fields:
  - `val badgeKind: String = "message"` (`"workflow"` | `"routine"` | `"subagent"` | `"running"` | `"message"`)
  - `val sanitizedSingleLine: String = ""`
- **New `TelegramUiState` slices** (defaulted in `TelegramUiState`):
  - `val workflowsState: FabushiWorkflowsUiState = FabushiWorkflowsUiState()` (workflows list, selected workflow runs, cron history by jobId, schedule preview runs, loading/error)
  - `val fappCatalogState: FabushiFappCatalogUiState = FabushiFappCatalogUiState()` (catalog apps, installed apps, pending permission diff approval, sync status)
  - `val extensionSignInState: ExtensionSignInUiState = ExtensionSignInUiState()` (pending 3-choice requests, snoozedUntil)
  - `val integrationsState: IntegrationsUiState = IntegrationsUiState()` (integrations list, credentials list, loading/error)
  - `val savedTags: List<SavedMessageTagItem> = emptyList()`
  - `val communityAlgoPrefs: CommunityAlgoPrefsUi = CommunityAlgoPrefsUi()`, `val communityTrending: List<CommunityTrendingItem> = emptyList()`
  - `val activeInlineBotResults: List<BotInlineResultItem> = emptyList()`
  - `val miniAppControlBanner: String? = null`
- **ViewModel Public Methods** (implemented in `TelegramViewModel.kt`, called by Worker C):
  - Secret Chat: `acceptSecretChat(chatId: String)`, `rekeySecretChat(chatId: String)`, `destroySecretChat(chatId: String)`, `refreshSecretChat(chatId: String)`
  - Queue Tray: `moveQueuedMessageUp(chatId: String, itemId: String)`, `clearQueuedMessages(chatId: String)`, `runQueuedMessageNow(chatId: String, itemId: String)`
  - Voice & Media: `startHandsFreeVoiceRecording(chatId: String)`, `sendMediaWithCaption(chatId: String, localUri: String, mimeType: String, fileName: String, caption: String?)`
  - Workflows & Cron: `refreshWorkflows()`, `createOrUpdateWorkflow(...)`, `deleteWorkflow(id: String)`, `runWorkflow(id: String, dryRun: Boolean = false)`, `pauseOrResumeWorkflow(id: String, pause: Boolean)`, `loadWorkflowRuns(id: String)`, `resumeWorkflowRunCheckpoint(runId: String, approved: Boolean, note: String = "")`, `previewSchedule(schedule: String, timezone: String = "UTC", count: Int = 5)`, `loadCronHistory(jobId: String)`
  - `.fapp` MiniApps: `refreshFappCatalog()`, `installFappPackage(appId: String, version: String)`, `confirmFappPermissionDiff(appId: String, approved: Boolean)`, `uninstallFapp(appId: String)`, `syncFappState(appId: String)`
  - IM Parity: `toggleTodoItem(chatId: String, messageId: String, itemId: String)`, `appendTodoItem(chatId: String, messageId: String, text: String)`, `forwardMessagesBatch(fromChatId: String, toChatId: String, messageIds: List<String>)`, `markChatUnread(chatId: String, unread: Boolean)`, `reportContent(targetType: String, targetId: String, reason: String, comment: String = "")`, `loadSavedTags()`, `addSavedTag(chatId: String, messageId: String, tag: String, title: String = "")`, `deleteSavedTag(tag: String)`, `loadSharedMedia(chatId: String, mediaType: String)`, `loadJoinRequests(chatId: String)`, `decideJoinRequest(chatId: String, userId: String, approve: Boolean)`, `loadAdminLog(chatId: String)`, `loadChatBoosts(chatId: String)`, `boostChat(chatId: String)`, `sendBotCallback(chatId: String, messageId: String, callbackData: String)`, `queryBotInline(botUsername: String, query: String, chatId: String)`, `updateScheduledMessage(chatId: String, msgId: String, text: String?, scheduleAtMs: Long?)`, `deleteScheduledMessage(chatId: String, msgId: String)`
  - Billing/Integrations/Sessions/ExtSignIn/Community: `openBillingPortal()`, `refreshGoUsage()`, `refreshIntegrations()`, `connectIntegrationApiKey(integrationId: String, apiKey: String, baseUrl: String?)`, `activateCredential(credentialId: String)`, `deleteCredential(credentialId: String)`, `forkAgentSession(sessionId: String)`, `revertAgentSession(sessionId: String)`, `shareAgentSession(sessionId: String)`, `refreshExtensionSignInRequests()`, `answerExtensionSignIn(requestId: String, chosenNumber: Int)`, `denyExtensionSignIn(requestId: String, snooze: String? = null)`, `refreshCommunityTrendingAndAlgoPrefs()`, `updateCommunityAlgoPrefs(prefs: CommunityAlgoPrefsUi)`.

### 8.5 Preserved Companion Contracts
- **Global Dandelion MiniApp (`docs/specs/global-dandelion-miniapp-contract.md`)**: `AND-GD-01..05` and `AND-GD-AC-01..03` remain strictly enforced.
- **Mika HostChannel (`:mika-core` + `:mika-agent`)**: `ModelRole.Main` via `ProviderStore.use(...)`, SPAKE2 `PhoneSetupScreen`, `ConfirmationGate` Approve/Decline cards, and 5 committed runtime assets remain intact.
- **OTA Release Manifest (`fabushi-android-update.json`)**: `{"schemaVersion": 1, "repository": "fabushiandroid/fabushi-android", "tag": "v2.7.0", "version": "2.7.0", "versionCode": 20700, "apk": "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk", "sha256": "<hex>", "size": <bytes>}`.

---

## 9. Constraints and non-functional requirements

- **Android SDK & ABI**: `minSdk = 29`, `compileSdk = 37`, `targetSdk = 37`; 16KB ELF `PT_LOAD` (`p_align >= 0x4000`, power of 2) on `arm64-v8a` & `x86_64`; `zipalign -P 16 -f 4`; `packaging.jniLibs.useLegacyPackaging = true` and `noCompress += 'xz'` (`ZIP_STORED` `rootfs.tar.xz`); `REQUEST_INSTALL_PACKAGES` strictly isolated to `githubRelease`.
- **Security & Privacy**: Zero cleartext leaks on active or destroyed Secret Chats (`403 e2ee_plaintext_forbidden` parity + local tombstone & WAL scrub); zero `NoForwards` bypass; strict `http(s)`-only URL validation; secret-redacted `<= 1000`-char error diagnostics; Play Billing IAP verified server-side before `acknowledgePurchase`/`consumeAsync`; WCAG 2.1 contrast preserved (`>= 4.5:1` primary/incoming, `>= 3.0:1` outgoing/secondary/pills).
- **Bounded Build & Mandatory Cleanup (`AGENTS.md`)**:
  - `CARGO_BUILD_JOBS=2`, lean Cargo profiles (`debug = 0`, `strip = "debuginfo"`, `incremental = false`).
  - `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ANDROID_HOME=/opt/android-sdk ./gradlew --max-workers=1`.
  - Sequential R8 `:app:assembleRelease` and `:app:assembleGithubRelease` (never parallel).
  - Mandatory immediate cleanup after every build/test wave (`./gradlew --stop`, kill `GradleDaemon`/`KotlinCompileDaemon`, delete temp `target`/`host-lib`/`app/src/main/jniLibs`/`dist`/`release-signing` while NEVER deleting Mika's 5 committed files; confirm via `jps -l` & `free -h`).
- **Python Compatibility**: `scripts/verify_v260_opaque_e2e.py` and `scripts/package_android_release.py` MUST run cleanly on stock Ubuntu 24.04 `/usr/bin/python3` (`3.12.3`) with stdlib only.

---

## 10. Failure modes and edge cases

1. **Billing IAP Verification Race (`R2`)**: `verifyGooglePlayIap` receives verified `planId` while background `refreshBillingOverview()` is still in flight → synchronous state update guarantees immediate UI & test consistency; if `refreshBillingOverview()` later returns fresher state, `billingEpoch` fencing prevents stale overwrites.
2. **Python 3.12.3 ZIP Overlap Evasion (`R2`)**: Malicious/crafted APK with duplicate/overlapping LFH offsets does not trigger `zipfile.UserWarning` on Python 3.12.3 → explicit raw CDH + LFH span overlap detector fails closed across all Python 3.12.x versions.
3. **Secret Chat Cleartext Downgrade & Post-Destroy Sends (`R3`)**: Attempting to edit, draft-sync, schedule, forward, or send cleartext into an active or destroyed Secret Chat MUST fail closed locally before any HTTP/WS frame is emitted; receiving WS `SecretChatUpdated(state="destroyed")` immediately writes SQLite tombstone, scrubs plaintext messages, and locks the composer.
4. **Legacy Server Compatibility (`R4`)**: Self-hosted servers older than `v2.3.0` lacking `/api/v1/fabushi/*` receive transparent one-shot 404/405 fallback to `/api/v1/hermes/*`; modern `v2.3.0+`/`v2.7.1` servers hit canonical `/api/v1/fabushi/*` directly on first try with zero deprecation warnings.
5. **Captionless Photos/Videos vs Captioned Documents/Audio (`R5`)**: A captionless photo/video (`caption == null`) never renders its filename as a fake caption; a Document/Audio with `caption` renders both its file/audio card and its caption cleanly.
6. **Voice Click vs Hold Duplicate Clips (`R5`)**: Quick tap enters hands-free recording with explicit Send/Cancel; releasing `< 350ms` in hold mode or recording zero-amplitude silence aborts without posting a `0:01` silent clip; optimistic bubble reconciles via `client_nonce` so WS echo never creates duplicates.
7. **Mini App WebView Race / Blank Load / Navigation Failure (`R6`)**: Deferring navigation until `/launch` returns `tgWebAppData` prevents blank auth-less loads; `NavigationFailed` immediately settles pending WebMCP promises and shows a Reload CTA; backgrounding/destroying the Activity revokes WebMCP grants (`AND-GD-05`).
8. **R8 Minification Stripping (`R15`/`R16`)**: Missing ProGuard rules could strip JNI signatures, Play Billing callbacks, CommonMark extensions, or Kotlin reflection → sequential `:app:assembleRelease` + `:app:assembleGithubRelease` + `package_android_release.py` binary/manifest parity check verifies every release artifact before tagging.
9. **APK vs Git Tag Version Mismatch (`R16`)**: `package_android_release.py` fails closed if embedded `AndroidManifest.xml` `versionName`/`versionCode` differs from target tag `v2.7.0`/`20700`, eliminating auto-update loops.

---

## 11. Implementation strategy

Execute in 3 tightly coordinated waves with strict non-overlapping file ownership (§7):
1. **Wave 1 (Parallel Implementation — 4 Workers)**:
   - **Worker A (`rust-host`)**: Implement Rust `v2.7.1` protocol parity (`workflows.rs`, `fapp.rs`, `integrations.rs`, `telegram_ext.rs`, `e2ee.rs`, `billing.rs`, `community.rs`, `lib.rs` `2.7.0`/`2.7.1`/`f4dbe5462d`, `Cargo.toml`s) + Rust workspace tests.
   - **Worker B (`android-core`)**: Implement P0 IAP race fix, E2EE full lifecycle & cleartext guards, canonical models/controllers/WS 10-event handlers, `Document`/`Audio` caption & unified voice state machine, Mini App WebView SDK/WebMCP v2.6.1 fixes, `FabushiFappHost.kt`, Antigravity queue state + verbatim streaming finalization, `WhatsNew` v2.7.0, `MainActivity` version fix, and zero warnings in core files.
   - **Worker C (`android-ui`)**: Implement Compose UI for Antigravity Queue Tray, `Document`/`Audio` captions & unified voice composer, Workflows/Schedules/Cron History Hub, AI MCP Hub connector scopes + Extension PKCE Sign-In + Integrations, `.fapp` App Store + `NavigationFailed` reload, Community `LinkAnnotation` migration + `tab=communities` + Trending/Algo-Prefs + bot attribution, Secret Chat lifecycle dialog, IM parity UI (Todo Checklists, spoilers, moderation/saved tags/shared media/inline `@bot`), `quadraticTo` migration, borderless floating polish, and zero warnings in UI files.
   - **Worker D (`release-qa`)**: Fix Python 3.12.3 raw CDH overlap audit in `verify_v260_opaque_e2e.py` + bump verifier constants/checks to `v2.7.0`/`20700`/`2.7.1`/`f4dbe5462d`, add binary APK manifest parity guard to `package_android_release.py`, update `app/build.gradle`, `mika-agent/build.gradle.kts`, `proguard-rules.pro`, `README.md`, `UPSTREAM_PROVENANCE.md`, and update/expand unit & E2E tests.
2. **Wave 2 (Integration, Full Local Verification & Sequential R8)**:
   - Cross-compile 16KB-aligned Rust JNI `.so` (`build_rust_android.sh`) and run full Rust, Mika, App JVM/JNI/E2E, `compileDebugAndroidTestKotlin`, and `/usr/bin/python3` verifier suites.
   - Run sequential `:app:assembleRelease` and `:app:assembleGithubRelease` (`-PversionName=2.7.0 -PversionCode=20700 -PgitHash=v2.7.0`) and verify via `package_android_release.py`.
   - Execute mandatory `AGENTS.md` daemon & temp artifact cleanup (`jps -l` empty, Mika 5 files intact).
3. **Wave 3 (Spec Compliance Review, Commit, Push & Official `v2.7.0` Release)**:
   - Independently audit every `R1..R16` and `AC-1..AC-16` and record verified evidence in §17.
   - Stage explicit tracked paths (zero `.agents/`, `.so`, keystores, `dist/`), commit, push `main`, verify `ci.yml` & `miniapp-contract-ci.yml` green, push tag `v2.7.0`, and verify `.github/workflows/release.yml` publishes all 5 signed `v2.7.0` assets on GitHub Releases.

---

## 12. Verification / test strategy

All commands run sequentially under bounded concurrency (`CARGO_BUILD_JOBS=2`, `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64`, `ANDROID_HOME=/opt/android-sdk`, `--max-workers=1`):
1. **Rust Host & JNI Cross-Build**:
   - `CARGO_BUILD_JOBS=2 cargo test --manifest-path mobile/android/rust/Cargo.toml --workspace -- --nocapture`
   - `ANDROID_NDK_HOME=/opt/android-sdk/ndk/27.2.12479018 ANDROID_API_LEVEL=29 CARGO_BUILD_JOBS=2 bash scripts/build_rust_android.sh` (verifies 16KB `PT_LOAD` on `arm64-v8a` & `x86_64`).
2. **Python 3.12.3 Opaque Static & Self-Test Gate (Matching GitHub Actions)**:
   - `/usr/bin/python3 scripts/verify_v260_opaque_e2e.py --self-test`
   - `/usr/bin/python3 scripts/verify_v260_opaque_e2e.py --mode=static`
3. **Mika & App Unit / JNI / Loopback E2E + AndroidTest Compile**:
   - `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ANDROID_HOME=/opt/android-sdk ./mobile/android/gradlew -p mobile/android --max-workers=1 :mika-core:test :mika-core:knowledgeIndex :mika-agent:testDebugUnitTest :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:assembleDebug --stacktrace`
   - Confirm zero Kotlin warnings/errors in `:app` and 100% pass across `MiniAppWebMcpSurfaceTest`, `MiniAppWebMcpSecurityContractTest`, `E2eV260Tier1..4Test`, `E2eTier5AdversarialHardeningTest`, and new `V270DesktopParityTest`.
4. **Sequential R8 Release APKs & Binary Packaging Audit**:
   - `:app:assembleRelease` and `:app:assembleGithubRelease` sequentially with `-PversionName=2.7.0 -PversionCode=20700 -PgitHash=v2.7.0`.
   - `python3 scripts/package_android_release.py --repository=fabushiandroid/fabushi-android --tag=v2.7.0 --version=2.7.0 --version-code=20700 ...` verifying 16KB ELF, `ZIP_STORED` `rootfs.tar.xz`, Mika `.so` presence, `REQUEST_INSTALL_PACKAGES` isolation, embedded manifest `2.7.0`/`20700` parity, `apksigner verify`, `SHA256SUMS`, and `fabushi-android-update.json`.
5. **Mandatory Post-Test Cleanup (`AGENTS.md`)**:
   - Stop Gradle/Kotlin daemons, delete temp build outputs (preserving Mika's 5 committed files), confirm `jps -l` empty and `free -h` clean.

---

## 13. Acceptance criteria / Definition of Done

- **AC-1**: Only 3 `Status: active` specs exist in `docs/specs/` (`desktop-v2-7-1-fabushi-android-parity.md`, `global-dandelion-miniapp-contract.md`, `spec-first-ai-development.md`); `desktop-v2-2-6-flagship-android-alignment.md` is `superseded`; all version/parity/branding fields reflect `2.7.0` / `20700` / `bhrumom/gpui-fabushi` / `2.7.1` / `f4dbe5462d`.
- **AC-2**: `E2eV260Tier1FeatureCoverageTest.t1_FA09_02_billing_multi_rail_checkout_google_play_iap_redeem_and_cancel` passes deterministically (`verifyGooglePlayIap` applies `planId` synchronously); `/usr/bin/python3` (`3.12.3`) runs `scripts/verify_v260_opaque_e2e.py --self-test` and `--mode=static` 100% green.
- **AC-3**: Secret Chat lifecycle (`init`/`accept`/`rekey`/`destroy`/`get`), WS `SecretChatUpdated`, primary `/api/v1/e2ee/prekeys/count`, local destroyed-chat tombstones & WAL scrubbing, and cleartext fail-closed guards across send/edit/draft/forward/schedule/todo + `NoForwards` pass Rust & Kotlin loopback E2E tests.
- **AC-4**: Canonical `/api/v1/fabushi/{usage,cron,approvals}` routes (with 404/405 legacy fallback), primary `POST /api/v1/chats/{id}/messages` (`scheduled_at_ms`), primary `/marketplace/connections/{id}/{probe,connect}`, and pruned `/hermes`/`/magpie`/`/computer` slash handlers pass unit/E2E tests.
- **AC-5**: `MessageContent::Document` & `Audio` `caption` roundtrip/render cleanly without rendering filenames as fake captions on captionless photos/videos; unified click+hold voice recording state machine with `client_nonce` dedup and short/silent guard passes unit/E2E tests.
- **AC-6**: Mini App WebView defers remote navigation until `/launch` returns `tgWebAppData`, exposes `Telegram.WebView.receiveEvent`, preserves `__GPUI_WEBMCP__`, sends `Authorization` + `X-Telegram-Init-Data` on `/action`, surfaces `NavigationFailed` Reload CTA, handles WS `MiniAppWebMcpCommand` / `MiniAppControlStatus`, and keeps `MiniAppWebMcpSurfaceTest` + `MiniAppWebMcpSecurityContractTest` (`AND-GD-01..05`) 100% green.
- **AC-7**: `.fapp` MiniApp RPCs (`fapp.*` → `/api/v1/fabushi/apps/*`), `FabushiFappHost.kt` (manifest + Permission Diff Gate + `fabushi.host.v1` + L1 declarative UI), and App Store `.fapp` install/upgrade/uninstall/sync UI pass Rust & Kotlin tests.
- **AC-8**: Streaming reply verbatim finalization (`LineReveal` transient overlay flushed on `Done`/tool/error/switch), compaction spinner `finally` cleanup, and Antigravity-style Composer Queue Tray (single-line sanitization, semantic badges, collapsible bar, expand/copy/edit/run-now/reorder/clear-all/auto-drain + `routine-run` guard) pass tests.
- **AC-9**: Unified Workflows & Pure-Script Schedules (`workflows.*` → `/api/v1/fabushi/workflows*`, `/schedules/preview`, `/cron/{id}/history`, V55 script fields, HumanCheckpoint resume) pass Rust & Kotlin loopback E2E tests and are wired in the mobile Workflows Hub.
- **AC-10**: Official Remote MCP grants parse and display `allowed_connector_ids` + `connectors:read` / `connectors:use` scopes in Settings → AI MCP Hub (`HermesMagpieComputerScreens.kt`).
- **AC-11**: All `im_parity.rs` routes (`forward`, `todo/{toggle,append}`, `polls/{id}/voters`, `scheduled/{msg_id}` PUT/DELETE, `join-requests`, `permissions`, `restrict`, `transfer-ownership`, `comments`, `admin-log`, `boosts`, `saved/tags`, `mark-unread`, `reports`, `shared_media`, `stories/{id}/reply`, `webpage-preview`, `callback`, `inline-query`), `MessageItem` flags (`media_spoiler`/`invert_caption`/`expires_at_ms`/`effect_id`), and all 10 new WS `UpdateEvent` handlers pass Rust & Kotlin tests.
- **AC-12**: Billing Portal (`POST /api/v1/billing/portal`), live Go Usage (`GET /api/v1/inference/go/v1/usage`), OpenCode Integrations/Credentials (`/api/v1/integrations*`, `/api/v1/credentials*`), Session controls (`/api/v1/fabushi/sessions/{id}/*`), Community live `community_event` + `tab=communities` + `algo-prefs` + `trending` + `b:{bot_user_id}` attribution, and Chrome Extension PKCE 3-choice Sign-In approval (`extSignIn.*`) pass Rust & Kotlin tests.
- **AC-13**: Zero `ClickableText` or `quadraticBezierTo` deprecations remain; `:app` compiles with zero warnings; floating bot/capsule avatar renders cleanly without dark disc artifacts; `proguard-rules.pro` preserves all R8-sensitive classes.
- **AC-14**: Full local test suite passes 100% (`cargo test --workspace`, `build_rust_android.sh`, `:mika-core:test`, `:mika-core:knowledgeIndex`, `:mika-agent:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`, `/usr/bin/python3` verifier).
- **AC-15**: Sequential R8 `:app:assembleRelease` and `:app:assembleGithubRelease` (`2.7.0` / `20700`) pass `scripts/package_android_release.py` including fail-closed embedded APK manifest `versionName`/`versionCode` parity, 16KB ELF `PT_LOAD`, `ZIP_STORED` `rootfs.tar.xz`, Mika `.so` presence, `REQUEST_INSTALL_PACKAGES` isolation, `apksigner verify`, `SHA256SUMS`, and `fabushi-android-update.json`.
- **AC-16**: Mandatory `AGENTS.md` cleanup verified (`jps -l` zero daemons, Mika 5 files intact), §17 fully recorded with evidence, explicit-path commit pushed to `main`, `ci.yml` & `miniapp-contract-ci.yml` green, tag `v2.7.0` pushed, and `.github/workflows/release.yml` green with all 5 signed assets published on GitHub Release `v2.7.0`.

---

## 14. Release / migration / rollback

- **Release Pipeline (`v2.7.0` / `versionCode = 20700`)**:
  - `scripts/package_android_release.py --resolve-release-metadata --tag=v2.7.0` resolves `RELEASE_TAG=v2.7.0`, `RELEASE_VER=2.7.0`, `RELEASE_VCODE=20700` (`2*10000 + 7*100 + 0`).
  - Pushing `main` runs `ci.yml` and `miniapp-contract-ci.yml`; pushing tag `v2.7.0` triggers `.github/workflows/release.yml`, signing with persistent org secrets (`ANDROID_KEYSTORE_*`), verifying APK binary/tag version parity, and publishing `Fabushi-Telegram-Mika-v2.7.0-{githubRelease,release,debug}.apk`, `fabushi-android-update.json`, and `SHA256SUMS`.
- **In-Place Upgrade & Data Migration (`v2.5.0`/`v2.6.0` → `v2.7.0`)**:
  - Preserves `applicationId = com.ombhrum.fabushi` and persistent org keystore for seamless upgrade.
  - All SQLite WAL additions (`e2ee_destroyed_chats`, `.fapp` cache metadata) use idempotent `CREATE TABLE IF NOT EXISTS` migrations; existing chats, sessions, and Mika provider configs survive untouched.
  - Canonical `/api/v1/fabushi/*` routes transparently fall back on 404/405 to legacy `/api/v1/hermes/*` for older servers.
- **Rollback**:
  - Pre-tag: revert offending commit(s) on `main`.
  - Post-tag: ship monotonic hotfix `v2.7.1` (`20701`) without force-deleting tags; prior `v2.5.0` assets remain intact on GitHub Releases.

---

## 15. Observability / evidence

Record concrete outputs before completion:
- Toolchain & Python parity: `javac -version`, `/usr/bin/python3 --version`, `rustup target list --installed`.
- Rust & JNI: `cargo test --workspace` counts, `build_rust_android.sh` 16KB `PT_LOAD` verification lines.
- Android/Mika tests: exact pass counts for `:mika-core:test`, `:mika-agent:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`, plus `/usr/bin/python3 scripts/verify_v260_opaque_e2e.py --self-test` & `--mode=static`.
- Sequential R8 & packaging: `package_android_release.py` logs (embedded APK `versionName=2.7.0`/`versionCode=20700`, 16KB ELF, `ZIP_STORED` `rootfs.tar.xz`, `apksigner verify`, `SHA256SUMS`).
- Cleanup & Release CI: `jps -l` (0 daemons), `free -h`, Mika 5-file `ls -lh`, `git status --short`, and GitHub Actions run IDs for `ci.yml`, `miniapp-contract-ci.yml`, `release.yml` + `gh release view v2.7.0`.

---

## 16. References / provenance

- **Canonical Desktop Upstream**: [`bhrumom/gpui-fabushi`](https://github.com/bhrumom/gpui-fabushi) @ `main` HEAD `f4dbe5462d` (`v2.7.1`, latest release `v2.7.0` @ `2b507d16eb`), key commits:
  - `8f562bf3f2`, `bd73b0117d`, `d353951998`, `5ad6f712e4`, `5b29190536`, `770126f65f` (OpenCode Integrations, Agentic Runtime, Billing Center, UX)
  - `8d8746283f` / `edc91babb2` (`v2.2.7` Antigravity Composer Queue Tray)
  - `c91b6504a9`, `b016c06268`, `8a03094091`, `72c64151dc`, `392df04920` (`v2.3.0` Unified Fabushi Harness, `/api/v1/fabushi/*` canonical prefix, P0 lockdown)
  - `84dd8b10f4`, `a70c46778f`, `6568817277`, `bc354b85e8` (`v2.3.2` Usage & Quotas, Compaction/Thinking fix, Rename to `gpui-fabushi`, Borderless floating avatar)
  - `6daceccba5` (`v2.4.0` Chrome Extension PKCE 3-choice Sign-In) & `ca0ccbc75f` (`v2.4.1` Binary/Tag version parity guard)
  - `49dcfc8dd3`, `49efc32cc7`, `835f5e1720` (`v2.4.7`–`v2.4.10` Community responsive/bot attribution, `LineReveal` streaming truncation fix)
  - `dbc8c65722` (`v2.5.0` Installable `.fapp` ecosystem + `sdk/mobile/android/com/fabushi/apphost/`)
  - `745c1da4fb`, `3938070c14` (`v2.6.0` Full self-hosted tdesktop IM parity & Tier-5 E2EE/SSRF security hardening)
  - `b265636fa6` (`v2.6.1` Mini App WebView SDK & WebMCP reliability fixes)
  - `6c7b35daa0` (`v2.6.2` `Document`/`Audio` captions, unified click+hold voice recording, bot attachment staging)
  - `2b507d16eb` (`v2.7.0` Unified Internal Workflows & Pure-Script Scheduled Execution Engine, Migration V55)
  - `f4dbe5462d` (`v2.7.1` Account-Scoped MCP Connectors & OAuth 2.1 `connectors:read`/`connectors:use`, Migration V56)
- **Repository Governance**: `AGENTS.md`, `docs/specs/spec-first-ai-development.md`, `docs/specs/SPEC_TEMPLATE.md`
- **Active Companion Contract**: `docs/specs/global-dandelion-miniapp-contract.md` (`AND-GD-01..05`)
- **Superseded Prior Master Spec**: `docs/specs/desktop-v2-2-6-flagship-android-alignment.md` (`v2.6.0`, desktop `25fd2165`)
- **On-Device Mika Reference**: `wangzan101/Mika` (`:mika-core` + `:mika-agent`)
- **CI & Release Workflows**: `.github/workflows/ci.yml`, `.github/workflows/miniapp-contract-ci.yml`, `.github/workflows/release.yml`

---

## 17. Spec compliance record

| Requirement / AC | Status | Evidence / reason |
| --- | --- | --- |
| R1 | passed | Superseded `docs/specs/desktop-v2-2-6-flagship-android-alignment.md` (3 active specs only in `docs/specs/`); updated branding/provenance to `bhrumom/gpui-fabushi` (`v2.7.1` @ `f4dbe5462d`) in `README.md`, `UPSTREAM_PROVENANCE.md`, and `LicensesScreen.kt`; aligned `2.7.0` / `20700` across `app/build.gradle`, `mika-agent/build.gradle.kts`, `rust/Cargo.toml`, `mahayana_android_host/Cargo.toml`, `Cargo.lock`, `lib.rs` (`feature.info`), `OpenBotAgentModels.kt` (`FabushiWhatsNewCatalog`), `MainActivity.kt`, and `GlobalDharmaMiniAppScreen.kt`; preserved all HKDF/E2EE crypto domain separators (`STATIC-VERSION-01`, `STATIC-PARITY-01`, `STATIC-V270-CANONICAL-API-01` PASS). |
| R2 | passed | Fixed `TelegramBillingCommunityController.verifyGooglePlayIap` synchronous `billingState` update before async `refreshBillingOverview()` (`E2eV260Tier1FeatureCoverageTest.t1_FA09_02` PASS); added explicit pure-Python raw CDH/LFH byte-span overlap detector in `scripts/verify_v260_opaque_e2e.py` + 4 new `STATIC-V270-*` checks; verified `/usr/bin/python3` (`3.12.3`) `--mode=static` `23/23 PASS` and `--self-test` `25/25 PASS (16.411s)`. |
| R3 | passed | Implemented `acceptSecretChat`, `rekeySecretChat`, `destroySecretChat`, `getSecretChat`, primary `GET /api/v1/e2ee/prekeys/count`, and SQLite `e2ee_destroyed_chats` tombstones/scrubbing in `src/telegram_ext.rs` & `src/e2ee.rs`; wired WS `SecretChatUpdated`, fail-closed cleartext lockdown across send/edit/draft/forward/schedule/todo + `NoForwards`, and `TelegramSecretChatDialog` lifecycle UI (`TelegramCallOverlay.kt`, `TelegramComposer.kt`, `TelegramChatScreen.kt`). Verified by `desktop_v2_7_1_parity_tests.rs`, `DesktopV271ParityTest.kt`, and `STATIC-V270-WEBVIEW-E2EE-MCP-01`. |
| R4 | passed | Migrated `hermesUsage`, `hermesCron*`, `hermesApprovals*` in `src/telegram_ext.rs` to canonical `/api/v1/fabushi/*` primary (404/405 legacy fallback); switched `sendScheduled` primary to `POST /api/v1/chats/{id}/messages` (`scheduled_at_ms`) and marketplace diagnose/reconnect primary to `/probe` & `/connect` or `/oauth/{conn}/start`; pruned legacy `/hermes`/`/magpie`/`/computer` slash handlers in `TelegramViewModel.kt`. Verified by Rust (`197/197`), `:app` (`380/380`), `STATIC-SLASH-CLEAN-01`, and `STATIC-V270-CANONICAL-API-01`. |
| R5 | passed | Added end-to-end optional `caption` propagation for `Document`/`Audio`/`Photo`/`Video` without fabricating filenames as captions on captionless media (`telegram_ext.rs`, `TelegramViewModel.kt`, `TelegramMediaVoiceController.kt`, `TelegramChatScreen.kt`); upgraded `NativeVoiceRecorder.kt`, `TelegramMediaVoiceController.kt`, and `TelegramComposer.kt` with unified click+hold voice state machine, live 60ms timer & real VU bars, `client_nonce` dedup, and `<350ms`/silent guards. Verified by `desktop_v2_7_1_parity_tests.rs` & `DesktopV271ParityTest.kt`. |
| R6 | passed | Upgraded `MiniAppWebMcpSurface.kt`, `MiniAppPlatformBridge.kt`, `OpenBotWorkspaceScreens.kt`, `TelegramChatScreen.kt`, and `TelegramViewModel.kt` with deferred `/launch` `tgWebAppData`, `Telegram.WebView.receiveEvent`, non-clobbering `__GPUI_WEBMCP__`/`navigator.modelContext` shim, `Authorization` + `X-Telegram-Init-Data` headers on `/action`, `NavigationFailed` error overlay + Reload CTA, and live WS `MiniAppWebMcpCommand`/`MiniAppControlStatus` handling while preserving `AND-GD-01..05` (`MiniAppWebMcpSurfaceTest`, `MiniAppWebMcpSecurityContractTest`, `STATIC-MINIMCP-CONTRACT-01` PASS). |
| R7 | passed | Added Rust `src/fapp.rs` (`fapp.*` Tier-1 RPCs with atomic `<appDataDir>/fapp_cache` & SHA-256 verification), `FabushiFappHost.kt` (`FabushiAppManifestV1`, safe ZIP inspection, `FabushiFappPermissionDiffGate`, `fabushi.host.v1` JSON-RPC bridge, `MiniAppUiSchemaV2`), and Content Hub `.fapp` App Store / Permission Diff Gate UI (`ContentHubOrcaScreens.kt`, `TelegramHomeScreen.kt`, `TelegramAndroidShell.kt`). Verified by Rust `197/197` and `:app` `380/380`. |
| R8 | passed | Preserved untruncated canonical replies with transient `LineReveal` verbatim finalization, `finally`-guarded `compacting = false` cleanup, duplicate thinking-capsule suppression, and Antigravity-style `QueuedMessagesBarAndSheet` (`OpenBotChatWidgets.kt`, `TelegramAgentResilienceController.kt`) with single-line sanitization, semantic badges, expand/copy/edit/run-now/steer (`routine-run` guard)/move-up/remove/clear-all/auto-drain. Verified by `DesktopV271ParityTest.kt` & `STATIC-NOFAKE-COMPACT-01`. |
| R9 | passed | Added Rust `src/workflows.rs` (all 13 `workflows.*` RPCs → `/api/v1/fabushi/workflows*` & `/schedules/preview`), V55 script/workflow cron fields + `hermesCronHistory` in `src/telegram_ext.rs`, ViewModel bindings, and mobile Unified Workflows & Pure-Script Cron Hub with HumanCheckpoint resume, IANA-TZ Schedule Previewer, and Cron History viewer (`OpenBotWorkspaceScreens.kt`). Verified by `desktop_v2_7_1_parity_tests.rs` & `DesktopV271ParityTest.kt`. |
| R10 | passed | Normalized and preserved `allowed_connector_ids` + `connectors:read`/`connectors:use` scopes across `src/telegram_ext.rs`, `RemoteMcpGrantItem` (`TelegramModels.kt`), `parseMcpGrants` (`TelegramViewModel.kt`), and Settings → AI MCP Hub connector/node chips (`HermesMagpieComputerScreens.kt`, `TelegramSettingsScreen.kt`). Verified by `DesktopV271ParityTest.kt` & `STATIC-V270-WEBVIEW-E2EE-MCP-01`. |
| R11 | passed | Implemented all 24 `im_parity.rs`/`link_preview.rs`/`bots_miniapps.rs` RPCs in `src/telegram_ext.rs`, extended `TelegramMessageItem`/`TelegramChatItem` envelope & UI (`AppleTodoChecklistCard`, `MediaSpoilerVeilOverlay`, `WebPage` preview, sandboxed `HtmlWidget`, Poll Voters, Scheduled edit/delete, Join Requests, Admin Log, Boosts, Shared Media, Permissions/Restrict/Transfer Ownership, Saved Tags, Report, Story Reply, Inline `@bot` picker, Callback Query Alert), and wired all 10 new WS `UpdateEvent` handlers in `TelegramViewModel.kt`. Verified by Rust `197/197` & `:app` `380/380`. |
| R12 | passed | Added `billing.portal`/`billing.goUsage` (`src/billing.rs`) and `integrations.*`/`sessions.*` (`src/integrations.rs`); wired Billing Portal CTA & Live Go Usage card (`BillingSubscriptionScreens.kt`), Integrations & Credentials card (`HermesMagpieComputerScreens.kt`), and Bot Session Controls (`MuseInspectorSheet.kt`). Verified by `desktop_v2_7_1_parity_tests.rs` & `DesktopV271ParityTest.kt`. |
| R13 | passed | Added `tab=communities`, `community.getAlgoPrefs`/`putAlgoPrefs`, and `community.getTrending` (`src/community.rs`); wired WS `community_event` live refresh (`TelegramBillingCommunityController.kt`), `Communities` tab, Trending strip, Algo-Prefs dialog, and `b:{bot_user_id}` bot attribution badges (`CommunityScreens.kt`). Verified by Rust `197/197` & `:app` `380/380`. |
| R14 | passed | Added `extSignIn.*` RPCs (`src/integrations.rs`) and native 3-choice PKCE number-matching approval/deny/snooze card (`ExtensionSignInApprovalCard` in `HermesMagpieComputerScreens.kt` & `TelegramSettingsScreen.kt`). Verified by `desktop_v2_7_1_parity_tests.rs` & `DesktopV271ParityTest.kt`. |
| R15 | passed | Migrated all `ClickableText` → `LinkAnnotation` and all 47 `quadraticBezierTo` → `quadraticTo` (`STATIC-V270-NO-DEPRECATIONS-01` PASS); polished borderless `FlowerFruitPlushAvatar`, Diff/Syntax markdown cards (`RichMarkdownRenderer.kt`), and `StreamingSessionHudPill` (`OpenBotChatWidgets.kt`); hardened `proguard-rules.pro`; verified **0 `:app` Kotlin compiler warnings** across fresh non-incremental debug/unitTest/androidTest/githubRelease compiles and **0 R8 warnings**. |
| R16 | passed | Fail-closed binary AXML + `aapt2` APK/tag version parity guard implemented in `scripts/package_android_release.py` (`4/4` self-test + live positive `v2.7.0`/`20700` & negative `v2.6.0`/`20600` fail-closed smoke test PASS) and anti-downgrade check in `AndroidUpdateViewModel.kt`; all local tests, 16KB JNI cross-build, sequential R8 APKs, `12/12` opaque APK audit, and mandatory `AGENTS.md` cleanup (`jps -l` empty, `7.1Gi` free RAM, 5 Mika assets intact) passed. Pushed `4f193cb` to `main` and tagged `v2.7.0`: GitHub Actions `Android Mini App contract` ([`47750476747`](https://github.com/fabushiandroid/fabushi-android/actions/runs/47750476747), 7m15s), `Android & Rust CI` ([`47750476817`](https://github.com/fabushiandroid/fabushi-android/actions/runs/47750476817), 17m15s), and `Release Android APKs` ([`47752458300`](https://github.com/fabushiandroid/fabushi-android/actions/runs/47752458300), 24m48s) all succeeded, publishing [`v2.7.0`](https://github.com/fabushiandroid/fabushi-android/releases/tag/v2.7.0) with all 5 official signed assets (`Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk` 106,561,329 B, `Fabushi-Telegram-Mika-v2.7.0-release.apk` 106,544,945 B, `Fabushi-Telegram-Mika-v2.7.0-debug.apk` 173,618,549 B, `fabushi-android-update.json` 300 B, `SHA256SUMS` 419 B). |
| AC-1 | passed | `grep '^Status:' docs/specs/` confirms exactly 3 active specs (`desktop-v2-7-1-fabushi-android-parity.md`, `global-dandelion-miniapp-contract.md`, `spec-first-ai-development.md`) and `desktop-v2-2-6-flagship-android-alignment.md` is `superseded`; `STATIC-VERSION-01` & `STATIC-PARITY-01` confirm `2.7.0` / `20700` / `bhrumom/gpui-fabushi` / `2.7.1` / `f4dbe5462d`. |
| AC-2 | passed | `E2eV260Tier1FeatureCoverageTest.t1_FA09_02` passes within `:app:testDebugUnitTest` (`380/380`); `/usr/bin/python3` (`3.12.3`) passes `verify_v260_opaque_e2e.py --self-test` (`25/25`, `16.411s`), `--mode=static` (`23/23`), and `package_android_release.py --self-test` (`4/4`). |
| AC-3 | passed | Secret Chat lifecycle, primary `/api/v1/e2ee/prekeys/count`, tombstones/WAL scrubbing, WS `SecretChatUpdated`, and cleartext/`NoForwards` guards verified by `desktop_v2_7_1_parity_tests.rs` (`197/197` Rust) and `DesktopV271ParityTest.kt` (`380/380` `:app`). |
| AC-4 | passed | Canonical `/api/v1/fabushi/*` primary (404/405 fallback), `POST /chats/{id}/messages` (`scheduled_at_ms`), `/marketplace/connections/{id}/{probe,connect}`, and pruned slash commands verified by Rust `197/197`, `:app` `380/380`, `STATIC-V270-CANONICAL-API-01`, and `STATIC-SLASH-CLEAN-01`. |
| AC-5 | passed | `Document`/`Audio` caption propagation, captionless photo/video hygiene, and unified click+hold voice capture with `client_nonce` dedup & short/silent guards verified by Rust `197/197` and `:app` `380/380`. |
| AC-6 | passed | Deferred `/launch` `tgWebAppData`, `Telegram.WebView.receiveEvent`, `__GPUI_WEBMCP__` preservation, `/action` auth headers, `NavigationFailed` Reload CTA, WS `MiniAppWebMcpCommand`/`MiniAppControlStatus`, and `AND-GD-01..05` verified by `MiniAppWebMcpSurfaceTest`, `MiniAppWebMcpSecurityContractTest`, `DesktopV271ParityTest.kt`, and `STATIC-MINIMCP-CONTRACT-01`. |
| AC-7 | passed | `fapp.*` RPCs, `FabushiFappHost.kt` (manifest/ZIP/SHA-256/Permission Diff Gate/`fabushi.host.v1`/`MiniAppUiSchemaV2`), and Content Hub `.fapp` App Store UI verified by Rust `197/197` and `:app` `380/380`. |
| AC-8 | passed | Verbatim streaming finalization, `finally`-guarded compaction cleanup, and Antigravity Queue Tray (`QueuedMessagesBarAndSheet` + `routine-run` guard) verified by `DesktopV271ParityTest.kt`, `E2eV260Tier1..4`, and `STATIC-NOFAKE-COMPACT-01`. |
| AC-9 | passed | `workflows.*`, `/schedules/preview`, `/cron/{id}/history`, V55 script fields, and HumanCheckpoint resume verified by `desktop_v2_7_1_parity_tests.rs` and `DesktopV271ParityTest.kt`. |
| AC-10 | passed | Remote MCP `allowed_connector_ids` + `connectors:read`/`connectors:use` scopes verified by Rust `197/197`, `DesktopV271ParityTest.kt`, and `STATIC-V270-WEBVIEW-E2EE-MCP-01`. |
| AC-11 | passed | All 24 `im_parity.rs`/`link_preview.rs`/`bots_miniapps.rs` routes, `MessageItem` flags, and all 10 new WS `UpdateEvent` handlers verified by `desktop_v2_7_1_parity_tests.rs` (`197/197`) and `DesktopV271ParityTest.kt` (`380/380`). |
| AC-12 | passed | Billing Portal, Live Go Usage, Integrations/Credentials, Session controls, Community `community_event`/`tab=communities`/`algo-prefs`/`trending`/`b:{bot_user_id}`, and Chrome Extension PKCE 3-choice Sign-In verified by Rust `197/197` and `:app` `380/380`. |
| AC-13 | passed | Zero `ClickableText`/`quadraticBezierTo` (`STATIC-V270-NO-DEPRECATIONS-01` PASS); **0 `:app` Kotlin compiler warnings** on fresh non-incremental compiles; borderless plush avatar verified; R8 keep seeds confirmed in `release` & `githubRelease` `seeds.txt` (`MahayanaHost` 27, `FabushiFappHost` 40, `MiniAppPlatformBridge` 53, `FabushiPayBilling` 202, `BillingClient` 479, `org.commonmark.ext.gfm` 200). |
| AC-14 | passed | Full local suite 100% green: Rust `cargo test` `197/197` (0 warnings); `build_rust_android.sh` 16KB `PT_LOAD` (`arm64-v8a` `9.6M`, `x86_64` `9.0M`, host `9.0M`); `:mika-core:test` `3920 passed, 0 failed, 2 skipped` + `:mika-core:knowledgeIndex`; `:mika-agent:testDebugUnitTest` `2900/2900`; `:app:testDebugUnitTest` `380/380`; `:app:compileDebugAndroidTestKotlin` PASS; `/usr/bin/python3` (`3.12.3`) static `23/23` & self-test `25/25`. |
| AC-15 | passed | Sequential R8 `:app:assembleDebug` (`177M`), `:app:assembleRelease` (`102M`), and `:app:assembleGithubRelease` (`102M`) built with **0 R8 warnings**; `package_android_release.py` smoke test (`/tmp/v270-smoke/`) passed positive (`v2.7.0`/`20700`: `githubRelease` `101.62 MiB`, `release` `101.61 MiB`, `debug` `165.57 MiB`, `zipalign -c -P 16 4`, `apksigner verify` v3, `fabushi-android-update.json`, `SHA256SUMS` 4/4) and fail-closed negative (`v2.6.0`/`20600` exit `1`, no output dir created); `verify_v260_opaque_e2e.py --mode=apk` passed `12/12`. |
| AC-16 | passed | Mandatory `AGENTS.md` cleanup verified (`jps -l` empty, `7.1Gi` free RAM, `/tmp/v270-smoke` & temp dirs removed, 5 Mika assets intact, zero `.so`/keystores in `git status`); §17 fully recorded (`R1..R16` & `AC-1..AC-16` all `passed`); committed & pushed `4f193cb` to `main` and tagged `v2.7.0`; GitHub Actions `Android Mini App contract` ([`47750476747`](https://github.com/fabushiandroid/fabushi-android/actions/runs/47750476747)), `Android & Rust CI` ([`47750476817`](https://github.com/fabushiandroid/fabushi-android/actions/runs/47750476817)), and `Release Android APKs` ([`47752458300`](https://github.com/fabushiandroid/fabushi-android/actions/runs/47752458300)) all succeeded; official GitHub Release [`v2.7.0`](https://github.com/fabushiandroid/fabushi-android/releases/tag/v2.7.0) verified with all 5 signed assets (`Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk`, `Fabushi-Telegram-Mika-v2.7.0-release.apk`, `Fabushi-Telegram-Mika-v2.7.0-debug.apk`, `fabushi-android-update.json`, `SHA256SUMS`). |

Allowed final statuses: `passed`, `blocked`, `not-applicable`.
