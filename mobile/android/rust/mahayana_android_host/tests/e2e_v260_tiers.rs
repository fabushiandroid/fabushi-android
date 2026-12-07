//! Layer-1 Opaque-Box 4-Tier E2E Test Suite for Fabushi Android v2.6.0
//! Aligned with `TEST_INFRA.md` and `e2e_v260_test_blueprint.md` (39 Rust Tests:
//! 17 Tier 1 + 16 Tier 2 + 4 Tier 3 + 2 Tier 4, ZERO `#[ignore]`).
//!
//! Harness invariants:
//! - Imports `mahayana_app_host::...` with ZERO new Cargo dependencies.
//! - Uses RAII `TempDirGuard` and production SQLite WAL mode (`test_mode = false`, gotcha `G4`).
//! - Dispatches strictly through `host.dispatch_json(...)` (proving JSON-RPC envelope + 1000-char
//!   error sanitizer) and real C-ABI FFI exports (`mahayana_app_host_*`).
//! - Runs real multi-threaded loopback `TcpListener::bind("127.0.0.1:0")` releasing locks before
//!   `delay_ms` sleep (`G8`).

use base64::Engine as _;
use ed25519_dalek::{Signer, SigningKey};
use mahayana_app_host::e2ee::{
    x3dh_responder, DeviceKeyMaterial, DoubleRatchetSession, DrHeader, EncryptedDrMessage,
    X3dhInitHeader, SERVER_SPK_SIGNATURE_DOMAIN,
};
use gpui_telegram_proto::Argon2KdfParamsDto;
use mahayana_app_host::resilience::{
    sanitize_error, Delivery, FollowEvent, FollowMachine, FollowState, LineReveal,
    LineRevealConfig, QueueEffect, QueueMachine, QueuedPrompt, StepTiming, TurnTpsCalculator,
    DEFAULT_MAX_ERROR_CHARS, MUTATION_TIMEOUT_SECS, QUEUE_EDIT_HOLD_MS, QUEUE_REORDER_LIMIT,
    ROUTINE_STEER_BADGE, ROUTINE_STEER_TOOLTIP,
};
use mahayana_app_host::user_vault::{derive_split_key_v2_b64, generate_split_key_salt_b64};
use mahayana_app_host::{
    mahayana_app_host_create, mahayana_app_host_create_test, mahayana_app_host_destroy,
    mahayana_app_host_dispatch_with_handle, mahayana_app_host_free_string, MahayanaAndroidHost,
};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::ffi::{CStr, CString};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::thread;
use std::time::Duration;

// ============================================================================
// Shared Opaque-Box Harness Primitives (Zero External Dev-Dependencies)
// ============================================================================

struct TempDirGuard {
    path: PathBuf,
}

impl TempDirGuard {
    fn new(tag: &str) -> Self {
        let path = std::env::temp_dir().join(format!(
            "fabushi_e2e_v260_{tag}_{}",
            uuid::Uuid::new_v4().simple()
        ));
        std::fs::create_dir_all(&path).expect("create isolated temp dir");
        Self { path }
    }

    fn path(&self) -> &Path {
        &self.path
    }

    fn prod_host(&self) -> MahayanaAndroidHost {
        MahayanaAndroidHost::new(&self.path, false).expect("open prod WAL host")
    }

    fn test_host(&self) -> MahayanaAndroidHost {
        MahayanaAndroidHost::new(&self.path, true).expect("open test host")
    }
}

impl Drop for TempDirGuard {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.path);
    }
}

fn dispatch_raw(host: &MahayanaAndroidHost, method: &str, params: Value) -> Value {
    let req = json!({ "method": method, "params": params }).to_string();
    let raw = host.dispatch_json(&req);
    serde_json::from_str(&raw)
        .unwrap_or_else(|e| panic!("Invalid JSON-RPC response for '{method}': {e}\nraw={raw}"))
}

fn dispatch_ok(host: &MahayanaAndroidHost, method: &str, params: Value) -> Value {
    let parsed = dispatch_raw(host, method, params);
    assert_eq!(
        parsed["ok"], true,
        "Expected ok=true for '{method}', got: {parsed}"
    );
    parsed["result"].clone()
}

fn dispatch_err(host: &MahayanaAndroidHost, method: &str, params: Value) -> String {
    let parsed = dispatch_raw(host, method, params);
    assert_eq!(
        parsed["ok"], false,
        "Expected ok=false for '{method}', got: {parsed}"
    );
    let err = parsed["error"]
        .as_str()
        .expect("error string in ok=false envelope")
        .to_string();
    assert!(
        err.chars().count() <= DEFAULT_MAX_ERROR_CHARS,
        "Envelope error exceeded {DEFAULT_MAX_ERROR_CHARS} chars ({}): {err}",
        err.chars().count()
    );
    err
}

fn configure_host_endpoint(host: &MahayanaAndroidHost, endpoint: &str, token: Option<&str>) {
    let mut params = json!({ "endpoint": endpoint });
    if let Some(tok) = token {
        params["token"] = Value::String(tok.to_string());
    }
    let res = dispatch_ok(host, "telegram.server.configureEndpoint", params);
    assert_eq!(res["saved"], true);
}

fn closed_loopback_url() -> String {
    let listener = TcpListener::bind("127.0.0.1:0").expect("bind ephemeral port");
    let addr = listener.local_addr().expect("local addr");
    drop(listener);
    format!("http://{addr}")
}

fn assert_no_plaintext_bytes_on_disk(dir: &Path, secret: &str) {
    let needle = secret.as_bytes();
    assert!(!needle.is_empty(), "secret needle must be non-empty");
    let mut scanned_sqlite = false;
    for entry in std::fs::read_dir(dir).expect("read temp dir") {
        let entry = entry.expect("dir entry");
        let p = entry.path();
        if p.is_file() {
            let name = p.file_name().and_then(|s| s.to_str()).unwrap_or("");
            if name.contains(".sqlite3") {
                scanned_sqlite = true;
            }
            let bytes = std::fs::read(&p).expect("read disk file bytes");
            assert!(
                !bytes.windows(needle.len()).any(|w| w == needle),
                "Plaintext secret '{secret}' leaked on disk in '{}'!",
                p.display()
            );
        }
    }
    assert!(
        scanned_sqlite,
        "Expected at least one .sqlite3 file in '{}'",
        dir.display()
    );
}

fn valid_12_slot_theme_json(id: &str, name: &str, appearance: &str) -> Value {
    json!({
        "id": id,
        "name": name,
        "appearance": appearance,
        "canvas": "#1a1a1a",
        "frame": "#0d0d0d",
        "sidebar": "#141414",
        "surface": "#212121",
        "text": "#ffffff",
        "textMuted": "#979797",
        "border": "#333335",
        "accent": "#007cf7",
        "accentForeground": "#ffffff",
        "success": "#31cf76",
        "warning": "#ff9412",
        "danger": "#fd2f3b"
    })
}

fn decode_hex_bytes(s: &str) -> Vec<u8> {
    (0..s.len())
        .step_by(2)
        .map(|i| u8::from_str_radix(&s[i..i + 2], 16).expect("valid hex byte"))
        .collect()
}

// ============================================================================
// Multi-Threaded Loopback HTTP/1.1 Mock Server (Out-of-Lock delay_ms, G8)
// ============================================================================

#[derive(Debug, Clone)]
struct CapturedReq {
    method: String,
    path: String,
    headers: HashMap<String, String>,
    body: String,
}

impl CapturedReq {
    fn path_only(&self) -> &str {
        self.path.split('?').next().unwrap_or(&self.path)
    }

    fn query_string(&self) -> &str {
        self.path.split_once('?').map(|(_, q)| q).unwrap_or("")
    }

    fn header(&self, key: &str) -> Option<&str> {
        self.headers.get(&key.to_ascii_lowercase()).map(String::as_str)
    }

    fn body_json(&self) -> Value {
        serde_json::from_str(&self.body).unwrap_or(Value::Null)
    }
}

#[derive(Debug, Clone)]
struct MockResp {
    status: u16,
    content_type: String,
    extra_headers: Vec<(String, String)>,
    body: Vec<u8>,
    delay_ms: u64,
}

impl MockResp {
    fn json(status: u16, val: Value) -> Self {
        Self {
            status,
            content_type: "application/json; charset=utf-8".into(),
            extra_headers: Vec::new(),
            body: val.to_string().into_bytes(),
            delay_ms: 0,
        }
    }

    fn bytes(status: u16, content_type: &str, body: Vec<u8>) -> Self {
        Self {
            status,
            content_type: content_type.into(),
            extra_headers: Vec::new(),
            body,
            delay_ms: 0,
        }
    }

    fn with_header(mut self, name: &str, val: &str) -> Self {
        self.extra_headers.push((name.into(), val.into()));
        self
    }

    fn with_delay(mut self, delay_ms: u64) -> Self {
        self.delay_ms = delay_ms;
        self
    }
}

fn http_status_reason(status: u16) -> &'static str {
    match status {
        200 => "OK",
        201 => "Created",
        204 => "No Content",
        400 => "Bad Request",
        401 => "Unauthorized",
        402 => "Payment Required",
        403 => "Forbidden",
        404 => "Not Found",
        405 => "Method Not Allowed",
        409 => "Conflict",
        422 => "Unprocessable Entity",
        429 => "Too Many Requests",
        500 => "Internal Server Error",
        501 => "Not Implemented",
        503 => "Service Unavailable",
        _ => "Status",
    }
}

struct LoopbackServer {
    addr: SocketAddr,
    stop: Arc<AtomicBool>,
    requests: Arc<Mutex<Vec<CapturedReq>>>,
    delay_entered: Arc<(Mutex<bool>, Condvar)>,
    handle: Option<thread::JoinHandle<()>>,
}

impl LoopbackServer {
    fn start<F>(handler: F) -> Self
    where
        F: Fn(&CapturedReq) -> MockResp + Send + Sync + 'static,
    {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind loopback TcpListener");
        listener
            .set_nonblocking(true)
            .expect("nonblocking listener");
        let addr = listener.local_addr().expect("listener addr");
        let stop = Arc::new(AtomicBool::new(false));
        let requests = Arc::new(Mutex::new(Vec::new()));
        let delay_entered = Arc::new((Mutex::new(false), Condvar::new()));
        let handler = Arc::new(handler);

        let stop_bg = Arc::clone(&stop);
        let reqs_bg = Arc::clone(&requests);
        let delay_bg = Arc::clone(&delay_entered);
        let handle = thread::spawn(move || {
            while !stop_bg.load(Ordering::Relaxed) {
                match listener.accept() {
                    Ok((stream, _)) => {
                        let handler_c = Arc::clone(&handler);
                        let reqs_c = Arc::clone(&reqs_bg);
                        let delay_c = Arc::clone(&delay_bg);
                        thread::spawn(move || {
                            handle_http_client(stream, handler_c, reqs_c, delay_c);
                        });
                    }
                    Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                        thread::sleep(Duration::from_millis(5));
                    }
                    Err(_) => break,
                }
            }
        });

        Self {
            addr,
            stop,
            requests,
            delay_entered,
            handle: Some(handle),
        }
    }

    fn base_url(&self) -> String {
        format!("http://{}", self.addr)
    }

    fn recorded(&self) -> Vec<CapturedReq> {
        self.requests.lock().unwrap().clone()
    }

    #[allow(dead_code)]
    fn wait_delay_entered(&self, timeout: Duration) -> bool {
        let (lock, cvar) = &*self.delay_entered;
        let guard = lock.lock().unwrap();
        let (guard, _) = cvar
            .wait_timeout_while(guard, timeout, |entered| !*entered)
            .unwrap();
        *guard
    }
}

impl Drop for LoopbackServer {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        let _ = TcpStream::connect(self.addr);
        if let Some(h) = self.handle.take() {
            let _ = h.join();
        }
    }
}

fn handle_http_client<F>(
    stream: TcpStream,
    handler: Arc<F>,
    requests: Arc<Mutex<Vec<CapturedReq>>>,
    delay_entered: Arc<(Mutex<bool>, Condvar)>,
) where
    F: Fn(&CapturedReq) -> MockResp + Send + Sync + 'static,
{
    let _ = stream.set_nonblocking(false);
    let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
    let _ = stream.set_write_timeout(Some(Duration::from_secs(5)));
    let mut writer = match stream.try_clone() {
        Ok(s) => s,
        Err(_) => return,
    };
    let mut reader = BufReader::new(stream);
    let mut first_line = String::new();
    if reader.read_line(&mut first_line).unwrap_or(0) == 0 {
        return;
    }
    let parts: Vec<&str> = first_line.trim().split_whitespace().collect();
    if parts.len() < 2 {
        return;
    }
    let method = parts[0].to_string();
    let path = parts[1].to_string();

    let mut headers = HashMap::new();
    let mut content_length: usize = 0;
    loop {
        let mut line = String::new();
        if reader.read_line(&mut line).unwrap_or(0) == 0 {
            break;
        }
        let trimmed = line.trim_end_matches(['\r', '\n']);
        if trimmed.is_empty() {
            break;
        }
        if let Some((k, v)) = trimmed.split_once(':') {
            let kl = k.trim().to_ascii_lowercase();
            let val = v.trim().to_string();
            if kl == "content-length" {
                content_length = val.parse().unwrap_or(0);
            }
            headers.insert(kl, val);
        }
    }

    let mut body_bytes = vec![0u8; content_length];
    if content_length > 0 && reader.read_exact(&mut body_bytes).is_err() {
        return;
    }
    let body = String::from_utf8_lossy(&body_bytes).to_string();

    let req = CapturedReq {
        method,
        path,
        headers,
        body,
    };
    {
        let mut log = requests.lock().unwrap();
        log.push(req.clone());
    }

    // Handler evaluates and releases any user Mutex BEFORE sleeping delay_ms (G8).
    let resp = handler(&req);
    if resp.delay_ms > 0 {
        {
            let (lock, cvar) = &*delay_entered;
            *lock.lock().unwrap() = true;
            cvar.notify_all();
        }
        thread::sleep(Duration::from_millis(resp.delay_ms));
    }

    let reason = http_status_reason(resp.status);
    let mut header_buf = format!(
        "HTTP/1.1 {} {}\r\nContent-Type: {}\r\nContent-Length: {}\r\nConnection: close\r\n",
        resp.status,
        reason,
        resp.content_type,
        resp.body.len()
    );
    for (k, v) in &resp.extra_headers {
        header_buf.push_str(&format!("{k}: {v}\r\n"));
    }
    header_buf.push_str("\r\n");

    let _ = writer.write_all(header_buf.as_bytes());
    let _ = writer.write_all(&resp.body);
    let _ = writer.flush();
}

// ============================================================================
// TIER 1 — Feature Coverage (17 Tests)
// ============================================================================

#[test]
fn t1_fa01_02_custom_json_theme_validation_and_cold_restart_persistence() {
    let dir = TempDirGuard::new("t1_fa01_02_theme");
    let theme_payload = valid_12_slot_theme_json("obsidian-zen", "Obsidian Zen", "dark");

    {
        let host = dir.prod_host();
        let val = dispatch_ok(
            &host,
            "theme.validateCustomJson",
            json!({ "json": theme_payload.to_string() }),
        );
        assert_eq!(val["valid"], true);
        assert_eq!(val["id"], "obsidian-zen");
        assert_eq!(val["appearance"], "dark");
        assert_eq!(val["palette"]["canvas"], "#1a1a1a");
        assert_eq!(val["palette"]["danger"], "#fd2f3b");
        assert_eq!(val["palette"].as_object().unwrap().len(), 12);

        let saved = dispatch_ok(
            &host,
            "theme.saveCustomJson",
            json!({ "json": theme_payload.to_string() }),
        );
        assert_eq!(saved["saved"], true);
        assert_eq!(saved["themeId"], "obsidian-zen");
    }

    // Cold restart on the exact same SQLite WAL directory
    let host2 = dir.prod_host();
    let list = dispatch_ok(&host2, "theme.listCustomThemes", json!({}));
    assert_eq!(list["count"], 1);
    let item = &list["themes"][0];
    assert_eq!(item["themeId"], "obsidian-zen");
    assert_eq!(item["name"], "Obsidian Zen");
    assert_eq!(item["palette"]["canvas"], "#1a1a1a");
    assert_eq!(item["palette"]["accent"], "#007cf7");
    assert_eq!(item["palette"]["danger"], "#fd2f3b");

    let del = dispatch_ok(
        &host2,
        "theme.deleteCustomTheme",
        json!({ "id": "obsidian-zen" }),
    );
    assert_eq!(del["deleted"], true);
    let after = dispatch_ok(&host2, "theme.listCustomThemes", json!({}));
    assert_eq!(after["count"], 0);
}

