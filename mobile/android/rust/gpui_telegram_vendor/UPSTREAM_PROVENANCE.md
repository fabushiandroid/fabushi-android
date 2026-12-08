# Upstream `gpui-fabushi` Canonical Single-Kernel Provenance

- **Canonical Upstream Repository**: `bhrumom/gpui-fabushi`
- **Desktop Release & Commit**: `v2.27.0` @ `4af5cec6dd` (`4af5cec6dd1d6f7a090c0a32a8d37da39a8519c4`)
- **Sync Command**: `bash scripts/sync_desktop_kernel.sh /tmp/gpui-fabushi`
- **Active Spec Reference**: `docs/specs/v3-0-0-single-kernel-unification-and-mobile-overhaul.md` (R1 & R2)

## Included 10-Crate Single-Kernel Closure (`mobile/android/rust/gpui_telegram_vendor/`)

1. `crates/gpui_telegram_client` — Canonical HTTP/Split-Key V2 Auth/WS (`WsTransport`/`WsChannel`)/PTS `ClientSyncCoordinator`/SQLite `LocalStore`/`SessionPersistenceBridge`/E2EE/Vault/Bots/Workflows/Cron/Computers/Billing/Marketplace client kernel (`default-features = false`, `local-remote-engine` OFF).
2. `crates/gpui_telegram_proto` — Canonical Telegram/Fabushi wire DTOs, `computer_contracts`, `remote_control_contracts`, `sync/events`, `ws/frames`, `user_vault`, `e2ee`, `miniapp_contracts`.
3. `crates/gpui_telegram_core` — Canonical core IDs, errors, action bus, crypto primitives.
4. `crates/gpui_telegram_community` — Community domain & SQLite cache (`sqlite` feature only; `tantivy` excluded).
5. `crates/gpui_telegram_media` — Media/image decoding helpers.
6. `crates/atproto_core` — ATProto core primitives.
7. `crates/opencode_core` — `#![forbid(unsafe_code)]` resilience primitives (`Attempt`/`Ticket`, `QueueMachine`, `LineReveal`, `TurnTpsCalculator`, `WireError`, `DraftJournal`).
8. `crates/fabushi_subscription` — `#![forbid(unsafe_code)]` subscription catalog, allowance math, budgets, scoped API keys.
9. `inherited/mahayana-messaging` (`fabushi-messaging-core`) — Platform-neutral messaging domain.
10. `inherited/node-agent-coordinator` (`mahayana-node-agent-coordinator`) — Node/tailnet coordinator (patched to ring-only `rustls`, zero `aws-lc-sys`).

## Android NDK Compatibility Patches (Applied Deterministically by `scripts/sync_desktop_kernel.sh`)

1. **Feature-gate `fabushi_remote_engine` off**: Removes desktop-only `xcap`/`enigo` CUA dependencies while preserving ALL HTTP computer endpoints and `try_claim_local_command_execution` At-Most-Once dedupe.
2. **Android-safe TLS root store**: Workspace configures `reqwest` and `tokio-tungstenite` with `rustls-tls-webpki-roots` (no `rustls-tls-native-roots` or `system-proxy`).
3. **Eliminate `aws-lc-sys`**: `inherited/node-agent-coordinator/Cargo.toml` pins `rustls` to `default-features = false, features = ["ring", "std", "tls12"]`.
4. **Lean `tokio` & 2-thread Android runtime**: Workspace uses `["rt-multi-thread", "net", "time", "sync", "macros", "io-util"]` and `client.rs` tunes `shared_client_runtime()` to 2 worker threads on `target_os = "android"`.
