# Fabushi Android v2.8.0 — Telegram iOS-Grade UI/UX Refactor, Ultra-Fast Sync & Bot Messaging Repair — Specification

Status: active (approved)
Owner: fabushiandroid/fabushi-android maintainers
Last updated: 2026-12-07
Related issue/task/PR: Builds on completed predecessor `docs/specs/desktop-v2-7-1-fabushi-android-parity.md` (`v2.7.0` / `versionCode = 20700` @ `main@f68b4f3`); targets Fabushi Android **`v2.8.0`** (`versionCode = 20800`, tag `v2.8.0`); preserves active companion contracts `docs/specs/global-dandelion-miniapp-contract.md` (`AND-GD-01..05`) and `docs/specs/spec-first-ai-development.md`.

---

## 1. Context / problem

Following the `v2.7.0` parity release (`main@f68b4f3`), real-world testing of Fabushi Android against a live `gpui_telegram_server` identified **three severe user-facing defects** reported directly by the user:
- *"现在这个软件的UI/UX非常丑，请你把它按照Telegram iOS的风格重构得更加美观优雅"* (UI/UX feels cluttered, dated, and un-Telegram-like; needs a cohesive Telegram iOS-grade redesign)
- *"还有现在的同步消息太慢了，半天不出来"* (Message & dialog syncing is painfully slow; chats/messages take forever or fail to appear)
- *"还有就是现在给bot发消息是报错误的，太多问题了，你深入去做吧"* (Sending messages to bots fails with errors; multiple wire-contract & state bugs across bot messaging)

Deep read-only ground-truth audits across Android Kotlin (`:app`), Rust JNI host (`mobile/android/rust/mahayana_android_host`), vendored `gpui_telegram_proto`, and canonical `bhrumom/gpui-fabushi` `crates/gpui_telegram_server` uncovered exact root causes across all three pillars:

1. **Pillar A — Fatal Bot Messaging & Server Wire-Contract Bugs (`BC-1..BC-7`)**:
   - **BC-1 (P0 — 100% Fatal on Real Server)**: `gpui_telegram_server` (`routes/messages.rs:666-685`, `gpui_telegram_proto/src/contracts/messages.rs:22`) strictly requires `client_nonce` to be a positive JSON integer in `1..=i64::MAX`, returning `HTTP 400 {"error":"invalid_nonce"}` on any string. Android Kotlin generates UUID strings across all 7 send paths (`TelegramViewModel.kt:3440,3485,4050,4248,4408,4479`, `TelegramMediaVoiceController.kt:325,714`), and Rust `telegram_ext.rs:2258-2263,2706-2711` emits `client_nonce` via `insert_opt_str` as a JSON string. Every existing mock hid this by accepting strings.
   - **BC-2 (P0 — Blank Real-Time Bot Replies)**: Live bot replies arrive via `WsServerFrame::PtsPush(UpdateEvent::NewMessage/EditMessage)` with `{"content":{"type":"Text","data":{"text":"Hello!","entities":[]}}}` (`content.data.text` is a String). Both Kotlin `extractMessageText` (`TelegramViewModel.kt:9778-9798`) and Rust `ingest_sync_item` (`telegram_ext.rs:6331-6335`) only inspect nested `data.text.text` (Object) and never string `data.text`, rendering every live WS bot message blank.
   - **BC-3 (P0 — Streaming Bot `EditMessage` & Completion Reconciliation)**: `EditMessage` (`TelegramViewModel.kt:8363-8379`) hardcodes `edited = true` (false "已编辑" badge on every streamed bot reply), drops `inline_keyboard`/`turn_trace`/`ask_ui`/`chat_plan`, never updates `chats.preview`, and discards edits for unseen `msgId`. `BotActivityChanged(idle)` (`:8611-8683`) never reconciles latest messages from server, so `message_extras` inline keyboards (`⚙️ 选择 AI 供应商`, `🛡️ 批准/拒绝`, `🚀 打开应用`) never appear until exiting and re-entering the chat. Missing `sender_name` on WS `MessageItem` renders `"对方"` (`:9504-9506`).
   - **BC-4 (P0 — Bot DM Misclassified as Secret Chat + Provisional `bot:*` Race)**: `resolveConversationKind` (`TelegramViewModel.kt:9419-9424`) maps server `chat_type = 4` (Bot DM) to `SECRET` (and swaps `2=supergroup`/`3=channel`), causing bot chats without `"kind"` (e.g., `addContact` response) to lock closed with `E2EE_PLAINTEXT_FORBIDDEN`. Sending while `activeChatId` is still provisional `"bot:<username>"` (`:2780-2888,2926,3497-3592`) drops silently into local-only offline SQLite instead of materializing the server chat.
   - **BC-5..BC-7 (P1 — Broken Bot Features & Wire Mismatches)**:
     - Inline bot queries (`telegram_ext.rs:5133-5156`) send `POST /api/v1/bots/inline-query` instead of `GET` → `HTTP 405`.
     - `sendChatCallback` (`:5119-5131`) omits non-optional `message_id: i64` default and uses 15–20s read timeout instead of 60s needed for synchronous slash callbacks (`/help`, `/memory`, `/tools`).
     - `clickInlineButton` (`TelegramViewModel.kt:4650-4676`) does not navigate to `MAGPIE_GATEWAY` on `"hermes:open_ai_providers"`.
     - Context compaction (`TelegramAgentResilienceController.kt:890`) calls non-existent `/api/v1/chats/{id}/compact` without falling back to `/compact`.
     - `Location` (`"location"` vs `"Location"`), `Contact` (`"contact"` + `display_name`/`phone` vs `"Contact"` + `first_name`/`phone_number`), and `MessageEntity` (`{"type":"bold"}` vs `{"entity_type":{"type":"Bold"}}`) fail/drop on server (`TelegramViewModel.kt:4436-4515,9610-9621,10620-10635`).
     - `uploadMedia` omits `isVoice`/`isVideoNote` (`TelegramMediaVoiceController.kt:757-764`); `inferContentType` misses `"media"`/`"venue"`/`"live_location"`/`"animation"`; `parseServerMessageJson` fails on `VoiceItem.waveform` JSON integer array, `duration_seconds`, `poll_id`, string `last_message`, and `peer_avatar_shape`/`peer_avatar_color`.
     - `cycleCodingAgentPermission` (`:5921-5926`) sends partial `coding_agent` JSON that wipes server `provider_kind`/`workspace_path`/`use_worktree`/`bound_node_id`.
     - `isBotChatBusy` (`:11871-11876`) treats any non-idle string (`"error"`, `"stopped"`, `"completed"`, `"ready"`, `"online"`) as busy, permanently trapping outgoing sends in `queuedMessagesByChat`.

2. **Pillar B — Severe Sync Latency & Dropped-History Bugs (`RC-1..RC-6`)**:
   - **RC-1 (P0 — 31-Step Serial Waterfall + Duplicate Startup Storm)**: `refreshAllFromHost` (`TelegramViewModel.kt:946-1404`) runs 11 blocking HTTP calls + 20 local JNI RPCs serially before connecting WS (`:1116`) or emitting `_state.update` (`:1121`) — 6–45s+ on cold WAN startup. `init` (`:417`) and `MainActivity.kt:79-84` trigger `refreshAllFromHost()` twice concurrently with no single-flight coalescing.
   - **RC-2 (P0 — Zero HTTP Connection Pooling)**: `telegram_ext.rs:6848,6894,6953,7020,7064` (plus `wallet.rs`, `magpie.rs`) construct a fresh `ureq::Agent` per request, paying cold DNS + TCP + TLS handshakes on every single call (2×–3× latency penalty).
   - **RC-3 (P0 — Write-Only Cache & Missing Server Message Cache)**: `tg_server_chats` / `tg_server_folders` / `tg_server_pinned_messages` / `tg_server_drafts` are written on fetch but never read for startup/chat hydration; no `tg_server_messages` table exists. Every `openChat()` starts blank, fires 5 HTTP calls unconditionally (including `listTopics` on 1:1 DMs and `listScheduled`), and flashes misleading `"暂无消息"` / unstarted-bot `START` card due to missing `loadingMessagesChatIds`.
   - **RC-4 (P0 — Coarse Epoch Guards Silently Drop Entire Responses)**: `fetchServerMessagesForChat` (`:7956,:8005`) and `refreshAllFromHost`/`refreshChatsFromServer` (`:1018,:1208,:12742,:12749`) discard entire 50-message history responses or full dialog lists with zero retry whenever ANY WS event or send increments the epoch while the request is in flight.
   - **RC-5 (P1 — Silent Zombie WebSocket, Missing Resume Hook & Broken `syncDifference`)**: `wsHttpClient` (`:268`) has `pingInterval = 0` and sends zero app pings (hanging silently on mobile NAT timeouts); `MainActivity.onStart()` (`:185-193`) has zero foreground/network recovery hook; `handle_sync_difference` (`telegram_ext.rs:6244-6321`) and `syncPtsGapRecovery` (`TelegramViewModel.kt:8193-8228`) ignore canonical `new_messages` and `other_updates` fields and never loop on `has_more == true`.
   - **RC-6 (P1/P2 — SQLite `init_schema` Thrashing, Unbatched Writes & Main-Thread Parsing/I/O)**: `init_schema(conn)` executes 18 `CREATE TABLE` + 8 failing `ALTER TABLE` statements on every single RPC under `self.db`; bulk cache writes commit 1 transaction per row; JSON + Markdown entity parsing runs on `Dispatchers.Main`; `measureLocalMediaCacheMb()` walks the filesystem synchronously on Main thread and inside `_state.update`; `clearServerDraft` fires even when no draft exists.

3. **Pillar C — Cluttered, Un-Telegram-Like UI/UX (`TelegramHomeScreen`, `TelegramChatScreen`, `TelegramComposer`, `TelegramTheme`, `TelegramIcons`, `TelegramAndroidShell`, `TelegramSettingsScreen`, Secondary Screens)**:
   - **Home**: 6 stacked header rows (~40% vertical height), giant 82dp iMessage pinned avatar grid, 4 fractured colored section stripes, cramped 68dp rows with duplicate unread dot + pill, stray right chevron, missing outgoing `✓/✓✓`, raw single-threshold swipe without reveal buttons.
   - **Chat & Composer**: 76dp stacked iMessage header with cramped title pill, up to 8 uncollapsed banners, uniform rounded bubbles with no Telegram iOS curved tail, forced separate bottom timestamp row, jarring default neon red/orange/brown outgoing bot overrides (`MessageColorMode.AGENT`), top-corner floating Tapbacks instead of inline bottom reaction pills, plain bottom-sheet context menu instead of spotlighted overlay, non-anchored scroll flicker, double-decked developer bot strip above composer, two competing right action buttons (disabled `↑` next to Mic), hardcoded Chinese emoji tabs.
   - **Chrome, Theme & Secondary Screens**: Unsynced status/nav bar icon polarity (`MainActivity.kt:51`), opaque bottom bar without filled active icons or properly offset badges, inconsistent `AGENTS` icon between phone & tablet, crude single-stroke icons, wireframe `0.5.dp` borders on light-mode grouped cards, cluttered Settings (left-aligned header, always-expanded account list, 8-row super-app dump, raw `updateState.phase.name`), 7 gray text boxes on BotFather, 3 inconsistent top-bar styles across secondary screens.

---

## 2. Goal

Ship **`v2.8.0`** (`versionCode = 20800`, tag `v2.8.0`) of **`fabushiandroid/fabushi-android`** delivering three cohesive, deeply verified breakthroughs with zero regressions on `v2.7.0` parity:

1. **Rock-Solid Real-Server Bot Messaging (Pillar A — R1..R4)**: Every bot send, real-time streaming reply, inline keyboard, inline `@bot` query, `/compact`, location/contact/media/voice/poll message, and coding-agent config update succeeds cleanly against canonical `gpui_telegram_server` wire contracts, verified by strict real-server-enforcing mocks and regression suites.
2. **Instant Cache-First & Resilient Delta Sync (Pillar B — R5..R8)**: Cold startup renders cached dialogs in `<15ms`, parallelizes critical-path network hydration over pooled HTTP/1.1 Keep-Alive connections, hydrates chat history from SQLite immediately on tap, never drops fetched chats/messages on concurrent WS events, and self-heals WS connections across mobile NAT timeouts, background/foreground switches, and network handoffs.
3. **Authentic Telegram iOS-Grade UI/UX (Pillar C — R9..R12)**: Calm, luminous, cohesive Telegram iOS visual language across Design System/Icons/Chrome, Home Chat List, Chat Screen & Curved-Tail Bubbles, Sleek Single-Bar Composer, Settings, Peer Profile, Auth Wizard, and all Secondary Screens — preserving WCAG 2.1 contrast, zero deprecations, all `TestTags`, and additive palette compatibility.
4. **Full Verification & Official `v2.8.0` Publication (Pillar D — R13..R15)**: All Rust, Python (`3.12.3`), Mika, `:app` JVM/JNI/E2E, and sequential R8 `release` + `githubRelease` APK checks pass 100%, mandatory `AGENTS.md` daemon/RAM cleanup completes, `main` CI turns green, and tag `v2.8.0` publishes all 5 official signed assets via `.github/workflows/release.yml`.

---

## 3. Non-goals / out of scope