#[test]
fn t1_fa02_01_split_key_v2_login_and_zero_plaintext_wal_cold_restart() {
    let secret_pw = "V260_SplitKey_Secret!99";
    let salt_b64 = generate_split_key_salt_b64();
    let fast_kdf = Argon2KdfParamsDto {
        m_cost_kib: 1024,
        t_cost: 1,
        p_cost: 1,
    };
    let (expected_verifier_b64, _) =
        derive_split_key_v2_b64(secret_pw, &salt_b64, fast_kdf).expect("derive expected verifier");

    let salt_srv = salt_b64.clone();
    let verifier_srv = expected_verifier_b64.clone();
    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/auth/kdf-params") => MockResp::json(
            200,
            json!({
                "auth_version": 2,
                "auth_salt_b64": salt_srv,
                "kdf_params": { "m_cost_kib": 1024, "t_cost": 1, "p_cost": 1 }
            }),
        ),
        ("POST", "/api/v1/auth/login") => {
            let b = req.body_json();
            assert_eq!(b["username"], "alice");
            assert_eq!(
                b["password"], "",
                "Split-Key V2 MUST NOT transmit raw password on the wire!"
            );
            assert_eq!(b["auth_verifier_b64"], verifier_srv);
            MockResp::json(
                200,
                json!({
                    "token": "tok_alice_v260_session",
                    "user_id": 101,
                    "username": "alice",
                    "first_name": "Alice",
                    "session_id": "sess_alice_1"
                }),
            )
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t1_fa02_01_split_key");
    {
        let host = dir.prod_host();
        configure_host_endpoint(&host, &srv.base_url(), None);
        let login = dispatch_ok(
            &host,
            "telegram.server.login",
            json!({
                "username": "alice",
                "password": secret_pw,
                "deviceName": "Fabushi Android E2E"
            }),
        );
        assert_eq!(login["token"], "tok_alice_v260_session");
        assert_eq!(login["username"], "alice");
    }

    // Reopen cold-restarted WAL DB and prove session persists + zero plaintext password on disk
    let host2 = dir.prod_host();
    let sess = dispatch_ok(&host2, "telegram.server.session", json!({}));
    assert_eq!(sess["authenticated"], true);
    assert_eq!(sess["username"], "alice");
    assert_eq!(sess["token"], "tok_alice_v260_session");
    assert_no_plaintext_bytes_on_disk(dir.path(), secret_pw);

    let reqs = srv.recorded();
    assert!(reqs.iter().any(|r| r.path_only() == "/api/v1/auth/kdf-params"));
    assert!(reqs.iter().any(|r| r.path_only() == "/api/v1/auth/login"));
    assert!(reqs.iter().all(|r| !r.body.contains(secret_pw)));
}

#[test]
fn t1_fa02_04_e2ee_server_prekeys_and_two_host_secret_chat_roundtrip() {
    let bob = DeviceKeyMaterial::generate("bob-android-v260");
    let bob_sign_key = SigningKey::from_bytes(&bob.identity_sign_secret);
    let mut spk_msg = Vec::with_capacity(SERVER_SPK_SIGNATURE_DOMAIN.len() + 32);
    spk_msg.extend_from_slice(SERVER_SPK_SIGNATURE_DOMAIN);
    spk_msg.extend_from_slice(&bob.signed_prekey_pub);
    let bob_domain_sig = bob_sign_key.sign(&spk_msg).to_bytes();

    let b64 = base64::engine::general_purpose::STANDARD;
    let bob_bundle = json!({
        "device_id": bob.device_id,
        "identity_key": b64.encode(bob.identity_dh_pub),
        "identity_signing_key": b64.encode(bob.identity_sign_pub),
        "signed_prekey": {
            "key_id": bob.signed_prekey_id,
            "public_key": b64.encode(bob.signed_prekey_pub),
            "signature": b64.encode(bob_domain_sig),
        },
        "one_time_prekeys": [{
            "key_id": bob.one_time_prekey_id,
            "public_key": b64.encode(bob.one_time_prekey_pub),
        }]
    });

    let captured_hdr: Arc<Mutex<Option<X3dhInitHeader>>> = Arc::new(Mutex::new(None));
    let published_prekeys: Arc<Mutex<Option<Value>>> = Arc::new(Mutex::new(None));
    let hdr_srv = Arc::clone(&captured_hdr);
    let pub_srv = Arc::clone(&published_prekeys);
    let bundle_srv = bob_bundle.clone();

    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/e2ee/status") => {
            assert_eq!(req.header("authorization"), Some("Bearer tok_alice_e2ee"));
            MockResp::json(200, json!({ "prekeyCount": 16, "status": "ready" }))
        }
        ("POST", "/api/v1/e2ee/prekeys") => {
            *pub_srv.lock().unwrap() = Some(req.body_json());
            MockResp::json(200, json!({ "published": true, "prekeyCount": 17 }))
        }
        ("GET", "/api/v1/e2ee/prekeys/bob_peer_42") => {
            MockResp::json(200, json!({ "devices": [bundle_srv] }))
        }
        ("POST", "/api/v1/secret-chats/init") => {
            let b = req.body_json();
            let hdr: X3dhInitHeader =
                serde_json::from_value(b["x3dh_header"].clone()).expect("valid x3dh_header");
            *hdr_srv.lock().unwrap() = Some(hdr);
            MockResp::json(
                201,
                json!({ "chat_id": "sc_v260_alice_bob", "state": "requested" }),
            )
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t1_fa02_04_e2ee");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_alice_e2ee"));

    let st = dispatch_ok(&host, "telegram.server.e2eeStatus", json!({}));
    assert_eq!(st["supported"], true);
    assert_eq!(st["serverBacked"], true);
    assert_eq!(st["localSimulation"], false);

    let pub_res = dispatch_ok(&host, "telegram.server.publishPrekeys", json!({}));
    assert_eq!(pub_res["published"], true);
    assert_eq!(pub_res["serverBacked"], true);
    assert!(published_prekeys.lock().unwrap().is_some());

    let init = dispatch_ok(
        &host,
        "telegram.server.initSecretChat",
        json!({ "peerUserId": "bob_peer_42", "fetchPeerPrekeys": true }),
    );
    assert_eq!(init["chat_id"], "sc_v260_alice_bob");
    assert_eq!(init["localSimulation"], false);
    assert_eq!(init["responderSessionStored"], false);

    // Real Two-Host Alice encrypt -> Bob DoubleRatchetSession decrypt
    let plaintext = "Two-Host X3DH + Double Ratchet v2.6.0 🔐 禅意";
    let enc = dispatch_ok(
        &host,
        "telegram.e2ee.sendEncrypted",
        json!({ "chatId": "sc_v260_alice_bob", "plaintext": plaintext }),
    );
    assert_eq!(enc["localSimulation"], false);
    assert_eq!(enc["verifiedRoundtrip"], false);

    let dh_pub: [u8; 32] = decode_hex_bytes(enc["ratchetPubHex"].as_str().unwrap())
        .try_into()
        .unwrap();
    let nonce: [u8; 12] = decode_hex_bytes(enc["nonceHex"].as_str().unwrap())
        .try_into()
        .unwrap();
    let ciphertext = b64.decode(enc["ciphertextBase64"].as_str().unwrap()).unwrap();
    let wire_msg = EncryptedDrMessage {
        header: DrHeader {
            dh_pub,
            prev_chain_len: 0,
            msg_num: enc["msgNum"].as_u64().unwrap() as u32,
        },
        nonce,
        ciphertext,
    };

    let hdr = captured_hdr
        .lock()
        .unwrap()
        .clone()
        .expect("server captured x3dh_header");
    let sk_bob = x3dh_responder(
        &bob.identity_dh_secret,
        &bob.signed_prekey_secret,
        Some(&bob.one_time_prekey_secret),
        &hdr,
    )
    .expect("x3dh_responder");
    let mut bob_dr = DoubleRatchetSession::init_responder(sk_bob, bob.signed_prekey_secret);
    let decrypted = bob_dr
        .decrypt(&wire_msg, b"sc_v260_alice_bob")
        .expect("Bob decrypts Alice's ciphertext");
    assert_eq!(String::from_utf8(decrypted).unwrap(), plaintext);
}

#[test]
fn t1_fa02_05_resilience_attempt_fencing_and_pure_rust_machines() {
    let dir = TempDirGuard::new("t1_fa02_05_resilience");
    let host = dir.prod_host();

    // 1. Monotonic Attempt fencing & cross-scope isolation
    let a1 = dispatch_ok(
        &host,
        "resilience.nextAttempt",
        json!({ "scopeKey": "chat:501:history" }),
    );
    let a2 = dispatch_ok(
        &host,
        "resilience.nextAttempt",
        json!({ "scopeKey": "chat:501:history" }),
    );
    let b1 = dispatch_ok(
        &host,
        "resilience.nextAttempt",
        json!({ "scopeKey": "chat:502:history" }),
    );
    let id1 = a1["attemptId"].as_u64().unwrap();
    let id2 = a2["attemptId"].as_u64().unwrap();
    let id_b1 = b1["attemptId"].as_u64().unwrap();
    assert!(id2 > id1);

    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "chat:501:history", "attemptId": id1 })
        )["valid"],
        false
    );
    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "chat:501:history", "attemptId": id2 })
        )["valid"],
        true
    );
    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "chat:502:history", "attemptId": id_b1 })
        )["valid"],
        true
    );

    // bumpEpoch invalidates ALL active scopes globally
    let ep_before = a2["epoch"].as_u64().unwrap();
    let bumped = dispatch_ok(&host, "resilience.bumpEpoch", json!({}));
    assert!(bumped["epoch"].as_u64().unwrap() > ep_before);
    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "chat:501:history", "attemptId": id2, "epoch": ep_before })
        )["valid"],
        false
    );
    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "chat:502:history", "attemptId": id_b1, "epoch": ep_before })
        )["valid"],
        false
    );

    // 2. FollowMachine transitions (pure-Rust + RPC)
    let mut fm = FollowMachine::new();
    assert_eq!(fm.state(), &FollowState::Following);
    let _ = fm.step(FollowEvent::UserScrolled {
        at_bottom: false,
        screens_from_bottom: 2.0,
    });
    assert!(matches!(fm.state(), FollowState::Detached { far: true }));
    let _ = fm.step(FollowEvent::JumpToLatest);
    assert_eq!(fm.state(), &FollowState::Following);

    let follow_rpc = dispatch_ok(
        &host,
        "resilience.followStep",
        json!({
            "scopeKey": "chat:501",
            "event": "userScrolled",
            "atBottom": false,
            "screensFromBottom": 1.8
        }),
    );
    assert_eq!(follow_rpc["isFollowing"], false);
    assert_eq!(follow_rpc["showJumpToLatest"], true);

    // 3. LineReveal UTF-8 smooth reveal + reducedMotion instant snap
    let mut reveal = LineReveal::new(LineRevealConfig {
        refresh_hz: 60.0,
        end_drain_ms: 80.0,
        reduced_motion: false,
    });
    reveal.start_message("m1", "Hello 禅意 world!", false);
    reveal.tick(16.0);
    assert!(reveal.visible_text().is_char_boundary(reveal.visible_text().len()));
    reveal.finish();
    reveal.tick(200.0);
    assert_eq!(reveal.visible_text(), "Hello 禅意 world!");

    let snap_rpc = dispatch_ok(
        &host,
        "resilience.lineReveal",
        json!({
            "op": "start",
            "scopeKey": "lr_reduced",
            "messageId": "m2",
            "text": "Instant reduced-motion text 🌸",
            "reducedMotion": true
        }),
    );
    assert_eq!(snap_rpc["visibleText"], "Instant reduced-motion text 🌸");
    assert_eq!(snap_rpc["needsAnimationFrame"], false);

    // 4. TurnTpsCalculator (pure-Rust + RPC; streaming span = streamed_ms - first_token_ms)
    let steps = vec![
        StepTiming {
            output_tokens: 100,
            first_token_ms: Some(200),
            streamed_ms: Some(1200),
            finished: true,
        },
        StepTiming {
            output_tokens: 200,
            first_token_ms: Some(150),
            streamed_ms: Some(2150),
            finished: true,
        },
    ];
    let tps = TurnTpsCalculator::compute(&steps).expect("valid tps");
    assert!((tps - 100.0).abs() < 1e-6, "Expected 100.0 TPS, got {tps}");

    let tps_rpc = dispatch_ok(
        &host,
        "resilience.computeTps",
        json!({
            "steps": [
                { "outputTokens": 150, "firstTokenMs": 100, "streamedMs": 1600, "finished": true }
            ]
        }),
    );
    assert!((tps_rpc["tps"].as_f64().unwrap() - 100.0).abs() < 1e-6);
    assert_eq!(tps_rpc["allFinished"], true);
}

#[test]
fn t1_fa02_06_draft_journal_cold_restart_and_error_sanitizer() {
    let dir = TempDirGuard::new("t1_fa02_06_draft");
    let attachments = json!([{ "name": "spec.pdf", "bytes": 4096 }]).to_string();

    {
        let host = dir.prod_host();
        let saved = dispatch_ok(
            &host,
            "resilience.draftSave",
            json!({
                "accountId": "acct_u1",
                "chatId": 777,
                "text": "Draft reply with unicode 禅意 🌸",
                "replyToId": "msg-42",
                "attachmentsJson": attachments
            }),
        );
        assert_eq!(saved["saved"], true);
        assert!(saved["draftRev"].as_i64().unwrap() >= 1);
    }

    // Cold restart on prod WAL SQLite
    let host2 = dir.prod_host();
    let loaded = dispatch_ok(
        &host2,
        "resilience.draftLoad",
        json!({ "accountId": "acct_u1", "chatId": 777 }),
    );
    assert_eq!(loaded["found"], true);
    assert_eq!(loaded["text"], "Draft reply with unicode 禅意 🌸");
    assert_eq!(loaded["replyToId"], "msg-42");
    assert_eq!(loaded["attachmentsJson"], attachments);

    // Other account does not see acct_u1 draft
    let other = dispatch_ok(
        &host2,
        "resilience.draftLoad",
        json!({ "accountId": "acct_u2", "chatId": 777 }),
    );
    assert_eq!(other["found"], false);

    // Delete tombstones cleanly
    let del = dispatch_ok(
        &host2,
        "resilience.draftDelete",
        json!({ "accountId": "acct_u1", "chatId": 777 }),
    );
    assert_eq!(del["deleted"], true);
    let reloaded = dispatch_ok(
        &host2,
        "resilience.draftLoad",
        json!({ "accountId": "acct_u1", "chatId": 777 }),
    );
    assert_eq!(reloaded["found"], false);

    // Error sanitizer redacts query secret while keeping host + error class
    let san = dispatch_ok(
        &host2,
        "resilience.sanitizeError",
        json!({ "message": "HTTP 502 from https://connect.ombhrum.com/sync?token=top_secret_abc&v=2" }),
    );
    let sanitized = san["sanitized"].as_str().unwrap();
    assert!(!sanitized.contains("top_secret_abc"));
    assert!(sanitized.contains("connect.ombhrum.com"));
    assert!(sanitized.contains("[REDACTED]"));
}

#[test]
fn t1_fa04_03_download_media_cached_atomic_sha256_and_cold_restart() {
    let png_bytes: Vec<u8> = vec![
        0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44,
        0x52, 0xDE, 0xAD, 0xBE, 0xEF,
    ];
    let voice_bytes: Vec<u8> = b"OggS_voice_payload_v260_deterministic_bytes_123456".to_vec();
    let png_srv = png_bytes.clone();
    let voice_srv = voice_bytes.clone();
    let photo_hits = Arc::new(AtomicUsize::new(0));
    let photo_hits_srv = Arc::clone(&photo_hits);

    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/media/stream/media_photo_1") => {
            photo_hits_srv.fetch_add(1, Ordering::SeqCst);
            MockResp::bytes(200, "image/png", png_srv.clone())
        }
        ("GET", "/api/v1/media/stream/media_voice_1") => {
            MockResp::bytes(200, "audio/ogg", voice_srv.clone())
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let expected_sha = {
        let mut h = Sha256::new();
        h.update(b"media_photo_1");
        h.finalize()
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect::<String>()
    };

    let dir = TempDirGuard::new("t1_fa04_03_media_cache");
    let first_path: String;
    {
        let host = dir.prod_host();
        configure_host_endpoint(&host, &srv.base_url(), Some("tok_media_1"));

        let r1 = dispatch_ok(
            &host,
            "telegram.server.downloadMediaCached",
            json!({ "mediaId": "media_photo_1", "mimeType": "image/png" }),
        );
        assert_eq!(r1["cached"], false);
        assert_eq!(r1["byteSize"], png_bytes.len() as u64);
        assert_eq!(r1["sha256"], expected_sha);
        first_path = r1["localPath"].as_str().unwrap().to_string();
        assert_eq!(std::fs::read(&first_path).unwrap(), png_bytes);
        assert_eq!(photo_hits.load(Ordering::SeqCst), 1);

        // Second call hits disk cache with 0 additional HTTP fetches
        let r2 = dispatch_ok(
            &host,
            "telegram.server.downloadMediaCached",
            json!({ "mediaId": "media_photo_1" }),
        );
        assert_eq!(r2["cached"], true);
        assert_eq!(r2["localPath"], first_path);
        assert_eq!(photo_hits.load(Ordering::SeqCst), 1);

        // Voice download also caches atomically
        let rv = dispatch_ok(
            &host,
            "telegram.server.downloadMediaCached",
            json!({ "mediaId": "media_voice_1", "mimeType": "audio/ogg" }),
        );
        assert_eq!(rv["cached"], false);
        assert_eq!(rv["byteSize"], voice_bytes.len() as u64);
        assert_eq!(
            std::fs::read(rv["localPath"].as_str().unwrap()).unwrap(),
            voice_bytes
        );
    }

    // Cold restart hit with ZERO additional HTTP fetches
    let host2 = dir.prod_host();
    let r3 = dispatch_ok(
        &host2,
        "telegram.server.downloadMediaCached",
        json!({ "mediaId": "media_photo_1" }),
    );
    assert_eq!(r3["cached"], true);
    assert_eq!(r3["localPath"], first_path);
    assert_eq!(photo_hits.load(Ordering::SeqCst), 1);

    // Verify no leftover .tmp_* files in media_cache/
    for entry in std::fs::read_dir(dir.path().join("media_cache")).unwrap() {
        let name = entry.unwrap().file_name().to_string_lossy().to_string();
        assert!(!name.starts_with(".tmp_"), "Leaked temp file: {name}");
    }
}

