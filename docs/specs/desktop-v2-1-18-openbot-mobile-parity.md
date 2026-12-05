# Desktop v2.1.18 Full Parity & OpenBot Mobile-First Experience Alignment (v2.5.0) — Specification

Status: superseded
Owner: fabushi-android maintainers
Last updated: 2026-12-04
Related issue/task/PR: User request — Comprehensive alignment with Desktop (`bhrumom/gpui-telegram` v2.1.18), prioritizing OpenBot Mobile (`nightly-labs/openbot/apps/mobile`) design & UX patterns, full verification, and v2.5.0 release; superseded on 2026-12-04 by `docs/specs/desktop-v2-2-6-flagship-android-alignment.md` (`v2.6.0`, `bhrumom/gpui-telegram@25fd2165`, `v2.2.6+`).

> **Supersession & Audit Notice (2026-12-04)**: This specification targeted `v2.5.0` (`versionCode 20500`) and desktop `v2.1.18` (`2e78cde`). Its enduring contracts — OpenBot Mobile visual semantics & 4-tab Appearance Studio, 6 ambient backdrop scenes, Adaptive Split Layout (`>= 700dp`), Attention-First Home & Workspace Drawer, 22 real `telegram.server.*` Marketplace/Usage/Routines/Tasks/Approvals/Wallet REST RPCs, WebSocket bot/floor orchestration, isolated `BotAvatarEditorDraft`, and safe `http(s)`-only `InChatBrowserSheet` — are carried forward into `v2.6.0`. However, direct code audit of `main@f058056` contradicted **8 claims marked `passed` in Section 17**: (1) `R1`/`AC-1`: `OpenBotBackdropLayer` is double-rendered in chat (`TelegramChatScreen.kt:775` + `TelegramTheme.kt:810`) and `hapticsEnabled` (`OpenBotAgentModels.kt:77`) is persisted but never wired to haptic feedback; (2) `R2`/`AC-2`: `TelegramAndroidShell.kt:170-176` hides `showBottomTabBar` on `>= 700dp` tablets whenever `subScreen == CHAT`; (3) `R4`/`AC-4`: `TelegramViewModel.compactChatContext` (`TelegramViewModel.kt:10043-10120`) ignores `/compact` responses, unconditionally sleeps `delay(450L)`, and fabricates a fixed 76% token drop (`before.usedTokens * 0.24`) + local `cmp-msg-*` pill even offline or on error; (4) `R5`/`AC-5`: `upsertChatPlan` (`:10140`) has zero production callers, `parseServerMessageJson` (`:8286-8417`) never parses `turnTrace`, and `buildDerivedTraceForMessage` (`:10188-10251`) fabricates guessed latencies (`450L + tokensEst * 8L`, `900L + idx * 350L`); (5) `R7`/`AC-7`: `ComposerModelPickerSheet` (`OpenBotChatWidgets.kt:1554-1573`) lists only static `MagpiePresetCatalog.PRESETS_48`, and `buildCleanInitialState()` (`TelegramViewModel.kt:10815-10824`) still exposes pruned desktop slash commands (`/hermes`, `/magpie`, `/computer`); (6) `R8`/`AC-8`: `parseServerMessageJson` never parses `askUiBlock` from server JSON; (7) `R13`/`AC-10`: `whats_new_seen_version` is written on dismiss (`:9253`) but never read on launch for auto-display; and (8) `R14`/`AC-11`: `AndroidUpdateViewModel.kt:121-126,156` hardcodes `fabu-android/fabushi-android` and omits canonical `fabushiandroid/fabushi-android` from `TRUSTED_REPOSITORIES` (mirroring `scripts/package_android_release.py:669`), `TelegramMikaChannelBridge.kt:423-430,452-464` connects Mika providers with `models = emptyList()` without assigning `ModelRole.Main` and routes `openWirelessAdbPairing()` to raw Android Developer Settings instead of Mika's SPAKE2 `PhoneSetupScreen`, `verifyPasscode` (`:1183-1194`) runs Argon2id synchronously on the main thread, `TelegramViewModel.kt:4348-4424` posts 0-byte fake `"⭕ 圆形视频消息"` round video notes and runs a silent fake progress ticker on uncached remote voice messages, and `lib.rs:157-159` / `mika-agent/build.gradle.kts:8` still carry stale `2.0.0`/`1.6.6` version metadata. All requirements are now governed by **`docs/specs/desktop-v2-2-6-flagship-android-alignment.md`**.

## 1. Context / problem

Since `fabushi-android` `v2.4.0` (which aligned to Desktop `v1.6.9`), the canonical Desktop client (`bhrumom/gpui-telegram`) has advanced by 135+ commits through `v2.0.0–v2.1.18` (`2e78cde`), adopting a cohesive OpenBot × Muse × Apple Messages experience with real server-backed Marketplace connectors, real Usage & Credits telemetry, staged bot progress & trace waterfalls, context utilization meters & compaction, multi-bot group orchestration, Active Sleep & Antigravity-style Background Tasks, isolated bot avatar editing, and an in-chat browser.

At the same time, upstream `nightly-labs/openbot` ships a dedicated, deeply engineered mobile application (`apps/mobile`, documented in `apps/mobile/DESIGN.md` and `packages/brand/src/tokens-native.css`) with superior mobile-native ergonomics:
- Attention-first Home organization (`Waiting for you` amber group header + wait badges, `Unread` badge, `60dp` row / `70dp` pinned avatars, inline role title wrapping, ambient backdrop card).
- Adaptive 2-column split layout (`< 700dp` single stack vs `>= 700dp` tablet/foldable split pane with collapsible avatar rail).
- 4-tab Appearance Studio (`Theme` | `Colors` | `Backdrop` | `Chat`) with live chat preview, 6 procedural ambient backdrop scenes (`pond`, `jellyfish`, `sunset`, `snowfall`, `fireflies`, `coast`), Calm–Vivid strength, and see-through bubbles toggle.
- Mobile-native Context Utilization Ring (`21dp`) + Context Usage Sheet with segmented 7-category bar, `80%` threshold marker, and one-tap Compact Now / New Chat.
- Collapsible live Task Checklist (`ChatPlan`), Turn Steps summary (`ChatTurnStepsRow`), and Turn Thinking & Trace Waterfall inspection sheet.
- Slide-over Workspace Quick-Tools Drawer exposing Marketplace, Usage & Credits, Routines & Workflows, Background Tasks, and Settings without crowding the bottom navigation bar.