- **No non-Android product code**: Never modify Desktop (`bhrumom/gpui-fabushi`), iOS, Web, or server code in this repository (`AGENTS.md`).
- **No TDLib / MTProto fallback**: Strictly use self-hosted `gpui_telegram_server` (`/api/v1/*` + `/api/v1/ws`).
- **No weakening of active contracts or Zero-Simulation guarantees**: `docs/specs/global-dandelion-miniapp-contract.md` (`AND-GD-01..05`), all 47 Zero-Simulation bans (`R-F1..R-F11`, `K-F1..K-F26`, `ZS-1..ZS-10`), E2EE Secret Chat cleartext lockdown, and all 23 `STATIC-*` checks remain strictly enforced.
- **No Mika runtime asset modification/deletion**: All 5 committed files (`mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/{libmikarun,libproot,libproot_loader}.so`, `assets/runtime/{packages.json,rootfs.tar.xz}`) remain untouched.
- **No breaking of existing Compose `testTag`s, `AppleShellTab` 4-tab enum, `partitionPinnedChatsGrid()` pure helper, or core `AppleUiAndContrastTest` hex assertions**: Achieve Telegram iOS polish via additive `TelegramPalette` tokens and composable refactors rather than breaking legacy contracts.
- **No forbidden committed artifacts**: Never commit `app/src/main/jniLibs/*/libmahayana_app_host.so`, `rust/host-lib/`, keystores, `dist/`, `release-signing/`, or `.agents/`.

---

## 4. Requirements

### Pillar A — Bot Messaging & Wire-Contract Repair (`BC-1..BC-7`)

#### R1 — Positive 63-Bit Integer `client_nonce` Across Kotlin, Rust & Strict Mocks (`BC-1`)
- **Kotlin (`TelegramViewModel.kt`, `TelegramMediaVoiceController.kt`)**: Implement `TelegramViewModel.nextClientNonce(): String` returning monotonic positive 63-bit decimal integer strings in `1..Long.MAX_VALUE` (never UUIDs), and use it across all 7 send paths (`sendComposerMessage`, `retryFailedMessage`, `forwardMessage`, `sendPollOrQuiz`, `sendLocation`, `sendContactCard`, `sendMediaAttachment`, `finishAndSendRecording`). Reconcile numeric `client_nonce` from `Ack` and `NewMessage` frames cleanly whether encoded as JSON number or decimal string.
- **Rust (`mobile/android/rust/mahayana_android_host/src/telegram_ext.rs`)**: In `sendMessage` and `createPoll`, parse `clientNonce` / `client_nonce` (accepting integer or decimal string) as positive `i64`/`u64` in `1..=i64::MAX` and serialize `"client_nonce"` as `serde_json::Value::Number` (if an external caller passes a non-numeric string, deterministically hash into `1..=i64::MAX` so a JSON string is NEVER emitted on the wire).
- **Strict Test Mocks**: Upgrade `MockGpuiTelegramServer.kt` and Rust mock servers (`e2e_desktop_parity.rs`, `desktop_v1_6_6_real_backend_tests.rs`, `TelegramSyncPinningAndWebSocketTest.kt`) to validate that `client_nonce` (when present) is a positive JSON integer in `1..=i64::MAX` (returning `HTTP 400 {"error":"invalid_nonce"}` on string/zero/negative values, matching real `gpui_telegram_server`).

#### R2 — Real-Time WS Bot Text Extraction, Streaming `EditMessage` Merge & Turn Reconciliation (`BC-2`, `BC-3`)
- **Text Extraction**: Update Kotlin `extractMessageText` (`TelegramViewModel.kt`) to check string `data.opt("text") as? String` alongside nested `data.optJSONObject("text")?.optNonNullString("text")`, and update Rust `ingest_sync_item` (`telegram_ext.rs`) to read `/content/data/text` (`as_str()`) alongside `/content/data/text/text`.
- **Streaming `EditMessage` Merge**: Update WS `"EditMessage"` handler (`TelegramViewModel.kt`) to merge full parsed `TelegramMessageItem` fields (text, entities, `inlineKeyboard`, `turnTrace`, `askUi`, `chatPlan`, media/caption), avoid marking streamed bot replies with a false `edited = true` badge (`edited = !isBotSender && parsed.edited`), update `chats.preview` when the edited message is the chat's latest message, and insert the message if `msgId` is not yet in `messagesByChat[chatId]`.
- **`BotActivityChanged(idle)` Reconciliation & Sender Attribution**: On bot transition to `"idle"` for the active chat, trigger a lightweight non-disruptive latest-messages refresh (`limit = 10`) so server-persisted `message_extras` (`inline_keyboard`, `turn_trace`, `ask_ui`, `chat_plan`) render immediately. In `parseServerMessageJson`, resolve missing `sender_name` from `fabushiBots` / chat title instead of falling back to `"对方"`.

#### R3 — `chat_type` Mapping Fix, Provisional `bot:*` Materialization & `isBotChatBusy` Allowlist (`BC-4`, `BC-7.5`)
- **Canonical `chat_type` Mapping**: Fix `resolveConversationKind` (`TelegramViewModel.kt`) to match `gpui_telegram_server` (`0=direct, 1=group, 2=supergroup, 3=channel, 4=bot`): map `0, 4 -> DIRECT` (with `isBot = true` when `chat_type == 4`), `1, 2 -> GROUP`, `3 -> CHANNEL` (Secret Chats are identified solely by `kind == "secret"` / `is_secret == true` / explicit E2EE metadata, NEVER `chat_type == 4`).
- **Provisional `bot:<username>` Send Materialization**: In `sendComposerMessage`, if `isAuthenticated && conversationId.startsWith("bot:")`, await/execute `addContact` materialization first and dispatch the send on the resolved numeric `chat_id`. If materialization fails, mark the message `"failed"` with the surfaced server error rather than falling back to fake local offline `"sent"`.
- **`isBotChatBusy` Explicit Allowlist**: Replace negated `!= "idle"` logic with an explicit busy-state allowlist (`thinking`, `writing`, `running`, `tool`, `tool_running`, `streaming`, `routine_running`, `searching`, `browsing`, `coding`, `generating`, `working`, `executing`, `planning`, `compacting`) so terminal/unknown states (`error`, `failed`, `stopped`, `completed`, `ready`, `online`) never trap outgoing messages in `queuedMessagesByChat`.

#### R4 — Bot Inline Queries, Callbacks, `/compact` Fallback, Canonical Content/Entities & Coding Agent Merge (`BC-5`, `BC-6`, `BC-7`)
- **Inline Bot Queries & Callbacks**:
  - Change `telegram.server.queryBotInline` (`telegram_ext.rs`) from `POST` to `GET /api/v1/bots/inline-query?bot_username=...&query=...&offset=...[&chat_id=...]`.
  - Default `message_id` to `0` in `telegram.server.sendChatCallback` (`telegram_ext.rs`), and set `60s` HTTP read timeout on both `sendCallbackQuery` and `sendChatCallback`.
  - In `clickInlineButton` (`TelegramViewModel.kt`), when `button.payload == "hermes:open_ai_providers"`, navigate directly to `TelegramSubScreen.MAGPIE_GATEWAY` alongside callback acknowledgement.
- **Context Compaction 404 Fallback**: In `TelegramAgentResilienceController.kt`, keep primary `POST /api/v1/chats/$numericChatId/compact` for mock/future compatibility, and on `404`/`501` transparently fall back to dispatching `/compact` via `telegram.server.sendMessage` (with `finally`-guarded `compacting = false`).
- **Canonical Wire Formats & Parsing**:
  - Emit PascalCase `MessageContent::Location` / `MessageContent::Contact` (`first_name`, `last_name`, `phone_number`) and canonical `MessageEntity` (`{"offset":..., "length":..., "entity_type":{"type":"Bold", ...}}`), and parse both canonical and legacy shapes in `parseServerMessageJson`.
  - Pass `isVoice = true` / `isVideoNote = true` in `TelegramMediaVoiceController.kt` `uploadMedia` calls.
  - Extend `inferContentType` for `"media"` (inspecting `content.data.mime_type` → `photo`/`video`/`audio`/`document`), `"venue"`, `"live_location"`, `"animation"`.
  - Parse `poll_id` fallback, `duration_seconds` fallback, `VoiceItem.waveform` JSON integer array (`optJSONArray("waveform")` alongside base64 fallback), string `last_message` in `parseServerChatObject`, and `peer_avatar_shape` / `peer_avatar_color`.
  - In `cycleCodingAgentPermission` (`TelegramViewModel.kt`), merge existing `codingAgent` config (`provider_kind`, `workspace_path`, `use_worktree`, `bound_node_id`, etc.) before patching `permission_mode`.
  - Prefer `chatId != 0L` over `> 0L` in WS/parser guards for signed `ChatId(i64)` forward safety.

---

### Pillar B — Ultra-Fast Message & Dialog Sync (`RC-1..RC-6`)

#### R5 — Rust Pooled HTTP/1.1 Keep-Alive, `init_schema` Fast Path & Batched SQLite Transactions (`RC-2`, `RC-6`)
- Replace per-request `ureq::AgentBuilder::new()` in `telegram_ext.rs`, `wallet.rs`, and `magpie.rs` with a shared pooled `LazyLock<ureq::Agent>` (`max_idle_connections_per_host(8)`, `timeout_connect(5s)`, per-request `.timeout(Duration::from_secs(read_timeout_secs))`) enabling TCP Keep-Alive and TLS config reuse across all calls.
- Guard `init_schema(conn)` (in `telegram_ext.rs` and peer host modules initialized at `MahayanaAndroidHost::new()`) with an atomic/per-connection schema-ready fast path so repeated RPCs skip 18 `CREATE TABLE` + 8 failing `ALTER TABLE` DDLs.
- Wrap bulk cache writes (`listChats`, `listFolders`, `listMyBots`, `listFabushiBots`, `listComputers`, `listRemoteSessions`, `listMcpGrants`, `sync_pinned_messages_cache`, `handle_sync_difference`, `cacheMessages`) inside single SQLite `BEGIN IMMEDIATE ... COMMIT` (or `SAVEPOINT`) transactions.

#### R6 — SQLite Cache-First Hydration (`tg_server_messages`), Staged Parallel Startup & Single-Flight Coalescing (`RC-1`, `RC-3`)
- **Persistent Server Message Cache (`telegram_ext.rs`)**:
  - Add table `tg_server_messages(chat_id INTEGER NOT NULL, message_id INTEGER NOT NULL, date_ms INTEGER NOT NULL, message_json TEXT NOT NULL, updated_at_ms INTEGER NOT NULL, PRIMARY KEY (chat_id, message_id))` + index `idx_tg_server_messages_chat_date ON tg_server_messages(chat_id, date_ms DESC, message_id DESC)`.
  - Write-through cache messages during `getMessages` and `handle_sync_difference` (retaining newest 200 per chat in one transaction).
  - Add local-only Tier-0 RPCs: `telegram.server.getCachedBootstrap`, `telegram.server.getCachedMessages`, and `telegram.server.cacheMessages` (exact contracts in §8.1).
  - Synchronously wipe `tg_server_messages` alongside `tg_server_chats` and all other server cache tables inside `clear_server_session_and_caches()` on logout, 401 invalidation, and `switchAccount()` (zero cross-account bleed).
- **3-Phase Staged Parallel Startup (`TelegramViewModel.kt`, `MainActivity.kt`)**:
  - **Phase 0 (`<15ms`, local SQLite only)**: Call `telegram.server.getCachedBootstrap` on startup; immediately emit cached `isAuthenticated`, `accounts`, `chats`, `folderTabs`, `fabushiBots` so dialogs appear on frame 1, and immediately start `connectServerWebSocket()` when a stored auth token exists.
  - **Phase 1 (Critical Path, parallel `coroutineScope { async }` on `Dispatchers.IO`)**: Concurrently fetch `listChats`, `me`, `listFolders`, `listMyBots`, and `listFabushiBots`, emitting `chats` to `_state` immediately when `listChats` returns (never blocked on contacts/sessions/computers/assist/MCP/local miniapps).
  - **Phase 2 (Deferred Parallel Background)**: Concurrently refresh `listContacts`, `listSessions`, `listComputers`, `assistInfo`, `listRemoteSessions`, `listMcpGrants`, local `wallet`/`dharma`/`hermes`/`magpie`/`vault`, `refreshCustomThemes`, `refreshServerStories`, and off-Main `measureLocalMediaCacheMb()`.
  - **Single-Flight Coalescing**: Deduplicate overlapping cold-start `refreshAllFromHost()` calls between `TelegramViewModel.init` and `MainActivity.kt` while preserving explicit post-startup `vm.refreshAllFromHost()` WS re-establishment (required by `TelegramViewModelIteration2RegressionTest.kt:643-650`).

