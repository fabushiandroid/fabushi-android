//! Host state, Section 18 error mapping (`opencode_core::WireError`), atomic `0600` local
//! preference/account persistence, Split-Key V2 Argon2id+HKDF derivation, and Argon2id passcode.

use argon2::{Algorithm, Argon2, Params, Version};
use base64::Engine as _;
use base64::engine::general_purpose::STANDARD as B64;
use fabushi_harness::activity::BotActivityStore;
use fabushi_harness::apps::{
    AppPlatform, AppStorageStore, FabushiAppInstaller, FabushiEntitlementStore,
    FabushiHostedAppInstaller, FappVerificationPolicy, HostAuthPaymentDelegate,
    HostBridgeDispatcher, verifying_key_from_hex,
};
use fabushi_harness::scenes::LocalSceneRuntimeServer;
use fabushi_harness::storage::FabushiStateDb;
use gpui_telegram_client::config::{ClientConfig, DEFAULT_SERVER_URL};
use gpui_telegram_client::net::billing_client::BillingClientError;
use gpui_telegram_client::net::fabushi_client::FabushiClientError;
use gpui_telegram_client::net::http_client::HttpClientError;
use gpui_telegram_client::net::proxy::ClientProxyConfig;
use gpui_telegram_client::net::ws_transport::ConnectionStatus;
use gpui_telegram_client::TelegramClient;
use gpui_telegram_proto::computer_contracts::ComputerRunPolicy;
use gpui_telegram_proto::user_vault::Argon2KdfParamsDto;
use hkdf::Hkdf;
use opencode_core::draft_journal::{DraftJournal, enforce_owner_only_0600};
use opencode_core::kernel::{WireError, WireKind, classify_http_response};
use opencode_core::state_machine::AttemptCounter;
use parking_lot::{Mutex, RwLock};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use sha2::Sha256;
use std::collections::{HashMap, VecDeque};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::sync::atomic::{AtomicI64, Ordering};
use tokio::runtime::Runtime;
use tokio::task::JoinHandle;
use zeroize::Zeroizing;

use crate::auth_payments::AndroidHostAuthPaymentDelegate;
use crate::events::EventRingBuffer;

const SPLIT_KEY_AUTH_VERIFIER_INFO: &[u8] = b"gpui-telegram/auth-verifier/v2";
const SPLIT_KEY_VAULT_KEK_INFO: &[u8] = b"gpui-telegram/vault-kek/v2";

/// Structured Section 18 error returned in `{"ok":false,"error":{...}}`.
#[derive(Debug, Clone, Serialize)]
pub struct HostError {
    pub code: String,
    pub message: String,
    pub retryable: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub http_status: Option<u16>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub details: Option<Value>,
}

impl HostError {
    pub fn new(
        code: impl Into<String>,
        message: impl Into<String>,
        retryable: bool,
        http_status: Option<u16>,
    ) -> Self {
        Self {
            code: code.into(),
            message: redact_secrets(&message.into()),
            retryable,
            http_status,
            details: None,
        }
    }

    pub fn with_details(mut self, details: Value) -> Self {
        self.details = Some(details);
        self
    }

    pub fn invalid_params(msg: impl Into<String>) -> Self {
        Self::new("invalid_params", msg, false, None)
    }

    pub fn unauthenticated(msg: impl Into<String>) -> Self {
        Self::new("unauthenticated", msg, false, Some(401))
    }

    pub fn internal(msg: impl Into<String>) -> Self {
        Self::new("internal_error", msg, false, None)
    }

    pub fn from_wire(wire: &WireError, code_override: Option<&str>, status: Option<u16>) -> Self {
        let code = code_override
            .map(str::to_string)
            .unwrap_or_else(|| wire_kind_code(&wire.kind).to_string());
        Self::new(code, &wire.message, wire_kind_retryable(&wire.kind), status)
    }

