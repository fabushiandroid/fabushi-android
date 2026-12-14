#!/usr/bin/env bash
set -euo pipefail

# Fabushi Android v3.2.0 — Repeatable Desktop Single-Kernel + Plugin Kernel Vendor Sync Script
#
# Syncs the canonical 15-crate Desktop Rust single-kernel + plugin closure from
# `bhrumom/gpui-fabushi` (pinned to v2.64.0 @ 0f16b0e1) into
# `mobile/android/rust/gpui_telegram_vendor/` and applies deterministic, idempotent
# Android NDK cross-compilation patches:
#   (a) Feature-gate `fabushi_remote_engine` off in `gpui_telegram_client` (removing
#       desktop-only `xcap`/`enigo` CUA deps while keeping ALL HTTP computer endpoints
#       and `try_claim_local_command_execution` At-Most-Once dedupe unconditional),
#       gate `shared_remote_engine()` in `net/tailnet.rs`, and strip server-only
#       dev-deps (`axum`/`atproto_pds`/`bsky_*`) + `tantivy`.
#   (b) Use Android-safe `rustls-tls-webpki-roots` (configured in workspace `Cargo.toml`,
#       no `rustls-tls-native-roots` or `system-proxy`).
#   (c) Replace default `rustls = "0.23"` in `inherited/node-agent-coordinator/Cargo.toml`
#       with `default-features = false, features = ["ring", "std", "tls12"]` to eliminate
#       `aws-lc-sys` from the Android NDK dependency closure.
#   (d) Tune `gpui_telegram_client/src/client.rs` Tokio runtime to 2 worker threads on
#       `#[cfg(target_os = "android")]`.
#   (e) Gate desktop-only `keyring::Entry` calls in `fabushi_harness` and `bot-browser`
#       so `target_os = "android"` compiles cleanly and fails closed with KeyringUnavailable.
#   (f) Strip optional `server` feature binaries/deps from `fabushi_miniapp/Cargo.toml`
#       while preserving full `default = ["fapp"]` Global Dharma v1.6.7 flagship builder.
#   (g) Allow pure web-entry `.fapp` packages (`entry.web_index` present + Desktop/Web
#       platform) to install on `AppPlatform::Android` while keeping capability negotiation,
#       signature, SHA-256, and `min_host_api` strictly fail-closed.
#   (h) Support dynamic host `extra_connect_origins` in `LocalSceneRuntimeServer` loopback
#       CSP `connect-src` / `img-src` for custom self-hosted Fabushi servers.
#
# Usage:
#   bash scripts/sync_desktop_kernel.sh [DESKTOP_REPO_PATH] [--allow-any-commit]

PINNED_SHORT_SHA="0f16b0e1"
PINNED_VERSION="2.64.0"
UPSTREAM_REPO="bhrumom/gpui-fabushi"

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VENDOR_DIR="${REPO_ROOT}/mobile/android/rust/gpui_telegram_vendor"

SOURCE_DIR="/home/antigravity/ref/gpui-fabushi"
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
  "crates/fabushi_harness"
  "crates/fabushi_miniapp"
  "crates/browser-policy"
  "crates/bot-browser"
  "crates/fabushi_ui_specs"
  "inherited/mahayana-messaging"
  "inherited/node-agent-coordinator"
)

for rel in "${CRATES_TO_SYNC[@]}"; do
  if [[ ! -f "${SOURCE_DIR}/${rel}/Cargo.toml" ]]; then
    echo "ERROR: Missing expected crate in source checkout: ${SOURCE_DIR}/${rel}/Cargo.toml" >&2
    exit 1
  fi
done

echo "==> Syncing 15-crate Desktop single-kernel + plugin closure from ${SOURCE_DIR} (${UPSTREAM_REPO}@${ACTUAL_SHORT_SHA})..."

rm -rf "${VENDOR_DIR}/crates" "${VENDOR_DIR}/inherited"
mkdir -p "${VENDOR_DIR}/crates" "${VENDOR_DIR}/inherited"

for rel in "${CRATES_TO_SYNC[@]}"; do
  dest="${VENDOR_DIR}/${rel}"
  mkdir -p "$(dirname "${dest}")"
  cp -R "${SOURCE_DIR}/${rel}" "${dest}"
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
# ---------------------------------------------------------------------------
def patch_net_mod(text: str) -> str:
    old = """pub use api_computers::{
    detect_local_host_info, detect_local_hostname, detect_real_lan_ips,
    execute_desktop_local_ai_op, execute_desktop_local_cli_op, execute_local_computer_op,
    shared_remote_engine, LocalOpOrigin, LocalRemoteEngine,
};"""
    new = """pub use api_computers::{
    detect_local_host_info, detect_local_hostname, detect_real_lan_ips,
    execute_desktop_local_ai_op, execute_desktop_local_cli_op, execute_local_computer_op,
    try_claim_local_command_execution, InFlightCommandGuard, LocalOpOrigin,
};
#[cfg(feature = "local-remote-engine")]
pub use api_computers::{shared_remote_engine, LocalRemoteEngine};"""
    if new in text:
        return text
    assert old in text, "gpui_telegram_client/src/net/mod.rs anchor not found"
    return text.replace(old, new, 1)


