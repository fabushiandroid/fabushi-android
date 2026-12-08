#!/usr/bin/env bash
set -euo pipefail

# Fabushi Android v3.0.0 — Repeatable Desktop Single-Kernel Vendor Sync Script
#
# Syncs the canonical 10-crate Desktop Rust client closure from `bhrumom/gpui-fabushi`
# (pinned to v2.27.0 @ 4af5cec6) into `mobile/android/rust/gpui_telegram_vendor/` and
# applies the exact, idempotent 4-point Android NDK cross-compilation patch:
#   (a) Feature-gate `fabushi_remote_engine` off in `gpui_telegram_client` (removing
#       desktop-only `xcap`/`enigo` CUA deps while keeping ALL HTTP computer endpoints
#       and `try_claim_local_command_execution` At-Most-Once dedupe unconditional),
#       and strip server-only dev-deps (`axum`/`atproto_pds`/`bsky_*`) + `tantivy`.
#   (b) Use Android-safe `rustls-tls-webpki-roots` (configured in workspace `Cargo.toml`,
#       no `rustls-tls-native-roots` or `system-proxy`).
#   (c) Replace default `rustls = "0.23"` in `inherited/node-agent-coordinator/Cargo.toml`
#       with `default-features = false, features = ["ring", "std", "tls12"]` to eliminate
#       `aws-lc-sys` from the Android NDK dependency closure.
#   (d) Tune `gpui_telegram_client/src/client.rs` Tokio runtime to 2 worker threads on
#       `#[cfg(target_os = "android")]` (paired with lean `tokio` workspace features).
#
# Usage:
#   bash scripts/sync_desktop_kernel.sh [DESKTOP_REPO_PATH] [--allow-any-commit]

PINNED_SHORT_SHA="4af5cec6"
PINNED_VERSION="2.27.0"
UPSTREAM_REPO="bhrumom/gpui-fabushi"

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VENDOR_DIR="${REPO_ROOT}/mobile/android/rust/gpui_telegram_vendor"

SOURCE_DIR="/tmp/gpui-fabushi"
ALLOW_ANY_COMMIT="0"

for arg in "$@"; do
  case "$arg" in
    --allow-any-commit)
      ALLOW_ANY_COMMIT="1"
      ;;
    --source=*)
      SOURCE_DIR="${arg#*=}"
      ;;
    -h|--help)
      echo "Usage: bash scripts/sync_desktop_kernel.sh [DESKTOP_REPO_PATH] [--allow-any-commit]"
      exit 0
      ;;
    *)
      SOURCE_DIR="$arg"
      ;;
  esac
done

if [[ ! -d "${SOURCE_DIR}" || ! -f "${SOURCE_DIR}/Cargo.toml" ]]; then
  echo "ERROR: Desktop repository checkout not found at '${SOURCE_DIR}' (missing Cargo.toml)." >&2
  exit 1
fi

ACTUAL_FULL_SHA="$(git -C "${SOURCE_DIR}" rev-parse HEAD 2>/dev/null || echo "unknown")"
ACTUAL_SHORT_SHA="$(git -C "${SOURCE_DIR}" rev-parse --short=10 HEAD 2>/dev/null || echo "unknown")"
if [[ "${ALLOW_ANY_COMMIT}" != "1" && "${ACTUAL_FULL_SHA}" != "${PINNED_SHORT_SHA}"* ]]; then
  echo "ERROR: Expected ${UPSTREAM_REPO} commit prefix '${PINNED_SHORT_SHA}', found '${ACTUAL_FULL_SHA}'." >&2
  echo "Pass --allow-any-commit to override intentionally." >&2
  exit 1
fi

CRATES_TO_SYNC=(
  "crates/gpui_telegram_client"
  "crates/gpui_telegram_proto"
  "crates/gpui_telegram_core"
  "crates/gpui_telegram_community"
  "crates/gpui_telegram_media"
  "crates/atproto_core"
  "crates/opencode_core"
  "crates/fabushi_subscription"
  "inherited/mahayana-messaging"
  "inherited/node-agent-coordinator"
)