#### R7 — Non-Dropping Epoch Merge, Instant `openChat`, `loadingMessagesChatIds` & Off-Main Parsing (`RC-3`, `RC-4`, `RC-6`)
- **Non-Dropping Merge (`TelegramViewModel.kt`)**: NEVER discard fetched `getMessages` history or `listChats` dialog lists on `chatMessagesEpoch` / `chatsEpoch` mismatch. Instead, deterministically merge server items with in-flight optimistic/WS items by `id` / `clientNonce`, preserving all 5 anti-flicker guards (`inFlightReactions`, `inFlightMessagePins`, `inFlightPinChats`, `inFlightMuteChats`, `inFlightArchiveChats`) and recent delete tombstones.
- **Instant Cache-First `openChat()`**:
  1. Immediately hydrate from `telegram.server.getCachedMessages` (messages, pins, draft) when `messagesByChat[chatId]` is empty.
  2. Track `loadingMessagesChatIds: Set<String>` in `TelegramUiState` (`openChat` adds `chatId` when cache is empty and removes it in `finally` after network settles).
  3. Always revalidate via `GET /api/v1/chats/{id}/messages` (preserving `TelegramViewModelIteration2RegressionTest.kt:465-466`) and persist incoming WS `NewMessage`/`EditMessage` and `sendMessage` acks back into `tg_server_messages` via `cacheMessages`.
  4. Perform all JSON parsing and `TelegramEntitiesEngine.parseMarkdownAndAutoEntities` **inside `withContext(Dispatchers.IO)`** (never on `Dispatchers.Main`), and move `measureLocalMediaCacheMb()` completely off Main thread and out of `_state.update`.
  5. Gate `refreshServerTopics(chatId)` to `chat.isForum || chat.isBot || topicsByChat[chatId]?.isNotEmpty() == true`; defer `refreshScheduledMessages(chatId)` to scheduled sheet open or low-priority background; call `clearServerDraft(conversationId)` on send only when a draft was actually set/fetched.
  6. Idle background prefetch of the top 3 most recent chats' latest messages after `listChats` lands.

#### R8 — Resilient WebSocket Keepalive, Foreground/Network Recovery & Canonical `syncDifference` (`RC-5`)
- **WS Heartbeat**: Configure `wsHttpClient` (`TelegramViewModel.kt`) with `.pingInterval(20, TimeUnit.SECONDS)`, `.connectTimeout(8, TimeUnit.SECONDS)`, `.readTimeout(0, TimeUnit.MILLISECONDS)`, plus application-level `WsClientFrame::Ping` liveness heartbeat and stale-pong reconnect detection.
- **Foreground & Connectivity Recovery (`MainActivity.kt`, `TelegramViewModel.kt`)**: Add `TelegramViewModel.onAppForegrounded()` wired from `MainActivity.onStart()` and a registered `ConnectivityManager.NetworkCallback` (cleaned up on destroy) that checks WS liveness, resets reconnect backoff to 0 on network regain, reconnects WS, and triggers `syncPtsGapRecovery()` + `refreshChatsFromServer()` + active-chat delta sync.
- **Canonical `syncDifference` & Disconnected Fallback Poll**:
  - Fix `handle_sync_difference` (`telegram_ext.rs`) and `syncPtsGapRecovery` (`TelegramViewModel.kt`) to consume BOTH `new_messages` + `messages` and `other_updates` + `updates`, persist recovered messages to `tg_server_messages`, loop while `has_more == true` (bounded max pages, e.g., 10), and fall back to `refreshChatsFromServer()` + active-chat delta refresh on error.
  - Run `syncPtsGapRecovery` on initial WS open after login/bootstrap if PTS is behind, and run lightweight safety-net delta polling (active chat ~5s, dialog list ~15s) ONLY while `!serverWsConnected && isAuthenticated`.

---

### Pillar C — Telegram iOS-Grade UI/UX Refactor

#### R9 — Telegram iOS Design System, Typography, Icons & System Chrome (`TelegramTheme.kt`, `TelegramIcons.kt`, `MainActivity.kt`, `OpenBotAgentModels.kt`)
- Add `@Immutable object TelegramTypography` (`largeTitle`, `navTitle`, `navSubtitle`, `rowTitle`, `rowPreview`, `messageBody`, `metaTimestamp`, `sectionHeader`, `tabLabel` with tabular numerals `tnum` on timestamps) and unified `@Composable fun TelegramNavHeader(...)` in `TelegramTheme.kt`.
- Add additive defaulted Telegram iOS surface tokens to `TelegramPalette` (`frostedBarBg`, `frostedBarDivider`, `chatCanvasBg`, `chatWallpaperPatternTint`, `chatIncomingCardBg`, `chatIncomingCardShadow`, `pinnedRowBg`, `insetCardBg`, `insetGroupedCanvasBg`, `datePillBg`, `datePillFg`, `mediaTimePillBg`, `mediaTimePillFg`, `swipeMuteBg`, `swipeArchiveBg`, `swipeDeleteBg`, `swipeReadBg`, `swipePinBg`) while preserving EVERY existing core `TelegramPalette` field & hex value asserted by `AppleUiAndContrastTest` / `DesktopV162ParityTest` and maintaining WCAG 2.1 contrast (`>= 4.5:1` primary text, `>= 3.0:1` accents/meta, `>= 7.0:1` grouped primary text).
- Default `TelegramThemeSettings.messageColorMode` (and `MessageColorMode.fromWire` fallback) to `MessageColorMode.NONE` so outgoing bubbles render in calm Telegram iOS blue by default without jarring neon red/orange/brown bot overrides (users can still opt into `AGENT` or `CUSTOM` in Appearance Studio).
- Render an airy, subtle Telegram iOS pattern chat stage (`chatCanvasBg` + subtle vector doodle tint via `Path.quadraticTo`) inside `OpenBotBackdropLayer` when `backdropScene == NONE` — strictly obeying `STATIC-NO-DOUBLE-BACKDROP-01` (never calling both `OpenBotBackdropLayer` and `TelegramChatWallpaperBackground` in any single `.kt` file).
- Upgrade `TelegramIcons.kt` with SF-Symbol-grade vector geometry and trailing `filled: Boolean = false` parameter on `TelegramIcon(...)` for crisp filled active tab/status glyphs (chat bubble, contacts, bot/spark, gear, pin, mute, double-check, paperclip).
- Sync `WindowInsetsControllerCompat` status & navigation bar light/dark icon polarity dynamically with `palette.isDark` inside `MainActivity.kt` / `ProvideTelegramTheme`.

#### R10 — Telegram iOS Shell & Home Chat List (`TelegramAndroidShell.kt`, `TelegramHomeScreen.kt`)
- **Bottom Tab Bar & Navigation Transitions (`TelegramAndroidShell.kt`)**: Translucent `frostedBarBg` bottom bar (`54dp` + nav inset, `frostedBarDivider` hairline), filled active icons vs crisp stroked inactive icons, properly offset unread badge (`offset(x = 9.dp, y = (-3).dp)`), unified `AGENTS` icon across phone bottom bar & tablet rail, smooth iOS horizontal push/pop transition with subtle parallax. Preserve exact `AppleShellTab` 4-tab enum and all `testTag`s (`apple-bottom-nav-bar`, `apple-tab-*`, `telegram-home-screen`, etc.).
- **Calm 3-Row Collapsing Home Header (`TelegramHomeScreen.kt`)**:
  1. Translucent `48dp` nav bar: left `Edit` (plus clean drawer access), centered bold `Chats` / `信息` (with subtle connecting/updating subtitle when active), right `Compose` square-pen action (removing 5-button clutter).
  2. Clean `36dp` iOS rounded search bar with smooth cancel behavior.
  3. Authentic Telegram iOS horizontal **underline folder tabs** (`All`, `Personal`, `Unread`, `Bots`, `Groups`, `Channels` + custom) with compact count pills and animated blue underline indicator. Collapse `.fapp` / `#tag` / bot-status filters into a clean collapsible filter pill/sheet so they never occupy 2 permanent header rows.
- **Unified Chronological Chat List & 74dp Telegram iOS Rows**:
  - Render pinned chats as crisp pinned rows at the top (`pinnedRowBg` tint + subtle right `PIN` icon) instead of the giant 82dp iMessage avatar grid, while keeping `partitionPinnedChatsGrid()` pure helper intact in `AppleUiHelpers.kt` for unit tests. Remove loud colored section stripes (`Waiting for you` / `Unread` become subtle inline preview accents).
  - Refine chat rows to `74dp` height with `56dp` circular avatar (clean online dot / subtle bot badge), single bottom-right unread pill (removing duplicate left blue dot and stray right chevron), outgoing `✓`/`✓✓` before timestamp, subtle muted speaker icon next to title, clean 2-line preview with bold group sender prefix / red `Draft:` / live bot status, `78dp` text-aligned inset hairline divider, and smooth Telegram iOS **swipe-to-reveal action buttons** (Swipe Left: Mute / Archive / Delete; Swipe Right: Read / Pin).
  - When `isRefreshingChats && chats.isEmpty()`, show a calm loading skeleton/spinner instead of false `"暂无消息 / 开始聊天"`.

#### R11 — Telegram iOS Chat Screen, Curved-Tail Bubbles & Sleek Composer (`TelegramChatScreen.kt`, `TelegramComposer.kt`, `OpenBotChatWidgets.kt`)
- **56dp Translucent Telegram iOS Chat Nav Bar**: Borderless `<` + total unread count pill on left, centered `16.5sp` bold title + live `12sp` subtitle (`online` / `last seen recently` / `bot` / `N members` / live typing or bot stage), and right `36dp` circular peer avatar (tapping title or avatar opens Peer Profile; side-threads/topics cleanly accessible when present).
- **Consolidated Priority Banner & Pinned Bar**: Collapse transient status banners into one clean priority strip; style Pinned Message bar as a `44dp` Telegram bar with segmented vertical pin progress indicators on the left when multiple pins exist.
- **Authentic Telegram iOS Message Bubbles & Timeline**:
  - Render custom curved Telegram iOS bubble tail on the bottom-outer corner of the last message in a sender cluster using `Path.quadraticTo` (**ZERO `Path.quadraticBezierTo`** per `STATIC-V270-NO-DEPRECATIONS-01`).
  - Place timestamp + `✓`/`✓✓` inline bottom-right (or inside a translucent `mediaTimePillBg` corner pill on photo/video bubbles).
  - Render inline bottom reaction pills neatly below bubble content (replacing top-corner floating Tapbacks), floating frosted date pills (`datePillBg`), bottom-anchored jump-free scroll behavior, and a frosted circular scroll-to-bottom FAB with unread pill.
  - Replace plain bottom-sheet message menu with a Telegram iOS spotlighted message action overlay (dimmed backdrop, floating horizontal reaction pill above the spotlighted bubble, clean iOS grouped popover action card below).
  - When `chat.id in state.loadingMessagesChatIds && messages.isEmpty()`, show a subtle centered loading indicator and suppress both false `"暂无消息"` and false unstarted-bot `"What can this bot do? / START"` card.
- **Single Sleek Translucent Composer (`TelegramComposer.kt`)**:
  - Collapse the extra developer Bot Top Strip into an unobtrusive compact trigger/menu (keeping model/context/slash/app access 1 tap away without doubling composer height).
  - Clean `50dp` frosted bar: left Paperclip (+ compact blue `Menu` pill only when bot has menu/MiniApp), center rounded `22dp` input pill with inside Emoji/Sticker toggle and subtle `/` bot command trigger, right **single animated 36dp circular slot** smoothly crossfading between Mic/Video Note (empty), Telegram Blue `↑` Send (ready), and Red Stop (bot streaming).
  - Localize Emoji / Stickers / GIF tabs (`Emoji / Stickers / GIF` in EN, `表情 / 贴纸 / GIF` in ZH).

#### R12 — Telegram iOS Settings, Peer Profile, Auth & Unified Secondary Screens (`TelegramSettingsScreen.kt`, `MuseInspectorSheet.kt`, `TelegramAuthWizardScreen.kt`, `HermesMagpieComputerScreens.kt`, `TonWalletScreen.kt`, `CommunityScreens.kt`, `BillingSubscriptionScreens.kt`, `ContentHubOrcaScreens.kt`, `GlobalDharmaMiniAppScreen.kt`)
- **Settings (`TelegramSettingsScreen.kt`)**: Centered Telegram iOS Profile Hero (`88dp` centered avatar + centered bold name + centered `@username · phone`, top-left QR button, top-right `Edit`), collapsible compact account switcher only when `>1` account (plus clean `Add Account` row), borderless iOS Inset Grouped cards (`insetCardBg` on `insetGroupedCanvasBg`, `12dp` radius, zero wireframe light-mode `0.5dp` borders), core messaging settings prioritized first with workspace/ecosystem cards cleanly grouped below, human-readable update status (never raw `updateState.phase.name`), and localized folder chips.
- **Peer Profile (`MuseInspectorSheet.kt`)**: Redesign into a Telegram iOS Peer Profile layout (centered hero avatar + name/handle + 4 rounded pill quick actions `Search / Mute / Topics / More` + inset grouped info/agent/session cards + tabbed Shared Media).
- **Auth Wizard (`TelegramAuthWizardScreen.kt`)**: Airy Telegram iOS welcome screen with crisp emblem, borderless inset grouped input card with hairline dividers, full-width `50dp` rounded primary CTA, and server endpoint selector tucked into a subtle top-left pill/sheet (preserving `telegram-auth-wizard` and `auth-enter-offline-mode` testTags).
- **Secondary Screens & BotFather**: Unify `Contacts`, `BotFather`, `TonWallet`, `Marketplace`, `Community`, `Billing`, `ContentHub`, `Orca`, and `GlobalDharmaMiniAppScreen` on shared `TelegramNavHeader`; replace `BotFatherWorkspaceScreen`'s 7 plain gray boxes with a crisp horizontal icon+label quick-action rail + iOS inset grouped lists (preserving `telegram-contacts-screen` and `telegram-botfather-screen` testTags).

---

### Pillar D — Invariants, Shared Contracts, Verification & `v2.8.0` Release

