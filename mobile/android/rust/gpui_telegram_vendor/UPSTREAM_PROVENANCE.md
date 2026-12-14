# Upstream `gpui-fabushi` Canonical Single-Kernel & Plugin Kernel Provenance

- **Canonical Upstream Repository**: `bhrumom/gpui-fabushi`
- **Desktop Release & Commit**: `v2.64.0` @ `0f16b0e117` (`0f16b0e117091419452a99e4231f50364df5fb06`)
- **Sync Command**: `bash scripts/sync_desktop_kernel.sh /home/antigravity/repos/gpui-fabushi`
- **Active Spec Reference**: `docs/specs/v3-2-0-desktop-v2-64-0-swipe-global-dharma-webapp-parity.md` (R1 & R2)

## Included 15-Crate Single-Kernel + Plugin Closure (`mobile/android/rust/gpui_telegram_vendor/`)

1. `crates/gpui_telegram_client` — Canonical HTTP/Split-Key V2 Auth/Passkey rename/Alipay QR/WS/PTS/SQLite/E2EE/Vault/Bots/MiniApps/FappApps (single-RTT & `/stream`)/Scenes/Moments/Proactive/Shop/Moderation/Workflows/Computers/Billing/Marketplace client kernel (`default-features = false`, `local-remote-engine` OFF).
2. `crates/gpui_telegram_proto` — Canonical wire DTOs incl. `fabushi.app/v1` interactive 3D/game/tour contracts, ES256 entitlements, moderation, scenes, moments, proactive butler, shop, computer/remote contracts.
3. `crates/gpui_telegram_core` — Canonical core IDs, errors, action bus, crypto primitives.
4. `crates/gpui_telegram_community` — Community domain & SQLite cache (`sqlite` only; `tantivy` excluded).
5. `crates/gpui_telegram_media` — Media/image decoding helpers.
6. `crates/atproto_core` — ATProto core primitives.
7. `crates/opencode_core` — `#![forbid(unsafe_code)]` resilience primitives.
8. `crates/fabushi_subscription` — `#![forbid(unsafe_code)]` subscription math, ES256 `miniapp_entitlement`, AI moderation models.
9. `crates/fabushi_harness` — Canonical Desktop v2.64.0 plugin & scene runtime kernel (`FabushiMobileAppCore`, `FabushiAppInstaller` with Android web-entry portability, `archive_ingest`, `HostBridgeDispatcher` + `wasmi` + zero-copy `net.udp.stagePayload`, `FabushiEntitlementStore`, `LocalSceneRuntimeServer` + complete 32-file offline Three.js r180 + WebGL2 Governor + `hydrate_remote_fapp` + `SceneDiskCache` + L2 `.fprep` cache + dynamic loopback CSP + Auto-Tour bridge, `FABUSHI_WEBMCP_BRIDGE_JS` v3, `BotActivityStore` + self-healing `activity_recovery`, `proactive`, `world_engine`).
10. `crates/fabushi_miniapp` — Pure-Rust flagship `全球法布施 / 禅房` (`com.fabushi.global-dharma` v1.6.7) deterministic signed `.fapp` builder with v2.61.2 boot-freeze `sutrasDesc` fix, zero-copy UDP staging, 2D globe perf & 5s boot timeouts.
11. `crates/browser-policy` — Shared URL/origin/SSRF/local-fs policy.
12. `crates/bot-browser` — Pure-Rust browser policy/host-facts crate (Android keyring gated fail-closed).
13. `crates/fabushi_ui_specs` — Layer-0 pure-Rust UI contracts (`contracts::activity` two-level Assistant Activity formatting).
14. `inherited/mahayana-messaging` (`fabushi-messaging-core`) — Platform-neutral messaging domain.
15. `inherited/node-agent-coordinator` (`mahayana-node-agent-coordinator`) — Node/tailnet coordinator (ring-only `rustls`, zero `aws-lc-sys`).