for rel in "${CRATES_TO_SYNC[@]}"; do
  if [[ ! -f "${SOURCE_DIR}/${rel}/Cargo.toml" ]]; then
    echo "ERROR: Missing expected crate in source checkout: ${SOURCE_DIR}/${rel}/Cargo.toml" >&2
    exit 1
  fi
done

echo "==> Syncing 10-crate Desktop kernel closure from ${SOURCE_DIR} (${UPSTREAM_REPO}@${ACTUAL_SHORT_SHA})..."

# Clean out stale vendor directories (including deleted magpie_gateway and old fabushi_miniapp)
rm -rf "${VENDOR_DIR}/crates" "${VENDOR_DIR}/inherited"
mkdir -p "${VENDOR_DIR}/crates" "${VENDOR_DIR}/inherited"

for rel in "${CRATES_TO_SYNC[@]}"; do
  dest="${VENDOR_DIR}/${rel}"
  mkdir -p "$(dirname "${dest}")"
  cp -R "${SOURCE_DIR}/${rel}" "${dest}"
  # Strip build artifacts / nested git metadata if present
  rm -rf "${dest}/target" "${dest}/.git"
  echo "    [SYNCED] ${rel}"
done

echo "==> Applying idempotent Android NDK compatibility patches..."
python3 - "${VENDOR_DIR}" <<'PY'
import pathlib
import re
import sys

vendor = pathlib.Path(sys.argv[1])


def patch_file(path: pathlib.Path, fn) -> None:
    orig = path.read_text(encoding="utf-8")
    updated = fn(orig)
    if updated != orig:
        path.write_text(updated, encoding="utf-8")
        print(f"    [PATCHED] {path.relative_to(vendor)}")
    else:
        print(f"    [UNCHANGED] {path.relative_to(vendor)}")


# ---------------------------------------------------------------------------
# Patch (a.1): crates/gpui_telegram_client/Cargo.toml
# - Add `[features]` with `default = []` and `local-remote-engine = []`
# - Remove unconditional `fabushi_remote_engine = { workspace = true }`
# - Remove server-only dev-dependencies (`axum`, `atproto_pds`, `atproto_relay`, `bsky_*`)
# ---------------------------------------------------------------------------
def patch_client_cargo(text: str) -> str:
    if "[features]" not in text:
        anchor = "[dependencies]\n"
        assert anchor in text, "gpui_telegram_client/Cargo.toml missing [dependencies]"
        features_block = (
            "[features]\n"
            "default = []\n"
            "local-remote-engine = []\n\n"
            "[dependencies]\n"
        )
        text = text.replace(anchor, features_block, 1)

    lines = text.splitlines(keepends=True)
    drop_prefixes = (
        "fabushi_remote_engine =",
        "axum =",
        "atproto_pds =",
        "atproto_relay =",
        "bsky_appview =",
        "bsky_feedgen =",
        "bsky_ozone =",
    )
    filtered = [l for l in lines if not l.lstrip().startswith(drop_prefixes)]
    return "".join(filtered)


patch_file(vendor / "crates/gpui_telegram_client/Cargo.toml", patch_client_cargo)


# ---------------------------------------------------------------------------
# Patch (a.2): crates/gpui_telegram_community/Cargo.toml
# - Remove optional `tantivy` workspace dep & `search`/`storage` features referencing `dep:tantivy`
# ---------------------------------------------------------------------------
def patch_community_cargo(text: str) -> str:
    lines = text.splitlines(keepends=True)
    drop_prefixes = (
        'search = ["dep:tantivy"',
        'storage = ["sqlite", "search"]',
        "tantivy =",
    )
    filtered = [l for l in lines if not l.lstrip().startswith(drop_prefixes)]
    return "".join(filtered)


patch_file(vendor / "crates/gpui_telegram_community/Cargo.toml", patch_community_cargo)