#### R13 — Zero-Regression Invariant Preservation
- Preserve 100% of:
  - JNI ABI (`Java_com_ombhrum_fabushi_core_MahayanaHost_{nativeCreate,nativeCreateTest,nativeDispatch,nativeDestroy}`) + 5 C-FFI exports + Tier-1 lock release across blocking HTTP calls.
  - Crypto/Wire domain separators (`e2ee.rs`, `user_vault.rs`), vendored crate names, `feature.info.engine = "mahayana-gpui-telegram-mika"`.
  - All 47 Zero-Simulation bans, E2EE Secret Chat cleartext lockdown, `AND-GD-01..05` MiniApp WebMCP contract (`MiniAppWebMcpSurfaceTest` + `MiniAppWebMcpSecurityContractTest`).
  - All Compose UI `testTag`s (`TelegramAndroidShellTest.kt`), `FabushiAppAgentSurface` action/screen IDs, `AppleShellTab` 4-tab enum, `partitionPinnedChatsGrid()` pure helper, `resolveUiStrings()`, `resolveAdaptiveShellLayout()`, and WCAG 2.1 contrast invariants.
  - All 5 committed Mika assets and all 23 `STATIC-*` gates in `scripts/verify_v260_opaque_e2e.py` (including `STATIC-NO-DOUBLE-BACKDROP-01`, `STATIC-V270-NO-DEPRECATIONS-01`, `STATIC-INCHAT-SEARCH-01`).

#### R14 — Shared Kotlin/Rust Interface Contract Enforcement
- All parallel workers MUST code strictly against the exact JSON-RPC payloads, data class fields, method signatures, and Composable APIs frozen in **§8** (`telegram.server.{getCachedBootstrap,getCachedMessages,cacheMessages}`, `TelegramUiState.loadingMessagesChatIds`, `TelegramViewModel.{nextClientNonce,onAppForegrounded,isBotChatBusy}`, `TelegramTypography`, `TelegramPalette` additive tokens, `TelegramIcon(..., filled: Boolean = false)`, `TelegramNavHeader(...)`) so parallel branches integrate cleanly with zero signature conflicts.

#### R15 — `v2.8.0` (`20800`) Version Sync, Full Local Verification, Mandatory Cleanup & Official Release
- Align version metadata to **`2.8.0`** / **`20800`** across all tracked version surfaces:
  - `mobile/android/app/build.gradle` (`versionCode = 20800`, `versionName = '2.8.0'`)
  - `mobile/android/mika-agent/build.gradle.kts` (`"2.8.0"` / `20800`)
  - `mobile/android/rust/Cargo.toml`, `mobile/android/rust/mahayana_android_host/Cargo.toml`, `mobile/android/rust/Cargo.lock`
  - `mobile/android/rust/mahayana_android_host/src/lib.rs` (`feature.info`: `runtimeVersion = "2.8.0"` / `"2.8.0-test"`; preserve `desktopParityVersion = "2.7.1"`, `desktopParityCommit = "f4dbe5462d"`)
  - `OpenBotAgentModels.kt` (`FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION = "2.8.0"` with bilingual `v2.8.0` highlights), `GlobalDharmaMiniAppScreen.kt`, `mika-agent/.../LicensesScreen.kt`
  - `scripts/verify_v260_opaque_e2e.py` (`TARGET_VERSION_NAME = "2.8.0"`, `TARGET_VERSION_CODE = 20800` + self-test fixtures) and `scripts/package_android_release.py` (self-test coverage for `v2.8.0`/`20800`)
  - Version-asserting Rust & Kotlin tests (`desktop_v2_7_1_parity_tests.rs`, `desktop_v2_2_6_parity_and_resilience_tests.rs`, `host_integration_tests.rs`, `e2e_v260_tiers.rs`, `MahayanaHostJniIntegrationTest.kt`, `DesktopV271ParityTest.kt`, `TelegramModelsAndEntitiesTest.kt`, `M3ZeroSimulationAndCoreWiringTest.kt`, `M4FlagshipUiAndMarkdownTest.kt`, `E2eV260*.kt`) — **NEVER** modify external dep `conscrypt-openjdk-uber:2.7.0` in `mika-core/build.gradle.kts:54`.
  - `README.md` and `mobile/android/rust/gpui_telegram_vendor/UPSTREAM_PROVENANCE.md`.
- Execute full local verification (§12), sequential R8 `release` + `githubRelease` APKs + `package_android_release.py` binary/tag parity check, mandatory `AGENTS.md` daemon & temp artifact cleanup (`jps -l` empty, Mika 5 files intact), update §17 compliance record, commit explicit tracked paths, push `main`, confirm green `ci.yml` & `miniapp-contract-ci.yml`, tag & push **`v2.8.0`**, and verify green `.github/workflows/release.yml` + live GitHub Release **`v2.8.0`** with all 5 official signed assets.

---

## 5. Current state

Observed directly on `fabushiandroid/fabushi-android@f68b4f3` (latest tag & GitHub Release: `v2.7.0`, published `2026-12-07T05:18:52Z`, all 3 workflows green):
- **Versions**: `2.7.0` / `20700` across `:app`, `:mika-agent`, Rust workspace/`mahayana_android_host`, `lib.rs`, `OpenBotAgentModels.kt`, `GlobalDharmaMiniAppScreen.kt`, `LicensesScreen.kt`, `verify_v260_opaque_e2e.py`, and `README.md`.
- **Defects**: All 7 bot wire-contract bugs (`BC-1..BC-7`), 6 sync bottlenecks/drop bugs (`RC-1..RC-6`), and UI/UX clutter issues documented in §1 are present on `main@f68b4f3`.
- **Local Toolchain (Installed & Verified Ready)**:
  - Ubuntu 24.04, 2 vCPU, 7.8 GiB RAM + 8.0 GiB swap, 82 GiB disk free.
  - `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64` (`openjdk 17.0.21.1`, `javac 17.0.21.1`).
  - `ANDROID_HOME=/opt/android-sdk` (`platforms;android-37.0`, `build-tools;37.0.0`, `build-tools;36.0.0`, `ndk;27.2.12479018`).
  - `rustc 1.100.0` with targets `aarch64-linux-android`, `x86_64-linux-android`, `x86_64-unknown-linux-gnu`.
  - `/usr/bin/python3` (`3.12.3`, CI-matched) + pyenv `python3` (`3.12.16`); `gh` authenticated as `bhrum`.
  - All 5 Mika committed runtime assets intact (`mika-agent/src/main/jniLibs/arm64-v8a/*` + `assets/runtime/*`).

---

## 6. Target state

Upon completion of **`v2.8.0`** (`versionCode = 20800`):
- **Bot Messaging**: Every bot DM send uses positive 63-bit integer `client_nonce`, live WS streaming replies render verbatim with inline keyboards & proper attribution, bot `chat_type = 4` never locks as Secret Chat, provisional `bot:*` sends materialize cleanly, inline `@bot` queries use `GET`, callbacks tolerate 60s AI turns, `/compact` falls back cleanly, and Location/Contact/Media/Voice/Entities/Coding-Agent match `gpui_telegram_server` contracts.
- **Sync Performance**: Cold start renders cached dialogs in `<15ms`, parallel Phase-1 critical-path sync reuses pooled HTTP/1.1 Keep-Alive sockets, `openChat()` renders cached messages immediately without false empty/START flash, epoch merges never drop fetched history/dialogs, WS heartbeats + foreground/network hooks self-heal dead sockets, and `syncDifference` drains canonical `new_messages` + `other_updates`.
- **Telegram iOS UI/UX**: Serene, cohesive Telegram iOS visual language across Home, Chat (curved tails via `quadraticTo`, inline timestamps/reactions, spotlight overlay), single-bar animated Composer, Settings, Peer Profile, Auth, and unified Secondary Screens — with zero `:app` compiler/R8 warnings and 100% WCAG/TestTag/static-gate pass.
- **Release**: `main` CI green, tag `v2.8.0` pushed, `.github/workflows/release.yml` green, GitHub Release `v2.8.0` live with all 5 signed assets (`Fabushi-Telegram-Mika-v2.8.0-{githubRelease,release,debug}.apk`, `fabushi-android-update.json`, `SHA256SUMS`), and mandatory `AGENTS.md` cleanup verified.

---

## 7. Architecture and ownership boundaries

```text
┌──────────────────────────────────────────────────────────────────────────────┐
│ Worker 1 (rust-sync-bot) — Rust JNI Host (`mahayana_android_host`)           │
│  Pooled LazyLock<ureq::Agent>, init_schema fast path, batched transactions,  │
│  tg_server_messages cache + getCachedBootstrap/getCachedMessages/cacheMsgs,  │
│  integer client_nonce, GET inline-query, 60s callbacks, syncDifference fix,  │
│  ingest_sync_item text fix, feature.info 2.8.0 + Cargo.toml/Cargo.lock       │
├──────────────────────────────────────────────────────────────────────────────┤
│ Worker 2 (kotlin-sync-bot) — Android Core ViewModel, Controllers & Lifecycle │
│  TelegramViewModel (nextClientNonce, extractMessageText, EditMessage merge,  │
│  BotActivityChanged idle reconcile, chat_type fix, provisional bot:* send,   │
│  isBotChatBusy allowlist, Phase 0/1/2 parallel startup, non-dropping merge,  │
│  loadingMessagesChatIds, IO parsing, WS ping + onAppForegrounded, sync fix,  │
│  wire formats), TelegramMediaVoiceController, TelegramAgentResilienceCtrl,   │
│  OpenBotAgentModels (MessageColorMode.NONE default, WhatsNew 2.8.0),         │
│  MainActivity (onStart/NetworkCallback + system bar polarity + single-flight)│
├──────────────────────────────────────────────────────────────────────────────┤
│ Worker 3 (ui-design-shell) — Design System, Icons, Shell, Home & Settings    │
│  TelegramTheme (TelegramTypography, additive TelegramPalette tokens,         │
│  TelegramNavHeader, MessageColorMode.NONE default), TelegramIcons (filled),  │
│  OpenBotBackdropCanvas (Telegram iOS subtle pattern stage),                  │
│  TelegramAndroidShell, TelegramHomeScreen, TelegramSettingsScreen,           │
│  TelegramAuthWizardScreen                                                    │
├──────────────────────────────────────────────────────────────────────────────┤
│ Worker 4 (ui-chat-secondary) — Chat Screen, Composer, Widgets & Sub-Screens  │
│  TelegramChatScreen (56dp frosted bar, curved-tail bubbles, inline meta &    │
│  reactions, spotlight menu, loadingMessagesChatIds), TelegramComposer        │
│  (single sleek bar, animated Mic/Send/Stop, localized emoji tabs),           │
│  OpenBotChatWidgets, MuseInspectorSheet (Telegram iOS Peer Profile),         │
│  HermesMagpieComputerScreens, TonWalletScreen, CommunityScreens,             │
│  BillingSubscriptionScreens, ContentHubOrcaScreens, GlobalDharmaMiniAppScreen│
├──────────────────────────────────────────────────────────────────────────────┤
│ Worker 5 (release-qa) — Build/Version Config, Verifiers, Docs & Test Suites  │
│  app/build.gradle, mika-agent/build.gradle.kts, LicensesScreen.kt,           │
│  scripts/verify_v260_opaque_e2e.py, scripts/package_android_release.py,      │
│  README.md, UPSTREAM_PROVENANCE.md, app/src/test/** (strict mocks + v2.8.0   │
│  Bot/Sync/UI regression tests)                                               │
└──────────────────────────────────────────────────────────────────────────────┘
```

### Strict Non-Overlapping File Ownership Table (0 Overlapping Files)

| Worker | Exclusive File Ownership | Must NOT Touch |
| --- | --- | --- |
| **Spec Author (`spec-release-analyst`)** | `docs/specs/v2-8-0-telegram-ios-uiux-fast-sync-bot-fix.md` | `mobile/**`, `scripts/**`, `.github/**`, `README.md` |
| **Worker 1 (`rust-sync-bot`)** | `mobile/android/rust/Cargo.toml`, `mobile/android/rust/Cargo.lock`, `mobile/android/rust/mahayana_android_host/**` (`Cargo.toml`, `src/*.rs`, `tests/*.rs`) | `mobile/android/app/**`, `mobile/android/mika-*/**`, `scripts/**`, `docs/**`, `README.md`, `UPSTREAM_PROVENANCE.md` |
| **Worker 2 (`kotlin-sync-bot`)** | `mobile/android/app/src/main/java/com/ombhrum/fabushi/MainActivity.kt`, `.../telegram/{TelegramViewModel.kt,TelegramModels.kt,OpenBotAgentModels.kt,TelegramMediaVoiceController.kt,TelegramAgentResilienceController.kt,TelegramBillingCommunityController.kt}` | All Worker 3 & 4 Compose UI files (`TelegramTheme.kt`, `TelegramIcons.kt`, `*Screen.kt`, `TelegramComposer.kt`, `OpenBotChatWidgets.kt`, `MuseInspectorSheet.kt`), `mobile/android/rust/**`, `scripts/**`, `app/src/test/**` |
| **Worker 3 (`ui-design-shell`)** | `mobile/android/app/src/main/java/com/ombhrum/fabushi/telegram/{TelegramTheme.kt,TelegramIcons.kt,OpenBotBackdropCanvas.kt,OpenBotAppearanceStudio.kt,TelegramAndroidShell.kt,TelegramHomeScreen.kt,TelegramSettingsScreen.kt,TelegramAuthWizardScreen.kt,AppleUiHelpers.kt}` | Worker 2 VM/controllers/models, Worker 4 Chat/Composer/Secondary screens, `MainActivity.kt`, `mobile/android/rust/**`, `scripts/**`, `app/src/test/**` |
| **Worker 4 (`ui-chat-secondary`)** | `mobile/android/app/src/main/java/com/ombhrum/fabushi/telegram/{TelegramChatScreen.kt,TelegramComposer.kt,OpenBotChatWidgets.kt,MuseInspectorSheet.kt,HermesMagpieComputerScreens.kt,TonWalletScreen.kt,CommunityScreens.kt,BillingSubscriptionScreens.kt,ContentHubOrcaScreens.kt,GlobalDharmaMiniAppScreen.kt,OpenBotWorkspaceScreens.kt,TelegramCallOverlay.kt}` | Worker 2 VM/controllers/models, Worker 3 Theme/Icons/Shell/Home/Settings/Auth, `mobile/android/rust/**`, `scripts/**`, `app/src/test/**` |
| **Worker 5 (`release-qa`)** | `mobile/android/app/build.gradle`, `mobile/android/mika-agent/build.gradle.kts`, `mobile/android/mika-agent/src/main/java/com/wangzan101/mika/ui/LicensesScreen.kt`, `scripts/verify_v260_opaque_e2e.py`, `scripts/package_android_release.py`, `README.md`, `mobile/android/rust/gpui_telegram_vendor/UPSTREAM_PROVENANCE.md`, `mobile/android/app/src/test/**`, `mobile/android/app/src/androidTest/**` | Production `.rs` / `.kt` sources owned by Workers 1–4, Mika 5 committed runtime assets |