#[test]
fn t1_fa04_05_im_parity_translate_instant_view_scheduled_topics_stories_wallet() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("POST", "/api/v1/messages/translate") => {
            let b = req.body_json();
            MockResp::json(
                200,
                json!({
                    "chatId": b["chat_id"],
                    "messageId": b["message_id"],
                    "targetLang": b["target_lang"],
                    "translatedText": "你好，法布施 v2.6.0"
                }),
            )
        }
        // Return 405 on GET /api/v1/iv/fetch to also prove POST fallback with JSON {url} works!
        ("GET", "/api/v1/iv/fetch") => MockResp::json(405, json!({ "error": "use_post" })),
        ("POST", "/api/v1/iv/fetch") => {
            let b = req.body_json();
            MockResp::json(
                200,
                json!({
                    "url": b["url"],
                    "title": "Fabushi v2.6.0 Release",
                    "siteName": "Fabushi",
                    "blocks": ["Block 1", "Block 2"]
                }),
            )
        }
        ("POST", "/api/v1/chats/503/scheduled") => MockResp::json(
            201,
            json!({ "id": "sched_1", "status": "scheduled", "text": req.body_json()["text"] }),
        ),
        ("GET", "/api/v1/chats/503/scheduled") => MockResp::json(
            200,
            json!({ "messages": [{ "id": "sched_1", "text": "Reminder" }] }),
        ),
        ("POST", "/api/v1/chats/503/scheduled/sched_1/send-now") => {
            MockResp::json(200, json!({ "sent": true, "id": "sched_1" }))
        }
        ("GET", "/api/v1/chats/503/topics") => MockResp::json(
            200,
            json!({ "topics": [{ "id": "t_10", "title": "Release Notes" }] }),
        ),
        ("POST", "/api/v1/chats/503/topics") => MockResp::json(
            201,
            json!({ "topic": { "id": "t_11", "title": req.body_json()["title"] } }),
        ),
        ("GET", "/api/v1/stories") => MockResp::json(
            200,
            json!({ "stories": [{ "id": "st_1", "author": "alice", "caption": "v2.6.0 live" }] }),
        ),
        ("GET", "/api/v1/wallet/balance") => MockResp::json(
            200,
            json!({ "stars_balance": 1200, "credits_balance": 25.5, "currency": "USD" }),
        ),
        ("GET", "/api/v1/wallet/transactions") => MockResp::json(
            200,
            json!({ "transactions": [{ "id": "tx_99", "amount": 500, "kind": "stars" }] }),
        ),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t1_fa04_05_im_parity");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_im_1"));

    let tr = dispatch_ok(
        &host,
        "telegram.server.translateMessage",
        json!({ "chatId": 503, "messageId": 99, "text": "Hello Fabushi", "targetLang": "zh" }),
    );
    assert_eq!(tr["translatedText"], "你好，法布施 v2.6.0");

    let iv = dispatch_ok(
        &host,
        "telegram.server.fetchInstantView",
        json!({ "url": "https://connect.ombhrum.com/blog/v260" }),
    );
    assert_eq!(iv["title"], "Fabushi v2.6.0 Release");
    assert_eq!(iv["blocks"].as_array().unwrap().len(), 2);

    // Unsafe scheme fails closed before HTTP
    let iv_err = dispatch_err(
        &host,
        "telegram.server.fetchInstantView",
        json!({ "url": "javascript:alert(1)" }),
    );
    assert!(iv_err.contains("INVALID_URL"), "Got: {iv_err}");

    let sch_send = dispatch_ok(
        &host,
        "telegram.server.sendScheduled",
        json!({ "chatId": 503, "text": "Reminder", "scheduleDate": 1_800_000_000 }),
    );
    assert_eq!(sch_send["id"], "sched_1");
    let sch_list = dispatch_ok(&host, "telegram.server.listScheduled", json!({ "chatId": 503 }));
    assert_eq!(sch_list["messages"].as_array().unwrap().len(), 1);
    let sch_now = dispatch_ok(
        &host,
        "telegram.server.sendScheduledNow",
        json!({ "chatId": 503, "messageId": "sched_1" }),
    );
    assert_eq!(sch_now["sent"], true);

    let topics = dispatch_ok(&host, "telegram.server.listTopics", json!({ "chatId": 503 }));
    assert_eq!(topics["topics"][0]["title"], "Release Notes");
    let new_topic = dispatch_ok(
        &host,
        "telegram.server.createTopic",
        json!({ "chatId": 503, "title": "Android UX" }),
    );
    assert_eq!(new_topic["topic"]["title"], "Android UX");

    let stories = dispatch_ok(&host, "telegram.server.listStories", json!({}));
    assert_eq!(stories["stories"][0]["id"], "st_1");

    let bal = dispatch_ok(&host, "telegram.server.walletBalance", json!({}));
    assert_eq!(bal["stars_balance"], 1200);
    let txs = dispatch_ok(
        &host,
        "telegram.server.walletTransactions",
        json!({ "limit": 10 }),
    );
    assert_eq!(txs["transactions"][0]["id"], "tx_99");
}

#[test]
fn t1_fa06_03_local_cards_sqlite_cold_restart_anchor_reconciliation() {
    let dir = TempDirGuard::new("t1_fa06_03_local_cards");
    {
        let host = dir.prod_host();
        let up1 = dispatch_ok(
            &host,
            "localCards.upsert",
            json!({
                "accountId": "acct_1",
                "chatId": 702,
                "cardId": "card_qr_1",
                "cardKind": "QrLogin",
                "anchorRemoteMsgId": 50,
                "status": "AwaitingUser",
                "payloadJson": { "qrUrl": "https://connect.ombhrum.com/qr/1" }
            }),
        );
        assert_eq!(up1["upserted"], true);
        assert_eq!(up1["card"]["anchorRemoteMsgId"], 50);

        // Second card anchored earlier at 20 + another account's card
        dispatch_ok(
            &host,
            "localCards.upsert",
            json!({
                "accountId": "acct_1",
                "chatId": 702,
                "cardId": "card_conn_0",
                "cardKind": "ConnectorAction",
                "anchorRemoteMsgId": 20,
                "status": "AwaitingUser",
                "payloadJson": { "connectionId": "conn_gh" }
            }),
        );
        dispatch_ok(
            &host,
            "localCards.upsert",
            json!({
                "accountId": "acct_2",
                "chatId": 702,
                "cardId": "card_other_acct",
                "cardKind": "QrLogin",
                "anchorRemoteMsgId": 10,
                "status": "AwaitingUser",
                "payloadJson": { "qrUrl": "https://other.example/qr" }
            }),
        );

        let upd = dispatch_ok(
            &host,
            "localCards.updateStatus",
            json!({ "accountId": "acct_1", "cardId": "card_qr_1", "status": "completed" }),
        );
        assert_eq!(upd["updated"], true);
        assert_eq!(upd["card"]["terminal"], true);
    }

    // Cold restart and verify chronological reconciliation with remoteMsgIds
    let host2 = dir.prod_host();
    let listed = dispatch_ok(
        &host2,
        "localCards.list",
        json!({
            "accountId": "acct_1",
            "chatId": 702,
            "remoteMsgIds": [10, 20, 50, 80]
        }),
    );
    assert_eq!(listed["count"], 2);
    assert_eq!(listed["cards"][0]["cardId"], "card_conn_0");
    assert_eq!(listed["cards"][1]["cardId"], "card_qr_1");
    assert_eq!(listed["cards"][1]["status"], "completed");

    let timeline = listed["reconciledTimeline"].as_array().unwrap();
    // Expect: remote(10), remote(20), local(card_conn_0), remote(50), local(card_qr_1), remote(80)
    assert_eq!(timeline.len(), 6);
    assert_eq!(timeline[0]["remoteMsgId"], 10);
    assert_eq!(timeline[1]["remoteMsgId"], 20);
    assert_eq!(timeline[2]["card"]["cardId"], "card_conn_0");
    assert_eq!(timeline[3]["remoteMsgId"], 50);
    assert_eq!(timeline[4]["card"]["cardId"], "card_qr_1");
    assert_eq!(timeline[5]["remoteMsgId"], 80);

    // Account isolation + clearAccount purges only acct_1
    let cleared = dispatch_ok(
        &host2,
        "localCards.clearAccount",
        json!({ "accountId": "acct_1" }),
    );
    assert_eq!(cleared["cleared"], true);
    assert_eq!(cleared["deletedCount"], 2);

    assert_eq!(
        dispatch_ok(
            &host2,
            "localCards.list",
            json!({ "accountId": "acct_1", "chatId": 702 })
        )["count"],
        0
    );
    assert_eq!(
        dispatch_ok(
            &host2,
            "localCards.list",
            json!({ "accountId": "acct_2", "chatId": 702 })
        )["count"],
        1
    );
}

#[test]
fn t1_fa07_03_marketplace_connector_diagnose_and_reconnect() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("POST", "/api/v1/marketplace/connections/conn_gh_1/diagnose") => {
            assert_eq!(req.header("authorization"), Some("Bearer tok_mkt_1"));
            MockResp::json(
                200,
                json!({
                    "connectionId": "conn_gh_1",
                    "healthy": false,
                    "status": "needs_reauth",
                    "reason": "token_expired",
                    "hasRefreshToken": true,
                    "needsReauth": true
                }),
            )
        }
        ("POST", "/api/v1/marketplace/connections/conn_gh_1/reconnect") => MockResp::json(
            200,
            json!({
                "connectionId": "conn_gh_1",
                "healthy": true,
                "status": "connected",
                "reauthUrl": Value::Null,
                "rotated": true
            }),
        ),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t1_fa07_03_connector");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_mkt_1"));

    let diag = dispatch_ok(
        &host,
        "marketplace.diagnoseConnection",
        json!({ "connectionId": "conn_gh_1" }),
    );
    assert_eq!(diag["status"], "needs_reauth");
    assert_eq!(diag["hasRefreshToken"], true);

    let recon = dispatch_ok(
        &host,
        "marketplace.reconnectConnection",
        json!({ "connectionId": "conn_gh_1", "authCode": "oauth_code_123" }),
    );
    assert_eq!(recon["status"], "connected");
    assert_eq!(recon["rotated"], true);
}

#[test]
fn t1_fa08_01_community_saved_feeds_and_cursor_pagination() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/community/communities") => MockResp::json(
            200,
            json!({
                "feeds": [
                    { "id": "following", "uri": "at://did:plc:1/app.bsky.feed.generator/following", "displayName": "Following" },
                    { "id": "discover", "uri": "at://did:plc:1/app.bsky.feed.generator/discover", "displayName": "Discover" },
                    { "id": "ai", "uri": "at://did:plc:1/app.bsky.feed.generator/ai-builders", "displayName": "AI Builders" }
                ]
            }),
        ),
        ("GET", "/api/v1/community/feed") => {
            let q = req.query_string();
            assert!(q.contains("feed="), "Expected feed= query param, got: {q}");
            if q.contains("cursor=cur_p2") {
                MockResp::json(
                    200,
                    json!({
                        "cursor": Value::Null,
                        "feed": [{ "post": { "uri": "at://did:plc:1/app.bsky.feed.post/p2", "text": "Page 2 post" } }]
                    }),
                )
            } else {
                MockResp::json(
                    200,
                    json!({
                        "cursor": "cur_p2",
                        "feed": [{ "post": { "uri": "at://did:plc:1/app.bsky.feed.post/p1", "text": "Page 1 post" } }]
                    }),
                )
            }
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t1_fa08_01_community_feeds");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_comm_1"));

    let feeds = dispatch_ok(&host, "community.getSavedFeeds", json!({}));
    assert_eq!(feeds["feeds"].as_array().unwrap().len(), 3);

    let p1 = dispatch_ok(
        &host,
        "community.getFeed",
        json!({ "feedUri": "at://did:plc:1/app.bsky.feed.generator/ai-builders", "limit": 20 }),
    );
    assert_eq!(p1["cursor"], "cur_p2");
    assert_eq!(
        p1["feed"][0]["post"]["uri"],
        "at://did:plc:1/app.bsky.feed.post/p1"
    );

    let p2 = dispatch_ok(
        &host,
        "community.getFeed",
        json!({
            "feedUri": "at://did:plc:1/app.bsky.feed.generator/ai-builders",
            "cursor": "cur_p2",
            "limit": 20
        }),
    );
    assert!(p2["cursor"].is_null());
    assert_eq!(
        p2["feed"][0]["post"]["uri"],
        "at://did:plc:1/app.bsky.feed.post/p2"
    );
}

#[test]
fn t1_fa08_03_community_create_post_engagement_toggles_and_bookmarks() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("POST", "/api/v1/community/posts") => {
            let b = req.body_json();
            assert_eq!(b["threadgate"], "following");
            assert_eq!(b["postgate"], "disable_quote");
            MockResp::json(
                201,
                json!({
                    "post": {
                        "id": "rkey_new_1",
                        "uri": "at://did:plc:alice/app.bsky.feed.post/rkey_new_1",
                        "text": b["text"],
                        "likeCount": 0,
                        "repostCount": 0
                    }
                }),
            )
        }
        ("POST", "/api/v1/community/posts/rkey_new_1/like") => {
            MockResp::json(200, json!({ "liked": true, "likeCount": 1 }))
        }
        ("POST", "/api/v1/community/posts/rkey_new_1/repost") => {
            MockResp::json(200, json!({ "reposted": true, "repostCount": 1 }))
        }
        ("POST", "/api/v1/community/posts/rkey_new_1/bookmark") => {
            MockResp::json(200, json!({ "bookmarked": true }))
        }
        ("GET", "/api/v1/community/bookmarks") => MockResp::json(
            200,
            json!({
                "bookmarks": [{
                    "uri": "at://did:plc:alice/app.bsky.feed.post/rkey_new_1",
                    "text": "Hello ATProto v2.6.0",
                    "bookmarked": true
                }]
            }),
        ),
        ("DELETE", "/api/v1/community/posts/rkey_new_1") => {
            MockResp::json(200, json!({ "deleted": true }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t1_fa08_03_community_eng");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_comm_2"));

    let created = dispatch_ok(
        &host,
        "community.createPost",
        json!({
            "text": "Hello ATProto v2.6.0",
            "threadgate": "following",
            "postgate": "disable_quote"
        }),
    );
    let uri = created["post"]["uri"].as_str().unwrap();
    assert_eq!(uri, "at://did:plc:alice/app.bsky.feed.post/rkey_new_1");

    assert_eq!(
        dispatch_ok(&host, "community.toggleLike", json!({ "uri": uri }))["liked"],
        true
    );
    assert_eq!(
        dispatch_ok(&host, "community.toggleRepost", json!({ "uri": uri }))["reposted"],
        true
    );
    assert_eq!(
        dispatch_ok(&host, "community.toggleBookmark", json!({ "uri": uri }))["bookmarked"],
        true
    );

    let bms = dispatch_ok(&host, "community.getBookmarks", json!({}));
    assert_eq!(bms["bookmarks"][0]["uri"], uri);

    let del = dispatch_ok(&host, "community.deletePost", json!({ "uri": uri }));
    assert_eq!(del["deleted"], true);
}