# ---------------------------------------------------------------------------
# Patch (a.3): crates/gpui_telegram_client/src/net/mod.rs
# - Gate `shared_remote_engine, LocalRemoteEngine` behind `#[cfg(feature = "local-remote-engine")]`
# - Re-export `try_claim_local_command_execution` and `InFlightCommandGuard` unconditionally
# ---------------------------------------------------------------------------
def patch_net_mod(text: str) -> str:
    old = """pub use api_computers::{
    detect_local_host_info, detect_local_hostname, detect_real_lan_ips, execute_local_computer_op,
    shared_remote_engine, LocalRemoteEngine,
};"""
    new = """pub use api_computers::{
    detect_local_host_info, detect_local_hostname, detect_real_lan_ips, execute_local_computer_op,
    try_claim_local_command_execution, InFlightCommandGuard,
};
#[cfg(feature = "local-remote-engine")]
pub use api_computers::{shared_remote_engine, LocalRemoteEngine};"""
    if new in text:
        return text
    assert old in text, "gpui_telegram_client/src/net/mod.rs anchor not found"
    return text.replace(old, new, 1)


patch_file(vendor / "crates/gpui_telegram_client/src/net/mod.rs", patch_net_mod)


# ---------------------------------------------------------------------------
# Patch (a.4): crates/gpui_telegram_client/src/net/api_computers.rs
# - Gate `fabushi_remote_engine` imports, `LocalRemoteEngine`, `shared_remote_engine`,
#   desktop display query, `apply_cua_engine_error`, `execute_local_computer_op*`, and
#   desktop-engine tests behind `#[cfg(feature = "local-remote-engine")]`.
# - Keep `try_claim_local_command_execution`, `InFlightCommandGuard`, `detect_local_host_info`,
#   and ALL `impl HttpClient` computer endpoints UNCONDITIONAL.
# - Provide clean fail-closed stubs for `execute_local_computer_op*` when feature is off.
# ---------------------------------------------------------------------------
def patch_api_computers(text: str) -> str:
    if 'LOCAL_REMOTE_ENGINE_DISABLED' in text:
        return text

    # 1. Gate `use fabushi_remote_engine::...` import block (lines 4..23)
    import_start = "use fabushi_remote_engine::accessibility::AccessibilityEngine;"
    import_end = "use fabushi_remote_engine::verify_state::VerifyStateRequest;"
    assert import_start in text and import_end in text, "api_computers.rs fabushi_remote_engine imports not found"
    s_idx = text.index(import_start)
    e_idx = text.index(import_end) + len(import_end)
    block = text[s_idx:e_idx]
    gated_imports = []
    # Gate each top-level `use fabushi_remote_engine...;` statement cleanly
    for stmt in re.findall(r"use fabushi_remote_engine::[\s\S]*?;", block):
        gated_imports.append('#[cfg(feature = "local-remote-engine")]\n' + stmt)
    text = text[:s_idx] + "\n".join(gated_imports) + text[e_idx:]

    # 1b. Gate MAX_FILE_OFFSET_BYTES (references MAX_TRANSFER_BYTES from fabushi_remote_engine)
    max_off_anchor = "const MAX_FILE_OFFSET_BYTES: u64 = MAX_TRANSFER_BYTES;"
    assert max_off_anchor in text, "MAX_FILE_OFFSET_BYTES anchor not found"
    text = text.replace(max_off_anchor, '#[cfg(feature = "local-remote-engine")]\n' + max_off_anchor, 1)

    # 2. Gate `resolve_transfers_state_dir`, `LocalRemoteEngine`, `impl LocalRemoteEngine`, `shared_remote_engine`
    res_anchor = "fn resolve_transfers_state_dir() -> PathBuf {"
    assert res_anchor in text, "resolve_transfers_state_dir anchor not found"
    text = text.replace(res_anchor, '#[cfg(feature = "local-remote-engine")]\n' + res_anchor, 1)

    lre_anchor = "pub struct LocalRemoteEngine {"
    assert lre_anchor in text, "LocalRemoteEngine anchor not found"
    text = text.replace(lre_anchor, '#[cfg(feature = "local-remote-engine")]\n' + lre_anchor, 1)

    impl_lre_anchor = "impl LocalRemoteEngine {"
    assert impl_lre_anchor in text, "impl LocalRemoteEngine anchor not found"
    text = text.replace(impl_lre_anchor, '#[cfg(feature = "local-remote-engine")]\n' + impl_lre_anchor, 1)

    sre_anchor = "pub fn shared_remote_engine() -> &'static LocalRemoteEngine {"
    assert sre_anchor in text, "shared_remote_engine anchor not found"
    text = text.replace(sre_anchor, '#[cfg(feature = "local-remote-engine")]\n' + sre_anchor, 1)

    # 3. Gate `detect_real_primary_display_resolution` + add non-local-remote-engine fallback
    disp_anchor = "fn detect_real_primary_display_resolution() -> String {"
    assert disp_anchor in text, "detect_real_primary_display_resolution anchor not found"
    disp_stub = (
        '#[cfg(not(feature = "local-remote-engine"))]\n'
        "fn detect_real_primary_display_resolution() -> String {\n"
        '    "unknown".to_string()\n'
        "}\n\n"
        '#[cfg(feature = "local-remote-engine")]\n'
        + disp_anchor
    )
    text = text.replace(disp_anchor, disp_stub, 1)

    # 4. Gate `apply_cua_engine_error`
    err_anchor = "fn apply_cua_engine_error(result: &mut RemoteComputerCommandResult, err: RemoteEngineError) {"
    assert err_anchor in text, "apply_cua_engine_error anchor not found"
    text = text.replace(err_anchor, '#[cfg(feature = "local-remote-engine")]\n' + err_anchor, 1)

    # 5. Gate `execute_approved_local_computer_command_once`, `execute_local_computer_op_with_ai_lease`,
    #    and `execute_local_computer_op`, providing fail-closed stubs when feature is disabled.
    exec_once_anchor = "pub async fn execute_approved_local_computer_command_once("
    assert exec_once_anchor in text, "execute_approved_local_computer_command_once anchor not found"
    stubs = '''#[cfg(not(feature = "local-remote-engine"))]
pub async fn execute_approved_local_computer_command_once(
    cmd: &PendingComputerCommandDto,
) -> Option<RemoteComputerCommandResult> {
    if cmd.requires_user_approval && !cmd.approved {
        return None;
    }
    let _guard = try_claim_local_command_execution(&cmd.command_id)?;
    Some(execute_local_computer_op(&cmd.node_id, &cmd.command_id, &cmd.operation).await)
}

#[cfg(not(feature = "local-remote-engine"))]
pub async fn execute_local_computer_op_with_ai_lease(
    node_id: &str,
    command_id: &str,
    _caller_label: &str,
    op: &RemoteComputerOp,
) -> RemoteComputerCommandResult {
    execute_local_computer_op(node_id, command_id, op).await
}

#[cfg(not(feature = "local-remote-engine"))]
pub async fn execute_local_computer_op(
    node_id: &str,
    command_id: &str,
    _op: &RemoteComputerOp,
) -> RemoteComputerCommandResult {
    RemoteComputerCommandResult {
        command_id: command_id.to_string(),
        node_id: node_id.to_string(),
        ok: false,
        exit_code: -1,
        stdout: String::new(),
        stderr: "LOCAL_REMOTE_ENGINE_DISABLED: Execute via Android :phone-control".to_string(),
        entries: Vec::new(),
        frame_data_url: None,
        executed_by: format!("local-host:{}", detect_local_hostname()),
        duration_ms: 0,
    }
}

#[cfg(feature = "local-remote-engine")]
'''
    text = text.replace(exec_once_anchor, stubs + exec_once_anchor, 1)

    ai_lease_anchor = "pub async fn execute_local_computer_op_with_ai_lease("
    # Replace the SECOND occurrence (the original desktop impl, after our stub)
    parts = text.split(ai_lease_anchor)
    assert len(parts) == 3, f"Expected 2 occurrences of execute_local_computer_op_with_ai_lease, got {len(parts)-1}"
    text = (
        parts[0]
        + ai_lease_anchor
        + parts[1]
        + '#[cfg(feature = "local-remote-engine")]\n'
        + ai_lease_anchor
        + parts[2]
    )

    exec_op_anchor = "pub async fn execute_local_computer_op("
    parts = text.split(exec_op_anchor)
    assert len(parts) == 3, f"Expected 2 occurrences of execute_local_computer_op, got {len(parts)-1}"
    text = (
        parts[0]
        + exec_op_anchor
        + parts[1]
        + '#[cfg(feature = "local-remote-engine")]\n'
        + exec_op_anchor
        + parts[2]
    )

    # 5b. Gate the 3 HttpClient convenience wrappers taking fabushi_remote_engine request structs
    for fn_sig in (
        "    pub async fn get_computer_window_state(",
        "    pub async fn execute_targeted_computer_action(",
        "    pub async fn verify_computer_state(",
    ):
        assert fn_sig in text, f"HttpClient wrapper anchor not found: {fn_sig}"
        text = text.replace(fn_sig, '    #[cfg(feature = "local-remote-engine")]\n' + fn_sig, 1)

    # 6. Gate desktop-engine unit tests module
    test_anchor = "#[cfg(test)]\nmod tests {"
    assert test_anchor in text, "api_computers.rs #[cfg(test)] mod tests not found"
    text = text.replace(test_anchor, '#[cfg(all(test, feature = "local-remote-engine"))]\nmod tests {', 1)

    return text