---

## 8. Interfaces / contracts / schemas / data flow

### 8.1 Frozen Rust JNI Host JSON-RPC Contracts (`telegram_ext.rs` & `lib.rs`)

1. **`feature.info`** (`src/lib.rs`):
   - `"runtimeVersion"`: `"2.8.0"` (`"2.8.0-test"` in `test_mode`)
   - `"desktopParityVersion"`: `"2.7.1"`, `"desktopParityCommit"`: `"f4dbe5462d"`, `"engine"`: `"mahayana-gpui-telegram-mika"`, `"protocolVersion"`: `"2"`, `"sqliteWal"`: `true`

2. **`telegram.server.getCachedBootstrap`** (NEW — local SQLite read-only, zero network I/O):
   - Request: `{ "maxChats": 200 }` (all fields optional; `{}` valid)
   - Response:
     ```json
     {
       "endpoint": "https://...",
       "hasAuthToken": true,
       "session": {
         "user_id": 1001,
         "username": "alice",
         "first_name": "Alice",
         "session_id": "sess-..."
       },
       "chats": [ /* raw cached tg_server_chats JSON objects */ ],
       "folders": [ /* raw cached tg_server_folders JSON objects */ ],
       "myBots": [ /* raw cached tg_server_my_bots JSON objects */ ],
       "fabushiBots": [ /* raw cached tg_server_bots JSON objects */ ],
       "cached": true
     }
     ```
   - When unauthenticated or wiped (`clear_server_session_and_caches`), returns `"hasAuthToken": false`, `"session": null`, and empty arrays.

3. **`telegram.server.getCachedMessages`** (NEW — local SQLite read-only, zero network I/O):
   - Request: `{ "chatId": 101, "limit": 50 }` (`chatId` accepts integer or decimal string; `limit` optional default `50`, clamped `1..=200`)
   - Response:
     ```json
     {
       "chat_id": 101,
       "messages": [ /* raw cached MessageItem JSON objects ordered oldest -> newest */ ],
       "pinnedMessages": [ /* cached pinned MessageItem JSON objects for chatId */ ],
       "draft": { "text": "...", "reply_to_msg_id": null, "updated_at_ms": 0 },
       "cached": true
     }
     ```
   - `"draft"` is `null` if no cached draft exists for `chatId`.

4. **`telegram.server.cacheMessages`** (NEW — local SQLite batched write-through):
   - Request: `{ "chatId": 101, "messages": [ /* MessageItem JSON objects */ ], "replace": false }` (`chatId` accepts integer or decimal string; `replace` optional default `false`)
   - Response: `{ "chat_id": 101, "stored": 12, "cached": true }`
   - Executes inside one `BEGIN IMMEDIATE ... COMMIT` transaction and prunes per-chat rows beyond newest `200` (`ORDER BY date_ms DESC, message_id DESC`).

5. **Updated Existing Rust RPC Wire Shapes**:
   - `telegram.server.sendMessage` & `telegram.server.createPoll`: accepts `clientNonce` / `client_nonce` as integer or string; ALWAYS sends `"client_nonce": <positive integer 1..=i64::MAX>` as JSON `Value::Number` (never string).
   - `telegram.server.queryBotInline`: calls `GET /api/v1/bots/inline-query?bot_username=<enc>&query=<enc>&offset=<enc>[&chat_id=<id>]`.
   - `telegram.server.sendChatCallback`: includes integer `"message_id"` (default `0` if absent); `sendCallbackQuery` & `sendChatCallback` use `60s` read timeout.
   - `telegram.server.syncDifference`: merges BOTH `new_messages` + `messages` and `other_updates` + `updates`, persists new messages into `tg_server_messages` in a single transaction, and returns normalized `{ "pts": ..., "has_more": ..., "new_messages": [...], "messages": [...], "other_updates": [...], "updates": [...] }`.

### 8.2 Frozen Kotlin Core Contracts (`TelegramViewModel.kt`, `OpenBotAgentModels.kt`)

- **`TelegramUiState` additive fields** (all defaulted so existing callers/tests compile unchanged):
  ```kotlin
  val loadingMessagesChatIds: Set<String> = emptySet(),
  val syncBannerText: String? = null,
  ```
- **`TelegramViewModel` public methods**:
  ```kotlin
  fun nextClientNonce(): String
  fun onAppForegrounded()
  fun isBotChatBusy(chatId: String): Boolean
  ```
- **`MessageColorMode` (`OpenBotAgentModels.kt`)**:
  - `MessageColorMode.fromWire(raw: String?)` defaults to `MessageColorMode.NONE` when `raw` is null/unknown.

### 8.3 Frozen Kotlin Design System & Shared UI Component Contracts (`TelegramTheme.kt`, `TelegramIcons.kt`, `AppleUiHelpers.kt`)

- **`TelegramTypography` (`TelegramTheme.kt`)**:
  ```kotlin
  @Immutable
  object TelegramTypography {
      val largeTitle: TextStyle
      val navTitle: TextStyle
      val navSubtitle: TextStyle
      val rowTitle: TextStyle
      val rowPreview: TextStyle
      val messageBody: TextStyle
      val metaTimestamp: TextStyle
      val sectionHeader: TextStyle
      val tabLabel: TextStyle
  }
  ```
- **`TelegramPalette` additive tokens (`TelegramTheme.kt`, all defaulted — existing core fields unchanged)**:
  ```kotlin
  val frostedBarBg: Color = if (isDark) Color(0xE614181E) else Color(0xECFCFCFC),
  val frostedBarDivider: Color = if (isDark) Color(0x2EFFFFFF) else Color(0x1F000000),
  val chatCanvasBg: Color = if (isDark) Color(0xFF0E1621) else Color(0xFFE7EFF7),
  val chatWallpaperPatternTint: Color = if (isDark) Color(0x1493B4D8) else Color(0x165A85B0),
  val chatIncomingCardBg: Color = if (isDark) Color(0xFF1E2936) else Color(0xFFFFFFFF),
  val chatIncomingCardShadow: Color = if (isDark) Color(0x33000000) else Color(0x14000000),
  val pinnedRowBg: Color = if (isDark) Color(0xFF1A2029) else Color(0xFFF6F8FA),
  val insetCardBg: Color = if (isDark) Color(0xFF1C1C1E) else Color(0xFFFFFFFF),
  val insetGroupedCanvasBg: Color = if (isDark) Color(0xFF000000) else Color(0xFFF2F2F7),
  val datePillBg: Color = if (isDark) Color(0xAA1C242F) else Color(0x883A5268),
  val datePillFg: Color = Color.White,
  val mediaTimePillBg: Color = Color(0x78000000),
  val mediaTimePillFg: Color = Color.White,
  val swipeMuteBg: Color = Color(0xFFFF9500),
  val swipeArchiveBg: Color = Color(0xFF8E8E93),
  val swipeDeleteBg: Color = Color(0xFFFF3B30),
  val swipeReadBg: Color = Color(0xFF007AFF),
  val swipePinBg: Color = Color(0xFF34C759),
  ```
- **`TelegramThemeSettings` (`TelegramTheme.kt`)**:
  - `val messageColorMode: MessageColorMode = MessageColorMode.NONE` (all other defaults preserved verbatim: `APPLE_DAY`, `SOLID_MINIMAL`, `wallpaperDimPercent = 0`, `bubbleCornerRadiusDp = 18`).
- **`TelegramIcon` (`TelegramIcons.kt`)**:
  ```kotlin
  @Composable
  fun TelegramIcon(
      glyph: TelegramGlyph,
      tint: Color,
      size: Dp = 22.dp,
      modifier: Modifier = Modifier,
      filled: Boolean = false,
  )
  ```
- **`TelegramNavHeader` (`TelegramTheme.kt`)**:
  ```kotlin
  @Composable
  fun TelegramNavHeader(
      title: String,
      onBack: (() -> Unit)? = null,
      modifier: Modifier = Modifier,
      subtitle: String? = null,
      backLabel: String? = null,
      backBadgeCount: Int = 0,
      leadingContent: (@Composable () -> Unit)? = null,
      trailingContent: (@Composable RowScope.() -> Unit)? = null,
      centerContent: (@Composable () -> Unit)? = null,
      showBottomDivider: Boolean = true,
  )
  ```
- **`AppleUiHelpers.kt` preserved pure-JVM helpers**: `AppleShellTab` (`MESSAGES, CONTACTS, AGENTS, SETTINGS`), `partitionPinnedChatsGrid()`, `resolveUiStrings()`, `resolveAdaptiveShellLayout()`.

### 8.4 Preserved Companion Contracts
- `docs/specs/global-dandelion-miniapp-contract.md`: `AND-GD-01..05` & `AND-GD-AC-01..03`.
- OTA Release Manifest (`fabushi-android-update.json`): `{"schemaVersion": 1, "repository": "fabushiandroid/fabushi-android", "tag": "v2.8.0", "version": "2.8.0", "versionCode": 20800, "apk": "Fabushi-Telegram-Mika-v2.8.0-githubRelease.apk", "sha256": "<hex>", "size": <bytes>}`.

---

## 9. Constraints and non-functional requirements

- **Performance Budgets**:
  - Cold-start Phase-0 cached dialog hydration: `<15ms` SQLite read, zero blocking network before first render.
  - Chat open cache-first hydration: `<5ms` SQLite read when cached; zero Main-thread JSON/Markdown parsing or filesystem walks.
  - Fast local JNI RPCs remain `<300ms` concurrently with slow HTTP RPCs (`MahayanaHostConcurrencyAndContractsTest`).