#[test]
fn t1_fa08_04_community_thread_notifications_search_profile_lists_bots_report() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/community/posts/rkey_th_1") => MockResp::json(
            200,
            json!({
                "post": { "uri": "at://did:plc:a/app.bsky.feed.post/rkey_th_1", "text": "Root" },
                "replies": [{ "post": { "uri": "at://did:plc:b/app.bsky.feed.post/rkey_r1", "text": "Reply 1" } }]
            }),
        ),
        ("GET", "/api/v1/community/notifications") => MockResp::json(
            200,
            json!({
                "notifications": [{ "id": "n1", "reason": "like", "actorHandle": "bob.bsky.social" }]
            }),
        ),
        ("GET", "/api/v1/community/search") => {
            assert!(req.query_string().contains("q=fabushi"));
            MockResp::json(
                200,
                json!({
                    "posts": [{ "uri": "at://did:plc:a/app.bsky.feed.post/s1", "text": "Fabushi search hit" }]
                }),
            )
        }
        ("GET", "/api/v1/community/actors/alice.bsky.social") => MockResp::json(
            200,
            json!({
                "did": "did:plc:alice",
                "handle": "alice.bsky.social",
                "displayName": "Alice",
                "followersCount": 420
            }),
        ),
        ("POST", "/api/v1/community/actors/alice.bsky.social/follow") => {
            MockResp::json(200, json!({ "following": true }))
        }
        ("GET", "/api/v1/community/lists") => MockResp::json(
            200,
            json!({
                "lists": [{ "id": "list_1", "uri": "at://did:plc:a/app.bsky.graph.list/l1", "name": "Builders" }]
            }),
        ),
        ("GET", "/api/v1/community/identities") => MockResp::json(
            200,
            json!({
                "bots": [{ "id": "bot_zen", "did": "did:plc:botzen1", "handle": "zen.bots.fabushi", "companionChatId": 8801 }]
            }),
        ),
        ("POST", "/api/v1/community/signals") => {
            let b = req.body_json();
            assert_eq!(b["kind"], "report");
            assert_eq!(b["reason_type"], "spam");
            MockResp::json(201, json!({ "reported": true, "signalId": "sig_1" }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t1_fa08_04_community_all");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_comm_3"));

    let thread = dispatch_ok(
        &host,
        "community.getPostThread",
        json!({ "uri": "at://did:plc:a/app.bsky.feed.post/rkey_th_1", "depth": 4 }),
    );
    assert_eq!(thread["replies"].as_array().unwrap().len(), 1);

    let notifs = dispatch_ok(&host, "community.getNotifications", json!({ "limit": 20 }));
    assert_eq!(notifs["notifications"][0]["reason"], "like");

    let search = dispatch_ok(&host, "community.search", json!({ "q": "fabushi" }));
    assert_eq!(search["posts"][0]["text"], "Fabushi search hit");

    let prof = dispatch_ok(
        &host,
        "community.getProfile",
        json!({ "actor": "alice.bsky.social" }),
    );
    assert_eq!(prof["followersCount"], 420);

    let follow = dispatch_ok(
        &host,
        "community.toggleFollow",
        json!({ "actor": "alice.bsky.social", "follow": true }),
    );
    assert_eq!(follow["following"], true);

    let lists = dispatch_ok(&host, "community.listLists", json!({}));
    assert_eq!(lists["lists"][0]["name"], "Builders");

    let bots = dispatch_ok(&host, "community.listBots", json!({}));
    assert_eq!(bots["bots"][0]["did"], "did:plc:botzen1");

    let report = dispatch_ok(
        &host,
        "community.modReport",
        json!({
            "subjectUri": "at://did:plc:bad/app.bsky.feed.post/spam1",
            "reasonType": "spam",
            "reason": "Unwanted spam"
        }),
    );
    assert_eq!(report["reported"], true);
}

#[test]
fn t1_fa09_01_billing_plans_summary_and_usage_limits() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/billing/plans") => MockResp::json(
            200,
            json!({
                "plans": [
                    { "id": "free", "name": "Free", "priceMonthlyCents": 0 },
                    { "id": "go", "name": "Go", "priceMonthlyCents": 1200 },
                    { "id": "go_plus", "name": "Go Plus", "priceMonthlyCents": 2800 },
                    { "id": "go_team", "name": "Go Teams", "priceMonthlyCents": 4500, "minSeats": 2 },
                    { "id": "credits", "name": "Credits", "priceMonthlyCents": 0 }
                ]
            }),
        ),
        ("GET", "/api/v1/billing/summary") => {
            assert_eq!(req.header("authorization"), Some("Bearer tok_bill_1"));
            MockResp::json(
                200,
                json!({
                    "planId": "go",
                    "status": "active",
                    "creditBalanceCents": 2400,
                    "currency": "USD"
                }),
            )
        }
        ("GET", "/api/v1/billing/usage/limits") => MockResp::json(
            200,
            json!({
                "fiveHour": { "usedPpm": 250_000, "limitPpm": 1_000_000, "resetsAt": "2026-12-05T09:00:00Z" },
                "weekly": { "usedPpm": 400_000, "limitPpm": 1_000_000, "resetsAt": "2026-12-08T00:00:00Z" },
                "monthly": { "usedPpm": 610_000, "limitPpm": 1_000_000, "resetsAt": "2027-01-01T00:00:00Z" }
            }),
        ),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t1_fa09_01_billing_read");
    let host = dir.prod_host();

    // billing.plans works logged-out (optional auth)
    configure_host_endpoint(&host, &srv.base_url(), None);
    let plans = dispatch_ok(&host, "billing.plans", json!({}));
    assert_eq!(plans["plans"].as_array().unwrap().len(), 5);

    // billing.summary fails closed when logged out
    let no_auth = dispatch_err(&host, "billing.summary", json!({}));
    assert!(no_auth.contains("AUTH_REQUIRED"), "Got: {no_auth}");

    // Authenticated summary + usage limits
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_bill_1"));
    let summary = dispatch_ok(&host, "billing.summary", json!({}));
    assert_eq!(summary["planId"], "go");
    assert_eq!(summary["creditBalanceCents"], 2400);

    let limits = dispatch_ok(&host, "billing.usageLimits", json!({}));
    assert_eq!(limits["fiveHour"]["usedPpm"], 250_000);
    assert_eq!(limits["weekly"]["usedPpm"], 400_000);
    assert_eq!(limits["monthly"]["usedPpm"], 610_000);
}

#[test]
fn t1_fa09_02_billing_multi_rail_checkout_iap_redeem_prefs_cancel() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("POST", "/api/v1/billing/checkout/subscription") => {
            let b = req.body_json();
            MockResp::json(
                200,
                json!({
                    "checkoutUrl": format!("https://pay.fabushi.example/sub/{}?rail={}", b["plan_id"].as_str().unwrap(), b["rail"].as_str().unwrap()),
                    "plan_id": b["plan_id"],
                    "seat_count": b["seat_count"]
                }),
            )
        }
        ("POST", "/api/v1/billing/checkout/credits") => {
            let b = req.body_json();
            MockResp::json(
                200,
                json!({
                    "checkoutUrl": format!("https://pay.fabushi.example/credits?rail={}", b["rail"].as_str().unwrap()),
                    "amount_cents": b["amount_cents"],
                    "amount_usd_micros": b["amount_usd_micros"]
                }),
            )
        }
        ("POST", "/api/v1/billing/iap/verify") => {
            let b = req.body_json();
            assert_eq!(b["platform"], "google_play");
            assert_eq!(b["product_id"], "fabushi_go_monthly");
            assert_eq!(b["purchase_token"], "gp_tok_ok_1");
            MockResp::json(200, json!({ "verified": true, "planId": "go" }))
        }
        ("POST", "/api/v1/billing/subscription/pay-with-credit") => {
            MockResp::json(200, json!({ "paid": true, "planId": req.body_json()["plan_id"] }))
        }
        ("POST", "/api/v1/billing/redeem") => {
            MockResp::json(200, json!({ "redeemed": true, "code": req.body_json()["code"] }))
        }
        ("POST", "/api/v1/billing/extra-usage") => {
            MockResp::json(200, json!({ "enabled": req.body_json()["enabled"] }))
        }
        ("PUT", "/api/v1/billing/auto-recharge") => MockResp::json(
            200,
            json!({
                "enabled": req.body_json()["enabled"],
                "threshold_cents": req.body_json()["threshold_cents"],
                "amount_cents": req.body_json()["amount_cents"]
            }),
        ),
        ("POST", "/api/v1/billing/subscription/cancel") => {
            MockResp::json(200, json!({ "cancelled": true }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t1_fa09_02_billing_mut");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_bill_2"));

    // Multi-rail checkout (go_teams normalizes to go_team)
    let sub_alipay = dispatch_ok(
        &host,
        "billing.checkoutSubscription",
        json!({ "planId": "go_teams", "rail": "alipay", "seats": 3 }),
    );
    assert_eq!(sub_alipay["plan_id"], "go_team");
    assert_eq!(sub_alipay["seat_count"], 3);

    let sub_wechat = dispatch_ok(
        &host,
        "billing.checkoutSubscription",
        json!({ "planId": "go_plus", "rail": "wechat" }),
    );
    assert!(sub_wechat["checkoutUrl"].as_str().unwrap().contains("rail=wechat"));

    let cred_stripe = dispatch_ok(
        &host,
        "billing.checkoutCredits",
        json!({ "amountCents": 2000, "rail": "stripe" }),
    );
    assert_eq!(cred_stripe["amount_cents"], 2000);
    assert_eq!(cred_stripe["amount_usd_micros"], 20_000_000);

    let iap = dispatch_ok(
        &host,
        "billing.verifyIap",
        json!({
            "platform": "google_play",
            "productId": "fabushi_go_monthly",
            "purchaseToken": "gp_tok_ok_1",
            "orderId": "GPA.1234"
        }),
    );
    assert_eq!(iap["verified"], true);

    let pwc = dispatch_ok(
        &host,
        "billing.payWithCredit",
        json!({ "planId": "go", "seats": 1 }),
    );
    assert_eq!(pwc["paid"], true);

    let red = dispatch_ok(
        &host,
        "billing.redeemCode",
        json!({ "code": "FABUSHI-V260-GIFT" }),
    );
    assert_eq!(red["redeemed"], true);

    let eu = dispatch_ok(
        &host,
        "billing.updateExtraUsage",
        json!({ "enabled": true, "monthlyCapCents": 5000 }),
    );
    assert_eq!(eu["enabled"], true);

    let ar = dispatch_ok(
        &host,
        "billing.updateAutoRecharge",
        json!({ "enabled": true, "thresholdCents": 500, "amountCents": 2000 }),
    );
    assert_eq!(ar["threshold_cents"], 500);
    assert_eq!(ar["amount_cents"], 2000);

    let prefs = dispatch_ok(
        &host,
        "billing.updatePreferences",
        json!({
            "extraUsageEnabled": true,
            "autoRechargeEnabled": true,
            "thresholdCents": 300,
            "amountCents": 1500
        }),
    );
    assert_eq!(prefs["ok"], true);
    assert_eq!(prefs["extraUsage"]["enabled"], true);
    assert_eq!(prefs["autoRecharge"]["amount_cents"], 1500);

    let cancel = dispatch_ok(
        &host,
        "billing.cancelSubscription",
        json!({ "immediate": false, "reason": "testing" }),
    );
    assert_eq!(cancel["cancelled"], true);
}

#[test]
fn t1_fa09_03_billing_budgets_scoped_api_keys_byok_and_csv_export() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/billing/budgets") => MockResp::json(
            200,
            json!({ "budgets": [{ "id": "pol_1", "name": "Eng Cap", "monthly_limit_cents": 5000 }] }),
        ),
        ("POST", "/api/v1/billing/budgets") => MockResp::json(
            201,
            json!({ "id": "pol_1", "monthly_limit_cents": req.body_json()["monthly_limit_cents"] }),
        ),
        ("PATCH", "/api/v1/billing/budgets/pol_1") => MockResp::json(
            200,
            json!({ "id": "pol_1", "updated": true }),
        ),
        ("DELETE", "/api/v1/billing/budgets/pol_1") => {
            MockResp::json(200, json!({ "deleted": true }))
        }
        ("POST", "/api/v1/billing/api-keys") => MockResp::json(
            201,
            json!({
                "id": "key_1",
                "name": req.body_json()["name"],
                "secret_once": "fb_sk_live_0011223344",
                "prefix": "fb_sk_live_"
            }),
        ),
        ("GET", "/api/v1/billing/api-keys") => MockResp::json(
            200,
            json!({ "apiKeys": [{ "id": "key_1", "name": "CI Key", "prefix": "fb_sk_live_" }] }),
        ),
        ("DELETE", "/api/v1/billing/api-keys/key_1") => {
            MockResp::json(200, json!({ "revoked": true }))
        }
        ("POST", "/api/v1/billing/byok-providers") => MockResp::json(
            201,
            json!({ "slug": req.body_json()["slug"], "saved": true }),
        ),
        ("GET", "/api/v1/billing/byok-providers") => MockResp::json(
            200,
            json!({ "providers": [{ "slug": "openrouter-team", "protocol": "openai_compat" }] }),
        ),
        ("DELETE", "/api/v1/billing/byok-providers/openrouter-team") => {
            MockResp::json(200, json!({ "deleted": true }))
        }
        ("GET", "/api/v1/billing/usage/export") => MockResp::bytes(
            200,
            "text/csv; charset=utf-8",
            b"timestamp,model,input_tokens,output_tokens,cost_cents\n2026-12-04T12:00:00Z,gpt-5.2,1000,500,12\n".to_vec(),
        )
        .with_header("Content-Disposition", "attachment; filename=\"usage-2026-12.csv\""),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t1_fa09_03_billing_enterprise");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_bill_3"));

    let b_create = dispatch_ok(
        &host,
        "billing.upsertBudget",
        json!({ "name": "Eng Cap", "monthlyLimitCents": 5000, "workspaceId": "ws_1" }),
    );
    assert_eq!(b_create["id"], "pol_1");
    let b_patch = dispatch_ok(
        &host,
        "billing.upsertBudget",
        json!({ "policyId": "pol_1", "monthlyLimitCents": 8000, "workspaceId": "ws_1" }),
    );
    assert_eq!(b_patch["updated"], true);
    let b_list = dispatch_ok(&host, "billing.listBudgets", json!({ "workspaceId": "ws_1" }));
    assert_eq!(b_list["budgets"].as_array().unwrap().len(), 1);
    let b_del = dispatch_ok(&host, "billing.deleteBudget", json!({ "policyId": "pol_1" }));
    assert_eq!(b_del["deleted"], true);

    let k_new = dispatch_ok(
        &host,
        "billing.createApiKey",
        json!({ "name": "CI Key", "scopes": ["chat:read", "chat:write"] }),
    );
    assert!(k_new["secret_once"].as_str().unwrap().starts_with("fb_sk_"));
    let k_list = dispatch_ok(&host, "billing.listApiKeys", json!({}));
    assert_eq!(k_list["apiKeys"][0]["prefix"], "fb_sk_live_");
    let k_rev = dispatch_ok(&host, "billing.revokeApiKey", json!({ "keyId": "key_1" }));
    assert_eq!(k_rev["revoked"], true);

    let byok_up = dispatch_ok(
        &host,
        "billing.upsertByok",
        json!({
            "slug": "openrouter-team",
            "providerKind": "openai_compat",
            "baseUrl": "https://openrouter.ai/api/v1",
            "apiKeySecret": "sk-or-v1-secret-999999"
        }),
    );
    assert_eq!(byok_up["saved"], true);
    let byok_list = dispatch_ok(&host, "billing.listByok", json!({}));
    assert_eq!(byok_list["providers"][0]["slug"], "openrouter-team");
    let byok_del = dispatch_ok(
        &host,
        "billing.deleteByok",
        json!({ "slug": "openrouter-team" }),
    );
    assert_eq!(byok_del["deleted"], true);

    let csv = dispatch_ok(
        &host,
        "billing.exportUsageCsv",
        json!({ "days": 30, "format": "csv" }),
    );
    assert_eq!(csv["filename"], "usage-2026-12.csv");
    assert!(csv["csv"]
        .as_str()
        .unwrap()
        .starts_with("timestamp,model,input_tokens,output_tokens,cost_cents\n"));
}