    pub fn from_http(err: HttpClientError) -> Self {
        match err {
            HttpClientError::Unauthorized(msg) => Self::new("unauthorized", msg, false, Some(401)),
            HttpClientError::Conflict(msg) => Self::new("conflict", msg, false, Some(409)),
            HttpClientError::Api { status, message } => {
                let wire = classify_http_response(status, None, &message, None)
                    .unwrap_or_else(|| WireError::new(WireKind::HttpStatus(status), message.clone()));
                Self::from_wire(&wire, None, Some(status))
            }
            HttpClientError::Network(e) => Self::new(
                "network_error",
                format!("Network request failed: {e}"),
                true,
                e.status().map(|s| s.as_u16()),
            ),
            HttpClientError::Proxy(msg) => Self::new("proxy_error", msg, true, None),
            HttpClientError::Serialization(e) => {
                Self::new("serialization_error", e.to_string(), false, None)
            }
        }
    }

    pub fn from_fabushi(err: FabushiClientError) -> Self {
        match err {
            FabushiClientError::Api {
                status,
                code,
                message,
            } => {
                let wire = classify_http_response(status, None, &message, None)
                    .unwrap_or_else(|| WireError::new(WireKind::HttpStatus(status), message.clone()));
                Self::from_wire(&wire, Some(&code), Some(status))
            }
            FabushiClientError::Network(e) => Self::new(
                "network_error",
                format!("Network request failed: {e}"),
                true,
                e.status().map(|s| s.as_u16()),
            ),
            FabushiClientError::Proxy(msg) => Self::new("proxy_error", msg, true, None),
            FabushiClientError::Serialization(e) => {
                Self::new("serialization_error", e.to_string(), false, None)
            }
        }
    }

    pub fn from_billing(err: BillingClientError) -> Self {
        let kind = err.kind();
        let code = err
            .api_code()
            .map(str::to_string)
            .unwrap_or_else(|| wire_kind_code(kind).to_string());
        Self::new(code, err.message(), wire_kind_retryable(kind), err.status())
    }
}

pub fn wire_kind_code(kind: &WireKind) -> &'static str {
    match kind {
        WireKind::Unreachable => "network_down",
        WireKind::TimedOut => "timeout",
        WireKind::Dropped => "connection_dropped",
        WireKind::HttpStatus(401) => "auth_expired",
        WireKind::HttpStatus(403) => "forbidden",
        WireKind::HttpStatus(404) => "not_found",
        WireKind::HttpStatus(409) => "conflict",
        WireKind::HttpStatus(429) => "rate_limited",
        WireKind::HttpStatus(s) if *s >= 500 => "server_error",
        WireKind::HttpStatus(_) => "bad_request",
        WireKind::SkillLoadError { .. } => "skill_load_error",
        WireKind::Redirected { .. } => "redirected",
        WireKind::NotOpenCode { .. } => "protocol_error",
        WireKind::TooLarge => "payload_too_large",
        WireKind::PartialOutput => "partial_output",
        WireKind::Cancelled => "cancelled",
    }
}

pub fn wire_kind_retryable(kind: &WireKind) -> bool {
    match kind {
        WireKind::Unreachable | WireKind::TimedOut | WireKind::Dropped | WireKind::PartialOutput => {
            true
        }
        WireKind::HttpStatus(408 | 429) => true,
        WireKind::HttpStatus(s) if *s >= 500 => true,
        _ => false,
    }
}

/// Strips Bearer tokens, API keys, and query tokens so secrets never cross JNI error strings.
pub fn redact_secrets(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    let mut rest = raw;
    while !rest.is_empty() {
        let lower = rest.to_ascii_lowercase();
        if let Some(pos) = lower.find("bearer ") {
            out.push_str(&rest[..pos + 7]);
            let after = &rest[pos + 7..];
            let end = after
                .find(|c: char| c.is_whitespace() || matches!(c, '"' | '\'' | ',' | '}'))
                .unwrap_or(after.len());
            out.push_str("[REDACTED]");
            rest = &after[end..];
        } else if let Some(pos) = lower.find("sk-") {
            out.push_str(&rest[..pos]);
            let after = &rest[pos..];
            let end = after
                .find(|c: char| c.is_whitespace() || matches!(c, '"' | '\'' | ',' | '}'))
                .unwrap_or(after.len());
            out.push_str("[REDACTED_KEY]");
            rest = &after[end..];
        } else {
            out.push_str(rest);
            break;
        }
    }
    out
}