patch_file(vendor / "crates/gpui_telegram_client/src/net/api_computers.rs", patch_api_computers)


# ---------------------------------------------------------------------------
# Patch (c): inherited/node-agent-coordinator/Cargo.toml
# - Replace default `rustls = "0.23"` (pulls aws-lc-sys) with ring-only rustls
# ---------------------------------------------------------------------------
def patch_node_coord_cargo(text: str) -> str:
    old = 'rustls = "0.23"'
    new = 'rustls = { version = "0.23", default-features = false, features = ["ring", "std", "tls12"] }'
    if new in text:
        return text
    assert old in text, "node-agent-coordinator/Cargo.toml rustls = \"0.23\" not found"
    return text.replace(old, new, 1)


patch_file(vendor / "inherited/node-agent-coordinator/Cargo.toml", patch_node_coord_cargo)


# ---------------------------------------------------------------------------
# Patch (d): crates/gpui_telegram_client/src/client.rs
# - Tune shared Tokio runtime to 2 worker threads on Android (`#[cfg(target_os = "android")]`)
# ---------------------------------------------------------------------------
def patch_client_runtime(text: str) -> str:
    old = ".worker_threads(4)"
    new = '.worker_threads(if cfg!(target_os = "android") { 2 } else { 4 })'
    if new in text:
        return text
    assert old in text, "gpui_telegram_client/src/client.rs .worker_threads(4) anchor not found"
    return text.replace(old, new, 1)