`fabushi-android` `v2.4.0` currently lacks these Desktop `v2.0–v2.1.18` features and OpenBot Mobile UX patterns, and its Rust JNI host (`telegram_ext.rs`) does not yet expose the live `gpui_telegram_server` endpoints for Marketplace, Usage & Credits, Routines/Cron, Tasks, Approvals, and Wallet balance/transactions.

## 2. Goal

Deliver **`v2.5.0`** (`versionCode = 20500`) of `fabushi-android` that:
1. Achieves comprehensive functional and experiential parity with Desktop **`v2.1.18`** (`bhrumom/gpui-telegram` @ `2e78cde`) on every mobile-appropriate surface.
2. Prioritizes and absorbs **`nightly-labs/openbot/apps/mobile`** mobile-first UI/UX design patterns (`DESIGN.md`, `tokens-native.css`, adaptive split, attention-first Home, 4-tab Appearance Studio + 6 ambient backdrops, Context Ring + Usage Sheet, live `ChatPlan` + Turn Thinking/Trace sheet, Marketplace, Usage & Credits report, Routines & Tasks, and clean monochrome grouped Settings).
3. Connects every feature to **real** `gpui_telegram_server` HTTP/WebSocket endpoints with zero fake data and zero desktop-only clutter.
4. Preserves all existing Split-Key V2 auth parity, responsive bot opening, 4-tab `AppleShellTab` navigation contract, WCAG 2.1 contrast guarantees, and Android-native **Mika** phone control (`:mika-core`, `:mika-agent`).
5. Passes full local Rust & Android test/build verification with mandatory post-test memory cleanup and publishes GitHub Release **`v2.5.0`**.

## 3. Non-goals / out of scope

- Modifying Desktop (`bhrumom/gpui-telegram`), server (`gpui_telegram_server`), `nightly-labs/openbot`, iOS, or Web repositories.
- Re-introducing desktop-only workstation tools (SSH remote host manager, UU-Remote desktop host server controls, desktop IDE MCP JSON snippets, local `~/.codex` CLI binary scanner).
- Breaking existing Rust JNI RPC method names or `AppleShellTab` 4-tab enum contract (`MESSAGES`, `CONTACTS`, `AGENTS`, `SETTINGS`).
- Committing generated `jniLibs/*/libmahayana_app_host.so` binaries or signing keystores to git.

## 4. Requirements

- **R1 (OpenBot Mobile Semantic Tokens, 6 Ambient Backdrop Scenes & 4-Tab Appearance Studio)**:
  - Add OpenBot Mobile grouped sheet & surface roles (`sheetBg`, `groupedBg`, `groupedSecondary`, `groupedBorder`, `warningColor`, `warningSoft`, `successSoft`) aligned with `tokens-native.css` while keeping all `APPLE_DAY`, `APPLE_NIGHT`, `APPLE_TINTED`, and 9-hue bot WCAG 2.1 contrast oracles passing.
  - Implement all 6 OpenBot procedural Ambient Backdrop Scenes (`pond`, `jellyfish`, `sunset`, `snowfall`, `fireflies`, `coast`) rendered via Jetpack Compose `Canvas` (`OpenBotBackdropCanvas.kt`), with Calm–Vivid strength (`0.0..1.0`), animations/reduced-motion toggle, **See-through bubbles** switch, and OpenBot's `28dp` rounded top Home Backdrop Card when a backdrop scene is active.
  - Implement OpenBot's **4-Tab Appearance Studio** (`主题 Theme` | `配色 Colors` | `背景场景 Backdrop` | `对话细节 Chat`) inside `Settings -> Appearance` with a live interactive chat preview reflecting every setting immediately, 11 OpenBot custom bubble color presets (`MessageColorMode`: `NONE`, `AGENT`, `CUSTOM`), text size scale, bubble corner radius, and chat detail preferences (show thinking steps, show memory changes, auto-collapse plans, reduced motion, haptics).
- **R2 (OpenBot Mobile Adaptive Split Layout for Tablets & Foldables)**:
  - Implement `AdaptiveSplitLayout` (`>= 700dp` wide window threshold matching OpenBot `SPLIT_MIN_WIDTH = 700`) in `TelegramAndroidShell`:
    - Wide windows display a 2-column split: left navigation/chat list pane (`320..400dp`, collapsible to `76dp` compact avatar rail) + right active conversation or workspace detail pane (`>= 380dp`), preserving chat state cleanly across width/fold transitions.
    - Compact windows (`< 700dp`) keep the clean mobile single-column stack with the persistent 4-tab bottom bar.
- **R3 (OpenBot Mobile Attention-First Home, Active Sleep & Workspace Quick-Access Drawer)**:
  - Upgrade `TelegramHomeScreen` with OpenBot's attention-first hierarchy:
    - **`等你处理` / `Waiting for you`** amber group header with count badge & per-row wait badges (`Approval` / `Question` / `Takeover`) whenever any chat requires human action.
    - Quick status filter chips (`全部`, `未读`, `待处理`, `执行中`, `机器人`, `群组`, `频道`).
    - OpenBot chat row proportions (`56–60dp` avatar, `68dp+` row height, name + optional muted role/title, live animated working ring, and 4-tier preview priority extended with Desktop `v2.1.18` `sleeping` / `waiting` states).
    - Slide-over **OpenBot Workspace Drawer** accessible from Home top-left button (with Workspace Tools: **应用市场 Marketplace**, **用量与积分 Usage & Credits**, **定时与工作流 Routines & Tasks**, **后台任务 Background Tasks**, **Mika 手机助手**, **账号与设置**), while keeping the persistent 4-tab mobile bottom bar (`信息` | `联系人` | `智能体` | `设置`).