patch_file(vendor / "crates/gpui_telegram_client/src/net/mod.rs", patch_net_mod)


# ---------------------------------------------------------------------------
# Patch (a.4): crates/gpui_telegram_client/src/net/tailnet.rs
# - Gate desktop `shared_remote_engine()` kill-switch check behind `local-remote-engine`
# ---------------------------------------------------------------------------
def patch_tailnet(text: str) -> str:
    marker = '#[cfg(feature = "local-remote-engine")]\n        {\n            let remote_engine = crate::net::api_computers::shared_remote_engine();'
    if marker in text:
        return text
    start_anchor = "        let remote_engine = crate::net::api_computers::shared_remote_engine();\n"
    end_anchor = "        let command_id = format!(\"p2p:{}\", Uuid::new_v4());\n"
    assert start_anchor in text and end_anchor in text, "tailnet.rs shared_remote_engine block not found"
    s_idx = text.index(start_anchor)
    e_idx = text.index(end_anchor, s_idx)
    block = text[s_idx:e_idx]
    indented = "\n".join(("    " + line) if line else "" for line in block.splitlines())
    wrapped = (
        '        #[cfg(feature = "local-remote-engine")]\n'
        "        {\n"
        + indented
        + "\n        }\n\n"
    )
    return text[:s_idx] + wrapped + text[e_idx:]


patch_file(vendor / "crates/gpui_telegram_client/src/net/tailnet.rs", patch_tailnet)


# ---------------------------------------------------------------------------
# Patch (a.5): crates/gpui_telegram_client/src/net/api_computers.rs
# ---------------------------------------------------------------------------
def patch_api_computers(text: str) -> str:
    if 'LOCAL_REMOTE_ENGINE_DISABLED' in text:
        return text

    # 1. Gate `use fabushi_remote_engine::...` import block
    import_start = "use fabushi_remote_engine::accessibility::AccessibilityEngine;"
    import_end = "use fabushi_remote_engine::verify_state::VerifyStateRequest;"
    assert import_start in text and import_end in text, "api_computers.rs fabushi_remote_engine imports not found"
    s_idx = text.index(import_start)
    e_idx = text.index(import_end) + len(import_end)
    block = text[s_idx:e_idx]
    gated_imports = []
    for stmt in re.findall(r"use fabushi_remote_engine::[\s\S]*?;", block):
        gated_imports.append('#[cfg(feature = "local-remote-engine")]\n' + stmt)
    text = text[:s_idx] + "\n".join(gated_imports) + text[e_idx:]

    # 1b. Gate MAX_FILE_OFFSET_BYTES
    max_off_anchor = "const MAX_FILE_OFFSET_BYTES: u64 = MAX_TRANSFER_BYTES;"
    assert max_off_anchor in text, "MAX_FILE_OFFSET_BYTES anchor not found"
    text = text.replace(max_off_anchor, '#[cfg(feature = "local-remote-engine")]\n' + max_off_anchor, 1)

    # 2. Gate LocalRemoteEngine & helpers
    for anchor in (
        "fn resolve_transfers_state_dir() -> PathBuf {",
        "pub struct LocalRemoteEngine {",
        "impl LocalRemoteEngine {",
        "pub fn shared_remote_engine() -> &'static LocalRemoteEngine {",
        "fn apply_cua_engine_error(result: &mut RemoteComputerCommandResult, err: RemoteEngineError) {",
        "fn is_interactive_hid_op(op: &RemoteComputerOp) -> bool {",
        "async fn wait_local_ai_cancelled(rx: &mut watch::Receiver<u64>, initial_epoch: u64) {",
        "enum BoundedBlockingOutcome<T> {",
        "async fn run_blocking_cua_op_bounded<T, F>(",
        "struct EphemeralAiLeaseGuard {",
        "impl Drop for EphemeralAiLeaseGuard {",
        "fn acquire_ephemeral_ai_lease(",
        "pub async fn execute_desktop_local_human_takeover_op(",
        "pub async fn execute_desktop_local_human_takeover_input(",
        "pub fn focus_desktop_local_target_window(pid: u32, window_id: u64) -> Result<(), String> {",
        "pub fn hide_desktop_local_cursor_overlay() {",
        "pub fn clear_desktop_local_agent_cursor(session_id: Option<&str>) {",
        "pub fn local_cua_trajectory_revision() -> u64 {",
        "fn op_lease_session_id(op: &RemoteComputerOp) -> Option<&Option<String>> {",
        "fn set_op_lease_session_id(op: &mut RemoteComputerOp, sid: String) {",
        "async fn execute_local_computer_op_with_origin(",
    ):
        assert anchor in text, f"api_computers.rs anchor not found: {anchor}"
        text = text.replace(anchor, '#[cfg(feature = "local-remote-engine")]\n' + anchor, 1)

    # 3. Gate `detect_real_primary_display_resolution` + non-local-remote-engine fallback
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

    # 4. Provide fail-closed stubs when local-remote-engine is OFF and gate originals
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
pub async fn execute_desktop_local_ai_op(
    node_id: &str,
    command_id: &str,
    _caller_label: &str,
    op: &RemoteComputerOp,
) -> RemoteComputerCommandResult {
    execute_local_computer_op(node_id, command_id, op).await
}