#[test]
fn t1_fa09_04_apple_content_hub_all_10_catalog_and_creations_routes() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        // NOTE: catalog.list("all") hits GET /api/v1/catalog (NOT /api/v1/catalog/all)!
        ("GET", "/api/v1/catalog") => MockResp::json(
            200,
            json!({ "items": [{ "id": "book_1", "category": "books", "status": "published" }] }),
        ),
        ("GET", "/api/v1/catalog/books") => MockResp::json(
            200,
            json!({ "items": [{ "id": "book_1", "category": "books", "title": "Zen Reader" }] }),
        ),
        ("GET", "/api/v1/catalog/music") => MockResp::json(
            200,
            json!({ "items": [{ "id": "track_1", "category": "music", "title": "Lotus Ambient" }] }),
        ),
        ("GET", "/api/v1/catalog/games") => MockResp::json(
            200,
            json!({ "items": [{ "id": "game_1", "category": "games", "title": "Go Master" }] }),
        ),
        ("GET", "/api/v1/catalog/appstore") => MockResp::json(
            200,
            json!({ "items": [{ "id": "global-dharma", "category": "appstore", "title": "Global Dandelion" }] }),
        ),
        ("GET", "/api/v1/creations/book_1") => {
            MockResp::json(200, json!({ "id": "book_1", "title": "Zen Reader" }))
        }
        ("PUT", "/api/v1/catalog/book_1/state") => {
            MockResp::json(200, json!({ "saved": true, "progress": req.body_json()["progress"] }))
        }
        ("POST", "/api/v1/catalog/book_1/reviews") => {
            let b = req.body_json();
            MockResp::json(201, json!({ "reviewId": "rev_1", "rating": b["rating"] }))
        }
        ("GET", "/api/v1/catalog/game_1/leaderboard") => MockResp::json(
            200,
            json!({ "entries": [{ "rank": 1, "displayName": "Alice", "score": 9800 }] }),
        ),
        ("GET", "/api/v1/creations/my") => MockResp::json(
            200,
            json!({ "creations": [{ "id": "cr_1", "title": "My Book", "status": "draft" }] }),
        ),
        ("POST", "/api/v1/creations") => MockResp::json(
            201,
            json!({ "id": "cr_1", "title": req.body_json()["title"], "status": "draft" }),
        ),
        ("PUT", "/api/v1/creations/cr_1") => MockResp::json(
            200,
            json!({ "id": "cr_1", "title": req.body_json()["title"], "revision": 2 }),
        ),
        ("POST", "/api/v1/creations/cr_1/submit-review") => {
            MockResp::json(200, json!({ "id": "cr_1", "status": "pending_review" }))
        }
        ("POST", "/api/v1/creations/cr_1/unpublish") => {
            MockResp::json(200, json!({ "id": "cr_1", "status": "draft" }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t1_fa09_04_content_hub");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_hub_1"));

    // 1. catalog.list across "all" + 4 verticals
    let all = dispatch_ok(&host, "catalog.list", json!({ "category": "all" }));
    assert_eq!(all["items"][0]["id"], "book_1");
    for (cat, expected_id) in [
        ("books", "book_1"),
        ("music", "track_1"),
        ("games", "game_1"),
        ("appstore", "global-dharma"),
    ] {
        let res = dispatch_ok(&host, "catalog.list", json!({ "category": cat }));
        assert_eq!(res["items"][0]["id"], expected_id);
    }

    // 2-5. getItem, updateItemState, submitReview, getLeaderboard
    assert_eq!(
        dispatch_ok(&host, "catalog.getItem", json!({ "itemId": "book_1" }))["title"],
        "Zen Reader"
    );
    let st = dispatch_ok(
        &host,
        "catalog.updateItemState",
        json!({ "itemId": "book_1", "progress": 0.42, "bookmarked": true }),
    );
    assert_eq!(st["saved"], true);
    let rev = dispatch_ok(
        &host,
        "catalog.submitReview",
        json!({ "itemId": "book_1", "rating": 5, "body": "Excellent!" }),
    );
    assert_eq!(rev["rating"], 5);
    let lb = dispatch_ok(
        &host,
        "catalog.getLeaderboard",
        json!({ "itemId": "game_1", "limit": 10 }),
    );
    assert_eq!(lb["entries"][0]["score"], 9800);

    // 6-10. creations.{create, list, update, submitReview, unpublish}
    let cr = dispatch_ok(
        &host,
        "creations.create",
        json!({ "kind": "book", "title": "My Book", "summary": "Draft v1" }),
    );
    assert_eq!(cr["status"], "draft");
    let cr_list = dispatch_ok(&host, "creations.list", json!({}));
    assert_eq!(cr_list["creations"].as_array().unwrap().len(), 1);
    let cr_upd = dispatch_ok(
        &host,
        "creations.update",
        json!({ "creationId": "cr_1", "title": "My Book Revised", "expectedRevision": 1 }),
    );
    assert_eq!(cr_upd["revision"], 2);
    let cr_sub = dispatch_ok(
        &host,
        "creations.submitReview",
        json!({ "creationId": "cr_1", "visibility": "public" }),
    );
    assert_eq!(cr_sub["status"], "pending_review");
    let cr_unpub = dispatch_ok(
        &host,
        "creations.unpublish",
        json!({ "creationId": "cr_1" }),
    );
    assert_eq!(cr_unpub["status"], "draft");

    // Verify exact path for catalog.list("all") was GET /api/v1/catalog
    assert!(srv
        .recorded()
        .iter()
        .any(|r| r.method == "GET" && r.path_only() == "/api/v1/catalog"));
}

#[test]
fn t1_fa10_03_feature_info_v260_parity_and_c_abi_ffi_lifecycle() {
    let dir = TempDirGuard::new("t1_fa10_03_feature_info");

    // Prod host reports 2.7.0
    {
        let prod = dir.prod_host();
        let info = dispatch_ok(&prod, "feature.info", json!({}));
        assert_eq!(info["platform"], "android");
        assert_eq!(info["protocolVersion"], "2");
        assert_eq!(info["runtimeVersion"], "2.7.0");
        assert_eq!(info["desktopParityVersion"], "2.7.1");
        assert_eq!(info["desktopParityCommit"], "f4dbe5462d");
        assert_eq!(info["sqliteWal"], true);
    }

    // Test host reports 2.7.0-test
    {
        let test_h = dir.test_host();
        let info = dispatch_ok(&test_h, "feature.info", json!({}));
        assert_eq!(info["runtimeVersion"], "2.7.0-test");
        assert_eq!(info["desktopParityVersion"], "2.7.1");
        assert_eq!(info["desktopParityCommit"], "f4dbe5462d");
    }

    // Real C-ABI FFI lifecycle (prod + test handles + null pointer safety + post-destroy rejection)
    let c_dir = CString::new(dir.path().to_str().unwrap()).unwrap();
    let prod_handle = unsafe { mahayana_app_host_create(c_dir.as_ptr()) };
    assert!(prod_handle > 0);
    let test_handle = unsafe { mahayana_app_host_create_test(c_dir.as_ptr()) };
    assert!(test_handle > 0 && test_handle != prod_handle);

    let c_req = CString::new(json!({ "method": "feature.info", "params": {} }).to_string()).unwrap();
    let ptr = unsafe { mahayana_app_host_dispatch_with_handle(prod_handle, c_req.as_ptr()) };
    assert!(!ptr.is_null());
    let resp_str = unsafe { CStr::from_ptr(ptr).to_str().unwrap().to_string() };
    unsafe { mahayana_app_host_free_string(ptr) };
    let parsed: Value = serde_json::from_str(&resp_str).unwrap();
    assert_eq!(parsed["ok"], true);
    assert_eq!(parsed["result"]["runtimeVersion"], "2.7.0");

    // Null request pointer fails closed without crashing
    let null_ptr = unsafe { mahayana_app_host_dispatch_with_handle(prod_handle, std::ptr::null()) };
    assert!(!null_ptr.is_null());
    let null_resp: Value = serde_json::from_str(unsafe { CStr::from_ptr(null_ptr).to_str().unwrap() }).unwrap();
    unsafe { mahayana_app_host_free_string(null_ptr) };
    assert_eq!(null_resp["ok"], false);

    // Destroy handle and verify post-destroy dispatch fails closed
    mahayana_app_host_destroy(prod_handle);
    mahayana_app_host_destroy(test_handle);
    let closed_ptr = unsafe { mahayana_app_host_dispatch_with_handle(prod_handle, c_req.as_ptr()) };
    assert!(!closed_ptr.is_null());
    let closed_resp: Value = serde_json::from_str(unsafe { CStr::from_ptr(closed_ptr).to_str().unwrap() }).unwrap();
    unsafe { mahayana_app_host_free_string(closed_ptr) };
    assert_eq!(closed_resp["ok"], false);
    assert!(closed_resp["error"]
        .as_str()
        .unwrap()
        .contains("Invalid or closed"));
}

// ============================================================================
// TIER 2 — Boundary Value Analysis & Corner Cases (16 Tests)
// ============================================================================

#[test]
fn t2_fa01_01_custom_theme_css_injection_guard_and_oversize_fallback() {
    let dir = TempDirGuard::new("t2_fa01_01_theme_guard");
    let host = dir.prod_host();

    // 5 adversarial inputs (E01)
    let mut css_url = valid_12_slot_theme_json("bad-1", "Bad1", "dark");
    css_url["canvas"] = json!("#1a1a1a; background: url(javascript:alert(1))");

    let mut css_expr = valid_12_slot_theme_json("bad-2", "Bad2", "dark");
    css_expr["accent"] = json!("expression(alert(1))");

    let mut missing_danger = valid_12_slot_theme_json("bad-3", "Bad3", "dark");
    missing_danger.as_object_mut().unwrap().remove("danger");

    let mut bad_hex = valid_12_slot_theme_json("bad-4", "Bad4", "dark");
    bad_hex["surface"] = json!("#gggggg");

    let oversized = format!(
        "{{\"id\":\"big\",\"name\":\"Big\",\"canvas\":\"#1a1a1a\",\"pad\":\"{}\"}}",
        "x".repeat(70_000)
    );

    for (label, raw_json, expected_code) in [
        ("css_url", css_url.to_string(), "CSS_INJECTION_ATTEMPT"),
        ("css_expr", css_expr.to_string(), "CSS_INJECTION_ATTEMPT"),
        ("missing_danger", missing_danger.to_string(), "MISSING_SLOT"),
        ("bad_hex", bad_hex.to_string(), "INVALID_HEX"),
        ("oversized", oversized, "PAYLOAD_TOO_LARGE"),
    ] {
        let v = dispatch_ok(
            &host,
            "theme.validateCustomJson",
            json!({ "json": raw_json }),
        );
        assert_eq!(v["valid"], false, "Case '{label}' MUST fail validation: {v}");
        assert_eq!(v["errorCode"], expected_code, "Case '{label}': {v}");
        assert_eq!(v["fallbackCanvas"], "#1a1a1a");

        // saveCustomJson MUST reject with ok=false and persist nothing
        let err = dispatch_err(
            &host,
            "theme.saveCustomJson",
            json!({ "json": raw_json }),
        );
        assert!(err.contains(expected_code), "save error for '{label}': {err}");
    }
    assert_eq!(dispatch_ok(&host, "theme.listCustomThemes", json!({}))["count"], 0);

    // Enforce exact 32-theme cap
    for i in 0..32 {
        let t = valid_12_slot_theme_json(&format!("theme-{i:02}"), &format!("Theme {i}"), "dark");
        let saved = dispatch_ok(&host, "theme.saveCustomJson", json!({ "json": t.to_string() }));
        assert_eq!(saved["saved"], true);
    }
    let t33 = valid_12_slot_theme_json("theme-32", "Theme 32", "dark");
    let cap_err = dispatch_err(&host, "theme.saveCustomJson", json!({ "json": t33.to_string() }));
    assert!(cap_err.contains("THEME_LIMIT_EXCEEDED"), "Got: {cap_err}");
}

#[test]
fn t2_fa02_03_e2ee_fail_closed_501_and_404_zero_local_simulation() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/e2ee/status") | ("GET", "/api/v1/e2ee/prekeys/count") => {
            MockResp::json(501, json!({ "error": "e2ee_not_implemented" }))
        }
        ("POST", "/api/v1/e2ee/prekeys") => {
            MockResp::json(501, json!({ "error": "e2ee_not_implemented" }))
        }
        ("POST", "/api/v1/secret-chats/init") | ("GET", "/api/v1/e2ee/prekeys/peer_99") => {
            MockResp::json(404, json!({ "error": "peer_prekeys_missing" }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t2_fa02_03_e2ee_501");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_e2ee_fail"));

    let st = dispatch_ok(&host, "telegram.server.e2eeStatus", json!({}));
    assert_eq!(st["supported"], false);
    assert_eq!(st["available"], false);
    assert_eq!(st["localSimulation"], false);
    assert_eq!(st["serverBacked"], false);
    assert_eq!(st["httpStatus"], 501);

    let pub_err = dispatch_err(&host, "telegram.server.publishPrekeys", json!({}));
    assert!(pub_err.contains("E2EE_UNSUPPORTED_BY_SERVER"), "Got: {pub_err}");

    let init_err = dispatch_err(
        &host,
        "telegram.server.initSecretChat",
        json!({ "peerUserId": "peer_99", "fetchPeerPrekeys": true }),
    );
    assert!(init_err.contains("E2EE_UNSUPPORTED_BY_SERVER"), "Got: {init_err}");

    // Strict local createSecretChat with requireServerPrekey=true also fails closed
    let local_err = dispatch_err(
        &host,
        "telegram.e2ee.createSecretChat",
        json!({ "chatId": "sc_none", "peerName": "Bob", "requireServerPrekey": true }),
    );
    assert!(
        local_err.contains("E2EE_PEER_PREKEY_REQUIRED"),
        "Got: {local_err}"
    );
}

#[test]
fn t2_fa02_04_sanitize_error_1000_char_utf8_boundary_and_all_secret_classes() {
    let dir = TempDirGuard::new("t2_fa02_04_sanitizer");
    let host = dir.prod_host();

    // 1. 3,500-char string with multi-byte UTF-8 emojis straddling char index 997..1003
    let prefix = "A".repeat(995);
    let long_input = format!("{prefix}🌸禅意🚀{}", "B".repeat(2500));
    let trunc = dispatch_ok(
        &host,
        "resilience.sanitizeError",
        json!({ "message": long_input }),
    );
    assert_eq!(trunc["truncated"], true);
    let out = trunc["sanitized"].as_str().unwrap();
    assert!(out.chars().count() <= 1000);
    assert!(out.ends_with("..."));

    // 2. All 6 secret classes redacted + idempotent f(f(x)) == f(x)
    let raw = concat!(
        "URL https://u:super_secret_pw@proxy.local:8080/v1?token=secret_tok_99&api_key=sk-live-secret12345&access_token=acc_secret_77 ",
        "Header Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload_secret.sig ",
        "X-Api-Key: fb_sk_live_987654321 ",
        "JSON {\"password\":\"json_pw_42\",\"refreshToken\":\"rt_secret_88\"} ",
        "-----BEGIN PRIVATE KEY-----\nMIIEvQIBADANBgkqhkiG9w0\n-----END PRIVATE KEY-----"
    );
    let r1 = sanitize_error(raw, DEFAULT_MAX_ERROR_CHARS);
    for secret in [
        "super_secret_pw",
        "secret_tok_99",
        "sk-live-secret12345",
        "acc_secret_77",
        "eyJhbGciOi",
        "payload_secret",
        "fb_sk_live_987654321",
        "json_pw_42",
        "rt_secret_88",
        "MIIEvQIBADANBgkqhkiG9w0",
    ] {
        assert!(
            !r1.sanitized.contains(secret),
            "Secret '{secret}' leaked in sanitized output: {}",
            r1.sanitized
        );
    }
    assert!(r1.sanitized.contains("[REDACTED_PEM_KEY]"));
    let r2 = sanitize_error(&r1.sanitized, DEFAULT_MAX_ERROR_CHARS);
    assert_eq!(r2.sanitized, r1.sanitized);
    assert_eq!(r2.redaction_count, 0);
}

#[test]
fn t2_fa02_05_zero_plaintext_wal_disk_forensics_auth_passcode_local_cards() {
    let pw = "S3cr3tPass_v260_DiskCheck!";
    let pin = "739184";
    let vault_secret = "VaultSecret_999_NoDiskLeak";
    let salt_b64 = generate_split_key_salt_b64();
    let fast_kdf = Argon2KdfParamsDto {
        m_cost_kib: 1024,
        t_cost: 1,
        p_cost: 1,
    };
    let (verifier, _) = derive_split_key_v2_b64(pw, &salt_b64, fast_kdf).unwrap();
    let salt_srv = salt_b64.clone();
    let ver_srv = verifier.clone();

    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/auth/kdf-params") => MockResp::json(
            200,
            json!({
                "auth_version": 2,
                "auth_salt_b64": salt_srv,
                "kdf_params": { "m_cost_kib": 1024, "t_cost": 1, "p_cost": 1 }
            }),
        ),
        ("POST", "/api/v1/auth/login") => {
            assert_eq!(req.body_json()["auth_verifier_b64"], ver_srv);
            MockResp::json(
                200,
                json!({
                    "token": "tok_forensics_1",
                    "user_id": 7,
                    "username": "forensics_user",
                    "first_name": "Forensics",
                    "session_id": "sess_f1"
                }),
            )
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t2_fa02_05_disk_forensics");
    {
        let host = dir.prod_host();
        configure_host_endpoint(&host, &srv.base_url(), None);
        dispatch_ok(
            &host,
            "telegram.server.login",
            json!({ "username": "forensics_user", "password": pw }),
        );
        let pset = dispatch_ok(&host, "telegram.auth.passcodeSet", json!({ "passcode": pin }));
        assert_eq!(pset["passcodeEnabled"], true);
        assert_eq!(
            dispatch_ok(&host, "telegram.auth.passcodeVerify", json!({ "passcode": pin }))["valid"],
            true
        );
        assert_eq!(
            dispatch_ok(&host, "telegram.auth.passcodeVerify", json!({ "passcode": "000000" }))["valid"],
            false
        );

        // Upsert VaultLogin card containing secret fields — Rust MUST recursively strip secrets before SQLite write!
        let card = dispatch_ok(
            &host,
            "localCards.upsert",
            json!({
                "accountId": "acct_f1",
                "chatId": 900,
                "cardId": "card_vault_1",
                "cardKind": "VaultLogin",
                "anchorRemoteMsgId": 12,
                "payloadJson": {
                    "site": "portal.example",
                    "password": vault_secret,
                    "apiKey": "sk-live-never-persist-12345678",
                    "hasTotp": true
                }
            }),
        );
        assert_eq!(card["secretsStripped"], true);
        assert_eq!(card["card"]["payload"]["hasTotp"], true);
        assert!(card["card"]["payload"].get("password").is_none());
    }

    assert_no_plaintext_bytes_on_disk(dir.path(), pw);
    assert_no_plaintext_bytes_on_disk(dir.path(), pin);
    assert_no_plaintext_bytes_on_disk(dir.path(), vault_secret);
    assert_no_plaintext_bytes_on_disk(dir.path(), "sk-live-never-persist-12345678");
}

