# Upstream `gpui-fabushi` Canonical Single-Kernel & Plugin Kernel Provenance

- **Canonical Upstream Repository**: `bhrumom/gpui-fabushi`
- **Desktop Release & Commit**: `v2.60.2` @ `938bb75bf9` (`938bb75bf95d55db3c8004525860fa385fdc46da`)
- **Sync Command**: `bash scripts/sync_desktop_kernel.sh /home/antigravity/ref/gpui-fabushi`
- **Active Spec Reference**: `docs/specs/v3-1-0-desktop-v2-60-2-plugin-system-and-full-parity.md` (R1 & R2)

## Included 15-Crate Single-Kernel + Plugin Closure (`mobile/android/rust/gpui_telegram_vendor/`)

1. `crates/gpui_telegram_client` — Canonical HTTP/Split-Key V2 Auth/WS/PTS/SQLite (`pending_local_bot_archives` + WAL checkpoint)/E2EE/Vault/Bots/MiniApps/FappApps/Scenes/Moments/Shop/Moderation/Workflows/Computers/Billing/Marketplace client kernel (`default-features = false`, `local-remote-engine` OFF).
2. `crates/gpui_telegram_proto` — Canonical wire DTOs incl. `fabushi.app/v1` interactive 3D/game/tour contracts, ES256 entitlements, moderation, scenes, shop, computer/remote contracts.
3. `crates/gpui_telegram_core` — Canonical core IDs, errors, action bus, crypto primitives.
4. `crates/gpui_telegram_community` — Community domain & SQLite cache (`sqlite` only; `tantivy` excluded).
5. `crates/gpui_telegram_media` — Media/image decoding helpers.
6. `crates/atproto_core` — ATProto core primitives.
7. `crates/opencode_core` — `#![forbid(unsafe_code)]` resilience primitives.
8. `crates/fabushi_subscription` — `#![forbid(unsafe_code)]` subscription math, ES256 `miniapp_entitlement`, AI moderation models.
9. `crates/fabushi_harness` — Canonical Desktop plugin & scene runtime kernel (`FabushiMobileAppCore`, `FabushiAppInstaller`, `archive_ingest` `.zip`/`.tar.gz`/`.fapp`, `HostBridgeDispatcher` + `wasmi` + `net.udp*`, `FabushiEntitlementStore`, `InstalledAppSourceGuard`, `LocalSceneRuntimeServer` + offline Three.js r180 + Auto-Tour bridge, `FABUSHI_WEBMCP_BRIDGE_JS` v3, `BotActivityStore` + two-level activity topics, `FabushiSkillsManager`).
10. `crates/fabushi_miniapp` — Pure-Rust flagship `全球法布施 / 禅房` (`com.fabushi.global-dharma` v1.6.5) deterministic signed `.fapp` builder with v2.60.2 sleep-resilient RPC recovery & 250-country GeoIP.
11. `crates/browser-policy` — Shared URL/origin/SSRF/local-fs policy.
12. `crates/bot-browser` — Pure-Rust browser policy/host-facts crate (Android keyring gated fail-closed).
13. `crates/fabushi_ui_specs` — Layer-0 pure-Rust UI contracts (`contracts::activity` two-level Assistant Activity formatting).
14. `inherited/mahayana-messaging` (`fabushi-messaging-core`) — Platform-neutral messaging domain.
15. `inherited/node-agent-coordinator` (`mahayana-node-agent-coordinator`) — Node/tailnet coordinator (ring-only `rustls`, zero `aws-lc-sys`).