#[cfg(not(feature = "local-remote-engine"))]
pub async fn execute_desktop_local_cli_op(
    node_id: &str,
    command_id: &str,
    op: &RemoteComputerOp,
) -> RemoteComputerCommandResult {
    execute_local_computer_op(node_id, command_id, op).await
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

    for fn_anchor in (
        "pub async fn execute_desktop_local_ai_op(",
        "pub async fn execute_desktop_local_cli_op(",
        "pub async fn execute_local_computer_op_with_ai_lease(",
        "pub async fn execute_local_computer_op(",
    ):
        parts = text.split(fn_anchor)
        assert len(parts) == 3, f"Expected 2 occurrences of {fn_anchor}, got {len(parts)-1}"
        text = (
            parts[0]
            + fn_anchor
            + parts[1]
            + '#[cfg(feature = "local-remote-engine")]\n'
            + fn_anchor
            + parts[2]
        )

    # 5. Gate HttpClient convenience wrappers taking fabushi_remote_engine request structs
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
# Patch (c): inherited/node-agent-coordinator/Cargo.toml (ring-only rustls, zero aws-lc-sys)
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
# Patch (d): crates/gpui_telegram_client/src/client.rs (2 worker threads on Android)
# ---------------------------------------------------------------------------
def patch_client_runtime(text: str) -> str:
    old = ".worker_threads(4)"
    new = '.worker_threads(if cfg!(target_os = "android") { 2 } else { 4 })'
    if new in text:
        return text
    assert old in text, "gpui_telegram_client/src/client.rs .worker_threads(4) anchor not found"
    return text.replace(old, new, 1)


patch_file(vendor / "crates/gpui_telegram_client/src/client.rs", patch_client_runtime)


# ---------------------------------------------------------------------------
# Patch (e.0): Strip desktop-only `keyring` dependency from vendored
# `fabushi_harness/Cargo.toml` and `bot-browser/Cargo.toml` (avoids `libdbus-sys`
# on Linux host JVM CI runners as well as Android NDK).
# ---------------------------------------------------------------------------
def strip_keyring_dep(text: str) -> str:
    lines = text.splitlines(keepends=True)
    filtered = [l for l in lines if not l.lstrip().startswith("keyring =")]
    return "".join(filtered)


patch_file(vendor / "crates/fabushi_harness/Cargo.toml", strip_keyring_dep)
patch_file(vendor / "crates/bot-browser/Cargo.toml", strip_keyring_dep)


# ---------------------------------------------------------------------------
# Patch (e.1): crates/fabushi_harness/src/vault.rs (fail-closed keyring stub)
# ---------------------------------------------------------------------------
def patch_harness_vault(text: str) -> str:
    if "desktop OS keyring is unavailable in Android host workspace" in text:
        return text
    old = "impl KeyringBackend for OsKeyringProvider {"
    end_marker = "/// Indicates whether a secret was loaded"
    assert old in text and end_marker in text, "fabushi_harness/src/vault.rs KeyringBackend impl not found"
    s_idx = text.index(old)
    e_idx = text.index(end_marker)
    stub_impl = '''impl KeyringBackend for OsKeyringProvider {
    fn get_secret(
        &self,
        _service: &str,
        _account: &str,
    ) -> Result<Option<Zeroizing<String>>, VaultError> {
        Err(VaultError::KeyringUnavailable(
            "desktop OS keyring is unavailable in Android host workspace".to_string(),
        ))
    }

    fn set_secret(&self, _service: &str, _account: &str, _secret: &str) -> Result<(), VaultError> {
        Err(VaultError::KeyringUnavailable(
            "desktop OS keyring is unavailable in Android host workspace".to_string(),
        ))
    }

    fn delete_secret(&self, _service: &str, _account: &str) -> Result<(), VaultError> {
        Err(VaultError::KeyringUnavailable(
            "desktop OS keyring is unavailable in Android host workspace".to_string(),
        ))
    }
}

'''
    return text[:s_idx] + stub_impl + text[e_idx:]


patch_file(vendor / "crates/fabushi_harness/src/vault.rs", patch_harness_vault)


# ---------------------------------------------------------------------------
# Patch (e.2): crates/bot-browser/src/vault.rs (fail-closed keyring stub)
# ---------------------------------------------------------------------------
def patch_bot_browser_vault(text: str) -> str:
    if "desktop OS keyring is unavailable in Android host workspace" in text:
        return text
    old = "impl MasterKeyStore for SystemKeyringMasterKeyStore {\n"
    end_marker = "\n#[cfg(unix)]\nfn enforce_private_file_permissions("
    assert old in text and end_marker in text, "bot-browser/src/vault.rs MasterKeyStore impl not found"
    s_idx = text.index(old)
    e_idx = text.index(end_marker, s_idx)
    stub_impl = '''impl MasterKeyStore for SystemKeyringMasterKeyStore {
    fn load_or_create_key(&self) -> Result<Zeroizing<[u8; 32]>, BotBrowserError> {
        let _guard = self.lock.lock();
        Err(BotBrowserError::Keyring(
            "desktop OS keyring is unavailable in Android host workspace".to_string(),
        ))
    }
}
'''
    return text[:s_idx] + stub_impl + text[e_idx:]


patch_file(vendor / "crates/bot-browser/src/vault.rs", patch_bot_browser_vault)


# ---------------------------------------------------------------------------
# Patch (e.3): crates/bot-browser/src/e2ee_sync.rs (fail-closed keyring stubs)
# ---------------------------------------------------------------------------
def patch_bot_browser_e2ee_sync(text: str) -> str:
    if "desktop OS keyring is unavailable in Android host workspace" in text:
        return text
    replacements = [
        (
            "    fn save_to_keyring_account(&self, user_account: &str) -> Result<(), BotBrowserError> {",
            "\n    pub fn save_to_keychain(",
            '        let _ = user_account;\n        Err(BotBrowserError::Keyring("desktop OS keyring is unavailable in Android host workspace".to_string()))',
        ),
        (
            "    fn load_from_keyring_account(user_account: &str) -> Result<Option<Self>, BotBrowserError> {",
            "\n    pub fn load_from_keychain(",
            '        let _ = user_account;\n        Err(BotBrowserError::Keyring("desktop OS keyring is unavailable in Android host workspace".to_string()))',
        ),
        (
            "    fn delete_from_keyring_account(user_account: &str) -> Result<(), BotBrowserError> {",
            "\n    pub fn delete_from_keychain(",
            '        let _ = user_account;\n        Err(BotBrowserError::Keyring("desktop OS keyring is unavailable in Android host workspace".to_string()))',
        ),
    ]
    for start_sig, next_sig, stub_body in replacements:
        assert start_sig in text and next_sig in text, f"e2ee_sync.rs anchor not found: {start_sig}"
        s_idx = text.index(start_sig)
        e_idx = text.index(next_sig, s_idx)
        stub_fn = start_sig + "\n" + stub_body + "\n    }\n"
        text = text[:s_idx] + stub_fn + text[e_idx:]
    return text


patch_file(vendor / "crates/bot-browser/src/e2ee_sync.rs", patch_bot_browser_e2ee_sync)


# ---------------------------------------------------------------------------
# Patch (e.4): crates/bot-browser/src/session_import.rs (fail-closed keyring stub)
# ---------------------------------------------------------------------------
def patch_bot_browser_session_import(text: str) -> str:
    if "desktop browser Safe Storage is unavailable in Android host workspace" in text:
        return text
    start_sig = "fn query_system_safe_storage_password(\n    browser_id: Option<&str>,\n) -> Result<Zeroizing<String>, BotBrowserError> {"
    end_marker = "\nfn query_system_windows_aes_gcm_key("
    assert start_sig in text and end_marker in text, "session_import.rs anchor not found"
    s_idx = text.index(start_sig)
    e_idx = text.index(end_marker, s_idx)
    stub_fn = (
        start_sig + "\n"
        + '    let _ = browser_id;\n'
        + '    Err(BotBrowserError::Keyring("desktop browser Safe Storage is unavailable in Android host workspace".to_string()))\n'
        + "}\n"
    )
    return text[:s_idx] + stub_fn + text[e_idx:]


patch_file(vendor / "crates/bot-browser/src/session_import.rs", patch_bot_browser_session_import)


# ---------------------------------------------------------------------------
# Patch (e.5): crates/bot-browser/src/engine/installer.rs (Android cfg branches)
# ---------------------------------------------------------------------------
def patch_bot_browser_engine_installer(text: str) -> str:
    if 'target_os = "android"' in text:
        return text
    cand_anchor = '    #[cfg(target_os = "linux")]\n    let candidates = ['
    assert cand_anchor in text, "bot-browser engine/installer.rs candidates anchor not found"
    text = text.replace(
        cand_anchor,
        '    #[cfg(target_os = "android")]\n    let candidates: [&str; 0] = [];\n' + cand_anchor,
        1,
    )
    sock_anchor = '    #[cfg(target_os = "linux")]\n    {\n        if let Some(runtime) = std::env::var_os("XDG_RUNTIME_DIR")'
    assert sock_anchor in text, "bot-browser engine/installer.rs short_socket_dir anchor not found"
    text = text.replace(
        sock_anchor,
        '    #[cfg(target_os = "android")]\n    {\n        std::env::temp_dir().join("fabushi-browser")\n    }\n\n' + sock_anchor,
        1,
    )
    return text


patch_file(vendor / "crates/bot-browser/src/engine/installer.rs", patch_bot_browser_engine_installer)


# ---------------------------------------------------------------------------
# Patch (e.6): crates/fabushi_harness/src/gateway/http_proxy/{part_3,part_4}.rs
# - Android workspace enables `rustls-tls-webpki-roots` without `rustls-tls-native-roots`;
#   replace `.tls_built_in_native_certs(use_native_certs)` with `.tls_built_in_root_certs(true)`.
# ---------------------------------------------------------------------------
def patch_harness_http_proxy_tls(text: str) -> str:
    old = ".tls_built_in_native_certs(use_native_certs)"
    new = ".tls_built_in_root_certs({ let _ = use_native_certs; true })"
    if new in text:
        return text
    assert old in text, "http_proxy tls_built_in_native_certs anchor not found"
    return text.replace(old, new)


patch_file(vendor / "crates/fabushi_harness/src/gateway/http_proxy/part_3.rs", patch_harness_http_proxy_tls)
patch_file(vendor / "crates/fabushi_harness/src/gateway/http_proxy/part_4.rs", patch_harness_http_proxy_tls)


# ---------------------------------------------------------------------------
# Patch (f): crates/fabushi_miniapp/Cargo.toml
# - Strip optional `server` feature / server binaries so Cargo workspace stays lean
#   while preserving full `default = ["fapp"]` Global Dharma v1.6.7 flagship package builder.
# ---------------------------------------------------------------------------
def patch_miniapp_cargo(text: str) -> str:
    if "# android-lean-fapp-only" in text and 'version = "1.6.7"' in text:
        return text
    return """# android-lean-fapp-only
[package]
name = "fabushi_miniapp"
version = "1.6.7"
edition = "2024"
license = "Apache-2.0"
description = "Pure-Rust shared Mini App core and flagship .fapp builder for Global Dharma Offering & Zen Room"

[features]
default = ["fapp"]
fapp = [
    "dep:ed25519-dalek",
    "dep:sha2",
    "dep:hex",
]

[dependencies]
serde = { version = "1", features = ["derive"] }
serde_json = "1"
ed25519-dalek = { version = "2.2.0", optional = true }
sha2 = { version = "0.10", optional = true }
hex = { version = "0.4", optional = true }
"""


patch_file(vendor / "crates/fabushi_miniapp/Cargo.toml", patch_miniapp_cargo)

# Remove stripped server-only binaries so `cargo test` never tries to build them without `server` feature
miniapp_bin_dir = vendor / "crates/fabushi_miniapp/src/bin"
if miniapp_bin_dir.exists():
    import shutil
    shutil.rmtree(miniapp_bin_dir)
    print("    [REMOVED] crates/fabushi_miniapp/src/bin")


def patch_miniapp_flagship_test(text: str) -> str:
    if "if shell_path.exists() {" in text:
        return text
    old = """        let hosted_bytes = std::fs::read(&hosted_path).expect("read hosted_bundle.html");
        let shell_bytes = std::fs::read(&shell_path).expect("read host_shell.html");
        assert_eq!(
            hosted_bytes, shell_bytes,
            "crates/fabushi_miniapp/assets/hosted_bundle.html must be byte-identical to crates/fabushi_miniapp_wasm/host_shell.html"
        );"""
    new = """        let hosted_bytes = std::fs::read(&hosted_path).expect("read hosted_bundle.html");
        if shell_path.exists() {
            let shell_bytes = std::fs::read(&shell_path).expect("read host_shell.html");
            assert_eq!(
                hosted_bytes, shell_bytes,
                "crates/fabushi_miniapp/assets/hosted_bundle.html must be byte-identical to crates/fabushi_miniapp_wasm/host_shell.html"
            );
        }"""
    assert old in text, "flagship_fapp.rs host_shell mirror anchor not found"
    return text.replace(old, new, 1)


patch_file(
    vendor / "crates/fabushi_miniapp/src/flagship_fapp.rs",
    patch_miniapp_flagship_test,
)


# ---------------------------------------------------------------------------
# Patch (g): crates/fabushi_harness/src/apps/manifest_validation.rs
# - Allow pure web-entry `.fapp` packages (`entry.web_index` present + Desktop/Web
#   platform declared) to install on `AppPlatform::Android` while keeping signature,
#   SHA-256, `min_host_api`, and `capabilities.required` negotiation strictly fail-closed.
# ---------------------------------------------------------------------------
def patch_manifest_validation_android_web_portability(text: str) -> str:
    marker = "is_web_portable_for_android"
    if marker in text:
        return text
    old = """    if !manifest.platforms.contains(&platform) {
        return Err(ManifestError::UnsupportedPlatform {
            platform: platform.as_str().to_string(),
        });
    }"""
    new = """    let is_web_portable_for_android = platform == AppPlatform::Android
        && manifest
            .entry
            .web_index
            .as_deref()
            .is_some_and(|s| !s.trim().is_empty())
        && (manifest.platforms.contains(&AppPlatform::Desktop)
            || manifest.platforms.contains(&AppPlatform::Web));
    if !manifest.platforms.contains(&platform) && !is_web_portable_for_android {
        return Err(ManifestError::UnsupportedPlatform {
            platform: platform.as_str().to_string(),
        });
    }"""
    assert old in text, "manifest_validation.rs platform check anchor not found"
    return text.replace(old, new, 1)


patch_file(
    vendor / "crates/fabushi_harness/src/apps/manifest_validation.rs",
    patch_manifest_validation_android_web_portability,
)


# ---------------------------------------------------------------------------
# Patch (h): Dynamic host `extra_connect_origins` in LocalSceneRuntimeServer loopback CSP
# - Allows custom self-hosted Fabushi server origins (via `set_extra_connect_origins`)
#   in loopback `connect-src` and `img-src` alongside `manifest.network.allow_hosts`.
# ---------------------------------------------------------------------------
def patch_fapp_serve_helpers_extra_csp(text: str) -> str:
    marker = "pub fn merge_extra_connect_origins_into_loopback_csp("
    if marker in text:
        return text
    anchor = "fn is_src_or_href_attr_before_quote("
    assert anchor in text, "fapp_serve_helpers.rs anchor not found"
    helper = '''/// Appends host-validated HTTP(S) origins (e.g. a custom connected Fabushi server URL)
/// into an existing loopback CSP header's `img-src` and `connect-src` directives.
pub fn merge_extra_connect_origins_into_loopback_csp(
    base_csp: &str,
    extra_origins: &[String],
) -> String {
    let mut normalized = Vec::new();
    for raw in extra_origins {
        if let Some(norm) = crate::apps::normalize_csp_connect_origin(raw) {
            if !normalized.contains(&norm) {
                normalized.push(norm);
            }
        }
    }
    if normalized.is_empty() {
        return base_csp.to_string();
    }
    let directives: Vec<String> = base_csp
        .split(';')
        .map(|part| {
            let trimmed = part.trim();
            if trimmed.starts_with("connect-src ") || trimmed.starts_with("img-src ") {
                let mut existing: Vec<String> =
                    trimmed.split_whitespace().map(str::to_string).collect();
                for orig in &normalized {
                    if !existing.iter().any(|s| s == orig) {
                        existing.push(orig.clone());
                    }
                }
                existing.join(" ")
            } else {
                trimmed.to_string()
            }
        })
        .filter(|s| !s.is_empty())
        .collect();
    directives.join("; ")
}

'''
    return text.replace(anchor, helper + anchor, 1)


patch_file(
    vendor / "crates/fabushi_harness/src/scenes/fapp_serve_helpers.rs",
    patch_fapp_serve_helpers_extra_csp,
)


def patch_runtime_server_extra_csp(text: str) -> str:
    marker = "pub fn set_extra_connect_origins("
    if marker in text:
        return text
    a1 = "    pub(super) fapp_host: RwLock<Option<FappHostBinding>>,\n"
    assert a1 in text, "runtime_server.rs fapp_host field anchor not found"
    text = text.replace(
        a1,
        a1 + "    pub(super) extra_connect_origins: RwLock<Vec<String>>,\n",
        1,
    )
    a2 = "            fapp_host: RwLock::new(None),\n"
    assert a2 in text, "runtime_server.rs fapp_host init anchor not found"
    text = text.replace(
        a2,
        a2 + "            extra_connect_origins: RwLock::new(Vec::new()),\n",
        1,
    )
    a3 = "    pub(super) fn is_aot_preprepare_enabled(&self) -> bool { self.aot_preprepare_enabled.load(Ordering::Acquire) }\n"
    assert a3 in text, "runtime_server.rs state methods anchor not found"
    text = text.replace(
        a3,
        a3 + "    pub(super) fn extra_connect_origins(&self) -> Vec<String> { self.extra_connect_origins.read().clone() }\n",
        1,
    )
    a4 = "    pub fn clear_fapp_host(&self) { *self.state.fapp_host.write() = None; }\n"
    assert a4 in text, "runtime_server.rs clear_fapp_host anchor not found"
    setter = '''
    /// Configures extra validated HTTP(S) origins (such as the active Fabushi server base URL)
    /// to append into loopback `.fapp` `connect-src` / `img-src` CSP headers, invalidating
    /// cached prepared HTML entries so the updated CSP takes effect immediately.
    pub fn set_extra_connect_origins(&self, origins: Vec<String>) {
        let mut normalized = Vec::new();
        for raw in origins {
            if let Some(norm) = crate::apps::normalize_csp_connect_origin(&raw) {
                if !normalized.contains(&norm) {
                    normalized.push(norm);
                }
            }
        }
        let mut guard = self.state.extra_connect_origins.write();
        if *guard == normalized {
            return;
        }
        *guard = normalized.clone();
        drop(guard);
        let epoch = if normalized.is_empty() {
            super::webgl_governor_js::WEBGL_GOVERNOR_CACHE_EPOCH.to_string()
        } else {
            format!(
                "{}|csp={}",
                super::webgl_governor_js::WEBGL_GOVERNOR_CACHE_EPOCH,
                normalized.join(",")
            )
        };
        self.state.response_cache.set_cache_epoch(epoch);
    }
'''
    return text.replace(a4, a4 + setter, 1)


patch_file(
    vendor / "crates/fabushi_harness/src/scenes/runtime_server.rs",
    patch_runtime_server_extra_csp,
)


def patch_fapp_serve_extra_csp(text: str) -> str:
    marker = "extra_connect_origins: Vec<String>,"
    if marker in text:
        return text
    a1 = "    dpr: SceneDprMode,\n}"
    assert a1 in text, "fapp_serve.rs PreparedHtmlJob anchor not found"
    text = text.replace(
        a1,
        "    dpr: SceneDprMode,\n    extra_connect_origins: Vec<String>,\n}",
        1,
    )
    a2 = "    let (capability, is_playable_game, tour_hint, csp) =\n        resolve_html_source_meta(&job.source, &raw_html);"
    assert a2 in text, "fapp_serve.rs resolve_html_source_meta anchor not found"
    text = text.replace(
        a2,
        "    let (capability, is_playable_game, tour_hint, base_csp) =\n"
        "        resolve_html_source_meta(&job.source, &raw_html);\n"
        "    let csp = super::fapp_serve_helpers::merge_extra_connect_origins_into_loopback_csp(\n"
        "        &base_csp,\n"
        "        &job.extra_connect_origins,\n"
        "    );",
        1,
    )
    a3 = "            dpr,\n        },\n        req_headers,"
    assert text.count(a3) == 2, f"fapp_serve.rs expected 2 job construction sites, found {text.count(a3)}"
    text = text.replace(
        a3,
        "            dpr,\n            extra_connect_origins: state.extra_connect_origins(),\n        },\n        req_headers,",
    )
    return text


patch_file(
    vendor / "crates/fabushi_harness/src/scenes/fapp_serve.rs",
    patch_fapp_serve_extra_csp,
)


def patch_ram_stream_extra_csp(text: str) -> str:
    marker = "merge_extra_connect_origins_into_loopback_csp"
    if marker in text:
        return text
    old = "    let (capability, is_playable_game, tour_hint, csp) = resolve_html_source_meta(&source, &raw_html);"
    assert old in text, "ram_stream.rs resolve_html_source_meta anchor not found"
    new = (
        "    let (capability, is_playable_game, tour_hint, base_csp) = resolve_html_source_meta(&source, &raw_html);\n"
        "    let csp = super::fapp_serve_helpers::merge_extra_connect_origins_into_loopback_csp(\n"
        "        &base_csp,\n"
        "        &state.extra_connect_origins(),\n"
        "    );"
    )
    return text.replace(old, new, 1)


patch_file(
    vendor / "crates/fabushi_harness/src/scenes/ram_stream.rs",
    patch_ram_stream_extra_csp,
)


# ---------------------------------------------------------------------------
# Patch (i): crates/fabushi_harness/src/apps/hosted_installer.rs
# - Add `set_enabled(&self, app_id: &str, enabled: bool)` so `plugins.setEnabled`
#   cleanly toggles installed `hostedUrl` Web Apps instead of returning 404.
# ---------------------------------------------------------------------------
def patch_hosted_installer_set_enabled(text: str) -> str:
    if "pub fn set_enabled(" in text:
        return text
    anchor = "    fn persist_locked(&self, reg: &HostedRegistryFile) -> Result<(), HostedInstallerError> {"
    assert anchor in text, "hosted_installer.rs persist_locked anchor not found"
    method = '''    /// Enables or disables an installed `hostedUrl` MiniApp (`Active` vs `Disabled`).
    pub fn set_enabled(
        &self,
        app_id: &str,
        enabled: bool,
    ) -> Result<HostedInstalledAppRecord, HostedInstallerError> {
        let mut reg = self.registry.lock();
        let rec = reg
            .apps
            .get_mut(app_id)
            .ok_or_else(|| HostedInstallerError::AppNotFound {
                app_id: app_id.to_string(),
            })?;
        rec.status = if enabled {
            InstalledAppStatus::Active
        } else {
            InstalledAppStatus::Disabled
        };
        rec.updated_at_ms = Utc::now().timestamp_millis();
        let cloned = rec.clone();
        self.persist_locked(&reg)?;
        Ok(cloned)
    }

'''
    return text.replace(anchor, method + anchor, 1)


patch_file(
    vendor / "crates/fabushi_harness/src/apps/hosted_installer.rs",
    patch_hosted_installer_set_enabled,
)
PY

cat > "${VENDOR_DIR}/UPSTREAM_COMMIT.txt" <<EOF
repository=${UPSTREAM_REPO}
version=${PINNED_VERSION}
commit=${ACTUAL_FULL_SHA}
short_commit=${ACTUAL_SHORT_SHA}
synced_by=scripts/sync_desktop_kernel.sh
crates=gpui_telegram_client,gpui_telegram_proto,gpui_telegram_core,gpui_telegram_community,gpui_telegram_media,atproto_core,opencode_core,fabushi_subscription,fabushi_harness,fabushi_miniapp,browser-policy,bot-browser,fabushi_ui_specs,fabushi-messaging-core,mahayana-node-agent-coordinator
patches=local-remote-engine-off,tailnet-remote-engine-gate,rustls-tls-webpki-roots,node-agent-coordinator-ring-no-aws-lc,android-2-thread-tokio,android-keyring-fail-closed,fabushi-miniapp-fapp-only,android-web-entry-fapp-portability,loopback-extra-connect-origins-csp
EOF

cat > "${VENDOR_DIR}/UPSTREAM_PROVENANCE.md" <<EOF
# Upstream \`gpui-fabushi\` Canonical Single-Kernel & Plugin Kernel Provenance

- **Canonical Upstream Repository**: \`${UPSTREAM_REPO}\`
- **Desktop Release & Commit**: \`v${PINNED_VERSION}\` @ \`${ACTUAL_SHORT_SHA}\` (\`${ACTUAL_FULL_SHA}\`)
- **Sync Command**: \`bash scripts/sync_desktop_kernel.sh /home/antigravity/repos/gpui-fabushi\`
- **Active Spec Reference**: \`docs/specs/v3-2-0-desktop-v2-64-0-swipe-global-dharma-webapp-parity.md\` (R1 & R2)

## Included 15-Crate Single-Kernel + Plugin Closure (\`mobile/android/rust/gpui_telegram_vendor/\`)

1. \`crates/gpui_telegram_client\` — Canonical HTTP/Split-Key V2 Auth/Passkey rename/Alipay QR/WS/PTS/SQLite/E2EE/Vault/Bots/MiniApps/FappApps (single-RTT & \`/stream\`)/Scenes/Moments/Proactive/Shop/Moderation/Workflows/Computers/Billing/Marketplace client kernel (\`default-features = false\`, \`local-remote-engine\` OFF).
2. \`crates/gpui_telegram_proto\` — Canonical wire DTOs incl. \`fabushi.app/v1\` interactive 3D/game/tour contracts, ES256 entitlements, moderation, scenes, moments, proactive butler, shop, computer/remote contracts.
3. \`crates/gpui_telegram_core\` — Canonical core IDs, errors, action bus, crypto primitives.
4. \`crates/gpui_telegram_community\` — Community domain & SQLite cache (\`sqlite\` only; \`tantivy\` excluded).
5. \`crates/gpui_telegram_media\` — Media/image decoding helpers.
6. \`crates/atproto_core\` — ATProto core primitives.
7. \`crates/opencode_core\` — \`#![forbid(unsafe_code)]\` resilience primitives.
8. \`crates/fabushi_subscription\` — \`#![forbid(unsafe_code)]\` subscription math, ES256 \`miniapp_entitlement\`, AI moderation models.
9. \`crates/fabushi_harness\` — Canonical Desktop v2.64.0 plugin & scene runtime kernel (\`FabushiMobileAppCore\`, \`FabushiAppInstaller\` with Android web-entry portability, \`archive_ingest\`, \`HostBridgeDispatcher\` + \`wasmi\` + zero-copy \`net.udp.stagePayload\`, \`FabushiEntitlementStore\`, \`LocalSceneRuntimeServer\` + complete 32-file offline Three.js r180 + WebGL2 Governor + \`hydrate_remote_fapp\` + \`SceneDiskCache\` + L2 \`.fprep\` cache + dynamic loopback CSP + Auto-Tour bridge, \`FABUSHI_WEBMCP_BRIDGE_JS\` v3, \`BotActivityStore\` + self-healing \`activity_recovery\`, \`proactive\`, \`world_engine\`).
10. \`crates/fabushi_miniapp\` — Pure-Rust flagship \`全球法布施 / 禅房\` (\`com.fabushi.global-dharma\` v1.6.7) deterministic signed \`.fapp\` builder with v2.61.2 boot-freeze \`sutrasDesc\` fix, zero-copy UDP staging, 2D globe perf & 5s boot timeouts.
11. \`crates/browser-policy\` — Shared URL/origin/SSRF/local-fs policy.
12. \`crates/bot-browser\` — Pure-Rust browser policy/host-facts crate (Android keyring gated fail-closed).
13. \`crates/fabushi_ui_specs\` — Layer-0 pure-Rust UI contracts (\`contracts::activity\` two-level Assistant Activity formatting).
14. \`inherited/mahayana-messaging\` (\`fabushi-messaging-core\`) — Platform-neutral messaging domain.
15. \`inherited/node-agent-coordinator\` (\`mahayana-node-agent-coordinator\`) — Node/tailnet coordinator (ring-only \`rustls\`, zero \`aws-lc-sys\`).
EOF

echo "==> Done! Provenance written to ${VENDOR_DIR}/UPSTREAM_COMMIT.txt"