pub type HostResult = Result<Value, HostError>;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StoredAccount {
    pub account_id: String,
    pub user_id: u64,
    pub username: String,
    pub display_name: String,
    pub server_url: String,
    pub session_id: String,
    #[serde(default)]
    pub token: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppPreferences {
    #[serde(default = "default_theme_mode")]
    pub theme_mode: String,
    #[serde(default = "default_language")]
    pub language: String,
    #[serde(default = "default_true")]
    pub notifications_enabled: bool,
    #[serde(default)]
    pub phone_control_enabled: bool,
    #[serde(default)]
    pub phone_control_policy: ComputerRunPolicy,
    #[serde(default = "default_true")]
    pub keep_awake_when_locked: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub proxy: Option<ClientProxyConfig>,
}

fn default_theme_mode() -> String {
    "system".to_string()
}
fn default_language() -> String {
    "zh-CN".to_string()
}
fn default_true() -> bool {
    true
}

impl Default for AppPreferences {
    fn default() -> Self {
        Self {
            theme_mode: default_theme_mode(),
            language: default_language(),
            notifications_enabled: true,
            phone_control_enabled: false,
            phone_control_policy: ComputerRunPolicy::AskEveryTime,
            keep_awake_when_locked: true,
            proxy: None,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LocalHostState {
    pub server_url: String,
    pub device_id: String,
    #[serde(default)]
    pub active_account_id: Option<String>,
    #[serde(default)]
    pub accounts: Vec<StoredAccount>,
    #[serde(default)]
    pub passcode_salt_b64: Option<String>,
    #[serde(default)]
    pub passcode_hash_b64: Option<String>,
    #[serde(default)]
    pub flagship_uninstalled: bool,
    #[serde(default)]
    pub preferences: AppPreferences,
}

impl LocalHostState {
    pub fn default_new() -> Self {
        Self {
            server_url: DEFAULT_SERVER_URL.to_string(),
            device_id: format!("android-{}", uuid::Uuid::new_v4().simple()),
            active_account_id: None,
            accounts: Vec::new(),
            passcode_salt_b64: None,
            passcode_hash_b64: None,
            flagship_uninstalled: false,
            preferences: AppPreferences::default(),
        }
    }

    pub fn active_account(&self) -> Option<&StoredAccount> {
        let id = self.active_account_id.as_deref()?;
        self.accounts.iter().find(|a| a.account_id == id)
    }

    pub fn active_token(&self) -> Option<&str> {
        self.active_account()
            .map(|a| a.token.as_str())
            .filter(|t| !t.is_empty())
    }

    pub fn passcode_enabled(&self) -> bool {
        self.passcode_hash_b64
            .as_deref()
            .is_some_and(|h| !h.is_empty())
    }

    pub fn load_or_create(path: &Path) -> Self {
        if let Ok(raw) = fs::read_to_string(path) {
            if let Ok(mut parsed) = serde_json::from_str::<Self>(&raw) {
                if parsed.server_url.trim().is_empty() {
                    parsed.server_url = DEFAULT_SERVER_URL.to_string();
                }
                if parsed.device_id.trim().is_empty() {
                    parsed.device_id = format!("android-{}", uuid::Uuid::new_v4().simple());
                }
                return parsed;
            }
        }
        Self::default_new()
    }

    pub fn save_atomic(&self, path: &Path) -> Result<(), HostError> {
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)
                .map_err(|e| HostError::internal(format!("Failed creating state dir: {e}")))?;
        }
        let tmp = path.with_extension("json.tmp");
        let body = serde_json::to_vec_pretty(self)
            .map_err(|e| HostError::internal(format!("Failed serializing state: {e}")))?;
        fs::write(&tmp, body)
            .map_err(|e| HostError::internal(format!("Failed writing temp state: {e}")))?;
        let _ = enforce_owner_only_0600(&tmp);
        fs::rename(&tmp, path)
            .map_err(|e| HostError::internal(format!("Failed persisting state: {e}")))?;
        let _ = enforce_owner_only_0600(path);
        Ok(())
    }
}

pub struct AndroidHost {
    pub app_data_dir: PathBuf,
    pub state_path: PathBuf,
    pub test_mode: bool,
    pub runtime: Arc<Runtime>,
    pub client: RwLock<Arc<TelegramClient>>,
    pub state: Mutex<LocalHostState>,
    pub events: Arc<EventRingBuffer>,
    pub attempts: Mutex<HashMap<String, AttemptCounter>>,
    pub drafts: Mutex<DraftJournal>,
    pub nonce_counter: AtomicI64,
    pub ws_bridge_task: Mutex<Option<JoinHandle<()>>>,
    pub plugin_installer: Arc<FabushiAppInstaller>,
    pub hosted_installer: Arc<FabushiHostedAppInstaller>,
    pub plugin_storage: Arc<AppStorageStore>,
    pub plugin_bridge: Arc<HostBridgeDispatcher>,
    pub auth_payment_delegate: Arc<AndroidHostAuthPaymentDelegate>,
    pub plugin_policy: RwLock<FappVerificationPolicy>,
    pub entitlement_store: Arc<FabushiEntitlementStore>,
    pub activity_store: Arc<BotActivityStore>,
    pub scene_server: Mutex<Option<Arc<LocalSceneRuntimeServer>>>,
    pub scene_event_task: Mutex<Option<JoinHandle<()>>>,
    pub scene_events: Arc<Mutex<VecDeque<Value>>>,
}

impl AndroidHost {
    pub fn new(app_data_dir: impl AsRef<Path>, test_mode: bool) -> Result<Self, HostError> {
        gpui_telegram_client::ensure_rustls_crypto_provider();

        let root = if test_mode {
            app_data_dir
                .as_ref()
                .join(format!("test_{}", uuid::Uuid::new_v4().simple()))
        } else {
            app_data_dir.as_ref().to_path_buf()
        };
        fs::create_dir_all(&root)
            .map_err(|e| HostError::internal(format!("Failed creating app_data_dir: {e}")))?;

        let state_path = root.join("host_state.json");
        let state = LocalHostState::load_or_create(&state_path);

        let runtime = Arc::new(
            tokio::runtime::Builder::new_multi_thread()
                .worker_threads(2)
                .thread_name("fabushi-android-rt")
                .enable_all()
                .build()
                .map_err(|e| HostError::internal(format!("Failed building Tokio runtime: {e}")))?,
        );

        let client = Self::build_client(&root, &state)?;
        let drafts_path = root.join("draft_journal.json");
        let drafts = DraftJournal::open(&drafts_path)
            .unwrap_or_else(|_| DraftJournal::new(&drafts_path, 400));

        let apps_dir = root.join("apps");
        let plugin_installer = Arc::new(
            FabushiAppInstaller::open(&apps_dir)
                .map_err(|e| HostError::internal(format!("Failed opening FabushiAppInstaller: {e}")))?,
        );
        let hosted_installer = Arc::new(
            FabushiHostedAppInstaller::open(&apps_dir)
                .map_err(|e| HostError::internal(format!("Failed opening FabushiHostedAppInstaller: {e}")))?,
        );
        let plugin_storage = Arc::new(
            AppStorageStore::open(root.join("app_storage.db"), state.device_id.clone())
                .map_err(|e| HostError::internal(format!("Failed opening AppStorageStore: {e}")))?,
        );
        let entitlement_store = Arc::new(
            FabushiEntitlementStore::open(&apps_dir)
                .map_err(|e| HostError::internal(format!("Failed opening FabushiEntitlementStore: {e}")))?,
        );
        let plugin_bridge = Arc::new(HostBridgeDispatcher::new(
            Arc::clone(&plugin_installer),
            Arc::clone(&plugin_storage),
            AppPlatform::Android,
        ));
        plugin_bridge.set_host_server_url(Some(state.server_url.clone()));
        plugin_bridge.set_entitlement_store(Some(Arc::clone(&entitlement_store)));
        let auth_payment_delegate = Arc::new(AndroidHostAuthPaymentDelegate::new(
            Arc::clone(&client),
            Arc::clone(&entitlement_store),
        ));
        plugin_bridge.set_auth_payment_delegate(Some(
            Arc::clone(&auth_payment_delegate) as Arc<dyn HostAuthPaymentDelegate>,
        ));

        let mut plugin_policy = FappVerificationPolicy::default();
        plugin_policy.allow_self_signed_community = true;
        if let Ok(vk) = verifying_key_from_hex(&fabushi_miniapp::flagship_builtin_public_key_hex()) {
            plugin_policy
                .trusted_public_keys
                .insert(fabushi_miniapp::flagship_fapp::FLAGSHIP_BUILTIN_KEY_ID.to_string(), vk);
        }
        let harness_db = Arc::new(
            FabushiStateDb::open(root.join("harness_state.db"))
                .map_err(|e| HostError::internal(format!("Failed opening FabushiStateDb: {e}")))?,
        );
        let activity_store = Arc::new(BotActivityStore::new(harness_db));

        let init_nonce = chrono::Utc::now().timestamp_micros().max(1);
        let host = Self {
            app_data_dir: root,
            state_path,
            test_mode,
            runtime,
            client: RwLock::new(client),
            state: Mutex::new(state),
            events: Arc::new(EventRingBuffer::new(512)),
            attempts: Mutex::new(HashMap::new()),
            drafts: Mutex::new(drafts),
            nonce_counter: AtomicI64::new(init_nonce),
            ws_bridge_task: Mutex::new(None),
            plugin_installer,
            hosted_installer,
            plugin_storage,
            plugin_bridge,
            auth_payment_delegate,
            plugin_policy: RwLock::new(plugin_policy),
            entitlement_store,
            activity_store,
            scene_server: Mutex::new(None),
            scene_event_task: Mutex::new(None),
            scene_events: Arc::new(Mutex::new(VecDeque::with_capacity(256))),
        };
        let _ = crate::plugins::ensure_flagship_installed(&host, false);
        host.spawn_ws_bridge();
        Ok(host)
    }

    pub fn build_client(root: &Path, state: &LocalHostState) -> Result<Arc<TelegramClient>, HostError> {
        let cfg = ClientConfig {
            server_url: state.server_url.clone(),
            proxy: state.preferences.proxy.clone(),
            ..ClientConfig::default()
        };
        let cache_dir = root.join("cache");
        let client = TelegramClient::open_with_dir(cfg, &cache_dir)
            .map_err(|e| HostError::internal(format!("Failed opening TelegramClient: {e}")))?;
        client.http_client.set_device_id(state.device_id.clone());
        client
            .ws_transport
            .set_device_id(Some(state.device_id.clone()));
        if let Some(tok) = state.active_token() {
            client.set_token(Some(tok.to_string()));
        }
        Ok(Arc::new(client))
    }

    pub fn rebuild_client_for_state(&self, state: &LocalHostState) -> Result<Arc<TelegramClient>, HostError> {
        {
            let old = self.client.read().clone();
            old.ws_transport.stop();
            old.local_store.flush_and_checkpoint();
        }
        let next = Self::build_client(&self.app_data_dir, state)?;
        *self.client.write() = next.clone();
        self.auth_payment_delegate.set_client(Arc::clone(&next));
        self.plugin_bridge
            .set_host_server_url(Some(state.server_url.clone()));
        if let Some(srv) = self.scene_server.lock().as_ref() {
            srv.set_extra_connect_origins(vec![state.server_url.clone()]);
        }
        self.spawn_ws_bridge();
        Ok(next)
    }

    pub fn client(&self) -> Arc<TelegramClient> {
        self.client.read().clone()
    }

    pub fn optional_token(&self) -> Option<String> {
        self.state.lock().active_token().map(str::to_string)
    }

    pub fn require_token(&self) -> Result<String, HostError> {
        self.optional_token()
            .ok_or_else(|| HostError::unauthenticated("Not authenticated"))
    }

    pub fn next_positive_nonce(&self, requested: Option<i64>) -> i64 {
        if let Some(v) = requested {
            if v > 0 {
                return v;
            }
        }
        loop {
            let prev = self.nonce_counter.fetch_add(1, Ordering::AcqRel);
            let candidate = prev.wrapping_add(1);
            if candidate > 0 {
                return candidate;
            }
            let _ = self.nonce_counter.compare_exchange(
                candidate,
                1,
                Ordering::AcqRel,
                Ordering::Acquire,
            );
        }
    }

    pub fn ws_status_wire(&self) -> &'static str {
        ws_status_to_str(&self.client().ws_transport.status())
    }

    pub fn save_state(&self, guard: &LocalHostState) -> Result<(), HostError> {
        guard.save_atomic(&self.state_path)
    }

    pub fn flush_and_checkpoint(&self) {
        let client = self.client();
        client.local_store.flush_and_checkpoint();
        let _ = self
            .drafts
            .lock()
            .flush_now(opencode_core::draft_journal::FlushReason::Explicit);
    }

    pub fn shutdown(&self) {
        if let Some(handle) = self.ws_bridge_task.lock().take() {
            handle.abort();
        }
        if let Some(handle) = self.scene_event_task.lock().take() {
            handle.abort();
        }
        let _ = self.scene_server.lock().take();
        let client = self.client();
        client.ws_transport.stop();
        client.local_store.flush_and_checkpoint();
        let _ = self
            .drafts
            .lock()
            .flush_now(opencode_core::draft_journal::FlushReason::Quit);
    }
}

impl Drop for AndroidHost {
    fn drop(&mut self) {
        self.shutdown();
    }
}

pub fn ws_status_to_str(status: &ConnectionStatus) -> &'static str {
    match status {
        ConnectionStatus::Connecting => "connecting",
        ConnectionStatus::Connected => "connected",
        ConnectionStatus::Reconnecting { .. } => "reconnecting",
        ConnectionStatus::Offline { .. } => "disconnected",
    }
}