patch_file(vendor / "crates/gpui_telegram_client/src/client.rs", patch_client_runtime)
PY

cat > "${VENDOR_DIR}/UPSTREAM_COMMIT.txt" <<EOF
repository=${UPSTREAM_REPO}
version=${PINNED_VERSION}
commit=${ACTUAL_FULL_SHA}
short_commit=${ACTUAL_SHORT_SHA}
synced_by=scripts/sync_desktop_kernel.sh
crates=gpui_telegram_client,gpui_telegram_proto,gpui_telegram_core,gpui_telegram_community,gpui_telegram_media,atproto_core,opencode_core,fabushi_subscription,fabushi-messaging-core,mahayana-node-agent-coordinator
patches=local-remote-engine-off,rustls-tls-webpki-roots,node-agent-coordinator-ring-no-aws-lc,android-2-thread-tokio
EOF

cat > "${VENDOR_DIR}/UPSTREAM_PROVENANCE.md" <<EOF
# Upstream \`gpui-fabushi\` Canonical Single-Kernel Provenance

- **Canonical Upstream Repository**: \`${UPSTREAM_REPO}\`
- **Desktop Release & Commit**: \`v${PINNED_VERSION}\` @ \`${ACTUAL_SHORT_SHA}\` (\`${ACTUAL_FULL_SHA}\`)
- **Sync Command**: \`bash scripts/sync_desktop_kernel.sh /tmp/gpui-fabushi\`
- **Active Spec Reference**: \`docs/specs/v3-0-0-single-kernel-unification-and-mobile-overhaul.md\` (R1 & R2)

## Included 10-Crate Single-Kernel Closure (\`mobile/android/rust/gpui_telegram_vendor/\`)

1. \`crates/gpui_telegram_client\` — Canonical HTTP/Split-Key V2 Auth/WS (\`WsTransport\`/\`WsChannel\`)/PTS \`ClientSyncCoordinator\`/SQLite \`LocalStore\`/\`SessionPersistenceBridge\`/E2EE/Vault/Bots/Workflows/Cron/Computers/Billing/Marketplace client kernel (\`default-features = false\`, \`local-remote-engine\` OFF).
2. \`crates/gpui_telegram_proto\` — Canonical Telegram/Fabushi wire DTOs, \`computer_contracts\`, \`remote_control_contracts\`, \`sync/events\`, \`ws/frames\`, \`user_vault\`, \`e2ee\`, \`miniapp_contracts\`.
3. \`crates/gpui_telegram_core\` — Canonical core IDs, errors, action bus, crypto primitives.
4. \`crates/gpui_telegram_community\` — Community domain & SQLite cache (\`sqlite\` feature only; \`tantivy\` excluded).
5. \`crates/gpui_telegram_media\` — Media/image decoding helpers.
6. \`crates/atproto_core\` — ATProto core primitives.
7. \`crates/opencode_core\` — \`#![forbid(unsafe_code)]\` resilience primitives (\`Attempt\`/\`Ticket\`, \`QueueMachine\`, \`LineReveal\`, \`TurnTpsCalculator\`, \`WireError\`, \`DraftJournal\`).
8. \`crates/fabushi_subscription\` — \`#![forbid(unsafe_code)]\` subscription catalog, allowance math, budgets, scoped API keys.
9. \`inherited/mahayana-messaging\` (\`fabushi-messaging-core\`) — Platform-neutral messaging domain.
10. \`inherited/node-agent-coordinator\` (\`mahayana-node-agent-coordinator\`) — Node/tailnet coordinator (patched to ring-only \`rustls\`, zero \`aws-lc-sys\`).

## Android NDK Compatibility Patches (Applied Deterministically by \`scripts/sync_desktop_kernel.sh\`)

1. **Feature-gate \`fabushi_remote_engine\` off**: Removes desktop-only \`xcap\`/\`enigo\` CUA dependencies while preserving ALL HTTP computer endpoints and \`try_claim_local_command_execution\` At-Most-Once dedupe.
2. **Android-safe TLS root store**: Workspace configures \`reqwest\` and \`tokio-tungstenite\` with \`rustls-tls-webpki-roots\` (no \`rustls-tls-native-roots\` or \`system-proxy\`).
3. **Eliminate \`aws-lc-sys\`**: \`inherited/node-agent-coordinator/Cargo.toml\` pins \`rustls\` to \`default-features = false, features = ["ring", "std", "tls12"]\`.
4. **Lean \`tokio\` & 2-thread Android runtime**: Workspace uses \`["rt-multi-thread", "net", "time", "sync", "macros", "io-util"]\` and \`client.rs\` tunes \`shared_client_runtime()\` to 2 worker threads on \`target_os = "android"\`.
EOF

echo "==> Done! Provenance written to ${VENDOR_DIR}/UPSTREAM_COMMIT.txt"