#[test]
fn t2_fa02_06_offline_closed_loopback_failover_without_lock_poisoning() {
    let dir = TempDirGuard::new("t2_fa02_06_offline");
    let host = Arc::new(dir.prod_host());
    configure_host_endpoint(&host, &closed_loopback_url(), Some("tok_offline_1"));

    let h_net1 = Arc::clone(&host);
    let h_net2 = Arc::clone(&host);
    let h_local = Arc::clone(&host);

    let t1 = thread::spawn(move || dispatch_err(&h_net1, "billing.summary", json!({})));
    let t2 = thread::spawn(move || dispatch_err(&h_net2, "community.getFeed", json!({})));
    let t3 = thread::spawn(move || {
        let saved = dispatch_ok(
            &h_local,
            "resilience.draftSave",
            json!({ "accountId": "acct_off", "chatId": 33, "text": "Offline safe draft" }),
        );
        assert_eq!(saved["saved"], true);
        dispatch_ok(
            &h_local,
            "resilience.draftLoad",
            json!({ "accountId": "acct_off", "chatId": 33 }),
        )
    });

    let err1 = t1.join().expect("net thread 1");
    let err2 = t2.join().expect("net thread 2");
    let draft = t3.join().expect("local thread 3");
    assert!(!err1.is_empty() && err1.chars().count() <= 1000);
    assert!(!err2.is_empty() && err2.chars().count() <= 1000);
    assert_eq!(draft["found"], true);
    assert_eq!(draft["text"], "Offline safe draft");
}

#[test]
fn t2_fa04_06_download_media_cached_path_traversal_oversize_and_500_atomicity() {
    let big_body = vec![0xABu8; 4096];
    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/media/stream/big_file_1") => {
            MockResp::bytes(200, "application/octet-stream", big_body.clone())
        }
        ("GET", "/api/v1/media/stream/broken_500") => {
            MockResp::json(500, json!({ "error": "upstream_crash" }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t2_fa04_06_media_bounds");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_media_bounds"));

    // 1. Path traversal / slash / NUL rejected before network or disk
    for bad_id in ["../../etc/passwd", "a/b", "a\\b", "bad\0id", ""] {
        let err = dispatch_err(
            &host,
            "telegram.server.downloadMediaCached",
            json!({ "mediaId": bad_id }),
        );
        assert!(
            err.contains("INVALID_MEDIA_ID") || err.contains("required"),
            "Unexpected error for '{bad_id}': {err}"
        );
    }
    assert!(
        srv.recorded().is_empty(),
        "Traversal mediaIds must fail BEFORE hitting HTTP!"
    );

    // 2. Oversize guard fails closed without writing final cache file
    let over_err = dispatch_err(
        &host,
        "telegram.server.downloadMediaCached",
        json!({ "mediaId": "big_file_1", "maxBytes": 1024 }),
    );
    assert!(over_err.contains("MEDIA_TOO_LARGE"), "Got: {over_err}");

    // 3. HTTP 500 fails closed leaving zero files in media_cache/
    let err_500 = dispatch_err(
        &host,
        "telegram.server.downloadMediaCached",
        json!({ "mediaId": "broken_500" }),
    );
    assert!(err_500.contains("500"), "Got: {err_500}");

    let cache_dir = dir.path().join("media_cache");
    if cache_dir.exists() {
        let leftover: Vec<_> = std::fs::read_dir(&cache_dir).unwrap().collect();
        assert!(leftover.is_empty(), "Unexpected leftover cache entries: {leftover:?}");
    }
}

#[test]
fn t2_fa05_02_03_resilience_queue_routine_run_refusal_reorder_100_cap_and_edit_hold_expiry() {
    let dir = TempDirGuard::new("t2_fa05_02_03_queue");
    let host = dir.prod_host();

    // 1. E08 routine-run steer refusal via RPC
    let enq = dispatch_ok(
        &host,
        "resilience.queueStep",
        json!({
            "scopeKey": "chat:620",
            "nowMs": 1_000,
            "event": { "kind": "enqueue", "id": "q_routine_1", "text": "Interrupt now" }
        }),
    );
    assert_eq!(enq["items"].as_array().unwrap().len(), 1);

    let refused = dispatch_ok(
        &host,
        "resilience.queueStep",
        json!({
            "scopeKey": "chat:620",
            "nowMs": 1_100,
            "activeTurnRoutine": true,
            "event": { "kind": "steer", "id": "q_routine_1" }
        }),
    );
    let eval = &refused["steerEvaluation"];
    assert_eq!(eval["canSteer"], false);
    assert_eq!(eval["steered"], false);
    assert_eq!(eval["steerRefused"], true);
    assert_eq!(eval["keptQueued"], true);
    assert_eq!(eval["fallbackReason"], "routine-run");
    assert_eq!(eval["badgeLabel"], ROUTINE_STEER_BADGE);
    assert_eq!(eval["tooltip"], ROUTINE_STEER_TOOLTIP);
    // Item remains queued!
    assert_eq!(refused["items"].as_array().unwrap().len(), 1);

    // 2. Pure-Rust QueueMachine: exact 100-item reorder cap & edit-hold / mutation-timeout guard
    let make_prompt = |id: &str, text: String, ts: u64| QueuedPrompt {
        id: id.to_string(),
        text,
        delivery: Delivery::Queue,
        agent: None,
        model: None,
        enqueued_at_ms: ts,
    };
    let mut qm = QueueMachine::new();
    let mut ids_100 = Vec::new();
    for i in 0..QUEUE_REORDER_LIMIT {
        let id = format!("item_{i:03}");
        ids_100.push(id.clone());
        let _ = qm.enqueue(make_prompt(&id, format!("msg {i}"), 1_000 + i as u64), 1_000 + i as u64);
    }
    let mut reversed_100 = ids_100.clone();
    reversed_100.reverse();
    let ok_eff = qm.reorder(reversed_100.clone(), 2_000);
    assert!(
        ok_eff.iter().any(|e| matches!(e, QueueEffect::MutationStarted { .. })),
        "Reorder at exact QUEUE_REORDER_LIMIT=100 must succeed: {ok_eff:?}"
    );

    // Item #101 -> reorder with 101 IDs exceeds QUEUE_REORDER_LIMIT (100) and fails closed
    let _ = qm.enqueue(make_prompt("item_100", "msg 100".into(), 2_100), 2_100);
    let mut ids_101 = reversed_100.clone();
    ids_101.push("item_100".to_string());
    let err_eff = qm.reorder(ids_101, 2_200);
    assert!(
        err_eff.iter().any(|e| matches!(e, QueueEffect::MutationError { .. })),
        "Reorder above QUEUE_REORDER_LIMIT=100 must fail closed: {err_eff:?}"
    );

    // Edit-while-mutating + mutation timeout expiry & edit-hold window constant verification
    assert_eq!(QUEUE_EDIT_HOLD_MS, 600_000);
    let mut qm2 = QueueMachine::new();
    let _ = qm2.enqueue(make_prompt("e1", "edit target".into(), 10_000), 10_000);
    let _ = qm2.begin_edit("e1".to_string(), "draft stash".to_string());
    assert!(qm2.on_tick(10_000 + MUTATION_TIMEOUT_SECS * 1000 - 1).is_empty());
    let timeout_eff = qm2.on_tick(10_000 + MUTATION_TIMEOUT_SECS * 1000);
    assert!(
        timeout_eff.iter().any(|e| matches!(e, QueueEffect::MutationTimedOut { .. })),
        "Mutation must time out at MUTATION_TIMEOUT_SECS: {timeout_eff:?}"
    );
    let drained = qm2.drain_next();
    assert_eq!(drained.expect("drained item").id, "e1");
}

#[test]
fn t2_fa06_03_local_cards_terminal_immutability_and_multi_takeover_preservation() {
    let dir = TempDirGuard::new("t2_fa06_03_cards_immut");
    let host = dir.prod_host();

    // Upsert takeover #1 and mark it terminal "completed"
    dispatch_ok(
        &host,
        "localCards.upsert",
        json!({
            "accountId": "acct_e11",
            "chatId": 710,
            "cardId": "card_tk_1",
            "cardKind": "BrowserLivePreview",
            "anchorRemoteMsgId": 10,
            "status": "AwaitingUser",
            "payloadJson": { "url": "https://portal.example/step1" }
        }),
    );
    dispatch_ok(
        &host,
        "localCards.updateStatus",
        json!({ "accountId": "acct_e11", "cardId": "card_tk_1", "status": "completed" }),
    );

    // Attempting to mutate terminal card via updateStatus fails closed (E11)
    let immut_err = dispatch_err(
        &host,
        "localCards.updateStatus",
        json!({ "accountId": "acct_e11", "cardId": "card_tk_1", "status": "AwaitingUser" }),
    );
    assert!(immut_err.contains("TERMINAL_CARD_IMMUTABLE"), "Got: {immut_err}");

    // Upserting another takeover reusing the same cardId MUST preserve card_tk_1 untouched and allocate a new ID
    let second = dispatch_ok(
        &host,
        "localCards.upsert",
        json!({
            "accountId": "acct_e11",
            "chatId": 710,
            "cardId": "card_tk_1",
            "cardKind": "BrowserLivePreview",
            "anchorRemoteMsgId": 20,
            "status": "AwaitingUser",
            "payloadJson": { "url": "https://portal.example/step2" }
        }),
    );
    assert_eq!(second["preservedTerminalCardId"], "card_tk_1");
    let new_id = second["cardId"].as_str().unwrap();
    assert!(new_id.starts_with("card_tk_1_takeover_"), "Got: {new_id}");

    // Both cards coexist intact in SQLite
    let list = dispatch_ok(
        &host,
        "localCards.list",
        json!({ "accountId": "acct_e11", "chatId": 710 }),
    );
    assert_eq!(list["count"], 2);
    assert_eq!(list["cards"][0]["cardId"], "card_tk_1");
    assert_eq!(list["cards"][0]["status"], "completed");
    assert_eq!(list["cards"][1]["cardId"], new_id);
    assert_eq!(list["cards"][1]["status"], "AwaitingUser");

    // Invalid cardKind fails closed
    let bad_kind = dispatch_err(
        &host,
        "localCards.upsert",
        json!({ "accountId": "acct_e11", "chatId": 710, "cardKind": "FakeCard" }),
    );
    assert!(bad_kind.contains("INVALID_CARD_KIND"), "Got: {bad_kind}");
}

#[test]
fn t2_fa07_04_connector_401_403_needs_reauth_non_wiping_and_refresh_preserved() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("POST", "/api/v1/marketplace/connections/conn_gh_401/diagnose") => {
            MockResp::json(401, json!({ "error": "oauth_token_expired" }))
        }
        ("POST", "/api/v1/marketplace/connections/conn_gh_403/diagnose") => {
            MockResp::json(403, json!({ "error": "scope_revoked" }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t2_fa07_04_conn_401");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("primary_session_tok_must_survive"));

    for (cid, expected_status) in [("conn_gh_401", 401), ("conn_gh_403", 403)] {
        let res = dispatch_ok(
            &host,
            "marketplace.diagnoseConnection",
            json!({ "connectionId": cid }),
        );
        assert_eq!(res["ok"], false);
        assert_eq!(res["healthy"], false);
        assert_eq!(res["status"], "needs_reauth");
        assert_eq!(res["needsReauth"], true);
        assert_eq!(res["refreshTokenPreserved"], true);
        assert_eq!(res["httpStatus"], expected_status);
    }

    // Primary Telegram session MUST remain completely intact (non-wiping transport!)
    let sess = dispatch_ok(&host, "telegram.server.session", json!({}));
    assert_eq!(sess["authenticated"], true);
    assert_eq!(sess["token"], "primary_session_tok_must_survive");
}

#[test]
fn t2_fa08_01_02_community_ozone_no_override_and_embed_depth_2_normalization() {
    let deep_quote = json!({
        "$type": "app.bsky.embed.record#view",
        "record": {
            "uri": "at://did:plc:1/app.bsky.feed.post/q1",
            "value": { "text": "Depth 1 quote" },
            "embeds": [{
                "$type": "app.bsky.embed.record#view",
                "record": {
                    "uri": "at://did:plc:2/app.bsky.feed.post/q2",
                    "value": { "text": "Depth 2 quote" },
                    "embeds": [{
                        "$type": "app.bsky.embed.record#view",
                        "record": {
                            "uri": "at://did:plc:3/app.bsky.feed.post/q3",
                            "value": { "text": "SECRET_DEPTH_3_MUST_TRUNCATE" }
                        }
                    }]
                }
            }]
        }
    });

    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/community/feed") => MockResp::json(
            200,
            json!({
                "feed": [
                    {
                        "post": {
                            "uri": "at://did:plc:1/app.bsky.feed.post/hard_takedown",
                            "text": "Taken down content",
                            "labels": [{ "val": "!takedown" }]
                        }
                    },
                    {
                        "post": {
                            "uri": "at://did:plc:1/app.bsky.feed.post/hard_suspend",
                            "text": "Suspended content",
                            "labels": [{ "val": "!suspend" }]
                        }
                    },
                    {
                        "post": {
                            "uri": "at://did:plc:1/app.bsky.feed.post/hard_hide",
                            "text": "Hidden content",
                            "labels": [{ "val": "!hide" }]
                        }
                    },
                    {
                        "post": {
                            "uri": "at://did:plc:1/app.bsky.feed.post/soft_warn",
                            "text": "Graphic warning post",
                            "labels": [{ "val": "graphic-media" }]
                        }
                    },
                    {
                        "post": {
                            "uri": "at://did:plc:1/app.bsky.feed.post/nested_quotes",
                            "text": "Root post",
                            "embed": deep_quote
                        }
                    }
                ]
            }),
        ),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t2_fa08_01_02_ozone");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_ozone_1"));

    // Even if viewer prefs attempt to set "!takedown"/"!suspend"/"!hide" to "show"/"ignore",
    // Ozone ContentHider MUST enforce hidden=true, noOverride=true, revealed=false!
    let feed = dispatch_ok(
        &host,
        "community.getFeed",
        json!({
            "viewerLabelPrefs": {
                "!takedown": "show",
                "!suspend": "ignore",
                "!hide": "show",
                "graphic-media": "warn"
            }
        }),
    );
    let items = feed["feed"].as_array().unwrap();
    for idx in 0..3 {
        let hider = &items[idx]["post"]["contentHider"];
        assert_eq!(hider["hidden"], true, "Hard label idx={idx}: {hider}");
        assert_eq!(hider["noOverride"], true, "Hard label idx={idx}: {hider}");
        assert_eq!(hider["revealed"], false, "Hard label idx={idx}: {hider}");
    }
    // Soft warning label remains overridable
    let soft_hider = &items[3]["post"]["contentHider"];
    assert_eq!(soft_hider["noOverride"], false);

    // Depth-2 quote recursion guard strips depth-3 text
    let nested = &items[4]["post"];
    assert_eq!(nested["embedTruncated"], true);
    assert_eq!(nested["embedDepthCapped"], true);
    assert!(!nested.to_string().contains("SECRET_DEPTH_3_MUST_TRUNCATE"));
}