/// Derives Split-Key V2 `(auth_verifier_b64, vault_kek_32)` matching Desktop `bot_browser::e2ee_sync::derive_split_key`.
pub fn derive_split_key_v2(
    password: &str,
    auth_salt_b64: &str,
    kdf: &Argon2KdfParamsDto,
) -> Result<(String, Zeroizing<[u8; 32]>), HostError> {
    if password.is_empty() {
        return Err(HostError::invalid_params("password cannot be empty"));
    }
    let salt = B64
        .decode(auth_salt_b64.trim())
        .map_err(|e| HostError::invalid_params(format!("Invalid auth_salt_b64: {e}")))?;
    if salt.len() != 16 {
        return Err(HostError::invalid_params(format!(
            "Invalid split-key salt length: {} (expected 16)",
            salt.len()
        )));
    }
    let m_cost = kdf.m_cost_kib.clamp(8 * 1024, 256 * 1024);
    let t_cost = kdf.t_cost.clamp(1, 10);
    let p_cost = kdf.p_cost.clamp(1, 4);
    let params = Params::new(m_cost, t_cost, p_cost, Some(32))
        .map_err(|e| HostError::internal(format!("Invalid Argon2id params: {e}")))?;
    let argon = Argon2::new(Algorithm::Argon2id, Version::V0x13, params);
    let mut master = Zeroizing::new([0u8; 32]);
    argon
        .hash_password_into(password.as_bytes(), &salt, &mut *master)
        .map_err(|e| HostError::internal(format!("Argon2id derivation failed: {e}")))?;

    let hk = Hkdf::<Sha256>::new(None, &*master);
    let mut verifier = Zeroizing::new([0u8; 32]);
    hk.expand(SPLIT_KEY_AUTH_VERIFIER_INFO, &mut *verifier)
        .map_err(|e| HostError::internal(format!("HKDF auth verifier failed: {e}")))?;
    let mut kek = Zeroizing::new([0u8; 32]);
    hk.expand(SPLIT_KEY_VAULT_KEK_INFO, &mut *kek)
        .map_err(|e| HostError::internal(format!("HKDF vault kek failed: {e}")))?;

    Ok((B64.encode(&*verifier), kek))
}