- **SDK, ABI & Packaging**: `minSdk = 29`, `compileSdk = 37`, `targetSdk = 37`; 16KB ELF `PT_LOAD` (`p_align >= 0x4000`, power of 2) on `arm64-v8a` & `x86_64`; `zipalign -P 16 -f 4`; `useLegacyPackaging = true`; `noCompress += 'xz'` (`ZIP_STORED` `rootfs.tar.xz`); `REQUEST_INSTALL_PACKAGES` strictly in `githubRelease`.
- **Visual & Accessibility**: WCAG 2.1 contrast (`>= 4.5:1` primary text, `>= 3.0:1` accents/meta, `>= 7.0:1` grouped primary text) across all themes, swatches, hues, and backdrops; zero `ClickableText` or `Path.quadraticBezierTo` deprecations; zero `:app` Kotlin or R8 warnings.
- **Security & Isolation**: Synchronous full wipe of `tg_server_messages` + `tg_server_chats` on logout / HTTP 401 / `switchAccount()`; zero cleartext E2EE regression; `http(s)`-only URLs; secret-redacted logs.
- **Bounded Builds & Mandatory Cleanup (`AGENTS.md`)**:
  - `CARGO_BUILD_JOBS=2`, lean Cargo profiles (`debug = 0`, `strip = "debuginfo"`, `incremental = false`).
  - `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ANDROID_HOME=/opt/android-sdk ./gradlew --max-workers=1`.
  - Sequential R8 `:app:assembleRelease` and `:app:assembleGithubRelease` (never parallel).
  - Mandatory immediate post-test cleanup (`./gradlew --stop`, kill `GradleDaemon`/`KotlinCompileDaemon`, clean temp `target`/`host-lib`/`app/src/main/jniLibs`/`dist`/`release-signing` while NEVER touching Mika's 5 committed files; confirm `jps -l` empty and `free -h`).

---

## 10. Failure modes and edge cases

1. **Concurrent Send + In-Flight `getMessages` / `listChats` (`RC-4`)**: If WS delivers `NewMessage` or user sends while `getMessages` is in flight, merging by `id` / `clientNonce` preserves BOTH the 50 fetched historical messages AND the new optimistic/WS message without dropping either or flickering pending pins/reactions/deletes.
2. **Provisional `bot:<username>` Send Before `addContact` Finishes (`BC-4`)**: Awaiting/executing materialization before server send ensures the message reaches the real numeric `chat_id`; if the server rejects `addContact` (offline/404), the bubble transitions cleanly to `"failed"` with retry enabled rather than faking `"sent"`.
3. **Rapid Multi-Send `client_nonce` Collision (`BC-1`)**: `nextClientNonce()` uses an `AtomicLong` initialized from `System.currentTimeMillis() * 1000L` (clamped positive in `1..Long.MAX_VALUE`) with `updateAndGet { prev -> maxOf(prev + 1L, nowSeed) }`, guaranteeing strict monotonicity and zero collisions even under tight burst tests.
4. **Account Switch / 401 Session Wipe Cache Bleed (`R6`)**: `clear_server_session_and_caches()` deletes rows from `tg_server_messages` + all `tg_server_*` tables atomically inside a transaction so Account B never sees Account A's cached messages on frame 1.
5. **Streaming Bot Edit Arriving Before `NewMessage` or Missing Extras (`BC-2`, `BC-3`)**: `EditMessage` inserts unseen messages instead of dropping them, extracts string `content.data.text`, avoids false `"已编辑"` badge on bot streams, and `BotActivityChanged(idle)` fetches latest 10 messages to hydrate `message_extras` inline keyboards.
6. **Silent Mobile NAT WebSocket Freeze (`RC-5`)**: 20s OkHttp ping + app `Ping` heartbeat detects half-open sockets within one heartbeat interval and reconnects cleanly; `onAppForegrounded()` + `NetworkCallback` recover instantly on resume/network change without waiting for 30s exponential backoff.
7. **Empty Chat vs Loading Chat on Uncached Bot DM (`RC-3`, `R11`)**: `loadingMessagesChatIds` suppresses the `"What can this bot do? / START"` card and `"暂无消息"` empty state until `getMessages` completes, preventing existing bot chats from flashing an onboarding gate.
8. **Double Backdrop / Deprecated API Static Failures (`R9`, `R11`, `R13`)**: Rendering Telegram iOS subtle pattern inside `OpenBotBackdropLayer` and drawing bubble tails strictly with `Path.quadraticTo` keeps `STATIC-NO-DOUBLE-BACKDROP-01` and `STATIC-V270-NO-DEPRECATIONS-01` 100% green.
9. **APK/Tag Version Mismatch (`R15`)**: `package_android_release.py` fails closed on embedded `AndroidManifest.xml` `versionName`/`versionCode` vs `v2.8.0`/`20800`.

---

## 11. Implementation strategy

Execute in 4 coordinated waves with strict non-overlapping file ownership (§7):
1. **Wave 1 (Parallel Implementation — 4 Code Workers)**:
   - **Worker 1 (`rust-sync-bot`)**: Implement R1 (integer `client_nonce`), R2 (`ingest_sync_item`), R4 (`GET /api/v1/bots/inline-query`, `sendChatCallback` `message_id: 0` + 60s timeouts), R5 (`LazyLock<ureq::Agent>`, `init_schema` fast path, batched transactions), R6 (`tg_server_messages` + `getCachedBootstrap`/`getCachedMessages`/`cacheMessages` + wipe), R8 (`syncDifference` `new_messages`/`other_updates`), and Rust `2.8.0` version/tests.
   - **Worker 2 (`kotlin-sync-bot`)**: Implement R1–R4 (all Kotlin bot wire fixes, `nextClientNonce`, `extractMessageText`, `EditMessage`, `BotActivityChanged(idle)`, `chat_type`, provisional `bot:*`, `isBotChatBusy`, `/compact` fallback, Location/Contact/Entities/Media/Voice/Coding-Agent), R6–R8 (3-phase parallel startup, non-dropping merge, `loadingMessagesChatIds`, IO parsing, off-Main cache measure, WS keepalive, `onAppForegrounded` + `NetworkCallback`, `syncPtsGapRecovery`, fallback poll), `OpenBotAgentModels` (`MessageColorMode.NONE`, What's New `2.8.0`), and `MainActivity` system bar polarity + single-flight + resume/network hooks.
   - **Worker 3 (`ui-design-shell`)**: Implement R9 (Design System, `TelegramTypography`, additive `TelegramPalette` tokens, `TelegramNavHeader`, `TelegramIcon(..., filled)`, Telegram iOS subtle pattern in `OpenBotBackdropCanvas`), R10 (translucent Bottom Tab Bar + transitions, calm 3-row Home header, underline folder tabs, pinned rows, 74dp Telegram iOS rows + swipe-to-reveal + loading state), and R12 (Settings Profile Hero & borderless inset grouped cards, airy Auth Wizard).
   - **Worker 4 (`ui-chat-secondary`)**: Implement R11 (56dp translucent chat bar, consolidated banner & 44dp pinned bar, curved-tail bubbles via `Path.quadraticTo`, inline bottom-right timestamp/checkmarks & media corner pill, inline bottom reaction pills, frosted date pills, spotlight message action overlay, `loadingMessagesChatIds` handling, sleek single-bar Composer with animated Mic/Send/Stop & localized emoji tabs) and R12 (Telegram iOS Peer Profile in `MuseInspectorSheet`, unified `TelegramNavHeader` across all secondary screens, BotFather quick-action rail).
2. **Wave 2 (QA, Version Bump & Strict Regression Tests — Worker 5 `release-qa`)**:
   - Bump `2.8.0`/`20800` across build files, `LicensesScreen.kt`, `verify_v260_opaque_e2e.py`, `package_android_release.py`, `README.md`, `UPSTREAM_PROVENANCE.md`, and existing version-asserting tests.
   - Upgrade `MockGpuiTelegramServer.kt` to enforce real-server numeric `client_nonce`, canonical `MessageContent::Text` WS pushes, and `GET /api/v1/bots/inline-query`.
   - Add dedicated regression tests covering `BC-1..BC-7`, `RC-1..RC-6`, cache wipe isolation, non-dropping epoch merge, and Telegram iOS theme/contrast/UI helpers.
3. **Wave 3 (Full Local Verification, Sequential R8 & Mandatory Cleanup)**:
   - Run complete §12 verification matrix locally, fix any integration/compiler/R8/verifier issues, and execute mandatory `AGENTS.md` daemon & artifact cleanup.
4. **Wave 4 (Spec Compliance Review, Push & Official `v2.8.0` Release)**:
   - Audit every `R1..R15` and `AC-1..AC-15`, record concrete evidence in §17, commit explicit tracked paths, push `main`, verify green `ci.yml` + `miniapp-contract-ci.yml`, push tag `v2.8.0`, and verify green `.github/workflows/release.yml` + live GitHub Release `v2.8.0`.

---

## 12. Verification / test strategy

All commands execute sequentially with bounded concurrency (`CARGO_BUILD_JOBS=2`, `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64`, `ANDROID_HOME=/opt/android-sdk`, `--max-workers=1`):

1. **Rust Workspace & 16KB JNI Cross-Build**:
   - `CARGO_BUILD_JOBS=2 cargo test --manifest-path mobile/android/rust/Cargo.toml --workspace -- --nocapture`
   - `ANDROID_NDK_HOME=/opt/android-sdk/ndk/27.2.12479018 ANDROID_API_LEVEL=29 CARGO_BUILD_JOBS=2 bash scripts/build_rust_android.sh`
2. **Python 3.12.3 Opaque Verifier & Release Packager Self-Tests**:
   - `/usr/bin/python3 scripts/verify_v260_opaque_e2e.py --self-test`
   - `/usr/bin/python3 scripts/verify_v260_opaque_e2e.py --mode=static`
   - `/usr/bin/python3 scripts/package_android_release.py --self-test`
3. **Mika & App Unit / JNI / Loopback E2E + AndroidTest Compile + Debug APK**:
   - `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ANDROID_HOME=/opt/android-sdk ./mobile/android/gradlew -p mobile/android --max-workers=1 :mika-core:test :mika-core:knowledgeIndex :mika-agent:testDebugUnitTest :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:assembleDebug --stacktrace`
   - Confirm 0 `:app` Kotlin warnings/errors and 100% pass across all new & existing suites (`MiniAppWebMcpSurfaceTest`, `MiniAppWebMcpSecurityContractTest`, `AppleUiAndContrastTest`, `TelegramSyncPinningAndWebSocketTest`, `TelegramViewModelIteration2RegressionTest`, `MahayanaHostConcurrencyAndContractsTest`, `DesktopV271ParityTest`, `E2eV260Tier1..4`, `E2eTier5AdversarialHardeningTest`, and new v2.8.0 bot/sync/UI tests).
4. **Sequential R8 Release APKs & Packaging Audit**:
   - `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ANDROID_HOME=/opt/android-sdk ./mobile/android/gradlew -p mobile/android --max-workers=1 -PversionName=2.8.0 -PversionCode=20800 -PgitHash=v2.8.0 :app:assembleRelease --stacktrace`
   - `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ANDROID_HOME=/opt/android-sdk ./mobile/android/gradlew -p mobile/android --max-workers=1 -PversionName=2.8.0 -PversionCode=20800 -PgitHash=v2.8.0 :app:assembleGithubRelease --stacktrace`
   - Local `package_android_release.py` smoke test to `/tmp/v280-smoke/` (`--tag=v2.8.0 --version=2.8.0 --version-code=20800`) + `/usr/bin/python3 scripts/verify_v260_opaque_e2e.py --mode=apk --apk-dir=/tmp/v280-smoke --tag=v2.8.0`, then delete `/tmp/v280-smoke/`.
5. **Mandatory Post-Test Cleanup (`AGENTS.md`)**:
   - `(cd mobile/android && ./gradlew --stop) || true`
   - `jps -l | awk '/KotlinCompileDaemon|GradleDaemon/ {print $1}' | xargs -r kill || true`
   - `rm -rf mobile/android/rust/mahayana_android_host/target mobile/android/rust/host-lib mobile/android/app/src/main/jniLibs dist release-signing`
   - Confirm `jps -l` empty, `free -h` healthy, 5 Mika assets intact, and `git status -sb` clean of untracked build artifacts.

---

## 13. Acceptance criteria / Definition of Done

- **AC-1 (`R1`)**: All 7 Kotlin send paths emit monotonic positive 63-bit integer `client_nonce` strings; Rust `sendMessage` and `createPoll` emit JSON `Value::Number` in `1..=i64::MAX`; strict mock servers reject non-integer `client_nonce` with `HTTP 400 invalid_nonce` and all Rust/Kotlin send tests pass 100%.
- **AC-2 (`R2`)**: Real-time WS `NewMessage` and `EditMessage` carrying canonical `{"content":{"type":"Text","data":{"text":"...","entities":[]}}}` render verbatim (never blank) in Kotlin & Rust `ingest_sync_item`; streamed bot `EditMessage` updates text/cards/`chats.preview` without false `"已编辑"` badge and inserts unseen `msgId`; `BotActivityChanged(idle)` reconciles `message_extras` inline keyboards; bot `senderName` resolves cleanly.
- **AC-3 (`R3`)**: Server `chat_type = 4` maps to `DIRECT` + `isBot = true` (never `SECRET`), `1/2` to `GROUP`, `3` to `CHANNEL`; sending into provisional `bot:<username>` materializes numeric `chat_id` before sending (failing truthfully on error); `isBotChatBusy` uses explicit allowlist so terminal states never trap sends in the queue.
- **AC-4 (`R4`)**: `queryBotInline` uses `GET /api/v1/bots/inline-query`, `sendChatCallback` defaults `message_id: 0` with 60s callback read timeout, `hermes:open_ai_providers` navigates to `MAGPIE_GATEWAY`, `/compact` falls back on 404 to `/compact` slash command, `Location`/`Contact`/`MessageEntity` match canonical server wire shapes, `uploadMedia` sends `isVoice`/`isVideoNote`, `Media`/`Voice` (`waveform` array + `duration_seconds`)/`Poll` (`poll_id`)/`last_message` String/`peer_avatar_*` parse cleanly, and `cycleCodingAgentPermission` preserves existing config fields.
- **AC-5 (`R5`)**: Shared `LazyLock<ureq::Agent>` replaces per-request agents across `telegram_ext.rs`, `wallet.rs`, and `magpie.rs`; `init_schema` fast-path skips repeated DDLs; bulk SQLite cache writes commit in single transactions; `MahayanaHostConcurrencyAndContractsTest` passes `<300ms` local RPC latency under slow HTTP load.
- **AC-6 (`R6`)**: `tg_server_messages` table + `getCachedBootstrap`/`getCachedMessages`/`cacheMessages` RPCs persist & hydrate cached dialogs/messages in `<15ms` on cold start and wipe synchronously on logout/401/account switch (zero cross-account bleed); startup executes Phase 0 → Phase 1 parallel critical path → Phase 2 deferred background with single-flight coalescing.
- **AC-7 (`R7`)**: In-flight `getMessages` and `listChats` responses merge without dropping history/chats on epoch mismatch while preserving all 5 anti-flicker guards; `loadingMessagesChatIds` tracks active chat loads; JSON/Markdown parsing and `measureLocalMediaCacheMb()` run off `Dispatchers.Main`; topics/scheduled/draft clearing are properly gated.
- **AC-8 (`R8`)**: `wsHttpClient` has `pingInterval(20s)` + app ping heartbeat; `MainActivity.onStart()` + `NetworkCallback` trigger `onAppForegrounded()` recovery; `syncDifference` consumes `new_messages` + `other_updates` with `has_more` looping; disconnected fallback polling runs only when `!serverWsConnected && isAuthenticated`.
- **AC-9 (`R9`)**: `TelegramTypography`, additive `TelegramPalette` tokens, `TelegramNavHeader`, `TelegramIcon(..., filled)`, `MessageColorMode.NONE` default, Telegram iOS subtle pattern in `OpenBotBackdropCanvas`, and synced `MainActivity` status/nav bar polarity compile with 0 warnings and pass all `AppleUiAndContrastTest` / WCAG 2.1 contrast sweeps and `STATIC-NO-DOUBLE-BACKDROP-01`.
- **AC-10 (`R10`)**: Translucent Bottom Tab Bar (filled active icons, offset badge, unified `AGENTS` glyph, iOS transitions) and calm 3-row Telegram iOS Home (underline folder tabs, collapsed extra filters, pinned rows, 74dp rows with 56dp avatar, single right unread pill, `✓/✓✓`, 78dp divider, swipe-to-reveal actions, clean loading state) pass all tests and preserve all `testTag`s + `partitionPinnedChatsGrid()`.
- **AC-11 (`R11`)**: Telegram iOS Chat Screen (56dp frosted bar, consolidated priority banner + 44dp pinned bar, curved bubble tails via `Path.quadraticTo`, inline bottom-right timestamp/checkmarks & media corner pill, inline bottom reaction pills, frosted date pills, spotlight message action overlay, `loadingMessagesChatIds` suppression) and sleek single-bar Composer (animated 36dp Mic/Send/Stop, localized Emoji/Stickers/GIF tabs) pass all tests and `STATIC-V270-NO-DEPRECATIONS-01`.
- **AC-12 (`R12`)**: Settings (88dp centered Profile Hero, borderless inset grouped cards, human-readable update status, localized folder chips), Telegram iOS Peer Profile (`MuseInspectorSheet`), airy Auth Wizard, and unified `TelegramNavHeader` + BotFather quick rail across all secondary screens compile cleanly with 0 warnings and preserve all `testTag`s.
- **AC-13 (`R13`)**: All 23 `STATIC-*` gates (`verify_v260_opaque_e2e.py --mode=static` and `--self-test`), `MiniAppWebMcpSurfaceTest`, `MiniAppWebMcpSecurityContractTest`, `AndroidVersionTest`, and `E2eV260Tier1..5` pass 100% under `/usr/bin/python3` (`3.12.3`) and JDK 17.
- **AC-14 (`R14`, `R15`)**: All version files aligned to `2.8.0`/`20800`; full local Rust (`cargo test --workspace`, 16KB `build_rust_android.sh`), Mika (`:mika-core:test`, `:mika-core:knowledgeIndex`, `:mika-agent:testDebugUnitTest`), `:app:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`, `:app:assembleDebug`, sequential R8 `:app:assembleRelease` & `:app:assembleGithubRelease` (0 warnings), and `package_android_release.py` + `verify_v260_opaque_e2e.py --mode=apk` pass 100%.
- **AC-15 (`R15`)**: Mandatory `AGENTS.md` cleanup verified (`jps -l` empty, `free -h` healthy, 5 Mika assets intact); §17 fully recorded; explicit-path commit pushed to `main`; `ci.yml` & `miniapp-contract-ci.yml` green; tag `v2.8.0` pushed; `.github/workflows/release.yml` green with all 5 official signed assets published on GitHub Release `v2.8.0`.

---

## 14. Release / migration / rollback

- **Release Pipeline (`v2.8.0` / `versionCode = 20800`)**:
  - `scripts/package_android_release.py --resolve-release-metadata --tag=v2.8.0` resolves `RELEASE_TAG=v2.8.0`, `RELEASE_VER=2.8.0`, `RELEASE_VCODE=20800` (`2*10000 + 8*100 + 0`).
  - Pushing `main` runs `.github/workflows/ci.yml` and `.github/workflows/miniapp-contract-ci.yml`; pushing tag `v2.8.0` triggers `.github/workflows/release.yml` (signing with persistent org `ANDROID_KEYSTORE_*` secrets, validating APK AXML + `aapt2` version parity, and publishing `Fabushi-Telegram-Mika-v2.8.0-{githubRelease,release,debug}.apk`, `fabushi-android-update.json`, and `SHA256SUMS`).
- **In-Place Upgrade & Data Migration (`v2.7.0` → `v2.8.0`)**:
  - Preserves `applicationId = com.ombhrum.fabushi` and persistent org keystore for seamless upgrade.
  - New `tg_server_messages` SQLite table uses idempotent `CREATE TABLE IF NOT EXISTS` + `CREATE INDEX IF NOT EXISTS`; existing sessions, chats, E2EE keys/tombstones, and Mika configs survive untouched.
  - Existing users who never customized `message_color_mode` smoothly get calm Telegram iOS outgoing bubbles (`MessageColorMode.NONE`); explicit saved preferences remain honored.
- **Rollback**:
  - Pre-tag: revert commit(s) on `main`.
  - Post-tag: ship monotonic hotfix `v2.8.1` (`20801`) without force-deleting tags; `v2.7.0` release assets remain preserved on GitHub Releases.

---

## 15. Observability / evidence

Record concrete outputs in §17 prior to completion:
- Toolchain & Python parity: `javac -version` (`17.0.21.1`), `/usr/bin/python3 --version` (`3.12.3`), `rustup target list --installed`.
- Rust & 16KB JNI: `cargo test --workspace` pass count, `build_rust_android.sh` `PT_LOAD p_align >= 0x4000` lines.
- Python verifiers: `/usr/bin/python3 scripts/verify_v260_opaque_e2e.py --self-test` & `--mode=static`, `scripts/package_android_release.py --self-test`.
- Gradle & R8: exact pass counts for `:mika-core:test`, `:mika-core:knowledgeIndex`, `:mika-agent:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`, 0 `:app` Kotlin & R8 warnings, and `package_android_release.py` + `--mode=apk` verification logs for `v2.8.0`/`20800`.
- Cleanup & Release CI: `jps -l` empty, `free -h`, Mika 5-file `ls -lh`, `git status -sb`, GitHub Actions run IDs for `ci.yml`, `miniapp-contract-ci.yml`, `release.yml`, and `gh release view v2.8.0`.

---

## 16. References / provenance

- **Predecessor Specification**: `docs/specs/desktop-v2-7-1-fabushi-android-parity.md` (`v2.7.0` / `20700` @ `f68b4f3`)
- **Governance & Contracts**: `AGENTS.md`, `docs/specs/spec-first-ai-development.md`, `docs/specs/SPEC_TEMPLATE.md`, `docs/specs/global-dandelion-miniapp-contract.md` (`AND-GD-01..05`)
- **Upstream Server Wire Reference**: `bhrumom/gpui-fabushi` (`v2.7.1` @ `f4dbe5462d`, `crates/gpui_telegram_server` & vendored `mobile/android/rust/gpui_telegram_vendor/crates/gpui_telegram_proto`)
- **Swarm Discovery Audits**: Board `#5` (Spec/Release/Toolchain), `#8` (Telegram iOS UI/UX Audit), `#9` (Sync Latency Diagnosis), `#10` (Bot Messaging Wire-Contract Diagnosis)
- **CI & Release Workflows**: `.github/workflows/ci.yml`, `.github/workflows/miniapp-contract-ci.yml`, `.github/workflows/release.yml`, `scripts/build_rust_android.sh`, `scripts/package_android_release.py`, `scripts/verify_v260_opaque_e2e.py`

---

## 17. Spec compliance record

| Requirement / AC | Status | Evidence / reason |
| --- | --- | --- |
| R1 | passed | Implemented monotonic 63-bit positive integer `TelegramViewModel.nextClientNonce()` across all 7 Kotlin send paths (`TelegramViewModel.kt`, `TelegramMediaVoiceController.kt`, `TelegramAgentResilienceController.kt`) + `parseClientNonceValue()` reconciliation; Rust `normalize_client_nonce_value` / `resolve_positive_client_nonce` emits JSON `Value::Number` in `1..=i64::MAX` in `sendMessage`, `createPoll`, and `handle_flush_outbox` (`telegram_ext.rs`); strict numeric `client_nonce` enforcement (`HTTP 400 invalid_nonce` on string/non-positive) added to `MockGpuiTelegramServer.kt`, `TelegramSyncPinningAndWebSocketTest.kt`, and Rust mocks. Verified by Rust `444/444` (`v2_8_0_sync_and_bot_contracts_tests.rs`) and `:app` `389/389` (`V280SyncAndBotContractTest.kt`). |
| R2 | passed | Fixed string `content.data.text` extraction in Kotlin `extractMessageText()` (`TelegramViewModel.kt`) and Rust `ingest_sync_item()` (`telegram_ext.rs`); upgraded WS `EditMessage` merge to preserve full fields & existing text on empty-text partial updates, avoid false `edited = true` on bot streams, update `chats.preview`, and insert unseen `msgId`; added debounced `BotActivityChanged(idle)` latest-10 reconciliation for `message_extras` inline keyboards and bot `senderName` resolution. Verified by Rust `444/444`, `:app` `389/389`, and independent review (`#32`, `#42`). |
| R3 | passed | Fixed `resolveConversationKind()` (`0,4 -> DIRECT` with `isBot = true` for `4`; `1,2 -> GROUP`; `3 -> CHANNEL`, never misclassifying bot DMs as Secret Chats); added `ensureBotMaterializationDeferred()` + `materializedBotChatIds` so provisional `bot:<username>` sends materialize real numeric `chat_id` or fail truthfully on error; replaced `isBotChatBusy()` and UI/filter busy checks with explicit `BUSY_BOT_STATES` allowlist. Verified by `V280SyncAndBotContractTest.bc4_*` (`389/389`). |
| R4 | passed | Switched `queryBotInline` to `GET /api/v1/bots/inline-query` (`telegram_ext.rs`), defaulted `sendChatCallback` `message_id: 0` with `60s` callback read timeout (`sendCallbackQuery` & `sendChatCallback`), wired `hermes:open_ai_providers` -> `MAGPIE_GATEWAY`, added `/compact` 404/501 fallback (`TelegramAgentResilienceController.kt`), fixed PascalCase `Location`/`Contact` & tagged `MessageEntity` wire shapes, `uploadMedia` `isVoice`/`isVideoNote`, `inferContentType` (`media`/`venue`/`live_location`/`animation`), `VoiceItem.waveform` array + `duration_seconds`, `poll_id`, string `last_message` + `peer_avatar_shape`/`peer_avatar_color`, and `cycleCodingAgentPermission` config preservation. Verified by Rust `444/444` & `:app` `389/389` (`DesktopV271ParityTest`, `V280SyncAndBotContractTest.bc5_bc6_bc7_*`). |
| R5 | passed | Replaced per-request `ureq::AgentBuilder::new()` across `telegram_ext.rs`, `wallet.rs`, and `magpie.rs` with shared `LazyLock<ureq::Agent>` HTTP/1.1 Keep-Alive pools; added per-connection `ensure_schema_bit` fast-path across all 12 host modules (`lib.rs`); batched bulk SQLite cache writes via `with_savepoint` while releasing `Mutex<Connection>` across all blocking HTTP calls. Verified by Rust `444/444` (including live HTTP/1.1 TCP Keep-Alive reuse test) and `MahayanaHostConcurrencyAndContractsTest` (`<300ms` local RPC under slow HTTP). |
| R6 | passed | Added `tg_server_messages` table + `idx_tg_server_messages_chat_date` index, write-through `getMessages`/`handle_sync_difference` (200/chat cap), `telegram.server.{getCachedBootstrap,getCachedMessages,cacheMessages}`, and atomic `clear_server_caches_only(conn)` invoked by BOTH `clear_server_session_and_caches()` and `telegram.auth.accountSwitch` (plus Kotlin `generationFence` guard in `cacheMessageJsonAsync`); implemented 3-phase parallel startup (Phase 0 `<15ms` SQLite hydration + WS connect -> Phase 1 parallel critical path -> Phase 2 deferred background) and single-flight coalescing (`TelegramViewModel.kt`, `MainActivity.kt`). Verified by Rust `test_v280_account_switch_atomically_wipes_server_caches_without_clearing_active_account` (`444/444`), `:app` `389/389`, and independent review (`#42`). |
| R7 | passed | Eliminated coarse epoch-drop bugs in `fetchServerMessagesForChat`, `refreshAllFromHost`, and `refreshChatsFromServer` via deterministic non-dropping merge preserving all 5 anti-flicker guards, `chatTtlMutationEpoch`, `messagePollMutationEpoch`, `capturedDraftEpoch`, and 30s `deletedMessageTombstones`; added `loadingMessagesChatIds: Set<String>` to `TelegramUiState`; moved JSON/Markdown parsing and `refreshLocalMediaCacheMbAsync()` off `Dispatchers.Main`; gated `refreshServerTopics`, deferred `refreshScheduledMessages`, fenced `clearServerDraft`, and added lazy top-3 chat prefetch. Verified by `:app` `389/389` (`E2eTier5AdversarialHardeningTest`, `V280SyncAndBotContractTest.rc3_rc4_rc5_*`). |
| R8 | passed | Configured `wsHttpClient` with `.pingInterval(20, TimeUnit.SECONDS)` + app `Ping`/stale-pong heartbeat; wired `MainActivity.onStart()` + `ConnectivityManager.NetworkCallback` (unregistered in `onDestroy()`) to `telegramModel.onAppForegrounded()`; fixed `handle_sync_difference` (`telegram_ext.rs`) and `syncPtsGapRecovery` (`TelegramViewModel.kt`) for `new_messages` + `other_updates` + bounded `has_more` pagination + error fallback; added disconnected-only safety-net polling. Verified by Rust `444/444`, `TelegramSyncPinningAndWebSocketTest`, `V280SyncAndBotContractTest`, and review (`#32`, `#42`). |
| R9 | passed | Added `TelegramTypography` (9 styles with `tnum`), 18 additive defaulted `TelegramPalette` tokens (preserving 100% of core `AppleUiAndContrastTest` / `DesktopV162ParityTest` hex tokens), unified `TelegramNavHeader`, `TelegramIcon(..., filled: Boolean = false)` SF-Symbol paths, `MessageColorMode.NONE` default (`TelegramTheme.kt`, `OpenBotAgentModels.kt`), subtle Telegram iOS pattern in `OpenBotBackdropLayer` (`OpenBotBackdropCanvas.kt`), and `WindowCompat.getInsetsController` system-bar polarity sync (`TelegramTheme.kt`, `MainActivity.kt`). Verified by `AppleUiAndContrastTest` (`389/389`), `STATIC-NO-DOUBLE-BACKDROP-01`, `STATIC-V270-NO-DEPRECATIONS-01`, and **0 `:app` warnings**. |
| R10 | passed | Upgraded `TelegramAndroidShell.kt` (`frostedBarBg` bottom bar/rail, filled active icons, offset unread badge, unified `BOT_ROBOT` Agents glyph, iOS parallax push/pop) and `TelegramHomeScreen.kt` (calm 3-row header, underline folder tabs, collapsible filter/miniapp sheet, pinned rows replacing giant avatar grid & colored stripes, 74dp Telegram iOS rows with 56dp avatar, `✓/✓✓`, single unread pill, 78dp divider, drag-safe swipe-to-reveal Mute/Archive/Delete & Read/Pin, skeleton loader). Preserved `AppleShellTab`, `partitionPinnedChatsGrid()`, and all `testTag`s. Verified by `:app` `389/389`, `:app:compileDebugAndroidTestKotlin`, and review (`#32`, `#37`, `#42`). |
| R11 | passed | Upgraded `TelegramChatScreen.kt` (56dp frosted bar with 36dp avatar opening Peer Profile, consolidated priority banner + 44dp segmented pinned bar, `reverseLayout = true` bottom-anchored timeline, `TelegramBubbleShape` curved tails using `Path.quadraticTo` only, inline bottom-right timestamp/checkmarks & `mediaTimePillBg` corner pill, weight-protected compact CJK single-line row, inline bottom reaction pills, frosted date pills, spotlight message action overlay, `loadingMessagesChatIds` suppression of false empty/START card, extracted into 5 private helpers under 64KB JVM bytecode limit) and `TelegramComposer.kt` (single 50dp frosted bar, compact bot menu/tools popover, single animated 36dp Mic/Send/Stop slot preserving voice drag gestures, localized EN/ZH emoji tabs). Verified by `M4FlagshipUiAndMarkdownTest` (`389/389`), `STATIC-INCHAT-SEARCH-01`, `STATIC-V270-NO-DEPRECATIONS-01`, and review (`#32`, `#35`, `#42`). |
| R12 | passed | Upgraded `TelegramSettingsScreen.kt` (88dp centered Profile Hero, collapsible multi-account card when `>1`, borderless `insetCardBg` cards over `insetGroupedCanvasBg`, core settings first, localized human-readable update status & folder chips), `MuseInspectorSheet.kt` (Telegram iOS Peer Profile with 84dp hero, 4 pill actions including wired Search, inset cards & segmented Shared Media), `TelegramAuthWizardScreen.kt` (airy iOS onboarding), `HermesMagpieComputerScreens.kt` (BotFather horizontal icon quick-action rail + borderless cards), and unified `TelegramNavHeader` + borderless inset cards across `TonWalletScreen`, `OpenBotWorkspaceScreens`, `OpenBotAppearanceStudio`, `BillingSubscriptionScreens`, `CommunityScreens`, `ContentHubOrcaScreens`, and `GlobalDharmaMiniAppScreen` (`2.8.0`). Verified by `:app` `389/389`, 0 warnings, and review (`#32`). |
| R13 | passed | Zero regression verified across all invariants: JNI/C-FFI exports + lock release (`MahayanaHostConcurrencyAndContractsTest`), HKDF/E2EE domain separators, 47 Zero-Simulation bans, `AND-GD-01..05` (`MiniAppWebMcpSurfaceTest` + `MiniAppWebMcpSecurityContractTest`), `AndroidVersionTest`, all `testTag`s (`:app:compileDebugAndroidTestKotlin` PASS), `AppleShellTab` + `partitionPinnedChatsGrid()`, 5 committed Mika assets intact, and `/usr/bin/python3` (`3.12.3`) `verify_v260_opaque_e2e.py --mode=static` **23/23 PASS** & `--self-test` **25/25 PASS**. |
| R14 | passed | All parallel workers integrated cleanly against frozen §8 contracts (`telegram.server.{getCachedBootstrap,getCachedMessages,cacheMessages}`, `TelegramUiState.{loadingMessagesChatIds,syncBannerText}`, `TelegramViewModel.{nextClientNonce,onAppForegrounded,isBotChatBusy}`, `TelegramTypography`, 18 additive `TelegramPalette` tokens, `TelegramIcon(..., filled = false)`, `TelegramNavHeader`); compiled with **0 `:app` Kotlin warnings** across debug, unitTest, androidTest, release, and githubRelease variants. |
| R15 | passed | Aligned version `2.8.0`/`20800` across all tracked surfaces; full local verification (Rust `444/444`, 16KB `.so`, `:app` `389/389`, `:mika-agent` `2900/2900`, `:mika-core` `3920 passed / 0 failed`, Python static `23/23` & self-test `25/25`, sequential R8 `release` + `githubRelease` APKs with 0 R8 warnings, `package_android_release.py` negative+positive smoke + `verify_v260_opaque_e2e.py --mode=apk` `12/12`) and mandatory `AGENTS.md` cleanup (`jps -l` empty, `7.1 GiB` available RAM, 5 Mika assets intact) passed. Pushed `2f3e6cc` & test-race fix `5d8fa52` to `origin/main` and tagged `v2.8.0` @ `5d8fa52`: GitHub Actions `Android Mini App contract` ([`47801786636`](https://github.com/fabushiandroid/fabushi-android/actions/runs/47801786636), 5m12s), `Android & Rust CI` ([`47801786672`](https://github.com/fabushiandroid/fabushi-android/actions/runs/47801786672), 15m04s), and `Release Android APKs` ([`47804357112`](https://github.com/fabushiandroid/fabushi-android/actions/runs/47804357112), 25m02s) all succeeded, publishing [`v2.8.0`](https://github.com/fabushiandroid/fabushi-android/releases/tag/v2.8.0) with all 5 official signed assets (`Fabushi-Telegram-Mika-v2.8.0-githubRelease.apk` 106,721,073 B, `Fabushi-Telegram-Mika-v2.8.0-release.apk` 106,704,689 B, `Fabushi-Telegram-Mika-v2.8.0-debug.apk` 174,101,877 B, `fabushi-android-update.json` 300 B, `SHA256SUMS` 419 B). |
| AC-1 | passed | Numeric positive `1..=i64::MAX` `client_nonce` across Kotlin (7 send paths) & Rust (`sendMessage`/`createPoll`/`flushOutbox`) enforced by strict mocks (`HTTP 400 invalid_nonce` on string); Rust `444/444` & `:app` `389/389` PASS. |
| AC-2 | passed | Canonical WS `content.data.text` string extraction, streaming `EditMessage` merge (non-edited bot streams, empty-text preservation, `chats.preview`, unseen insert), `BotActivityChanged(idle)` reconciliation, and bot `senderName` verified by Rust `444/444` & `:app` `389/389`. |
| AC-3 | passed | `chat_type = 4` -> `DIRECT` + `isBot = true` (never Secret Chat), provisional `bot:<username>` materialization/truthful failure, and `BUSY_BOT_STATES` allowlist verified by `V280SyncAndBotContractTest.bc4_*` (`389/389`). |
| AC-4 | passed | `GET /api/v1/bots/inline-query`, `sendChatCallback` `message_id: 0` + `60s` timeout, `hermes:open_ai_providers`, `/compact` 404 fallback, canonical `Location`/`Contact`/`MessageEntity`, `uploadMedia` flags, `Media`/`Voice`/`Poll`/`last_message`/`peer_avatar_*` parsing, and `cycleCodingAgentPermission` merge verified by Rust `444/444` & `:app` `389/389`. |
| AC-5 | passed | Shared `LazyLock<ureq::Agent>` pools (`telegram_ext.rs`, `wallet.rs`, `magpie.rs`), `ensure_schema_bit` fast-path (12 modules), batched `with_savepoint` writes, and `<300ms` local RPC concurrency verified by Rust `444/444` & `MahayanaHostConcurrencyAndContractsTest`. |
| AC-6 | passed | `tg_server_messages` + `getCachedBootstrap`/`getCachedMessages`/`cacheMessages`, atomic wipe on logout/401/`accountSwitch` + `generationFence` guard, and 3-phase parallel startup + single-flight coalescing verified by Rust `444/444` & `:app` `389/389`. |
| AC-7 | passed | Non-dropping merge with all 5 anti-flicker guards + `chatTtlMutationEpoch` + `messagePollMutationEpoch` + `capturedDraftEpoch` + delete tombstones, `loadingMessagesChatIds`, IO-thread parsing & `refreshLocalMediaCacheMbAsync()`, and gated topics/scheduled/draft clearing verified by `:app` `389/389`. |
| AC-8 | passed | 20s WS `pingInterval` + app ping heartbeat, `MainActivity.onStart()` + `NetworkCallback` (unregistered on destroy) -> `onAppForegrounded()`, canonical `syncDifference` (`new_messages` + `other_updates` + `has_more`), and disconnected-only fallback polling verified by Rust `444/444` & `:app` `389/389`. |
| AC-9 | passed | `TelegramTypography`, 18 additive `TelegramPalette` tokens, `TelegramNavHeader`, `TelegramIcon(..., filled)`, `MessageColorMode.NONE` default, Telegram iOS pattern in `OpenBotBackdropCanvas`, and synced `MainActivity`/theme system-bar polarity verified with **0 `:app` warnings**, `AppleUiAndContrastTest` PASS, and `STATIC-NO-DOUBLE-BACKDROP-01` PASS. |
| AC-10 | passed | Translucent Bottom Tab Bar/Rail + iOS transitions and calm 3-row Home (underline tabs, collapsible filters, pinned rows, 74dp rows, swipe-to-reveal, skeleton loader) verified by `:app` `389/389`, `:app:compileDebugAndroidTestKotlin`, and `#42` review. |
| AC-11 | passed | Telegram iOS Chat Screen (56dp frosted bar, consolidated banner + 44dp pinned bar, `reverseLayout = true`, curved tails via `Path.quadraticTo`, inline meta/reactions, frosted date pills, spotlight action overlay, `loadingMessagesChatIds` suppression) and single-bar animated Composer (localized EN/ZH emoji tabs) verified by `:app` `389/389`, `STATIC-V270-NO-DEPRECATIONS-01`, and `#42` review. |
| AC-12 | passed | Telegram iOS Settings (88dp Profile Hero, borderless inset cards, localized update status & folder chips), Peer Profile (`MuseInspectorSheet`), airy Auth Wizard, BotFather quick-action rail, and unified `TelegramNavHeader` across all secondary screens verified with **0 `:app` warnings** and `#32`/`#42` review. |
| AC-13 | passed | `/usr/bin/python3` (`3.12.3`) `verify_v260_opaque_e2e.py --self-test` **25/25 PASS (17.514s)**, `--mode=static` **23/23 PASS**, `package_android_release.py --self-test` **4/4 PASS (0.013s)**, `MiniAppWebMcpSurfaceTest` + `MiniAppWebMcpSecurityContractTest` + `AndroidVersionTest` + `E2eV260Tier1..4` + `E2eTier5AdversarialHardeningTest` all PASS under JDK `17.0.21.1`. |
| AC-14 | passed | All version files aligned to `2.8.0`/`20800`; Rust `cargo test --workspace` **444/444** (0 warnings in `mahayana_android_host`); 16KB `build_rust_android.sh` PASS (`arm64-v8a` 9.7M, `x86_64` 9.1M, host 9.0M, `PT_LOAD 0x4000`); `:mika-core:test` **3920 passed, 0 failed, 2 skipped** + `:mika-core:knowledgeIndex` PASS; `:mika-agent:testDebugUnitTest` **2900/2900**; `:app:testDebugUnitTest` **389/389** (0 warnings); `:app:compileDebugAndroidTestKotlin` PASS; `:app:assembleDebug` (`166M`), sequential R8 `:app:assembleRelease` (`102M`, 0 warnings) & `:app:assembleGithubRelease` (`102M`, 0 warnings); `package_android_release.py` negative (`v2.7.0` exit 1, no dir) & positive (`v2.8.0`/`20800`: `githubRelease` 101.78 MiB, `release` 101.76 MiB, `debug` 165.95 MiB, v3/v2 `apksigner verify`) PASS; `verify_v260_opaque_e2e.py --mode=apk` **12/12 PASS**. |
| AC-15 | passed | Mandatory `AGENTS.md` cleanup verified (`jps -l` empty, `7.1 GiB` available RAM, 5 Mika runtime assets intact, zero untracked `.so`/keystores/`dist`/`release-signing`); commits `2f3e6cc` & `5d8fa52` pushed to `main`; `miniapp-contract-ci.yml` (`47801786636`) & `ci.yml` (`47801786672`) green; tag `v2.8.0` pushed; `release.yml` (`47804357112`, 25m02s) green with all 5 official signed assets live on [`https://github.com/fabushiandroid/fabushi-android/releases/tag/v2.8.0`](https://github.com/fabushiandroid/fabushi-android/releases/tag/v2.8.0). |

Allowed final statuses: `passed`, `blocked`, `not-applicable`.