#[test]
fn t2_fa08_03_community_pwi_no_unauthenticated_and_404_blob_fail_closed() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/community/feed") => MockResp::json(
            200,
            json!({
                "feed": [{
                    "post": {
                        "uri": "at://did:plc:pwi/app.bsky.feed.post/pwi1",
                        "text": "PRIVATE_PWI_BODY_SHOULD_HIDE_WHEN_LOGGED_OUT",
                        "labels": [{ "val": "!no-unauthenticated" }],
                        "embed": { "$type": "app.bsky.embed.images#view", "images": [{ "alt": "secret" }] }
                    }
                }]
            }),
        ),
        ("GET", "/api/v1/media/stream/takedown_blob_404")
        | ("GET", "/api/v1/media/download/takedown_blob_404")
        | ("GET", "/api/v1/media/takedown_blob_404") => {
            MockResp::json(404, json!({ "error": "blob_taken_down" }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t2_fa08_03_pwi");
    let host = dir.prod_host();

    // Logged-out viewer: PWI blanks text, removes embeds, disables copy/embed/translate
    configure_host_endpoint(&host, &srv.base_url(), None);
    let logged_out = dispatch_ok(&host, "community.getFeed", json!({}));
    let p_out = &logged_out["feed"][0]["post"];
    assert_eq!(p_out["pwiRestricted"], true);
    assert_eq!(p_out["pwiHidden"], true);
    assert_eq!(p_out["allowCopy"], false);
    assert_eq!(p_out["allowEmbed"], false);
    assert_eq!(p_out["allowTranslate"], false);
    assert_eq!(p_out["text"], "");
    assert!(p_out.get("embed").is_none());

    // Authenticated viewer: PWI allows viewing + copy/embed/translate
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_pwi_authed"));
    let authed = dispatch_ok(&host, "community.getFeed", json!({}));
    let p_in = &authed["feed"][0]["post"];
    assert_eq!(p_in["pwiRestricted"], true);
    assert_eq!(p_in["allowCopy"], true);
    assert_eq!(p_in["text"], "PRIVATE_PWI_BODY_SHOULD_HIDE_WHEN_LOGGED_OUT");

    // 404 taken-down blob fails closed cleanly
    let blob_err = dispatch_err(
        &host,
        "telegram.server.downloadMediaCached",
        json!({ "mediaId": "takedown_blob_404" }),
    );
    assert!(blob_err.contains("404"), "Got: {blob_err}");
}

#[test]
fn t2_fa08_04_community_blocked_user_403_non_wiping_fail_closed() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("POST", "/api/v1/community/posts")
        | ("POST", "/api/v1/community/posts/rkey_blk/like")
        | ("POST", "/api/v1/community/posts/rkey_blk/repost")
        | ("POST", "/api/v1/community/actors/did%3Aplc%3Ablocked99/follow") => MockResp::json(
            403,
            json!({ "error": "Cannot interact with a blocked user" }),
        ),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t2_fa08_04_blocked");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_keep_alive_403"));

    let e_post = dispatch_err(
        &host,
        "community.createPost",
        json!({ "text": "Reply to blocked", "replyToUri": "at://did:plc:blocked99/app.bsky.feed.post/rkey_blk" }),
    );
    assert!(e_post.contains("Cannot interact with a blocked user"), "Got: {e_post}");

    let e_like = dispatch_err(
        &host,
        "community.toggleLike",
        json!({ "uri": "at://did:plc:blocked99/app.bsky.feed.post/rkey_blk" }),
    );
    assert!(e_like.contains("Cannot interact with a blocked user"), "Got: {e_like}");

    // Primary session MUST survive 403
    let sess = dispatch_ok(&host, "telegram.server.session", json!({}));
    assert_eq!(sess["authenticated"], true);
    assert_eq!(sess["token"], "tok_keep_alive_403");
}

#[test]
fn t2_fa09_01_billing_zero_negative_balance_and_strict_amount_seat_validation() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/billing/summary") => MockResp::json(
            200,
            json!({
                "planId": "free",
                "creditBalanceCents": 0,
                "extraUsageEnabled": false
            }),
        ),
        ("GET", "/api/v1/billing/usage/limits") => MockResp::json(
            200,
            json!({
                "fiveHour": { "usedPpm": 1_000_000, "limitPpm": 1_000_000, "resetsAt": "2026-12-05T10:00:00Z" }
            }),
        ),
        ("POST", "/api/v1/billing/subscription/pay-with-credit") => MockResp::json(
            402,
            json!({ "error": "insufficient_credits", "message": "Balance cannot go negative" }),
        ),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t2_fa09_01_billing_bounds");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_bill_zero"));

    // Strict local validation BEFORE HTTP: negative/zero/float/overflow amounts, invalid seats/plans/rails
    let e_neg = dispatch_err(
        &host,
        "billing.checkoutCredits",
        json!({ "amountCents": -100, "rail": "stripe" }),
    );
    assert!(e_neg.contains("INVALID_AMOUNT"), "Got: {e_neg}");

    let e_zero = dispatch_err(
        &host,
        "billing.checkoutCredits",
        json!({ "amountCents": 0, "rail": "stripe" }),
    );
    assert!(e_zero.contains("INVALID_AMOUNT"), "Got: {e_zero}");

    let e_float = dispatch_err(
        &host,
        "billing.checkoutCredits",
        json!({ "amountCents": 12.5, "rail": "stripe" }),
    );
    assert!(e_float.contains("INVALID_AMOUNT"), "Got: {e_float}");

    let e_seats = dispatch_err(
        &host,
        "billing.checkoutSubscription",
        json!({ "planId": "go_teams", "rail": "stripe", "seats": 0 }),
    );
    assert!(e_seats.contains("INVALID_SEAT_COUNT"), "Got: {e_seats}");

    let e_plan = dispatch_err(
        &host,
        "billing.checkoutSubscription",
        json!({ "planId": "ultra_fake", "rail": "stripe" }),
    );
    assert!(e_plan.contains("INVALID_PLAN_ID"), "Got: {e_plan}");

    let e_rail = dispatch_err(
        &host,
        "billing.checkoutSubscription",
        json!({ "planId": "go", "rail": "crypto_scam" }),
    );
    assert!(e_rail.contains("INVALID_PAYMENT_RAIL"), "Got: {e_rail}");

    // Zero HTTP requests made for any of the 6 invalid inputs!
    assert!(srv.recorded().is_empty());

    // Zero-balance overdraft returns HTTP 402 cleanly without wiping session
    let e_402 = dispatch_err(
        &host,
        "billing.payWithCredit",
        json!({ "planId": "go" }),
    );
    assert!(e_402.contains("402") || e_402.contains("insufficient_credits"), "Got: {e_402}");

    let lim = dispatch_ok(&host, "billing.usageLimits", json!({}));
    assert_eq!(lim["fiveHour"]["usedPpm"], 1_000_000);
    assert_eq!(lim["fiveHour"]["resetsAt"], "2026-12-05T10:00:00Z");
}

#[test]
fn t2_fa09_02_billing_revoked_fb_sk_401_and_workspace_403_non_wiping() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("DELETE", "/api/v1/billing/api-keys/key_rev_1") => {
            // Verify fb_sk_ sends BOTH Authorization: Bearer and x-api-key headers
            assert_eq!(req.header("authorization"), Some("Bearer fb_sk_revoked_1234"));
            assert_eq!(req.header("x-api-key"), Some("fb_sk_revoked_1234"));
            MockResp::json(401, json!({ "error": "api_key_revoked" }))
        }
        ("POST", "/api/v1/billing/budgets") => {
            assert_eq!(req.header("x-workspace-id"), Some("ws_forbidden"));
            MockResp::json(403, json!({ "error": "workspace_mismatch" }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t2_fa09_02_fb_sk");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("primary_user_tok_intact"));

    let e401 = dispatch_err(
        &host,
        "billing.revokeApiKey",
        json!({ "keyId": "key_rev_1", "apiKey": "fb_sk_revoked_1234" }),
    );
    assert!(e401.contains("401") || e401.contains("api_key_revoked"), "Got: {e401}");
    // Sanitized error MUST NOT leak the fb_sk_ token!
    assert!(!e401.contains("fb_sk_revoked_1234"));

    let e403 = dispatch_err(
        &host,
        "billing.upsertBudget",
        json!({ "workspaceId": "ws_forbidden", "monthlyLimitCents": 1000 }),
    );
    assert!(e403.contains("403") || e403.contains("workspace_mismatch"), "Got: {e403}");

    // Primary session MUST NOT be wiped by 401/403 on billing routes!
    let sess = dispatch_ok(&host, "telegram.server.session", json!({}));
    assert_eq!(sess["authenticated"], true);
    assert_eq!(sess["token"], "primary_user_tok_intact");
}

#[test]
fn t2_fa09_03_billing_invalid_iap_payload_400_and_duplicate_redeem_409() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("POST", "/api/v1/billing/iap/verify") => {
            MockResp::json(400, json!({ "error": "invalid_receipt" }))
        }
        ("POST", "/api/v1/billing/redeem") => {
            MockResp::json(409, json!({ "error": "code_already_redeemed" }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t2_fa09_03_iap_400");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_iap_neg"));

    // Empty purchaseToken fails closed locally before HTTP
    let e_empty = dispatch_err(
        &host,
        "billing.verifyIap",
        json!({ "platform": "google_play", "productId": "fabushi_go_monthly", "purchaseToken": "" }),
    );
    assert!(e_empty.contains("INVALID_IAP_PAYLOAD"), "Got: {e_empty}");
    assert!(srv.recorded().is_empty());

    // Tampered token -> HTTP 400 fails closed
    let e_400 = dispatch_err(
        &host,
        "billing.verifyIap",
        json!({ "platform": "google_play", "productId": "fabushi_go_monthly", "purchaseToken": "tampered_tok" }),
    );
    assert!(e_400.contains("400") || e_400.contains("invalid_receipt"), "Got: {e_400}");

    // Duplicate redeem -> HTTP 409 fails closed
    let e_409 = dispatch_err(
        &host,
        "billing.redeemCode",
        json!({ "code": "USED-2026" }),
    );
    assert!(e_409.contains("409") || e_409.contains("code_already_redeemed"), "Got: {e_409}");
}

#[test]
fn t2_fa09_04_content_hub_invalid_category_rating_and_draft_catalog_isolation() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/catalog") => MockResp::json(
            200,
            json!({
                "items": [{ "id": "pub_1", "title": "Published Book", "status": "published", "visibility": "public" }]
            }),
        ),
        ("GET", "/api/v1/creations/my") => MockResp::json(
            200,
            json!({
                "creations": [
                    { "id": "c_draft", "status": "draft" },
                    { "id": "c_pending", "status": "pending_review" },
                    { "id": "c_rejected", "status": "rejected" },
                    { "id": "c_unlisted", "status": "unlisted" },
                    { "id": "pub_1", "status": "published" }
                ]
            }),
        ),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t2_fa09_04_hub_bounds");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_hub_neg"));

    // Invalid categories fail closed BEFORE HTTP
    for bad_cat in ["", "../secret", "movies", "books/../../admin"] {
        let err = dispatch_err(&host, "catalog.list", json!({ "category": bad_cat }));
        assert!(err.contains("INVALID_CATEGORY"), "For '{bad_cat}', got: {err}");
    }
    // Invalid ratings (0, 6 -> INVALID_RATING; -1 -> integer 1..=5 rejection) fail closed BEFORE HTTP
    for bad_rating in [0, 6] {
        let err = dispatch_err(
            &host,
            "catalog.submitReview",
            json!({ "itemId": "pub_1", "rating": bad_rating }),
        );
        assert!(err.contains("INVALID_RATING"), "For {bad_rating}, got: {err}");
    }
    let neg_err = dispatch_err(
        &host,
        "catalog.submitReview",
        json!({ "itemId": "pub_1", "rating": -1 }),
    );
    assert!(
        neg_err.contains("INVALID_RATING") || neg_err.contains("1..=5"),
        "For -1, got: {neg_err}"
    );
    assert!(srv.recorded().is_empty());

    // Public catalog strictly returns published item; creations.list returns all 5 owner items
    let cat = dispatch_ok(&host, "catalog.list", json!({ "category": "all" }));
    let cat_items = cat["items"].as_array().unwrap();
    assert_eq!(cat_items.len(), 1);
    assert_eq!(cat_items[0]["id"], "pub_1");

    let mine = dispatch_ok(&host, "creations.list", json!({}));
    assert_eq!(mine["creations"].as_array().unwrap().len(), 5);
}

// ============================================================================
// TIER 3 — Cross-Feature Pairwise Combinations (4 Tests)
// ============================================================================

#[test]
fn t3_pair_04_billing_iap_verify_to_upgraded_usage_limits_and_csv_export() {
    let plan = Arc::new(Mutex::new("free".to_string()));
    let plan_srv = Arc::clone(&plan);
    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path_only()) {
        ("POST", "/api/v1/billing/iap/verify") => {
            *plan_srv.lock().unwrap() = "go".to_string();
            MockResp::json(200, json!({ "verified": true, "planId": "go" }))
        }
        ("GET", "/api/v1/billing/summary") => {
            let cur = plan_srv.lock().unwrap().clone();
            MockResp::json(
                200,
                json!({
                    "planId": cur,
                    "status": if cur == "free" { "inactive" } else { "active" }
                }),
            )
        }
        ("GET", "/api/v1/billing/usage/limits") => {
            let cur = plan_srv.lock().unwrap().clone();
            let used = if cur == "free" { 950_000 } else { 150_000 };
            MockResp::json(
                200,
                json!({
                    "fiveHour": { "usedPpm": used, "limitPpm": 1_000_000, "resetsAt": "2026-12-05T11:00:00Z" }
                }),
            )
        }
        ("GET", "/api/v1/billing/usage/export") => MockResp::bytes(
            200,
            "text/csv",
            b"timestamp,plan,tokens,cost_cents\n2026-12-05T04:00:00Z,go,4200,4\n".to_vec(),
        ),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t3_pair_04_iap_upgrade");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_pair_04"));

    // Start on free (95% exhausted)
    assert_eq!(dispatch_ok(&host, "billing.summary", json!({}))["planId"], "free");
    assert_eq!(
        dispatch_ok(&host, "billing.usageLimits", json!({}))["fiveHour"]["usedPpm"],
        950_000
    );

    // Verify Google Play IAP -> atomically upgrades plan & drops quota utilization < 25%
    let iap = dispatch_ok(
        &host,
        "billing.verifyIap",
        json!({
            "platform": "google_play",
            "productId": "fabushi_go_monthly",
            "purchaseToken": "gp_tok_pair04"
        }),
    );
    assert_eq!(iap["verified"], true);

    assert_eq!(dispatch_ok(&host, "billing.summary", json!({}))["planId"], "go");
    assert_eq!(
        dispatch_ok(&host, "billing.usageLimits", json!({}))["fiveHour"]["usedPpm"],
        150_000
    );
    let csv = dispatch_ok(&host, "billing.exportUsageCsv", json!({ "days": 7 }));
    assert!(csv["csv"].as_str().unwrap().contains(",go,4200,4"));
}

#[test]
fn t3_pair_13_download_media_cached_and_cold_restart_offline_hit() {
    let img_bytes = vec![0xFFu8, 0xD8, 0xFF, 0xE0, 0x01, 0x02, 0x03, 0x04, 0x05];
    let img_srv = img_bytes.clone();
    let fail_mode = Arc::new(AtomicBool::new(false));
    let fail_srv = Arc::clone(&fail_mode);
    let hits = Arc::new(AtomicUsize::new(0));
    let hits_srv = Arc::clone(&hits);

    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/media/stream/img_hdr_1") => {
            hits_srv.fetch_add(1, Ordering::SeqCst);
            if fail_srv.load(Ordering::SeqCst) {
                MockResp::json(500, json!({ "error": "server_down" }))
            } else {
                MockResp::bytes(200, "image/jpeg", img_srv.clone())
            }
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t3_pair_13_offline_hit");
    let cached_path: String;
    {
        let host1 = dir.prod_host();
        configure_host_endpoint(&host1, &srv.base_url(), Some("tok_p13"));
        let r1 = dispatch_ok(
            &host1,
            "telegram.server.downloadMediaCached",
            json!({ "mediaId": "img_hdr_1", "mimeType": "image/jpeg" }),
        );
        assert_eq!(r1["cached"], false);
        cached_path = r1["localPath"].as_str().unwrap().to_string();
        assert_eq!(hits.load(Ordering::SeqCst), 1);
    }

    // Flip server to 500 AND cold-restart host -> cache hit MUST succeed with 0 HTTP fetches
    fail_mode.store(true, Ordering::SeqCst);
    let host2 = dir.prod_host();
    let r2 = dispatch_ok(
        &host2,
        "telegram.server.downloadMediaCached",
        json!({ "mediaId": "img_hdr_1" }),
    );
    assert_eq!(r2["cached"], true);
    assert_eq!(r2["localPath"], cached_path);
    assert_eq!(std::fs::read(&cached_path).unwrap(), img_bytes);
    assert_eq!(hits.load(Ordering::SeqCst), 1);
}

#[test]
fn t3_pair_14_e2ee_two_host_and_multi_account_epoch_fencing() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path_only()) {
        ("POST", "/api/v1/e2ee/prekeys") => {
            MockResp::json(200, json!({ "published": true, "auth": req.header("authorization") }))
        }
        ("POST", "/api/v1/secret-chats/init") => MockResp::json(
            201,
            json!({ "chat_id": "sc_epoch_1", "auth": req.header("authorization") }),
        ),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t3_pair_14_e2ee_epoch");
    let host = dir.prod_host();

    // Add accounts alice & bob, activate alice, publish prekeys & init secret chat
    let alice = dispatch_ok(
        &host,
        "telegram.auth.accountAdd",
        json!({ "accountId": "acct_alice", "username": "alice" }),
    );
    let bob = dispatch_ok(
        &host,
        "telegram.auth.accountAdd",
        json!({ "accountId": "acct_bob", "username": "bob" }),
    );
    assert_eq!(alice["added"], true);
    assert_eq!(bob["added"], true);

    let sw1 = dispatch_ok(
        &host,
        "telegram.auth.accountSwitch",
        json!({ "accountId": "acct_alice" }),
    );
    let gen1 = sw1["generation"].as_i64().unwrap();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_alice_p14"));

    let alice_att = dispatch_ok(
        &host,
        "resilience.nextAttempt",
        json!({ "scopeKey": "e2ee:init" }),
    );
    let alice_pub = dispatch_ok(&host, "telegram.server.publishPrekeys", json!({}));
    assert_eq!(alice_pub["auth"], "Bearer tok_alice_p14");

    // Switch to bob + bump epoch + configure bob token
    let sw2 = dispatch_ok(
        &host,
        "telegram.auth.accountSwitch",
        json!({ "accountId": "acct_bob", "expectedGeneration": gen1 }),
    );
    assert!(sw2["generation"].as_i64().unwrap() > gen1);
    dispatch_ok(&host, "resilience.bumpEpoch", json!({}));
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_bob_p14"));

    // Stale expectedGeneration switch fails closed
    let stale_sw = dispatch_err(
        &host,
        "telegram.auth.accountSwitch",
        json!({ "accountId": "acct_alice", "expectedGeneration": gen1 }),
    );
    assert!(stale_sw.contains("GenerationFence"), "Got: {stale_sw}");

    // Alice's attempt is fenced invalid after epoch bump
    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({
                "scopeKey": "e2ee:init",
                "attemptId": alice_att["attemptId"],
                "epoch": alice_att["epoch"]
            })
        )["valid"],
        false
    );

    // Bob's E2EE request carries strictly Bob's token
    let bob_init = dispatch_ok(
        &host,
        "telegram.server.initSecretChat",
        json!({ "peerUserId": "peer_carol" }),
    );
    assert_eq!(bob_init["auth"], "Bearer tok_bob_p14");

    // Logout clears session cleanly
    let lo = dispatch_ok(&host, "telegram.server.logout", json!({}));
    assert_eq!(lo["loggedOut"], true);
    assert_eq!(
        dispatch_ok(&host, "telegram.server.session", json!({}))["authenticated"],
        false
    );
}