pub fn generate_salt_16_b64() -> Result<String, HostError> {
    let mut salt = [0u8; 16];
    getrandom::getrandom(&mut salt)
        .map_err(|e| HostError::internal(format!("CSPRNG failure: {e}")))?;
    Ok(B64.encode(salt))
}

pub fn hash_passcode_argon2id(passcode: &str) -> Result<(String, String), HostError> {
    let salt_b64 = generate_salt_16_b64()?;
    let salt = B64.decode(&salt_b64).unwrap_or_default();
    let params = Params::new(19 * 1024, 2, 1, Some(32))
        .map_err(|e| HostError::internal(format!("Argon2id params error: {e}")))?;
    let argon = Argon2::new(Algorithm::Argon2id, Version::V0x13, params);
    let mut out = Zeroizing::new([0u8; 32]);
    argon
        .hash_password_into(passcode.as_bytes(), &salt, &mut *out)
        .map_err(|e| HostError::internal(format!("Passcode hash failed: {e}")))?;
    Ok((salt_b64, B64.encode(&*out)))
}

pub fn verify_passcode_argon2id(passcode: &str, salt_b64: &str, expected_hash_b64: &str) -> bool {
    let Ok(salt) = B64.decode(salt_b64.trim()) else {
        return false;
    };
    let Ok(expected) = B64.decode(expected_hash_b64.trim()) else {
        return false;
    };
    let Ok(params) = Params::new(19 * 1024, 2, 1, Some(32)) else {
        return false;
    };
    let argon = Argon2::new(Algorithm::Argon2id, Version::V0x13, params);
    let mut actual = Zeroizing::new([0u8; 32]);
    if argon
        .hash_password_into(passcode.as_bytes(), &salt, &mut *actual)
        .is_err()
    {
        return false;
    }
    if expected.len() != actual.len() {
        return false;
    }
    let mut diff = 0u8;
    for (a, b) in actual.iter().zip(expected.iter()) {
        diff |= a ^ b;
    }
    diff == 0
}