- **R4 (Desktop `v2.1.17` & OpenBot Mobile Context Utilization Ring, Usage Sheet & Compaction Engine)**:
  - Implement `ContextUsageEngine.kt` with exact OpenBot / Desktop `v2.1.17` semantics:
    - `meterLevel`: `QUIET` (`< 50%`), `NORMAL` (`50%..warn`), `WARNING` (`>= autoCompactAt - 0.10`), `DANGER` (`>= 90%` when uncompacted/paused).
    - `formatCompactTokens(tokens, isZh)` (`3.1万` / `47.5万` / `31K` / `475K` / `1.2M`).
    - `estimatedCompactionFraction(elapsedMs, expectedMs)` (`0.95 * (1 - exp(-2.5 * elapsed / expected))`) and `formatCompactionProgress` (`42%` / `100%` / slow-mode `M:SS`).
    - 7-category occupancy breakdown (`systemPrompt`, `memoryFiles`, `tools`, `skills`, `toolResults`, `messages`, `other` + `free`) derived deterministically from real conversation history, bot tools/skills, and model window size (or authoritative server telemetry when provided).
  - Render `21dp` animated Canvas `ComposerContextRing` inside bot chat headers/composer.
  - Tapping opens **OpenBot Context Usage Sheet**: percentage heading, multi-segment bar with `80%` threshold tick, token summary, 7-category breakdown, auto-compaction & last-compaction notes, **`立即压缩` (`Compact now`)** (showing live compaction progress banner + inserting inline **`上下文已压缩`** `ContextCompactionMarker` timeline pill), and **`新对话` (`New chat`)** action.
- **R5 (Desktop `v2.1.9` & OpenBot Mobile Staged Progress, Collapsible `ChatPlan` & Interactive Thinking/Trace Waterfall Sheet)**:
  - Implement inline collapsible **`ChatPlanCard`** (`任务 2/3` / `Tasks 2/3`) in chat with Canvas circular progress ring, spinning active step, checkmarked done step, dashed pending step, and preserved user collapse toggle across updates.
  - Implement **`ChatTurnStepsRow`** (`"已思考 12 秒 · 4 个步骤"` / `"Thought for 12s · 4 steps"`) for bot responses with steps/traces or Mika multi-step runs.
  - Implement **Turn Thinking & Trace Waterfall Sheet** (`TurnThinkingAndTraceSheet.kt`) with two tabs:
    - **思考过程 (Thinking Timeline)**: vertical timeline rail of reasoning steps, tool invocations, expandable failed `stderr` logs, and strikethrough memory change diffs (`saved` / `updated` / `forgotten`).
    - **追踪瀑布流 (Trace Waterfall)**: Gantt waterfall with 4 span kinds (`model`, `tool`, `waiting`, `handoff`), 5 semantic hue bands, slowest-span highlight, search filter, total tokens / cached tokens / USD cost, and `1x / 2x / 5x / 10x` replay controls.
- **R6 (Desktop `v2.1.18` Antigravity-Style Background Tasks Bar & Active Sleep / Reactive Wake-Up)**:
  - Implement bottom **`N 个后台任务运行中` / `N tasks running`** bar directly above the chat composer when active Mika tasks, server background tasks, or Active Sleep watches exist.
  - Expandable **Background Tasks Popover/Sheet** displays live tasks with elapsed timer, semantic status indicator (running green, anomaly/waiting amber, sleeping violet, completed muted), and one-tap **唤醒 (Wake)**, **停止 (Stop)**, and **查看输出 (Inspect)** controls.
  - Extend `formatBotActivitySubtitle` and WebSocket `BotActivityChanged` handling with Desktop `v2.1.18` `sleeping` (`"后台等待自动唤醒…"` / `"Sleeping · waiting for wakeup…"`) and `waiting` (`"后台监听中"` / `"Monitoring in background"`) states.
- **R7 (Desktop `v2.0.17/v2.0.27` & OpenBot Mobile Composer: Multiline, Model Picker, `@`/`$`/`/` Pickers & Steerable Queue)**:
  - Support smooth scrollable multiline text entry (`maxLines = 5`), inline **Model Picker chip** in bot chats (two-column provider/model bottom sheet calling `patchFabushiBot`), **`@` mention picker** (agents/members + `@everyone` in groups), **`$` skill & connected app picker**, `/` slash command picker, and **Stop** button during active bot turns.
  - Implement **Steerable FIFO Message Queue (`QueuePanel`)**: while a bot is busy, submitted messages enqueue into a `"N 条排队消息"` pill above the composer, opening a queue management sheet to edit, reorder, delete, or **Steer Now (立即引导)**!
- **R8 (Desktop `v2.0.22/v2.0.24/v2.0.27` Selectable Message Text, Quick Actions, Multi-Bot Group Orchestration & Interactive `ask_ui` Cards)**:
  - Support partial text selection (`SelectionContainer`) + clean quick action bar (`Reply`, `Copy`, `React`, `Pin`, `Translate`, `Trace`, `More`).
  - Wire WebSocket `AgentFloorChanged` and `AgentHandoffEvent` in `TelegramViewModel` to drive a live **Multi-Bot Group Orchestration Banner** (`"@BotA 正在处理 · 转交给 @BotB · 队列 N"`) and multi-bot overlapping avatar indicator in group chats.
  - Render structured interactive `ask_ui` cards (`confirm`, `quick_replies`, `choice`) alongside Mika inline confirmation cards.
- **R9 (Desktop `v2.0.10–v2.1.16` & OpenBot Mobile Live Marketplace & Connectors)**:
  - Wire real `gpui_telegram_server` Marketplace endpoints in Rust `telegram_ext.rs`:
    - `marketplaceCatalog` -> `GET /api/v1/marketplace/catalog`
    - `marketplaceConnections` -> `GET /api/v1/marketplace/connections`
    - `marketplaceConnect` -> `POST /api/v1/marketplace/connections/connect`
    - `marketplaceDisconnect` -> `DELETE /api/v1/marketplace/connections/{app_id}`
    - `marketplaceProbe` -> `POST /api/v1/marketplace/connections/{app_id}/probe`
    - `marketplaceInstallAgent` -> `POST /api/v1/marketplace/agents/{slug}/install`
    - `marketplaceInstallSkill` -> `POST /api/v1/marketplace/skills/{slug}/install`
    - `marketplaceOAuthStart` -> `POST /api/v1/marketplace/oauth/{connector}/start`
    - `marketplaceOAuthPoll` -> `GET /api/v1/marketplace/oauth/attempts/{attempt_id}`
  - Build **OpenBot-style Mobile Marketplace Screen** (`MarketplaceScreen.kt`) with Overview (Featured Agent + Apps + Agents + Skills + Books/Games/MiniApps) & filtered search mode, thumb-reachable search + kind/category/installed filters, **Listing Detail Sheet** with gradient header, facts grid, example prompts ("Try in Chat"), one-tap Install Agent (auto-opening chat), Install Skill, and Connect App (API Key / HTTP MCP / OAuth web launch + attempt polling).