#[test]
fn t3_pair_16_resilience_draft_journal_attempt_fencing_flapping_server_recovery() {
    let hit_count = Arc::new(AtomicUsize::new(0));
    let hits_srv = Arc::clone(&hit_count);

    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path_only()) {
        ("POST", "/api/v1/community/posts") => {
            let n = hits_srv.fetch_add(1, Ordering::SeqCst) + 1;
            if n == 1 {
                MockResp::json(
                    503,
                    json!({
                        "error": "Upstream https://svc:secret_flap_pw@gw.local/send?token=flap_tok_99 unavailable"
                    }),
                )
            } else {
                MockResp::json(
                    201,
                    json!({
                        "post": {
                            "uri": "at://did:plc:flap/app.bsky.feed.post/recovered_1",
                            "text": req.body_json()["text"]
                        }
                    }),
                )
            }
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t3_pair_16_flapping");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_flap_1"));

    // Save draft into SQLite DraftJournal
    dispatch_ok(
        &host,
        "resilience.draftSave",
        json!({ "accountId": "acct_f", "chatId": 660, "text": "Important unsent post" }),
    );

    // Attempt 1 hits 503 with embedded secrets -> sanitized error, draft preserved!
    let a1 = dispatch_ok(&host, "resilience.nextAttempt", json!({ "scopeKey": "send:660" }));
    let err1 = dispatch_err(
        &host,
        "community.createPost",
        json!({ "text": "Important unsent post" }),
    );
    assert!(!err1.contains("secret_flap_pw"));
    assert!(!err1.contains("flap_tok_99"));
    assert!(err1.chars().count() <= 1000);
    assert_eq!(
        dispatch_ok(&host, "resilience.draftLoad", json!({ "accountId": "acct_f", "chatId": 660 }))["found"],
        true
    );

    // Attempt 2 fences attempt 1 and succeeds on server hit 2
    let a2 = dispatch_ok(&host, "resilience.nextAttempt", json!({ "scopeKey": "send:660" }));
    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "send:660", "attemptId": a1["attemptId"] })
        )["valid"],
        false
    );
    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "send:660", "attemptId": a2["attemptId"] })
        )["valid"],
        true
    );

    let ok2 = dispatch_ok(
        &host,
        "community.createPost",
        json!({ "text": "Important unsent post" }),
    );
    assert_eq!(
        ok2["post"]["uri"],
        "at://did:plc:flap/app.bsky.feed.post/recovered_1"
    );

    // Clear draft only after confirmed send
    dispatch_ok(
        &host,
        "resilience.draftDelete",
        json!({ "accountId": "acct_f", "chatId": 660 }),
    );
    assert_eq!(
        dispatch_ok(&host, "resilience.draftLoad", json!({ "accountId": "acct_f", "chatId": 660 }))["found"],
        false
    );
}

// ============================================================================
// TIER 4 — Real-World End-User Rust Journeys (2 Tests)
// ============================================================================

#[test]
fn t4_rust_journey_01_full_onboarding_theme_local_cards_billing_community_cold_restart() {
    let pw = "Journey01_SplitKey!2026";
    let salt_b64 = generate_split_key_salt_b64();
    let kdf = Argon2KdfParamsDto {
        m_cost_kib: 1024,
        t_cost: 1,
        p_cost: 1,
    };
    let (verifier, _) = derive_split_key_v2_b64(pw, &salt_b64, kdf).unwrap();
    let salt_srv = salt_b64.clone();
    let ver_srv = verifier.clone();
    let plan = Arc::new(Mutex::new("free".to_string()));
    let plan_srv = Arc::clone(&plan);

    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path_only()) {
        ("GET", "/api/v1/auth/kdf-params") => MockResp::json(
            200,
            json!({
                "auth_version": 2,
                "auth_salt_b64": salt_srv,
                "kdf_params": { "m_cost_kib": 1024, "t_cost": 1, "p_cost": 1 }
            }),
        ),
        ("POST", "/api/v1/auth/login") => {
            assert_eq!(req.body_json()["auth_verifier_b64"], ver_srv);
            MockResp::json(
                200,
                json!({
                    "token": "tok_j01_alice",
                    "user_id": 1,
                    "username": "alice",
                    "first_name": "Alice",
                    "session_id": "sess_j01"
                }),
            )
        }
        ("POST", "/api/v1/billing/iap/verify") => {
            *plan_srv.lock().unwrap() = "go_plus".to_string();
            MockResp::json(200, json!({ "verified": true, "planId": "go_plus" }))
        }
        ("GET", "/api/v1/billing/summary") => {
            MockResp::json(200, json!({ "planId": *plan_srv.lock().unwrap(), "status": "active" }))
        }
        ("POST", "/api/v1/community/posts") => MockResp::json(
            201,
            json!({
                "post": {
                    "uri": "at://did:plc:alice/app.bsky.feed.post/j01_post",
                    "text": req.body_json()["text"]
                }
            }),
        ),
        ("GET", "/api/v1/community/feed") => MockResp::json(
            200,
            json!({
                "feed": [{
                    "post": {
                        "uri": "at://did:plc:alice/app.bsky.feed.post/j01_post",
                        "text": "Launching Fabushi Android v2.6.0"
                    }
                }]
            }),
        ),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t4_journey_01");
    {
        let host1 = dir.prod_host();
        configure_host_endpoint(&host1, &srv.base_url(), None);

        // Step 1: Split-Key V2 login
        dispatch_ok(
            &host1,
            "telegram.server.login",
            json!({ "username": "alice", "password": pw }),
        );

        // Step 2: Save valid 12-slot custom JSON theme
        let theme = valid_12_slot_theme_json("midnight-lotus", "Midnight Lotus", "dark");
        dispatch_ok(&host1, "theme.saveCustomJson", json!({ "json": theme.to_string() }));

        // Step 3: Persist draft + local assist card
        dispatch_ok(
            &host1,
            "resilience.draftSave",
            json!({ "accountId": "alice", "chatId": 901, "text": "Continue onboarding" }),
        );
        dispatch_ok(
            &host1,
            "localCards.upsert",
            json!({
                "accountId": "alice",
                "chatId": 901,
                "cardId": "card_j01_qr",
                "cardKind": "QrLogin",
                "anchorRemoteMsgId": 100,
                "status": "AwaitingUser",
                "payloadJson": { "qrUrl": "https://connect.ombhrum.com/qr/j01" }
            }),
        );

        // Step 4: Upgrade subscription via Google Play IAP & publish Community post
        let iap = dispatch_ok(
            &host1,
            "billing.verifyIap",
            json!({
                "platform": "google_play",
                "productId": "fabushi_go_plus_monthly",
                "purchaseToken": "gp_tok_j01_plus"
            }),
        );
        assert_eq!(iap["planId"], "go_plus");

        let post = dispatch_ok(
            &host1,
            "community.createPost",
            json!({ "text": "Launching Fabushi Android v2.6.0", "threadgate": "following" }),
        );
        assert_eq!(post["post"]["uri"], "at://did:plc:alice/app.bsky.feed.post/j01_post");
    }

    // Step 5: Full cold restart on WAL SQLite — everything restores cleanly & zero plaintext pw on disk
    let host2 = dir.prod_host();
    assert_eq!(
        dispatch_ok(&host2, "telegram.server.session", json!({}))["authenticated"],
        true
    );
    assert_eq!(
        dispatch_ok(&host2, "theme.listCustomThemes", json!({}))["themes"][0]["themeId"],
        "midnight-lotus"
    );
    assert_eq!(
        dispatch_ok(&host2, "resilience.draftLoad", json!({ "accountId": "alice", "chatId": 901 }))["text"],
        "Continue onboarding"
    );
    assert_eq!(
        dispatch_ok(&host2, "localCards.list", json!({ "accountId": "alice", "chatId": 901 }))["cards"][0]["cardId"],
        "card_j01_qr"
    );
    assert_eq!(
        dispatch_ok(&host2, "billing.summary", json!({}))["planId"],
        "go_plus"
    );
    assert_eq!(
        dispatch_ok(&host2, "community.getFeed", json!({}))["feed"][0]["post"]["uri"],
        "at://did:plc:alice/app.bsky.feed.post/j01_post"
    );
    assert_no_plaintext_bytes_on_disk(dir.path(), pw);
}

#[test]
fn t4_rust_journey_02_flaky_outage_connector_reauth_e2ee_two_host_and_c_abi_recovery() {
    let bob = DeviceKeyMaterial::generate("bob-j02-device");
    let bob_sign_key = SigningKey::from_bytes(&bob.identity_sign_secret);
    let mut spk_msg = Vec::with_capacity(SERVER_SPK_SIGNATURE_DOMAIN.len() + 32);
    spk_msg.extend_from_slice(SERVER_SPK_SIGNATURE_DOMAIN);
    spk_msg.extend_from_slice(&bob.signed_prekey_pub);
    let bob_sig = bob_sign_key.sign(&spk_msg).to_bytes();

    let b64 = base64::engine::general_purpose::STANDARD;
    let bob_bundle = json!({
        "device_id": bob.device_id,
        "identity_key": b64.encode(bob.identity_dh_pub),
        "identity_signing_key": b64.encode(bob.identity_sign_pub),
        "signed_prekey": {
            "key_id": bob.signed_prekey_id,
            "public_key": b64.encode(bob.signed_prekey_pub),
            "signature": b64.encode(bob_sig),
        },
        "one_time_prekeys": [{
            "key_id": bob.one_time_prekey_id,
            "public_key": b64.encode(bob.one_time_prekey_pub),
        }]
    });

    let diag_calls = Arc::new(AtomicUsize::new(0));
    let diag_srv = Arc::clone(&diag_calls);
    let captured_hdr: Arc<Mutex<Option<X3dhInitHeader>>> = Arc::new(Mutex::new(None));
    let hdr_srv = Arc::clone(&captured_hdr);
    let bundle_srv = bob_bundle.clone();

    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path_only()) {
        ("POST", "/api/v1/marketplace/connections/conn_slack_j02/diagnose") => {
            let n = diag_srv.fetch_add(1, Ordering::SeqCst) + 1;
            if n == 1 {
                // Out-of-lock delay + 401 expiry
                MockResp::json(401, json!({ "error": "expired_access_token" })).with_delay(30)
            } else {
                MockResp::json(200, json!({ "status": "connected", "healthy": true }))
            }
        }
        ("POST", "/api/v1/marketplace/connections/conn_slack_j02/reconnect") => {
            MockResp::json(200, json!({ "status": "connected", "healthy": true, "rotated": true }))
        }
        ("GET", "/api/v1/e2ee/prekeys/bob_j02") => {
            MockResp::json(200, json!({ "devices": [bundle_srv] }))
        }
        ("POST", "/api/v1/secret-chats/init") => {
            let hdr: X3dhInitHeader =
                serde_json::from_value(req.body_json()["x3dh_header"].clone()).unwrap();
            *hdr_srv.lock().unwrap() = Some(hdr);
            MockResp::json(201, json!({ "chat_id": "sc_j02_secure", "state": "requested" }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("t4_journey_02");
    {
        let host = dir.prod_host();
        // Step 1: Outage on closed loopback -> sanitized error, no lock poisoning
        configure_host_endpoint(&host, &closed_loopback_url(), Some("tok_j02"));
        let outage_err = dispatch_err(&host, "billing.summary", json!({}));
        assert!(!outage_err.is_empty() && outage_err.chars().count() <= 1000);

        // Step 2: Reconnect to live server; connector diagnose hits 401 -> needs_reauth without wiping session
        configure_host_endpoint(&host, &srv.base_url(), Some("tok_j02"));
        let diag1 = dispatch_ok(
            &host,
            "marketplace.diagnoseConnection",
            json!({ "connectionId": "conn_slack_j02" }),
        );
        assert_eq!(diag1["status"], "needs_reauth");
        assert_eq!(diag1["refreshTokenPreserved"], true);
        assert_eq!(
            dispatch_ok(&host, "telegram.server.session", json!({}))["authenticated"],
            true
        );

        // Persist ConnectorAction local card, reconnect connector, mark card completed
        dispatch_ok(
            &host,
            "localCards.upsert",
            json!({
                "accountId": "acct_j02",
                "chatId": 880,
                "cardId": "conn_card_slack",
                "cardKind": "ConnectorAction",
                "anchorRemoteMsgId": 5,
                "status": "AwaitingUser",
                "payloadJson": { "connectionId": "conn_slack_j02" }
            }),
        );
        let recon = dispatch_ok(
            &host,
            "marketplace.reconnectConnection",
            json!({ "connectionId": "conn_slack_j02" }),
        );
        assert_eq!(recon["status"], "connected");
        dispatch_ok(
            &host,
            "localCards.updateStatus",
            json!({ "accountId": "acct_j02", "cardId": "conn_card_slack", "status": "completed" }),
        );

        // Step 3: Two-Host E2EE init + encrypt
        let init = dispatch_ok(
            &host,
            "telegram.server.initSecretChat",
            json!({ "peerUserId": "bob_j02", "fetchPeerPrekeys": true }),
        );
        assert_eq!(init["chat_id"], "sc_j02_secure");
        let enc = dispatch_ok(
            &host,
            "telegram.e2ee.sendEncrypted",
            json!({ "chatId": "sc_j02_secure", "plaintext": "Recovered secret payload" }),
        );
        let dh_pub: [u8; 32] = decode_hex_bytes(enc["ratchetPubHex"].as_str().unwrap())
            .try_into()
            .unwrap();
        let nonce: [u8; 12] = decode_hex_bytes(enc["nonceHex"].as_str().unwrap())
            .try_into()
            .unwrap();
        let ciphertext = b64.decode(enc["ciphertextBase64"].as_str().unwrap()).unwrap();
        let wire = EncryptedDrMessage {
            header: DrHeader {
                dh_pub,
                prev_chain_len: 0,
                msg_num: enc["msgNum"].as_u64().unwrap() as u32,
            },
            nonce,
            ciphertext,
        };
        let hdr = captured_hdr.lock().unwrap().clone().unwrap();
        let sk_bob = x3dh_responder(
            &bob.identity_dh_secret,
            &bob.signed_prekey_secret,
            Some(&bob.one_time_prekey_secret),
            &hdr,
        )
        .unwrap();
        let mut bob_dr = DoubleRatchetSession::init_responder(sk_bob, bob.signed_prekey_secret);
        let plain = bob_dr.decrypt(&wire, b"sc_j02_secure").unwrap();
        assert_eq!(String::from_utf8(plain).unwrap(), "Recovered secret payload");
    }

    // Step 4: Cold-restart recovery via C-ABI FFI verifies persisted card & v2.6.0 parity metadata
    let c_dir = CString::new(dir.path().to_str().unwrap()).unwrap();
    let handle = unsafe { mahayana_app_host_create(c_dir.as_ptr()) };
    assert!(handle > 0);

    let req_cards = CString::new(
        json!({
            "method": "localCards.list",
            "params": { "accountId": "acct_j02", "chatId": 880 }
        })
        .to_string(),
    )
    .unwrap();
    let ptr = unsafe { mahayana_app_host_dispatch_with_handle(handle, req_cards.as_ptr()) };
    assert!(!ptr.is_null());
    let parsed: Value =
        serde_json::from_str(unsafe { CStr::from_ptr(ptr).to_str().unwrap() }).unwrap();
    unsafe { mahayana_app_host_free_string(ptr) };
    assert_eq!(parsed["ok"], true);
    assert_eq!(parsed["result"]["cards"][0]["status"], "completed");
    assert_eq!(parsed["result"]["cards"][0]["terminal"], true);

    mahayana_app_host_destroy(handle);
}