pub fn account_record_json(acc: &StoredAccount, active_id: Option<&str>) -> Value {
    json!({
        "account_id": acc.account_id,
        "user_id": acc.user_id,
        "username": acc.username,
        "display_name": acc.display_name,
        "server_url": acc.server_url,
        "is_active": active_id == Some(acc.account_id.as_str()),
    })
}

pub fn opt_str<'a>(params: &'a Value, keys: &[&str]) -> Option<&'a str> {
    for k in keys {
        if let Some(s) = params.get(*k).and_then(Value::as_str) {
            let trimmed = s.trim();
            if !trimmed.is_empty() {
                return Some(trimmed);
            }
        }
    }
    None
}

pub fn opt_i64(params: &Value, keys: &[&str]) -> Option<i64> {
    for k in keys {
        if let Some(v) = params.get(*k) {
            if let Some(n) = v.as_i64() {
                return Some(n);
            }
            if let Some(s) = v.as_str().and_then(|s| s.trim().parse::<i64>().ok()) {
                return Some(s);
            }
        }
    }
    None
}

pub fn opt_u64(params: &Value, keys: &[&str]) -> Option<u64> {
    for k in keys {
        if let Some(v) = params.get(*k) {
            if let Some(n) = v.as_u64() {
                return Some(n);
            }
            if let Some(n) = v.as_i64().filter(|n| *n >= 0) {
                return Some(n as u64);
            }
            if let Some(s) = v.as_str().and_then(|s| s.trim().parse::<u64>().ok()) {
                return Some(s);
            }
        }
    }
    None
}

pub fn opt_bool(params: &Value, keys: &[&str]) -> Option<bool> {
    for k in keys {
        if let Some(b) = params.get(*k).and_then(Value::as_bool) {
            return Some(b);
        }
    }
    None
}