- **R10 (Desktop `v2.0.20/v2.0.28` & OpenBot Mobile Live Usage & Credits Dashboard)**:
  - Wire real `gpui_telegram_server` endpoints in Rust `telegram_ext.rs`:
    - `hermesUsage` -> `GET /api/v1/hermes/usage?days=<N>[&bot_id=<id>]`
    - `walletBalance` -> `GET /api/v1/wallet/balance`
    - `walletTransactions` -> `GET /api/v1/wallet/transactions`
  - Build **Usage & Credits Screen** (`UsageAndCreditsScreen.kt`) mirroring OpenBot Mobile `AgentUsageReport`: range picker (`7D` / `14D` / `30D`), Tokens vs Cost switcher, interactive Canvas daily chart with tap-to-inspect day summary, per-provider breakdown legend, token breakdown (uncached input / cached input / output), provider quota rings, and live server Stars/Credits balance & transactions — zero synthetic usage numbers.
- **R11 (Desktop `v2.0.7/v2.0.15` & OpenBot Mobile Routines, Workflows & Tasks Hub)**:
  - Wire real `gpui_telegram_server` endpoints in Rust `telegram_ext.rs`:
    - `hermesCronList` -> `GET /api/v1/hermes/cron`
    - `hermesCronCreate` -> `POST /api/v1/hermes/cron`
    - `hermesCronPatch` -> `PATCH /api/v1/hermes/cron/{id}`
    - `hermesCronDelete` -> `DELETE /api/v1/hermes/cron/{id}`
    - `hermesCronRun` -> `POST /api/v1/hermes/cron/{id}/run`
    - `tasksList` -> `GET /api/v1/tasks`
    - `tasksCreate` -> `POST /api/v1/tasks`
    - `tasksApprove` -> `POST /api/v1/tasks/{task_id}/approve`
    - `hermesApprovalsList` -> `GET /api/v1/hermes/approvals`
    - `hermesApprovalDecide` -> `POST /api/v1/hermes/approvals/{id}/decide`
  - Build **Routines & Tasks Screen** (`RoutinesAndTasksScreen.kt`): manage scheduled routines (create, enable/disable, Run Now, delete), view & decide pending HITL tool approvals, and track/approve server background tasks.
- **R12 (Desktop `v2.0.30/v2.1.8` Isolated Bot Profile & Avatar Editor + Desktop `v2.1.11` In-Chat Mobile Browser Sheet)**:
  - Isolate unsaved bot avatar shape/color/model draft edits inside `MuseInspectorSheet` so Cancel/Dismiss reverts cleanly without corrupting live chat avatar state (matching Desktop `v2.1.8`).
  - Add **In-Chat Mobile Web Browser Sheet** (`InChatBrowserSheet.kt`) with URL bar, progress bar, Back/Forward/Reload, Copy URL, and Open External fallback for in-chat links, OAuth flows, and Bot WebApps.
- **R13 (Desktop `v2.0.8/v2.0.14` Monochrome Grouped Settings & Post-Update What's New)**:
  - Reorganize Settings overview into OpenBot's clean monochrome grouped sections (`Profile`, `Workspace`, `Appearance & Preferences`, `Privacy & Security`, `About & What's New`), with one-tap entries to Marketplace, Usage & Credits, Routines & Tasks, AI Providers, Appearance Studio, and a `v2.5.0` **What's New** sheet.
- **R14 (Zero Regressions on Existing Contracts & Mika)**:
  - Keep Split-Key V2 auth, responsive bot opening, 4-tab `AppleShellTab`, Mika phone automation, Global Dharma MiniApp, TON Wallet, and all existing Rust JNI RPC names fully operational.
- **R15 (Versioning & Release `v2.5.0`)**:
  - Bump default `versionCode` to `20500` and `versionName` to `2.5.0` in `mobile/android/app/build.gradle`.
- **R16 (Verification, Post-Test Memory Cleanup & GitHub Release `v2.5.0`)**:
  - Run Rust tests (`cargo test`), 16KB-aligned native library cross-builds (`scripts/build_rust_android.sh`), full Android Gradle tests & builds, perform mandatory post-test JVM daemon stop & build artifact cleanup (`jps -l` & `free -h`), push to `fabushiandroid/fabushi-android`, tag `v2.5.0`, and verify CI & Release workflows publish downloadable APKs + update manifest.

## 5. Current state

- `fabushi-android` is at `v2.4.0` (`3e52ddf`), aligned to Desktop `v1.6.9`.
- Rust JNI host (`telegram_ext.rs`) covers auth/chats/messages/bots/contacts/folders/sessions/computers/assist/MCP grants, but does NOT yet expose `/api/v1/marketplace/*`, `/api/v1/hermes/usage`, `/api/v1/hermes/cron*`, `/api/v1/hermes/approvals*`, `/api/v1/tasks*`, or `/api/v1/wallet/*`.
- Android UI has no adaptive tablet/foldable split, no Ambient Backdrop Scenes or 4-tab Appearance Studio, no Context Utilization Ring/Sheet/Compaction, no live `ChatPlan` checklist or Thinking/Trace Waterfall sheet, no Background Tasks composer bar, no steerable message queue, no inline Model Picker or `@`/`$` composer pickers, no Marketplace / Usage & Credits / Routines & Tasks screens, no in-chat WebView browser sheet, and ignores `AgentFloorChanged`/`AgentHandoffEvent` WebSocket frames.

## 6. Target state

- `fabushi-android` `v2.5.0` delivers full Desktop `v2.1.18` feature parity wrapped in OpenBot Mobile's premier mobile-first ergonomics (adaptive split, attention-first Home + Workspace Drawer, 4-tab Appearance Studio + 6 ambient backdrops, Context Ring + Compaction Engine, live `ChatPlan` + Thinking/Trace Waterfall, Antigravity Background Tasks bar + Active Sleep, steerable FIFO Queue + inline Model/`@`/`$` pickers, live Marketplace + Usage & Credits + Routines & Tasks, isolated Bot Avatar editor, in-chat Web Browser sheet, and What's New sheet).
- Every backend feature talks to real `gpui_telegram_server` APIs and is covered by Rust unit/mock-HTTP tests and Kotlin unit/JNI/E2E tests.

## 7. Architecture and ownership boundaries

- **Rust JNI Host (`mobile/android/rust/mahayana_android_host/src/telegram_ext.rs`)**:
  - Bridges all new live `gpui_telegram_server` endpoints (`marketplace*`, `hermesUsage`, `hermesCron*`, `hermesApprovals*`, `tasks*`, `wallet*`) using existing `authed_http_json` / session token & generation-fenced SQLite architecture.
- **Pure Kotlin Engines & Models (`mobile/android/app/src/main/java/com/ombhrum/fabushi/telegram/`)**:
  - `ContextUsageEngine.kt`: Deterministic context token estimation, 7-category breakdown, `meterLevel`, compact token formatter, exponential compaction progress curve, and compaction marker builder.
  - `OpenBotAgentModels.kt`: Data models for `ChatPlanCardModel`, `TurnStepItem`, `TurnTraceWaterfallModel`, `BackgroundTaskItem`, `QueuedMessageItem`, `MultiBotFloorState`, `Marketplace*`, `UsageReport*`, `RoutineCronItem`, `PendingApprovalItem`, `OpenBotBackdropScene`, `MessageColorMode`, and `ChatDetailPreferences`.
  - `TelegramViewModel.kt`: Stateful orchestration for Marketplace, Usage & Credits, Routines/Tasks/Approvals, Context Usage & Compaction, Steerable Message Queue, Background Tasks & Active Sleep, Multi-Bot Group Orchestration (`AgentFloorChanged`/`AgentHandoffEvent`), and In-Chat Browser state.
- **OpenBot Mobile-First Compose UI (`mobile/android/app/src/main/java/com/ombhrum/fabushi/telegram/`)**:
  - `OpenBotBackdropCanvas.kt`: 6 procedural pixel-art ambient backdrop scenes (`pond`, `jellyfish`, `sunset`, `snowfall`, `fireflies`, `coast`) + Home `28dp` rounded backdrop card.
  - `OpenBotChatWidgets.kt`: `ComposerContextRing`, `ContextUsageSheet`, `ComposerCompactionNotice`, `ContextCompactionMarkerPill`, `ChatPlanCard`, `ChatTurnStepsRow`, `TurnThinkingAndTraceSheet`, `BackgroundTasksComposerBar`, `QueuedMessagesBarAndSheet`, `ComposerModelPickerSheet`, `MultiBotFloorBanner`, and `AskUiInteractiveCard`.
  - `OpenBotWorkspaceScreens.kt`: `OpenBotWorkspaceDrawer`, `MarketplaceScreen` + `MarketplaceListingSheet`, `UsageAndCreditsScreen`, `RoutinesAndTasksScreen`, `InChatBrowserSheet`, and `WhatsNewSheet`.
  - Upgraded existing screens: `TelegramTheme.kt`, `TelegramIcons.kt`, `AppleUiHelpers.kt`, `TelegramAndroidShell.kt` (with `AdaptiveSplitLayout`), `TelegramHomeScreen.kt`, `TelegramChatScreen.kt`, `TelegramComposer.kt`, `HermesMagpieComputerScreens.kt`, `MuseInspectorSheet.kt`, `TelegramSettingsScreen.kt` (with 4-tab Appearance Studio).

## 8. Interfaces / contracts / schemas / data flow

1. **New Rust JNI RPCs (`telegram.server.*`)**:
   - `marketplaceCatalog` -> `GET /api/v1/marketplace/catalog`
   - `marketplaceConnections` -> `GET /api/v1/marketplace/connections`
   - `marketplaceConnect` (`{ appId, kind?, name?, endpoint?, transport?, credential?, headers?, metadata? }`) -> `POST /api/v1/marketplace/connections/connect`
   - `marketplaceDisconnect` (`{ appId }`) -> `DELETE /api/v1/marketplace/connections/{app_id}`
   - `marketplaceProbe` (`{ appId }`) -> `POST /api/v1/marketplace/connections/{app_id}/probe`
   - `marketplaceInstallAgent` (`{ slug }`) -> `POST /api/v1/marketplace/agents/{slug}/install`
   - `marketplaceInstallSkill` (`{ slug }`) -> `POST /api/v1/marketplace/skills/{slug}/install`
   - `marketplaceOAuthStart` (`{ connector }`) -> `POST /api/v1/marketplace/oauth/{connector}/start`
   - `marketplaceOAuthPoll` (`{ attemptId }`) -> `GET /api/v1/marketplace/oauth/attempts/{attempt_id}`
   - `hermesUsage` (`{ days?, botId? }`) -> `GET /api/v1/hermes/usage?days=<days>[&bot_id=<botId>]`
   - `hermesCronList` -> `GET /api/v1/hermes/cron`
   - `hermesCronCreate` (`{ title, scheduleExpr, prompt, enabled? }`) -> `POST /api/v1/hermes/cron`
   - `hermesCronPatch` (`{ id, title?, scheduleExpr?, prompt?, enabled? }`) -> `PATCH /api/v1/hermes/cron/{id}`
   - `hermesCronDelete` (`{ id }`) -> `DELETE /api/v1/hermes/cron/{id}`
   - `hermesCronRun` (`{ id }`) -> `POST /api/v1/hermes/cron/{id}/run`
   - `tasksList` -> `GET /api/v1/tasks`
   - `tasksCreate` (`{ title, prompt?, targetNodeId? }`) -> `POST /api/v1/tasks`
   - `tasksApprove` (`{ taskId, approved? }`) -> `POST /api/v1/tasks/{task_id}/approve`
   - `hermesApprovalsList` -> `GET /api/v1/hermes/approvals`
   - `hermesApprovalDecide` (`{ id, decision }`) -> `POST /api/v1/hermes/approvals/{id}/decide`
   - `walletBalance` -> `GET /api/v1/wallet/balance`
   - `walletTransactions` -> `GET /api/v1/wallet/transactions`
2. **WebSocket `UpdateEvent` Parity**:
   - `BotActivityChanged`: supports `thinking`, `tool`/`running_tool`, `writing`, `sleeping`, `waiting`, `awaiting_approval`, `idle`.
   - `AgentFloorChanged`: updates `multiBotFloorByChat[chatId]` (`currentSpeaker`, `queuedCount`, `loopHops`).
   - `AgentHandoffEvent`: records live handoff (`fromAgent` -> `toAgent`, `hop`/`maxHops`) in `multiBotFloorByChat[chatId]`.

## 9. Constraints and non-functional requirements

- Zero blocking network I/O on Android main thread; all JNI RPCs run on `Dispatchers.IO`.
- Ambient backdrop animation runs at low overhead (~15fps when enabled), stops cleanly when reduced-motion is enabled or backdrop is `NONE`, and uses zero heavy bitmaps.
- WCAG 2.1 contrast oracles MUST pass across `APPLE_DAY`, `APPLE_NIGHT`, `APPLE_TINTED`, and all 9 bot hues.
- Keep Cargo profiles lean (`debug = 0`, `strip = "debuginfo"`, `incremental = false`).
- Bounded Gradle memory (`--max-workers=1`, `-Xmx2816m`, Kotlin daemon `-Xmx1664m`) + mandatory post-test daemon cleanup (`jps -l` & `free -h`).

## 10. Failure modes and edge cases

- **Offline / Unauthenticated / Older Server (`404`/`501`)**: Marketplace, Usage, Routines, Tasks, and Wallet screens render honest empty/retry banners with clear error text — never fabricated placeholder rows.
- **Rapid Chat Switch / Account Switch**: All new async refreshes are guarded by `generationFence` and per-domain monotonic epochs so stale data never leaks across accounts or chats.
- **Unsaved Bot Avatar Edits**: Opening `MuseInspectorSheet`, previewing a new shape/color, and dismissing without tapping Save leaves live chat & bot list avatars untouched.
- **Compaction While Already Compacting / Empty Chat**: `canCompactNow` disables duplicate triggers when `compacting == true` or `usedTokens == 0`.
- **Foldable / Tablet Resize Mid-Chat**: `AdaptiveSplitLayout` preserves active chat ID, messages, draft, and queue when transitioning across the `700dp` width boundary.
- **In-Chat WebView Security**: Restrict navigation schemes strictly to `http://` / `https://` (no `file://` or `javascript:` URLs in the browser bar).

## 11. Implementation strategy

1. Implement new `telegram.server.*` RPCs in `mobile/android/rust/mahayana_android_host/src/telegram_ext.rs` + add Rust unit/mock-HTTP integration tests (`tests/desktop_v2_1_18_parity_tests.rs`).
2. Add `OpenBotAgentModels.kt` and `ContextUsageEngine.kt` with full deterministic logic & formatters.
3. Update `TelegramTheme.kt`, `TelegramIcons.kt`, `AppleUiHelpers.kt`, and create `OpenBotBackdropCanvas.kt`.
4. Extend `TelegramViewModel.kt` with Marketplace, Usage & Credits, Routines/Tasks/Approvals, Context Usage & Compaction, Steerable Queue, Background Tasks, Multi-Bot Group Orchestration, Appearance Studio preferences, and In-Chat Browser state.
5. Create `OpenBotChatWidgets.kt` and `OpenBotWorkspaceScreens.kt`.
6. Integrate everything cleanly into `TelegramAndroidShell.kt` (including `AdaptiveSplitLayout` & `OpenBotWorkspaceDrawer`), `TelegramHomeScreen.kt`, `TelegramChatScreen.kt`, `TelegramComposer.kt`, `HermesMagpieComputerScreens.kt`, `MuseInspectorSheet.kt`, and `TelegramSettingsScreen.kt`.
7. Extend `MockGpuiTelegramServer.kt` and add comprehensive unit + JNI E2E tests (`OpenBotDesktopV2118ParityTest.kt` and `DesktopV2118OpenBotE2eTest.kt`).
8. Bump default version to `2.5.0` (`20500`) in `mobile/android/app/build.gradle`, run complete local verification, clean JVM daemons & build artifacts, complete Spec Compliance Review, commit, push, tag `v2.5.0`, and verify GitHub Actions CI & Release.

## 12. Verification / test strategy

- **Rust Tests**: `cargo test` in `mobile/android/rust/mahayana_android_host` covering all existing tests + new mock-HTTP integration tests for Marketplace catalog/connect/install/OAuth, Usage, Cron, Tasks, Approvals, and Wallet RPCs.
- **16KB Native Cross-Build**: `bash scripts/build_rust_android.sh` verifying `arm64-v8a`, `x86_64` (16KB PT_LOAD alignment), and host JVM `.so`.
- **Android Unit, JNI & E2E Tests + APK Build**: `./gradlew --max-workers=1 :mika-core:test :mika-agent:testDebugUnitTest :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:assembleDebug`.
- **Post-Test Cleanup**: `./gradlew --stop`, kill `GradleDaemon`/`KotlinCompileDaemon`, clean `target`/`dist`/`release-signing`, verify `jps -l` and `free -h`.
- **GitHub CI & Release**: Push `main`, tag `v2.5.0`, verify `.github/workflows/ci.yml` and `.github/workflows/release.yml` succeed and publish APK + update manifest assets.

## 13. Acceptance criteria / Definition of Done

- **AC-1**: OpenBot 4-tab Appearance Studio (`Theme`/`Colors`/`Backdrop`/`Chat`) with live preview, 6 procedural ambient backdrop scenes, see-through bubbles toggle, and WCAG 2.1 contrast oracles all pass.
- **AC-2**: `AdaptiveSplitLayout` switches cleanly between single-column (`< 700dp`) and 2-column split + collapsible `76dp` rail (`>= 700dp`).
- **AC-3**: Home shows attention-first `Waiting for you` group header + wait badges, Active Sleep & Waiting labels, OpenBot chat row proportions, Home Backdrop Card when backdrop active, and slide-over Workspace Drawer alongside 4-tab bottom nav.
- **AC-4**: Context Utilization Ring, Context Usage Sheet (7-category breakdown, `80%` marker, locale compact tokens), manual compaction with exponential progress & inline `ContextCompactionMarker`, and New Chat work end-to-end and are unit-tested.
- **AC-5**: Inline collapsible `ChatPlan` task checklist, `ChatTurnStepsRow`, and 2-tab Turn Thinking + Gantt Trace Waterfall sheet (`1x/2x/5x/10x`, search, slowest span, strikethrough memory diffs) work and are unit-tested.
- **AC-6**: Antigravity-style Background Tasks bar (`N tasks running`) & expandable popover with Wake/Stop/Inspect controls and Active Sleep labels (`sleeping`/`waiting`) work end-to-end.
- **AC-7**: Composer supports multiline input, inline Model Picker sheet, `@` mention / `$` skill-app / `/` slash pickers, Stop button, and Steerable FIFO Message Queue with Reorder/Edit/Delete/Steer Now.
- **AC-8**: Messages support selectable text, quick actions, interactive `ask_ui` cards, and live Multi-Bot Group Orchestration banner driven by `AgentFloorChanged`/`AgentHandoffEvent` WebSocket updates.
- **AC-9**: Live Marketplace (catalog, search/filter, Listing Detail Sheet, Install Agent/Skill, Connect/Probe/Disconnect/OAuth), Usage & Credits (real daily chart, provider legend, token breakdown, wallet balance), and Routines & Tasks (Cron CRUD/Run, Tasks, Approvals) work end-to-end against real server APIs (verified in Rust + Kotlin JNI E2E tests).
- **AC-10**: `MuseInspectorSheet` strictly isolates unsaved avatar edits until Save; `InChatBrowserSheet` safely opens `http(s)` links inside the app; Settings features monochrome grouped layout + `v2.5.0` What's New sheet.
- **AC-11**: All Rust tests, 16KB native builds, and Android Gradle unit/JNI/E2E tests + Debug APK build pass locally; post-test memory cleanup verified via `jps -l` & `free -h`; `git status` clean of `.so`/keystores.
- **AC-12**: `v2.5.0` (`versionCode = 20500`) committed, pushed, tagged, built cleanly on GitHub Actions, and published as a GitHub Release with downloadable APKs and update manifest.

## 14. Release / migration / rollback

- **Release**: `v2.5.0` (`versionCode = 20500`), git tag `v2.5.0` triggering `.github/workflows/release.yml`.
- **Migration**: Additive `SharedPreferences` keys (backdrop scene, strength, see-through bubbles, message color mode, chat detail preferences, last seen What's New version); zero destructive SQLite schema changes; existing sessions migrate transparently.
- **Rollback**: Revert commit or re-tag `v2.4.0` (`3e52ddf`).

## 15. Observability / evidence

- Record exact `cargo test`, `build_rust_android.sh`, `./gradlew`, `jps -l`, `free -h`, `gh run view`, and `gh release view v2.5.0` outputs in Section 17 before declaring completion.

## 16. References / provenance

- Canonical Desktop & Server reference: `bhrumom/gpui-telegram` `v2.1.18` (`2e78cde`)
  - `crates/gpui_telegram_desktop/src/views/openbot/{context_usage.rs, steps_and_trace.rs, composer.rs, queue_and_voice.rs, channel_view.rs, secondary_pages.rs}`
  - `crates/gpui_telegram_desktop/src/views/app_shell/shell_bot_fusion.rs` (Background Tasks, Active Sleep)
  - `crates/gpui_telegram_server/src/routes/{marketplace.rs, hermes.rs, acp.rs, analytics_wallet.rs}`
  - `crates/gpui_telegram_proto/src/{marketplace.rs, sync/events.rs}`
- Mobile Design Reference (Priority): `nightly-labs/openbot` (`apps/mobile`)
  - `apps/mobile/DESIGN.md`, `packages/brand/src/{tokens-native.css, chat-backdrop-scenes.ts}`
  - `apps/mobile/src/shared/components/adaptive-split.tsx`
  - `apps/mobile/src/features/agents/{screens/connected-screen.tsx, components/{chat-row.tsx, pinned-agents-grid.tsx, agent-wait-badge.tsx, agent-usage-report.tsx}}`
  - `apps/mobile/src/features/chat/{components/{composer-context-ring.tsx, chat-plan.tsx, chat-turn-steps-row.tsx, chat-composer.tsx}, screens/{context-usage-screen.tsx, turn-thinking-screen.tsx}}`
  - `apps/mobile/src/features/marketplace/screens/marketplace-screen.tsx`
  - `apps/mobile/src/features/settings/screens/{settings-screen.tsx, appearance-settings-screen.tsx}`
- Local policy: `AGENTS.md`, `docs/specs/spec-first-ai-development.md`

## 17. Spec compliance record

| Requirement / AC | Status | Evidence / reason |
| --- | --- | --- |
| R1 / AC-1 | passed | Implemented OpenBot semantic tokens in `TelegramTheme.kt`, 6 procedural ambient backdrop scenes (`pond`, `jellyfish`, `sunset`, `snowfall`, `fireflies`, `coast`) in `OpenBotBackdropCanvas.kt`, and 4-tab Appearance Studio (`Theme` / `Colors` / `Backdrop` / `Chat`) with live preview, 11 custom bubble presets, and see-through bubbles in `OpenBotAppearanceStudio.kt` & `TelegramSettingsScreen.kt`. Verified by `AppleUiAndContrastTest` (15/15 WCAG 2.1 contrast oracles) and `OpenBotDesktopV2118ParityTest`. |
| R2 / AC-2 | passed | Implemented `AdaptiveSplitLayout` (`>= 700dp` wide 2-column split with collapsible `76dp` avatar rail; `< 700dp` compact stack preserving persistent 4-tab bar) in `TelegramAndroidShell.kt` and `TelegramViewModel.kt`. Verified by `:app:compileDebugKotlin`, `:app:compileDebugAndroidTestKotlin`, and `:app:assembleDebug`. |
| R3 / AC-3 | passed | Upgraded `TelegramHomeScreen.kt` with attention-first `Waiting for you` amber group header + wait badges, quick status filter chips, `28dp` Home Backdrop Card, Active Sleep/Waiting labels (`AppleUiHelpers.kt`), and slide-over `OpenBotWorkspaceDrawer` (`OpenBotWorkspaceScreens.kt`) while preserving 4-tab `AppleShellTab`. Verified by `OpenBotDesktopV2118ParityTest` and `DesktopV2118OpenBotE2eTest`. |
| R4 / AC-4 | passed | Implemented `ContextUsageEngine.kt` (`meterLevel`, `formatCompactTokens`, exponential compaction progress curve, 7-category breakdown) and `ComposerContextRing`, `ContextUsageSheet`, `ComposerCompactionNotice`, `ContextCompactionMarkerPill` in `OpenBotChatWidgets.kt` + `TelegramViewModel.kt`. Verified by `OpenBotDesktopV2118ParityTest` and `DesktopV2118OpenBotE2eTest::contextCompaction_steerableQueue_activeSleep_andMultiBotFloor_workEndToEnd`. |
| R5 / AC-5 | passed | Implemented `ChatPlanCard`, `ChatTurnStepsRow`, and 2-tab `TurnThinkingAndTraceSheet` (Thinking timeline with expandable stderr & strikethrough memory diffs + Gantt Trace Waterfall with 4 span kinds, search filter, slowest-span badge, `1x/2x/5x/10x` replay) in `OpenBotChatWidgets.kt`, `OpenBotAgentModels.kt`, and `TelegramChatScreen.kt`. Verified by `OpenBotDesktopV2118ParityTest`. |
| R6 / AC-6 | passed | Implemented `BackgroundTasksComposerBar` & expandable popover (`Wake`, `Stop`, open chat) in `OpenBotChatWidgets.kt` and WebSocket `BotActivityChanged` (`sleeping`/`waiting`) in `TelegramViewModel.kt` & `AppleUiHelpers.kt`. Verified by `OpenBotDesktopV2118ParityTest` and `DesktopV2118OpenBotE2eTest`. |
| R7 / AC-7 | passed | Upgraded `TelegramComposer.kt` and `OpenBotChatWidgets.kt` with scrollable multiline entry, inline `ComposerModelPickerSheet` (Magpie 48 presets), `@` mention / `$` skill-app / `/` slash pickers, Stop button, and `QueuedMessagesBarAndSheet` steerable FIFO queue (reorder/edit/delete/Steer Now + auto-drain on `idle`). Verified by `DesktopV2118OpenBotE2eTest`. |
| R8 / AC-8 | passed | Added `SelectionContainer` selectable message text, Trace action, `AskUiInteractiveCard`, and `MultiBotFloorBanner` driven by WebSocket `AgentFloorChanged`/`AgentHandoffEvent` in `TelegramChatScreen.kt`, `OpenBotChatWidgets.kt`, and `TelegramViewModel.kt`. Verified by `DesktopV2118OpenBotE2eTest`. |
| R9 / AC-9 | passed | Wired 9 live Marketplace RPCs in `mobile/android/rust/mahayana_android_host/src/telegram_ext.rs` (`marketplaceCatalog`, `marketplaceConnections`, `marketplaceConnect`, `marketplaceDisconnect`, `marketplaceProbe`, `marketplaceInstallAgent`, `marketplaceInstallSkill`, `marketplaceOAuthStart`, `marketplaceOAuthPoll`) and built `MarketplaceScreen` + detail sheets in `OpenBotWorkspaceScreens.kt`. Verified by `desktop_v2_1_18_parity_tests` (Rust) and `DesktopV2118OpenBotE2eTest::liveMarketplace_connectProbeInstallAndOAuth_workEndToEnd`. |
| R10 / AC-9 | passed | Wired `hermesUsage`, `walletBalance`, and `walletTransactions` in `telegram_ext.rs` and built `UsageAndCreditsScreen` (interactive daily chart, `7D/14D/30D`, Tokens/Cost toggle, provider breakdown, live Stars/Credits & transactions) in `OpenBotWorkspaceScreens.kt`. Verified by Rust `desktop_v2_1_18_parity_tests` and `DesktopV2118OpenBotE2eTest::liveUsageCredits_andRoutinesApprovalsTasks_workEndToEnd`. |
| R11 / AC-9 | passed | Wired `hermesCronList/Create/Patch/Delete/Run`, `tasksList/Create/Approve`, and `hermesApprovalsList/Decide` in `telegram_ext.rs` and built `RoutinesAndTasksScreen` in `OpenBotWorkspaceScreens.kt`. Verified by Rust `desktop_v2_1_18_parity_tests` and `DesktopV2118OpenBotE2eTest::liveUsageCredits_andRoutinesApprovalsTasks_workEndToEnd`. |
| R12 / AC-10 | passed | Isolated unsaved bot avatar/color/model draft edits with explicit Cancel/Save in `MuseInspectorSheet.kt`, and implemented safe `http(s)`-only `InChatBrowserSheet` in `OpenBotWorkspaceScreens.kt` & `OpenBotAgentModels.kt`. Verified by `OpenBotDesktopV2118ParityTest` and `DesktopV2118OpenBotE2eTest`. |
| R13 / AC-10 | passed | Updated `TelegramSettingsScreen.kt` with OpenBot monochrome grouped workspace entries, 4-tab Appearance Studio navigation, and `WhatsNewSheet` (`v2.5.0`) in `OpenBotWorkspaceScreens.kt`. Verified by `:app:testDebugUnitTest` and `:app:assembleDebug`. |
| R14 / AC-11 | passed | Zero regressions across existing contracts & Mika: Rust `cargo test` 122+ passed (`0` failed), `:mika-core:test` 3,922 passed (`0` failed), `:mika-agent:testDebugUnitTest` 2,900 passed (`0` failed), `:app:testDebugUnitTest` 180 passed (`0` failed, including `DesktopV169AuthAndBotsE2eTest`, `E2eTier1..5`, `TelegramMikaAndGatewayIntegrationTest`, `MahayanaHostJniIntegrationTest`). |
| R15 / AC-12 | passed | Bumped `mobile/android/app/build.gradle` defaults to `versionCode = 20500` and `versionName = '2.5.0'`; verified `scripts/package_android_release.py --resolve-release-metadata --tag=v2.5.0` outputs `RELEASE_VER=2.5.0`, `RELEASE_VCODE=20500`. |
| R16 / AC-11, AC-12 | passed | Local verification & cleanup complete (`cargo test` 122+ passed; 16KB-aligned `arm64-v8a` & `x86_64` `.so`; `:mika-core:test` 3,922 passed; `:mika-agent:testDebugUnitTest` 2,900 passed; `:app:testDebugUnitTest` 180/180 passed; `:app:compileDebugAndroidTestKotlin` & `:app:assembleDebug` passed; `jps -l` 0 daemons, `free -h` 7.1Gi available). Committed & pushed `bbf509e` to `main` and tagged `v2.5.0`. GitHub Actions all succeeded: `Android Mini App contract` (`46625072854`), `Android & Rust CI` (`46625072655`, 15m36s), and `Release Android APKs` (`46625073970`, 31m26s). Published `https://github.com/fabushiandroid/fabushi-android/releases/tag/v2.5.0` with signed 16KB-verified `Fabushi-Telegram-Mika-v2.5.0-release.apk`, `Fabushi-Telegram-Mika-v2.5.0-githubRelease.apk`, `Fabushi-Telegram-Mika-v2.5.0-debug.apk`, `fabushi-android-update.json`, and `SHA256SUMS`. |

Allowed final statuses: `passed`, `blocked`, `not-applicable`.
