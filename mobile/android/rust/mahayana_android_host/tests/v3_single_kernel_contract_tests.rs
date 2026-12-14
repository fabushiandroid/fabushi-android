//! Focused Rust integration & contract tests for Fabushi Android v3.0.0
//! single-kernel `mahayana_android_host` (Section 18 canonical RPC contract).

use gpui_telegram_core::types::{ChatId, MessageFlags, MessageId, UserId};
use gpui_telegram_proto::computer_contracts::{PendingComputerCommandDto, RemoteComputerOp};
use gpui_telegram_proto::message::{MessageContent, MessageItem};
use gpui_telegram_proto::sync::{PtsUpdate, UpdateEvent};
use gpui_telegram_proto::user_vault::Argon2KdfParamsDto;
use gpui_telegram_proto::ws::WsServerFrame;
use mahayana_app_host::events::{EventRingBuffer, process_ws_frame};
use mahayana_app_host::state::{AndroidHost, derive_split_key_v2, redact_secrets};
use mahayana_app_host::{
    mahayana_app_host_create_test, mahayana_app_host_destroy,
    mahayana_app_host_dispatch_with_handle, mahayana_app_host_free_string,
};
use serde_json::{Value, json};
use std::ffi::{CStr, CString};
use std::io::{Read, Write};
use std::net::TcpListener;
use std::sync::{Arc, Mutex};
use std::thread;

fn dispatch(host: &AndroidHost, method: &str, params: Value) -> Value {
    let raw = host.dispatch_json(&json!({ "method": method, "params": params }).to_string());
    serde_json::from_str(&raw).expect("host response must be valid JSON")
}

/// Minimal synchronous HTTP/1.1 loopback mock server recording `(method, path, body)`.
struct MockServer {
    base_url: String,
    recorded: Arc<Mutex<Vec<(String, String, String)>>>,
}

impl MockServer {
    fn start<F>(handler: F) -> Self
    where
        F: Fn(&str, &str, &str) -> (u16, Value) + Send + Sync + 'static,
    {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind loopback");
        let addr = listener.local_addr().unwrap();
        let recorded: Arc<Mutex<Vec<(String, String, String)>>> = Arc::new(Mutex::new(Vec::new()));
        let rec_clone = recorded.clone();
        let handler = Arc::new(handler);

        thread::spawn(move || {
            for stream in listener.incoming().flatten() {
                let mut stream = stream;
                let _ = stream.set_read_timeout(Some(std::time::Duration::from_secs(3)));
                let mut buf = Vec::new();
                let mut tmp = [0u8; 4096];
                let mut header_end = None;
                let mut content_len = 0usize;

                while let Ok(n) = stream.read(&mut tmp) {
                    if n == 0 {
                        break;
                    }
                    buf.extend_from_slice(&tmp[..n]);
                    if header_end.is_none() {
                        if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
                            header_end = Some(pos + 4);
                            let hdr = String::from_utf8_lossy(&buf[..pos]);
                            for line in hdr.lines() {
                                if let Some(val) = line.to_ascii_lowercase().strip_prefix("content-length:") {
                                    content_len = val.trim().parse().unwrap_or(0);
                                }
                            }
                        }
                    }
                    if let Some(he) = header_end {
                        if buf.len() >= he + content_len {
                            break;
                        }
                    }
                }

                let Some(he) = header_end else { continue };
                let hdr_str = String::from_utf8_lossy(&buf[..he]).to_string();
                let first_line = hdr_str.lines().next().unwrap_or("");
                let mut parts = first_line.split_whitespace();
                let method = parts.next().unwrap_or("GET").to_string();
                let path = parts.next().unwrap_or("/").to_string();
                let body = String::from_utf8_lossy(&buf[he..buf.len().min(he + content_len)]).to_string();

                rec_clone
                    .lock()
                    .unwrap()
                    .push((method.clone(), path.clone(), body.clone()));
                let (status, resp_val) = handler(&method, &path, &body);
                let resp_body = resp_val.to_string();
                let reason = match status {
                    200 => "OK",
                    201 => "Created",
                    401 => "Unauthorized",
                    429 => "Too Many Requests",
                    _ => "Error",
                };
                let http_resp = format!(
                    "HTTP/1.1 {status} {reason}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    resp_body.len(),
                    resp_body
                );
                let _ = stream.write_all(http_resp.as_bytes());
                let _ = stream.flush();
            }
        });

        Self {
            base_url: format!("http://{addr}"),
            recorded,
        }
    }
}

#[test]
fn c_abi_envelope_and_secret_redaction_work() {
    let dir = tempfile::tempdir().unwrap();
    let c_dir = CString::new(dir.path().to_str().unwrap()).unwrap();
    let handle = unsafe { mahayana_app_host_create_test(c_dir.as_ptr()) };
    assert!(handle > 0);

    let req = CString::new(r#"{"method":"feature.info","params":{}}"#).unwrap();
    let ptr = unsafe { mahayana_app_host_dispatch_with_handle(handle, req.as_ptr()) };
    assert!(!ptr.is_null());
    let json_str = unsafe { CStr::from_ptr(ptr).to_string_lossy().into_owned() };
    unsafe { mahayana_app_host_free_string(ptr) };

    let parsed: Value = serde_json::from_str(&json_str).unwrap();
    assert_eq!(parsed["ok"], true);
    assert_eq!(parsed["data"]["protocol_version"], "3");
    assert_eq!(parsed["data"]["engine"], "gpui-fabushi-single-kernel");

    // Unknown method returns canonical Section 18 error envelope
    let bad_req = CString::new(r#"{"method":"does.notExist"}"#).unwrap();
    let ptr2 = unsafe { mahayana_app_host_dispatch_with_handle(handle, bad_req.as_ptr()) };
    let bad_str = unsafe { CStr::from_ptr(ptr2).to_string_lossy().into_owned() };
    unsafe { mahayana_app_host_free_string(ptr2) };
    let bad_parsed: Value = serde_json::from_str(&bad_str).unwrap();
    assert_eq!(bad_parsed["ok"], false);
    assert_eq!(bad_parsed["error"]["code"], "unsupported_method");
    assert_eq!(bad_parsed["error"]["retryable"], false);

    // Secret redaction
    let redacted = redact_secrets("Auth failed with Bearer eyJhbGci.secret.tok and sk-live12345");
    assert!(!redacted.contains("eyJhbGci"));
    assert!(!redacted.contains("sk-live12345"));
    assert!(redacted.contains("[REDACTED]"));
    assert!(redacted.contains("[REDACTED_KEY]"));

    mahayana_app_host_destroy(handle);
}

#[test]
fn positive_i64_nonce_invariant_and_send_message_wire_contract() {
    let server = MockServer::start(|method, path, body| match (method, path) {
        ("GET", "/api/v1/status") => (
            200,
            json!({"server": "gpui_telegram_server", "version": "2.27.0", "status": "ok"}),
        ),
        ("GET", p) if p.starts_with("/api/v1/auth/kdf-params") => (
            200,
            json!({
                "auth_version": 2,
                "auth_salt_b64": "AQIDBAUGBwgJCgsMDQ4PEA==",
                "kdf_params": { "m_cost_kib": 19456, "t_cost": 2, "p_cost": 1 }
            }),
        ),
        ("POST", "/api/v1/auth/login") => {
            let v: Value = serde_json::from_str(body).unwrap_or_default();
            assert_eq!(v["password"], "", "Split-Key V2 must never send raw password");
            assert!(
                !v["auth_verifier_b64"].as_str().unwrap_or("").is_empty(),
                "Split-Key V2 must send auth_verifier_b64"
            );
            (
                200,
                json!({
                    "user_id": 42,
                    "username": "alice",
                    "session_id": "sess_42",
                    "token": "tok_test_42",
                    "first_name": "Alice"
                }),
            )
        }
        ("POST", "/api/v1/messages/send") => {
            let v: Value = serde_json::from_str(body).unwrap_or_default();
            let nonce = v["client_nonce"].as_i64().unwrap_or(0);
            assert!(nonce > 0, "messages.send MUST send strict positive i64 client_nonce");
            (
                200,
                json!({
                    "message_id": 1001,
                    "id": 1001,
                    "pts": 7,
                    "pts_count": 1,
                    "duplicate": false,
                    "date_ms": 1700000000000i64,
                    "date": "2026-12-08T00:00:00Z",
                    "sender_id": 42,
                    "chat_id": 100,
                    "text": v["text"],
                    "client_nonce": nonce,
                    "status": "sent"
                }),
            )
        }
        _ => (404, json!({"error": "not_found"})),
    });

    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();

    // Verify local nonce generator handles 0 and negative requests safely
    let n1 = host.next_positive_nonce(None);
    let n2 = host.next_positive_nonce(Some(0));
    let n3 = host.next_positive_nonce(Some(-99));
    assert!(n1 > 0 && n2 > n1 && n3 > n2);
    assert_eq!(host.next_positive_nonce(Some(777)), 777);

    let ep = dispatch(&host, "auth.setEndpoint", json!({ "server_url": server.base_url }));
    assert_eq!(ep["ok"], true);
    assert_eq!(ep["data"]["reachable"], true);

    let login = dispatch(
        &host,
        "auth.login",
        json!({ "username": "alice", "password": "correct-horse-battery" }),
    );
    assert_eq!(login["ok"], true);
    assert_eq!(login["data"]["status"], "authenticated");

    // Send with negative nonce -> Rust must replace with strict positive i64 nonce
    let sent = dispatch(
        &host,
        "messages.send",
        json!({ "chat_id": 100, "text": "Hello single kernel!", "client_nonce": -5 }),
    );
    assert_eq!(sent["ok"], true);
    assert!(sent["data"]["client_nonce"].as_i64().unwrap_or(0) > 0);
    assert_eq!(sent["data"]["message_id"], 1001);
}

#[test]
fn split_key_v2_derivation_and_passcode_lock_and_accounts() {
    let kdf = Argon2KdfParamsDto {
        m_cost_kib: 19456,
        t_cost: 2,
        p_cost: 1,
    };
    let salt_a = "AQIDBAUGBwgJCgsMDQ4PEA==";
    let salt_b = "EBESExQVFhcYGRobHB0eHw==";
    let (v1, k1) = derive_split_key_v2("my-secret-pw", salt_a, &kdf).unwrap();
    let (v2, k2) = derive_split_key_v2("my-secret-pw", salt_a, &kdf).unwrap();
    let (v3, _) = derive_split_key_v2("my-secret-pw", salt_b, &kdf).unwrap();
    assert_eq!(v1, v2);
    assert_eq!(*k1, *k2);
    assert_ne!(v1, v3);

    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();

    // Passcode set -> verify -> wrong rejected -> clear
    let set_res = dispatch(&host, "auth.passcodeSet", json!({ "passcode": "2468" }));
    assert_eq!(set_res["ok"], true);
    assert_eq!(set_res["data"]["passcode_enabled"], true);

    assert_eq!(
        dispatch(&host, "auth.passcodeVerify", json!({ "passcode": "2468" }))["data"]["valid"],
        true
    );
    assert_eq!(
        dispatch(&host, "auth.passcodeVerify", json!({ "passcode": "0000" }))["data"]["valid"],
        false
    );

    let bad_clear = dispatch(
        &host,
        "auth.passcodeSet",
        json!({ "passcode": "", "current_passcode": "9999" }),
    );
    assert_eq!(bad_clear["ok"], false);
    assert_eq!(bad_clear["error"]["code"], "invalid_passcode");

    let ok_clear = dispatch(
        &host,
        "auth.passcodeSet",
        json!({ "passcode": "", "current_passcode": "2468" }),
    );
    assert_eq!(ok_clear["ok"], true);
    assert_eq!(ok_clear["data"]["passcode_enabled"], false);
}

#[test]
fn ws_event_ring_buffer_pts_gap_and_computer_command_events() {
    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();
    let client = host.client();

    // 1. Bounded ring buffer overflow increments dropped_count
    let ring = EventRingBuffer::new(16);
    for i in 0..20 {
        ring.push(json!({ "type": "ws_ack", "client_nonce": i, "message_id": i, "pts": i }));
    }
    let (drained, dropped) = ring.drain(64);
    assert_eq!(drained.len(), 16);
    assert_eq!(dropped, 4);

    // 2. Process real WsServerFrame::PtsPush + PTS gap + ComputerCommandDispatched/Cancelled
    let msg_item = MessageItem {
        id: MessageId(10),
        chat_id: ChatId(500),
        peer_id: gpui_telegram_core::types::PeerId::Chat(ChatId(500)),
        to_peer: gpui_telegram_core::types::PeerId::Chat(ChatId(500)),
        sender_id: UserId(7),
        topic_id: None,
        flags: MessageFlags::default(),
        date: chrono::Utc::now(),
        edit_date: None,
        content: MessageContent::Text {
            text: "Hello from WS".into(),
            entities: Vec::new(),
        },
        reply_to: None,
        forward_info: None,
        reactions: Vec::new(),
        client_nonce: None,
        inline_keyboard: None,
        reply_markup: None,
        grouped_id: None,
        media_spoiler: false,
        invert_caption: false,
        ttl_seconds: None,
        expires_at_ms: None,
        effect_id: None,
    };
    process_ws_frame(
        &client,
        &host.events,
        WsServerFrame::PtsPush(PtsUpdate {
            chat_id: ChatId(500),
            pts: 1,
            pts_count: 1,
            event: UpdateEvent::NewMessage(msg_item.clone()),
            timestamp_ms: 1700000000000,
        }),
    );
    // Incoming pts=5 with pts_count=1 after pts=1 triggers pts_gap
    process_ws_frame(
        &client,
        &host.events,
        WsServerFrame::PtsPush(PtsUpdate {
            chat_id: ChatId(500),
            pts: 5,
            pts_count: 1,
            event: UpdateEvent::NewMessage(msg_item),
            timestamp_ms: 1700000001000,
        }),
    );
    let pending_cmd = PendingComputerCommandDto {
        command_id: "cmd-ws-1".into(),
        node_id: "local:42:android".into(),
        target_device_id: "android-dev".into(),
        caller_device_id: None,
        caller_bot_id: Some(777000),
        caller_label: "@fabushi_ai_bot".into(),
        requires_user_approval: true,
        approved: false,
        operation: RemoteComputerOp::ListApps,
        created_at_ms: 1700000002000,
    };
    process_ws_frame(
        &client,
        &host.events,
        WsServerFrame::Update(UpdateEvent::ComputerCommandDispatched(pending_cmd)),
    );
    process_ws_frame(
        &client,
        &host.events,
        WsServerFrame::Update(UpdateEvent::ComputerCommandCancelled {
            command_id: "cmd-ws-1".into(),
            computer_id: "local:42:android".into(),
        }),
    );

    let polled = dispatch(&host, "sync.pollEvents", json!({ "max_events": 32, "timeout_ms": 0 }));
    assert_eq!(polled["ok"], true);
    let types: Vec<&str> = polled["data"]["events"]
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|e| e["type"].as_str())
        .collect();
    assert!(types.contains(&"message_new"));
    assert!(types.contains(&"pts_gap"));
    assert!(types.contains(&"computer_command_dispatched"));
    assert!(types.contains(&"computer_command_cancelled"));
}

#[test]
fn workflows_cron_and_computers_at_most_once_claim() {
    let server = MockServer::start(|method, path, _body| match (method, path) {
        ("GET", "/api/v1/status") => (200, json!({"version": "2.27.0", "status": "ok"})),
        ("GET", p) if p.starts_with("/api/v1/auth/kdf-params") => (404, json!({})),
        ("POST", "/api/v1/auth/login") => (
            200,
            json!({
                "user_id": 7,
                "username": "bob",
                "session_id": "s7",
                "token": "tok_7",
                "first_name": "Bob"
            }),
        ),
        ("GET", "/api/v1/fabushi/workflows") => (
            200,
            json!({ "workflows": [{ "workflow_id": "wf-1", "name": "Daily Digest", "enabled": true }], "total": 1, "runtime": "fabushi_internal" }),
        ),
        ("POST", "/api/v1/fabushi/schedules/preview") => (
            200,
            json!({ "schedule": { "kind": "cron", "expression": "0 8 * * *" }, "count": 2, "runs": [] }),
        ),
        ("POST", "/api/v1/fabushi/workflows/runs/run-9/resume") => (
            200,
            json!({ "run_id": "run-9", "workflow_id": "wf-1", "status": "completed", "llm_tokens_used": 0, "steps_executed": 2, "started_at_ms": 1, "duration_ms": 12 }),
        ),
        ("POST", "/api/v1/computers/local/register") => (
            200,
            json!({
                "node_id": "local:7:android-1",
                "owner_user_id": 7,
                "kind": "local_device",
                "display_name": "Pixel 9",
                "os_name": "Android 15",
                "resolution": "1080x2400",
                "online": true,
                "is_current_device": true,
                "device_id": "android-1",
                "run_policy": "ask_every_time"
            }),
        ),
        _ => (200, json!({ "ok": true })),
    });

    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();

    // At-Most-Once command claim deduplication (no auth required)
    let unique_cmd = format!("cmd-dedupe-{}", uuid::Uuid::new_v4().simple());
    let first = dispatch(&host, "computers.claimCommand", json!({ "command_id": unique_cmd }));
    let second = dispatch(&host, "computers.claimCommand", json!({ "command_id": unique_cmd }));
    assert_eq!(first["data"]["claimed"], true);
    assert_eq!(second["data"]["claimed"], false);

    // Workflows + Computers HTTP wiring through Desktop FabushiClient / HttpClient
    let _ = dispatch(&host, "auth.setEndpoint", json!({ "server_url": server.base_url }));
    let _ = dispatch(&host, "auth.login", json!({ "username": "bob", "password": "pw" }));

    let wfs = dispatch(&host, "workflows.list", json!({}));
    assert_eq!(wfs["ok"], true);
    assert_eq!(wfs["data"]["total"], 1);

    let prev = dispatch(
        &host,
        "workflows.previewSchedule",
        json!({ "expression": "0 8 * * *", "timezone": "Asia/Shanghai", "count": 2 }),
    );
    assert_eq!(prev["ok"], true);
    assert_eq!(prev["data"]["count"], 2);

    let resumed = dispatch(
        &host,
        "workflows.resumeRun",
        json!({ "run_id": "run-9", "approved": true }),
    );
    assert_eq!(resumed["ok"], true);
    assert_eq!(resumed["data"]["status"], "completed");

    let node = dispatch(
        &host,
        "computers.registerLocal",
        json!({ "display_name": "Pixel 9", "os_name": "Android 15", "resolution": "1080x2400" }),
    );
    assert_eq!(node["ok"], true);
    assert_eq!(node["data"]["node_id"], "local:7:android-1");

    let paths: Vec<String> = server
        .recorded
        .lock()
        .unwrap()
        .iter()
        .map(|(m, p, _)| format!("{m} {p}"))
        .collect();
    assert!(paths.iter().any(|p| p == "GET /api/v1/fabushi/workflows"));
    assert!(paths.iter().any(|p| p == "POST /api/v1/fabushi/schedules/preview"));
    assert!(paths.iter().any(|p| p == "POST /api/v1/fabushi/workflows/runs/run-9/resume"));
    assert!(paths.iter().any(|p| p == "POST /api/v1/computers/local/register"));
}

#[test]
fn resilience_opencode_core_and_app_preferences_and_cache() {
    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();

    // opencode_core WireError classification
    let rl = dispatch(
        &host,
        "resilience.sanitizeError",
        json!({ "status": 429, "body": "Rate limited Bearer secret_tok_999" }),
    );
    assert_eq!(rl["ok"], true);
    assert_eq!(rl["data"]["retryable"], true);
    assert!(!rl["data"]["message"].as_str().unwrap().contains("secret_tok_999"));

    // opencode_core AttemptCounter fencing
    let a1 = dispatch(&host, "resilience.nextAttempt", json!({ "scope": "chat:1" }));
    let a2 = dispatch(&host, "resilience.nextAttempt", json!({ "scope": "chat:1" }));
    let id1 = a1["data"]["attempt"].as_u64().unwrap();
    let id2 = a2["data"]["attempt"].as_u64().unwrap();
    assert!(id2 > id1);
    assert_eq!(
        dispatch(&host, "resilience.checkAttempt", json!({ "scope": "chat:1", "attempt": id1 }))["data"]["current"],
        false
    );
    assert_eq!(
        dispatch(&host, "resilience.checkAttempt", json!({ "scope": "chat:1", "attempt": id2 }))["data"]["current"],
        true
    );

    // opencode_core DraftJournal save/load/delete
    assert_eq!(
        dispatch(&host, "resilience.draftSave", json!({ "chat_id": 88, "text": "draft body", "reply_to": 12 }))["data"]["saved"],
        true
    );
    let loaded = dispatch(&host, "resilience.draftLoad", json!({ "chat_id": 88 }));
    assert_eq!(loaded["data"]["text"], "draft body");
    assert_eq!(loaded["data"]["reply_to"], 12);
    assert_eq!(
        dispatch(&host, "resilience.draftDelete", json!({ "chat_id": 88 }))["data"]["deleted"],
        true
    );
    assert!(dispatch(&host, "resilience.draftLoad", json!({ "chat_id": 88 }))["data"]["text"].is_null());

    // App preferences & cache
    let pref = dispatch(
        &host,
        "app.setPreferences",
        json!({ "theme_mode": "dark", "language": "en", "phone_control_enabled": true, "phone_control_policy": "allow_read_only" }),
    );
    assert_eq!(pref["ok"], true);
    assert_eq!(pref["data"]["theme_mode"], "dark");
    assert_eq!(pref["data"]["phone_control_enabled"], true);
    assert_eq!(pref["data"]["phone_control_policy"], "allow_read_only");

    let stats = dispatch(&host, "app.storageStats", json!({}));
    assert_eq!(stats["ok"], true);
    let cleared = dispatch(&host, "app.clearCache", json!({ "include_media": true }));
    assert_eq!(cleared["ok"], true);

    // Lowercase proxy type normalization (http / socks5 / null clear)
    let p_http = dispatch(
        &host,
        "app.setPreferences",
        json!({ "proxy": { "type": "http", "host": "127.0.0.1", "port": 8080 } }),
    );
    assert_eq!(p_http["ok"], true);
    assert_eq!(p_http["data"]["proxy"]["proxy_type"], "Http");
    assert_eq!(p_http["data"]["proxy"]["port"], 8080);

    let p_socks = dispatch(
        &host,
        "app.setPreferences",
        json!({ "proxy": { "type": "socks5", "host": "127.0.0.1", "port": 1080 } }),
    );
    assert_eq!(p_socks["ok"], true);
    assert_eq!(p_socks["data"]["proxy"]["proxy_type"], "Socks5");

    let p_clear = dispatch(&host, "app.setPreferences", json!({ "proxy": Value::Null }));
    assert_eq!(p_clear["ok"], true);
    assert!(p_clear["data"]["proxy"].is_null());
}

#[test]
fn flat_media_content_marketplace_vault_and_api_key_wire_contracts() {
    let server = MockServer::start(|method, path, body| match (method, path) {
        ("GET", "/api/v1/status") => (
            200,
            json!({"server": "gpui_telegram_server", "version": "2.27.0", "status": "ok"}),
        ),
        ("GET", p) if p.starts_with("/api/v1/auth/kdf-params") => (404, json!({})),
        ("POST", "/api/v1/auth/login") => (
            200,
            json!({"user_id": 9, "username": "carol", "session_id": "s9", "token": "tok_9"}),
        ),
        ("POST", "/api/v1/messages/send") => {
            let v: Value = serde_json::from_str(body).unwrap_or_default();
            assert!(
                v["content"].is_object(),
                "flat Kotlin media content must serialize as canonical MessageContent, got: {body}"
            );
            (
                200,
                json!({
                    "message_id": 2002,
                    "id": 2002,
                    "pts": 11,
                    "pts_count": 1,
                    "duplicate": false,
                    "date_ms": 1700000000000i64,
                    "date": "2026-12-08T00:00:00Z",
                    "sender_id": 9,
                    "chat_id": 200,
                    "text": "",
                    "client_nonce": v["client_nonce"],
                    "status": "sent"
                }),
            )
        }
        ("POST", "/api/v1/marketplace/connections/connect") => {
            let v: Value = serde_json::from_str(body).unwrap_or_default();
            assert_eq!(v["appId"], "github");
            (
                200,
                json!({
                    "connection": {
                        "appId": "github",
                        "kind": "connector",
                        "name": "GitHub",
                        "status": "connected",
                        "transport": "http",
                        "connectedAtMs": 1700000000000i64
                    },
                    "installCount": 1
                }),
            )
        }
        ("POST", "/api/v1/user-vault/device-sync/request") => {
            let v: Value = serde_json::from_str(body).unwrap_or_default();
            assert_eq!(v["device_name"], "Pixel 9");
            assert!(!v["device_public_key_b64"].as_str().unwrap_or("").is_empty());
            (
                200,
                json!({
                    "request_id": "req-1",
                    "verification_code": "123456",
                    "expires_at": 1800000000i64
                }),
            )
        }
        ("POST", "/api/v1/billing/api-keys") => (
            200,
            json!({
                "key_id": "key_1",
                "workspace_id": "ws_1",
                "owner_user_id": 9,
                "name": "Mobile Key",
                "key_prefix": "fb_live_abc",
                "secret_once": "fb_live_abc_full_secret_once",
                "account_kind": "personal",
                "permission_level": "all",
                "scopes": [],
                "created_at_ms": 1700000000000i64
            }),
        ),
        _ => (200, json!({"ok": true})),
    });

    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();
    let _ = dispatch(&host, "auth.setEndpoint", json!({ "server_url": server.base_url }));
    let _ = dispatch(&host, "auth.login", json!({ "username": "carol", "password": "pw" }));

    // 1. Flat Kotlin image + document content mapping
    let img = dispatch(
        &host,
        "messages.send",
        json!({
            "chat_id": 200,
            "content": { "type": "image", "file_id": "img_42", "text": "Sunset" }
        }),
    );
    assert_eq!(img["ok"], true);
    let doc = dispatch(
        &host,
        "messages.send",
        json!({
            "chat_id": 200,
            "content": { "type": "file", "file_id": "doc_9", "file_name": "spec.pdf" }
        }),
    );
    assert_eq!(doc["ok"], true);

    // 2. marketplace.connectApp accepts snake_case app_id + nested config
    let conn = dispatch(
        &host,
        "marketplace.connectApp",
        json!({ "app_id": "github", "config": { "credential": "ghp_demo" } }),
    );
    assert_eq!(conn["ok"], true);

    // 3. vault.requestDeviceSync accepts device_label & derives deterministic 32-byte pubkey
    let sync = dispatch(
        &host,
        "vault.requestDeviceSync",
        json!({ "device_label": "Pixel 9" }),
    );
    assert_eq!(sync["ok"], true);
    assert_eq!(sync["data"]["verification_code"], "123456");

    // 4. billing.createApiKey surfaces secret_once in plaintext_key & key_prefix
    let key = dispatch(
        &host,
        "billing.createApiKey",
        json!({ "name": "Mobile Key" }),
    );
    assert_eq!(key["ok"], true);
    assert_eq!(key["data"]["plaintext_key"], "fb_live_abc_full_secret_once");
    assert_eq!(key["data"]["key_prefix"], "fb_live_abc");
}

/// Minimal pure-Rust stored-ZIP (method 0) builder for testing standard Desktop `.zip` archives.
fn build_stored_zip(entries: &[(&str, &[u8])]) -> Vec<u8> {
    fn crc32(data: &[u8]) -> u32 {
        let mut crc: u32 = 0xFFFF_FFFF;
        for &b in data {
            crc ^= b as u32;
            for _ in 0..8 {
                let mask = (crc & 1).wrapping_neg();
                crc = (crc >> 1) ^ (0xEDB8_8320 & mask);
            }
        }
        !crc
    }

    let mut out = Vec::new();
    let mut central = Vec::new();
    for (name, data) in entries {
        let offset = out.len() as u32;
        let name_bytes = name.as_bytes();
        let crc = crc32(data);
        let len = data.len() as u32;

        // Local file header
        out.extend_from_slice(&0x0403_4b50u32.to_le_bytes());
        out.extend_from_slice(&20u16.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes()); // stored
        out.extend_from_slice(&0u16.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes());
        out.extend_from_slice(&crc.to_le_bytes());
        out.extend_from_slice(&len.to_le_bytes());
        out.extend_from_slice(&len.to_le_bytes());
        out.extend_from_slice(&(name_bytes.len() as u16).to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes());
        out.extend_from_slice(name_bytes);
        out.extend_from_slice(data);

        // Central directory header
        central.extend_from_slice(&0x0201_4b50u32.to_le_bytes());
        central.extend_from_slice(&20u16.to_le_bytes());
        central.extend_from_slice(&20u16.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&crc.to_le_bytes());
        central.extend_from_slice(&len.to_le_bytes());
        central.extend_from_slice(&len.to_le_bytes());
        central.extend_from_slice(&(name_bytes.len() as u16).to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u16.to_le_bytes());
        central.extend_from_slice(&0u32.to_le_bytes());
        central.extend_from_slice(&offset.to_le_bytes());
        central.extend_from_slice(name_bytes);
    }

    let cd_offset = out.len() as u32;
    let cd_size = central.len() as u32;
    out.extend_from_slice(&central);

    // End of central directory
    out.extend_from_slice(&0x0605_4b50u32.to_le_bytes());
    out.extend_from_slice(&0u16.to_le_bytes());
    out.extend_from_slice(&0u16.to_le_bytes());
    out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
    out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
    out.extend_from_slice(&cd_size.to_le_bytes());
    out.extend_from_slice(&cd_offset.to_le_bytes());
    out.extend_from_slice(&0u16.to_le_bytes());
    out
}

#[test]
fn v310_flagship_auto_seed_loopback_http_and_offline_fabushi_bot_launch() {
    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();

    // 1. feature.info reports Desktop v2.64.0 @ 0f16b0e117
    let info = dispatch(&host, "feature.info", json!({}));
    assert_eq!(info["ok"], true);
    assert_eq!(info["data"]["runtime_version"], "3.2.0-test");
    assert_eq!(info["data"]["desktop_kernel_version"], "2.64.0");
    assert_eq!(info["data"]["desktop_kernel_commit"], "0f16b0e117");

    // 2. Global Dharma v1.6.7 flagship is auto-seeded out of the box
    let installed = dispatch(&host, "plugins.listInstalled", json!({}));
    assert_eq!(installed["ok"], true);
    let plugins = installed["data"]["plugins"].as_array().unwrap();
    let flagship = plugins
        .iter()
        .find(|p| p["app_id"] == "com.fabushi.global-dharma")
        .expect("com.fabushi.global-dharma must be auto-seeded");
    assert_eq!(flagship["version"], "1.6.7");
    assert_eq!(flagship["enabled"], true);
    assert_eq!(flagship["swipe_feed_eligible"], true);

    // 3. Loopback LocalSceneRuntimeServer launches and serves HTTP 200 HTML
    let launch = dispatch(
        &host,
        "plugins.launchInfo",
        json!({ "app_id": "com.fabushi.global-dharma", "interactive_mode": "explore" }),
    );
    assert_eq!(launch["ok"], true, "launchInfo failed: {launch}");
    let url = launch["data"]["launch_url"].as_str().expect("launch_url");
    assert!(url.starts_with("http://127.0.0.1:"), "expected loopback url, got {url}");
    assert!(
        launch["data"]["webmcp_bridge_js"]
            .as_str()
            .unwrap_or("")
            .contains("__FABUSHI_WEBMCP_BRIDGE_V__"),
        "WebMCP v3 bridge JS must be returned"
    );

    let body = host
        .runtime
        .block_on(async {
            let resp = reqwest::get(url).await.expect("GET loopback index");
            assert_eq!(resp.status().as_u16(), 200);
            resp.text().await.unwrap()
        });
    assert!(body.contains("<html") || body.contains("<!DOCTYPE"), "expected HTML page from loopback server");

    // 4. HostBridgeDispatcher handles fabushi.host.v1 RPC (storage.local.set / storage.local.get)
    let rpc_set = dispatch(
        &host,
        "plugins.dispatchHostRpc",
        json!({
            "app_id": "com.fabushi.global-dharma",
            "request": {
                "protocol": "fabushi.host.v1",
                "id": "req-1",
                "method": "storage.local.set",
                "params": { "items": { "dharma_note": "om_mani" } }
            }
        }),
    );
    assert_eq!(rpc_set["ok"], true);
    assert_eq!(rpc_set["data"]["ok"], true, "storage.local.set failed: {rpc_set}");

    let rpc_get = dispatch(
        &host,
        "plugins.dispatchHostRpc",
        json!({
            "app_id": "com.fabushi.global-dharma",
            "request": {
                "protocol": "fabushi.host.v1",
                "id": "req-2",
                "method": "storage.local.get",
                "params": { "keys": ["dharma_note"] }
            }
        }),
    );
    assert_eq!(rpc_get["ok"], true);
    assert_eq!(rpc_get["data"]["ok"], true, "storage.local.get failed: {rpc_get}");
    assert_eq!(rpc_get["data"]["result"]["items"]["dharma_note"], "om_mani");

    // 5. Offline @fabushi_bot MiniApp launch automatically resolves to local Global Dharma .fapp!
    let _ = dispatch(&host, "auth.setEndpoint", json!({ "server_url": "http://127.0.0.1:1" }));
    let bot_launch = dispatch(
        &host,
        "miniapps.launch",
        json!({ "bot_username": "fabushi_bot", "short_name": "fabushi" }),
    );
    assert_eq!(bot_launch["ok"], true, "offline @fabushi_bot launch failed: {bot_launch}");
    assert_eq!(bot_launch["data"]["offline_fallback"], true);
    assert_eq!(bot_launch["data"]["app_id"], "com.fabushi.global-dharma");
    assert!(
        bot_launch["data"]["web_app_url"]
            .as_str()
            .unwrap_or("")
            .starts_with("http://127.0.0.1:")
    );
}

#[test]
fn v310_standard_zip_plugin_inspect_install_permission_diff_rollback_and_uninstall() {
    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();

    // Build standard Desktop `.zip` plugin v1.0.0
    let manifest_v1 = json!({
        "schema_version": 1,
        "id": "com.example.zen-counter",
        "slug": "zen-counter",
        "name": "Zen Counter",
        "version": "1.0.0",
        "description": "Portable Desktop/Android test plugin",
        "category": "utilities",
        "trust_tier": "local",
        "platforms": ["desktop", "android"],
        "entry": { "web_index": "index.html" },
        "capabilities": { "required": ["storage.local"], "optional": [] }
    })
    .to_string();
    let html = b"<!DOCTYPE html><html><body><h1>Zen Counter v1</h1></body></html>";
    let zip_v1 = build_stored_zip(&[
        ("manifest.json", manifest_v1.as_bytes()),
        ("index.html", html),
    ]);
    let zip_v1_path = dir.path().join("zen-counter-1.0.0.zip");
    std::fs::write(&zip_v1_path, &zip_v1).unwrap();

    // 1. Inspect archive
    let preview1 = dispatch(
        &host,
        "plugins.inspectArchive",
        json!({ "file_path": zip_v1_path.to_str().unwrap(), "file_name": "zen-counter-1.0.0.zip" }),
    );
    assert_eq!(preview1["ok"], true, "inspectArchive v1 failed: {preview1}");
    assert_eq!(preview1["data"]["appId"], "com.example.zen-counter");
    assert_eq!(preview1["data"]["version"], "1.0.0");

    // 2. Install v1.0.0
    let inst1 = dispatch(
        &host,
        "plugins.installArchive",
        json!({ "file_path": zip_v1_path.to_str().unwrap(), "approved_diff": true }),
    );
    assert_eq!(inst1["ok"], true, "installArchive v1 failed: {inst1}");
    assert_eq!(inst1["data"]["plugin"]["version"], "1.0.0");

    // 3. Disable -> Re-enable
    let dis = dispatch(
        &host,
        "plugins.setEnabled",
        json!({ "app_id": "com.example.zen-counter", "enabled": false }),
    );
    assert_eq!(dis["ok"], true);
    assert_eq!(dis["data"]["plugin"]["enabled"], false);
    let en = dispatch(
        &host,
        "plugins.setEnabled",
        json!({ "app_id": "com.example.zen-counter", "enabled": true }),
    );
    assert_eq!(en["ok"], true);
    assert_eq!(en["data"]["plugin"]["enabled"], true);

    // 4. Upgrade to v1.1.0 requesting a NEW capability -> Permission Diff Gate blocks without approval!
    let manifest_v2 = json!({
        "schema_version": 1,
        "id": "com.example.zen-counter",
        "slug": "zen-counter",
        "name": "Zen Counter",
        "version": "1.1.0",
        "description": "Upgraded plugin adding clipboard permission",
        "category": "utilities",
        "trust_tier": "local",
        "platforms": ["desktop", "android"],
        "entry": { "web_index": "index.html" },
        "capabilities": { "required": ["storage.local", "clipboard.write"], "optional": [] }
    })
    .to_string();
    let zip_v2 = build_stored_zip(&[
        ("manifest.json", manifest_v2.as_bytes()),
        ("index.html", html),
    ]);
    let zip_v2_path = dir.path().join("zen-counter-1.1.0.zip");
    std::fs::write(&zip_v2_path, &zip_v2).unwrap();

    let preview2 = dispatch(
        &host,
        "plugins.inspectArchive",
        json!({ "file_path": zip_v2_path.to_str().unwrap() }),
    );
    assert_eq!(preview2["ok"], true);
    assert_eq!(preview2["data"]["alreadyInstalledVersion"], "1.0.0");
    assert_eq!(preview2["data"]["permissionDiff"]["requiresUserApproval"], true);

    let blocked_upgrade = dispatch(
        &host,
        "plugins.installArchive",
        json!({ "file_path": zip_v2_path.to_str().unwrap(), "approved_diff": false }),
    );
    assert_eq!(blocked_upgrade["ok"], false);
    assert_eq!(blocked_upgrade["error"]["code"], "permission_diff_required");

    let ok_upgrade = dispatch(
        &host,
        "plugins.installArchive",
        json!({ "file_path": zip_v2_path.to_str().unwrap(), "approved_diff": true }),
    );
    assert_eq!(ok_upgrade["ok"], true, "approved upgrade failed: {ok_upgrade}");
    assert_eq!(ok_upgrade["data"]["plugin"]["version"], "1.1.0");
    assert_eq!(ok_upgrade["data"]["plugin"]["has_rollback"], true);

    // 5. A/B slot rollback back to v1.0.0 -> Uninstall
    let rolled = dispatch(
        &host,
        "plugins.rollback",
        json!({ "app_id": "com.example.zen-counter" }),
    );
    assert_eq!(rolled["ok"], true, "rollback failed: {rolled}");
    assert_eq!(rolled["data"]["plugin"]["version"], "1.0.0");

    let uninst = dispatch(
        &host,
        "plugins.uninstall",
        json!({ "app_id": "com.example.zen-counter", "purge_data": true }),
    );
    assert_eq!(uninst["ok"], true);
}

#[test]
fn v310_swipe_feed_guest_marketplace_activity_timeline_keep_awake_and_wal_checkpoint() {
    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();

    // 1. Swipe Feed in Guest mode includes auto-seeded Global Dharma flagship
    let feed = dispatch(&host, "scenes.swipeFeed", json!({ "muted": false }));
    assert_eq!(feed["ok"], true, "swipeFeed failed: {feed}");
    let items = feed["data"]["items"].as_array().unwrap();
    assert!(
        items.iter().any(|i| i["app_id"] == "com.fabushi.global-dharma"),
        "Swipe Feed must surface Global Dharma in guest mode"
    );

    // 2. Guest Marketplace bundled fallback returns apps, agents, AND skills
    let catalog = dispatch(&host, "marketplace.catalog", json!({}));
    assert_eq!(catalog["ok"], true, "marketplace.catalog guest fallback failed: {catalog}");
    assert!(!catalog["data"]["apps"].as_array().unwrap().is_empty());
    assert!(!catalog["data"]["agents"].as_array().unwrap().is_empty());
    assert!(!catalog["data"]["skills"].as_array().unwrap().is_empty());

    // 3. Desktop v2.57.0 2-level Bot Activity Timeline
    let rec1 = dispatch(
        &host,
        "activity.record",
        json!({
            "bot_id": "777000",
            "topic_id": "topic_demo_1",
            "kind": "tool",
            "title": "查询全球禅房",
            "detail": "正在加载三维地球场景",
            "status": "completed"
        }),
    );
    assert_eq!(rec1["ok"], true, "activity.record failed: {rec1}");

    let topics_resp = dispatch(
        &host,
        "activity.listTopics",
        json!({ "bot_id": "777000", "filter": "all", "is_zh": true }),
    );
    assert_eq!(topics_resp["ok"], true, "activity.listTopics failed: {topics_resp}");
    let topics = topics_resp["data"]["topics"].as_array().unwrap();
    assert_eq!(topics.len(), 1);
    assert_eq!(topics[0]["topic_id"], "topic_demo_1");
    assert_eq!(topics[0]["step_count"], 1);
    assert!(!topics[0]["clipboard_text"].as_str().unwrap_or("").is_empty());

    let cleared = dispatch(&host, "activity.clearForBot", json!({ "bot_id": "777000" }));
    assert_eq!(cleared["ok"], true);
    let topics_after = dispatch(
        &host,
        "activity.listTopics",
        json!({ "bot_id": "777000" }),
    );
    assert!(topics_after["data"]["topics"].as_array().unwrap().is_empty());

    // 4. keep_awake_when_locked defaults true and toggles cleanly + WAL checkpoint
    let prefs_default = dispatch(&host, "app.getPreferences", json!({}));
    assert_eq!(prefs_default["data"]["keep_awake_when_locked"], true);

    let prefs_off = dispatch(
        &host,
        "app.setPreferences",
        json!({ "keep_awake_when_locked": false }),
    );
    assert_eq!(prefs_off["ok"], true);
    assert_eq!(prefs_off["data"]["keep_awake_when_locked"], false);

    let wal = dispatch(&host, "app.checkpointWal", json!({}));
    assert_eq!(wal["ok"], true);
    assert_eq!(wal["data"]["checkpointed"], true);
}

fn start_mock_raw_server<F>(handler: F) -> String
where
    F: Fn(&str, &str) -> (u16, String, Vec<(String, String)>, Vec<u8>) + Send + Sync + 'static,
{
    let listener = TcpListener::bind("127.0.0.1:0").expect("bind raw loopback");
    let addr = listener.local_addr().unwrap();
    let handler = Arc::new(handler);
    thread::spawn(move || {
        for stream in listener.incoming().flatten() {
            let mut stream = stream;
            let _ = stream.set_read_timeout(Some(std::time::Duration::from_secs(3)));
            let mut buf = [0u8; 4096];
            let n = stream.read(&mut buf).unwrap_or(0);
            if n == 0 {
                continue;
            }
            let req_head = String::from_utf8_lossy(&buf[..n]);
            let first_line = req_head.lines().next().unwrap_or("");
            let mut parts = first_line.split_whitespace();
            let method = parts.next().unwrap_or("GET");
            let path = parts.next().unwrap_or("/");
            let (status, content_type, extra_headers, body) = handler(method, path);
            let reason = match status {
                200 => "OK",
                404 => "Not Found",
                _ => "Error",
            };
            let mut head = format!(
                "HTTP/1.1 {status} {reason}\r\nContent-Type: {content_type}\r\nContent-Length: {}\r\nConnection: close\r\n",
                body.len()
            );
            for (k, v) in extra_headers {
                head.push_str(&format!("{k}: {v}\r\n"));
            }
            head.push_str("\r\n");
            let _ = stream.write_all(head.as_bytes());
            let _ = stream.write_all(&body);
        }
    });
    format!("http://{addr}")
}

#[test]
fn v320_global_dharma_v167_server_base_url_csp_shell_actions_auth_delegate_and_approve_once() {
    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();

    // 1. Flagship Global Dharma v1.6.7 is installed with v1.6.7 sutrasDesc boot fix in app.js
    let asset = host
        .plugin_installer
        .resolve_verified_asset("com.fabushi.global-dharma", "ui/web/app.js")
        .expect("resolve global-dharma ui/web/app.js");
    let app_js = String::from_utf8_lossy(&asset.bytes);
    assert!(
        app_js.contains("const sutrasDesc = CANONICAL_SUTRAS.join('、');"),
        "Global Dharma v1.6.7 must contain sutrasDesc pre-boot fix"
    );

    // 2. host.getContext returns canonical default serverBaseUrl
    let ctx_resp = dispatch(
        &host,
        "plugins.dispatchHostRpc",
        json!({
            "app_id": "com.fabushi.global-dharma",
            "request": {
                "protocol": "fabushi.host.v1",
                "id": "ctx-1",
                "method": "host.getContext",
                "params": {}
            }
        }),
    );
    assert_eq!(ctx_resp["ok"], true, "dispatchHostRpc failed: {ctx_resp}");
    assert_eq!(ctx_resp["data"]["ok"], true);
    assert_eq!(
        ctx_resp["data"]["result"]["serverBaseUrl"],
        "https://connect.ombhrum.com"
    );

    // 3. auth.setEndpoint updates BOTH host.getContext serverBaseUrl AND loopback CSP connect-src/img-src
    let custom_ep = dispatch(
        &host,
        "auth.setEndpoint",
        json!({ "server_url": "https://custom.fabushi.example" }),
    );
    assert_eq!(custom_ep["ok"], true);

    let ctx_resp2 = dispatch(
        &host,
        "plugins.dispatchHostRpc",
        json!({
            "app_id": "com.fabushi.global-dharma",
            "request": {
                "protocol": "fabushi.host.v1",
                "id": "ctx-2",
                "method": "host.getContext",
                "params": {}
            }
        }),
    );
    assert_eq!(
        ctx_resp2["data"]["result"]["serverBaseUrl"],
        "https://custom.fabushi.example"
    );

    let launch = dispatch(
        &host,
        "plugins.launchInfo",
        json!({
            "app_id": "com.fabushi.global-dharma",
            "interaction_mode": "interactive",
            "auto_tour": false,
            "dpr": "turbo"
        }),
    );
    assert_eq!(launch["ok"], true, "launchInfo failed: {launch}");
    assert_eq!(launch["data"]["distribution_kind"], "fappBundle");
    assert_eq!(launch["data"]["bridge_mode"], "fabushi_host_v1");
    let launch_url = launch["data"]["launch_url"].as_str().unwrap();
    assert!(launch_url.contains("dpr=turbo"), "expected dpr=turbo in {launch_url}");

    let csp = host.runtime.block_on(async {
        let resp = reqwest::get(launch_url).await.expect("GET loopback index");
        assert_eq!(resp.status().as_u16(), 200);
        resp.headers()
            .get("content-security-policy")
            .and_then(|v| v.to_str().ok())
            .unwrap_or("")
            .to_string()
    });
    assert!(
        csp.contains("https://custom.fabushi.example"),
        "custom server origin must be merged into loopback CSP: {csp}"
    );

    // 4. Shell actions queued by ui.toast are drained into HostEvent `plugin_shell_action`
    let _ = dispatch(&host, "sync.pollEvents", json!({ "cursor": 0 }));
    let toast_rpc = dispatch(
        &host,
        "plugins.dispatchHostRpc",
        json!({
            "app_id": "com.fabushi.global-dharma",
            "request": {
                "protocol": "fabushi.host.v1",
                "id": "toast-1",
                "method": "ui.toast",
                "params": { "message": "法布施功德圆满" }
            }
        }),
    );
    assert_eq!(toast_rpc["data"]["ok"], true);

    // Also test loopback POST /s/<token>/fapp-rpc/com.fabushi.global-dharma shell draining
    let rpc_url = {
        let srv = mahayana_app_host::plugins::ensure_scene_server(&host).unwrap();
        format!("{}/s/{}/fapp-rpc/com.fabushi.global-dharma", srv.base_url(), srv.token())
    };
    host.runtime.block_on(async {
        let resp = reqwest::Client::new()
            .post(&rpc_url)
            .json(&json!({
                "protocol": "fabushi.host.v1",
                "id": "toast-2",
                "appId": "com.fabushi.global-dharma",
                "method": "ui.toast",
                "params": { "message": "Loopback Toast" }
            }))
            .send()
            .await
            .expect("POST fapp-rpc");
        assert_eq!(resp.status().as_u16(), 200);
    });

    let polled = dispatch(&host, "sync.pollEvents", json!({ "cursor": 0 }));
    let events = polled["data"]["events"].as_array().unwrap();
    let shell_toasts: Vec<&Value> = events
        .iter()
        .filter(|e| e["type"] == "plugin_shell_action" && e["method"] == "ui.toast")
        .collect();
    assert!(
        shell_toasts.len() >= 2,
        "expected >=2 drained plugin_shell_action ui.toast events, got {shell_toasts:?}"
    );
    assert_eq!(shell_toasts[0]["app_id"], "com.fabushi.global-dharma");

    // 5. AndroidHostAuthPaymentDelegate is attached (guest fails closed with PERMISSION_DENIED, NOT CAPABILITY_UNSUPPORTED)
    let auth_init = dispatch(
        &host,
        "plugins.dispatchHostRpc",
        json!({
            "app_id": "com.fabushi.global-dharma",
            "request": {
                "protocol": "fabushi.host.v1",
                "id": "auth-1",
                "method": "auth.getInitData",
                "params": {}
            }
        }),
    );
    assert_eq!(auth_init["ok"], true);
    assert_eq!(auth_init["data"]["ok"], false);
    assert_eq!(
        auth_init["data"]["error"]["kind"],
        "PERMISSION_DENIED",
        "delegate must be wired and fail closed with PERMISSION_DENIED in guest mode: {auth_init}"
    );

    // 6. plugins.approveOnceRpc issues canonical single-use approval digest
    let approve = dispatch(
        &host,
        "plugins.approveOnceRpc",
        json!({
            "app_id": "com.fabushi.global-dharma",
            "method": "ui.openExternal",
            "params": { "url": "https://connect.ombhrum.com/" }
        }),
    );
    assert_eq!(approve["ok"], true, "approveOnceRpc failed: {approve}");
    assert_eq!(approve["data"]["approved"], true);
    assert!(!approve["data"]["digest"].as_str().unwrap_or("").is_empty());
}

#[test]
fn v320_hosted_installer_launch_info_and_android_web_entry_portability() {
    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();

    // 1. HostedUrl app (`web.thirdparty.com.sarvakosa`) installs into hosted_installer and launches cleanly (no 404!)
    let hosted_manifest: fabushi_harness::apps::FabushiAppManifestV1 = serde_json::from_value(json!({
        "schema": "fabushi.app/v1",
        "id": "web.thirdparty.com.sarvakosa",
        "slug": "sarvakosa-com",
        "name": "梵音宝典",
        "version": "1.0.0",
        "description": "梵文陀罗尼资料库",
        "author": { "name": "Sarvakosa" },
        "category": "reference",
        "trustTier": "community",
        "distributionKind": "hostedUrl",
        "platforms": ["desktop", "ios", "android", "web"],
        "minHostApi": "1.0.0",
        "entry": {},
        "hostedWeb": {
            "launchUrl": "https://sarvakosa.com/",
            "canonicalOrigin": "https://sarvakosa.com",
            "allowedNavOrigins": ["https://sarvakosa.com"],
            "ownershipMode": "thirdPartyDirectory",
            "attributionText": "Third-party website hosted at sarvakosa.com",
            "iconUrl": "https://sarvakosa.com/favicon.svg",
            "bridgeInjection": "none"
        },
        "capabilities": { "required": [], "optional": [] },
        "network": { "allowHosts": [] }
    }))
    .expect("parse hosted manifest");

    host.hosted_installer
        .install_or_update(&hosted_manifest, false)
        .expect("install hostedUrl app");

    let launch = dispatch(
        &host,
        "plugins.launchInfo",
        json!({ "app_id": "web.thirdparty.com.sarvakosa" }),
    );
    assert_eq!(launch["ok"], true, "HostedUrl plugins.launchInfo failed: {launch}");
    assert_eq!(launch["data"]["distribution_kind"], "hostedUrl");
    assert_eq!(launch["data"]["launch_url"], "https://sarvakosa.com/");
    assert_eq!(launch["data"]["canonical_origin"], "https://sarvakosa.com");
    assert_eq!(launch["data"]["bridge_mode"], "none");
    assert_eq!(launch["data"]["webmcp_bridge_js"], "");
    assert_eq!(
        launch["data"]["allowed_nav_origins"],
        json!(["https://sarvakosa.com"])
    );

    // 2. Pure web-entry `.fapp` declaring `platforms: ["desktop"]` ONLY installs cleanly on Android
    let (sk, _vk) = fabushi_harness::apps::package::generate_ed25519_keypair().unwrap();
    let desktop_web_manifest: fabushi_harness::apps::FabushiAppManifestV1 = serde_json::from_value(json!({
        "schema": "fabushi.app/v1",
        "id": "community.showcase.desktop-web-world",
        "slug": "desktop-web-world",
        "name": "Desktop Web World",
        "version": "1.0.0",
        "description": "Pure WebGL2 3D world declaring desktop platform only",
        "author": { "name": "Showcase Studio" },
        "category": "entertainment",
        "trustTier": "community",
        "platforms": ["desktop"],
        "minHostApi": "1.0.0",
        "entry": { "webIndex": "ui/web/index.html" },
        "capabilities": { "required": [], "optional": [] },
        "network": { "allowHosts": [] }
    }))
    .unwrap();
    let mut builder = fabushi_harness::apps::package::FappPackageBuilder::new(desktop_web_manifest).unwrap();
    builder
        .add_file(
            "ui/web/index.html",
            b"<!doctype html><html><body><canvas id='c'></canvas></body></html>".to_vec(),
        )
        .unwrap();
    let signed_web = builder.build_signed(&sk, "dev-key-1").unwrap();
    let web_path = dir.path().join("desktop-web-world.fapp");
    std::fs::write(&web_path, &signed_web).unwrap();

    let inst_ok = dispatch(
        &host,
        "plugins.installArchive",
        json!({ "file_path": web_path.to_str().unwrap(), "approved_diff": true }),
    );
    assert_eq!(inst_ok["ok"], true, "web-entry desktop .fapp must install on Android: {inst_ok}");
    assert_eq!(inst_ok["data"]["plugin"]["requires_desktop_scripts"], false);

    // 3. Headless desktop-only `.fapp` (NO web_index) MUST still fail closed with UnsupportedPlatform!
    let headless_manifest: fabushi_harness::apps::FabushiAppManifestV1 = serde_json::from_value(json!({
        "schema": "fabushi.app/v1",
        "id": "community.showcase.desktop-headless-only",
        "slug": "desktop-headless-only",
        "name": "Desktop Headless Only",
        "version": "1.0.0",
        "description": "Headless plugin without web UI",
        "author": { "name": "Showcase Studio" },
        "category": "developer",
        "trustTier": "community",
        "platforms": ["desktop"],
        "minHostApi": "1.0.0",
        "entry": { "uiSchema": "ui/schema.json" },
        "capabilities": { "required": [], "optional": [] },
        "network": { "allowHosts": [] }
    }))
    .unwrap();
    let mut h_builder = fabushi_harness::apps::package::FappPackageBuilder::new(headless_manifest).unwrap();
    h_builder
        .add_file("ui/schema.json", b"{\"version\":1,\"root\":{\"type\":\"text\",\"text\":\"hi\"}}".to_vec())
        .unwrap();
    let signed_headless = h_builder.build_signed(&sk, "dev-key-1").unwrap();
    let headless_path = dir.path().join("desktop-headless.fapp");
    std::fs::write(&headless_path, &signed_headless).unwrap();

    let inst_fail = dispatch(
        &host,
        "plugins.installArchive",
        json!({ "file_path": headless_path.to_str().unwrap(), "approved_diff": true }),
    );
    assert_eq!(inst_fail["ok"], false, "headless desktop-only .fapp must still fail closed on Android");
    assert!(
        inst_fail["error"]["message"]
            .as_str()
            .unwrap_or("")
            .contains("android"),
        "expected UnsupportedPlatform android error: {inst_fail}"
    );
}

#[test]
fn v320_swipe_prepare_item_ephemeral_hydration_scene_bundle_first_frame_and_threejs_addons() {
    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();

    // Build a signed community 3D `.fapp` declaring `platforms: ["desktop"]` ONLY
    let (sk, _vk) = fabushi_harness::apps::package::generate_ed25519_keypair().unwrap();
    let scene_manifest: fabushi_harness::apps::FabushiAppManifestV1 = serde_json::from_value(json!({
        "schema": "fabushi.app/v1",
        "id": "community.showcase.crystal-orbit",
        "slug": "crystal-orbit",
        "name": "Crystal Orbit 3D",
        "version": "1.0.0",
        "description": "3D Three.js scene",
        "author": { "name": "Showcase Studio" },
        "category": "entertainment",
        "trustTier": "community",
        "platforms": ["desktop"],
        "minHostApi": "1.0.0",
        "entry": { "webIndex": "ui/web/index.html" },
        "interactive": {
            "hasUi": true,
            "swipeFeedEligible": true,
            "assetKind": "scene3d",
            "renderEngine": "three_js",
            "controlsHint": "Drag to orbit",
            "tour": {
                "supported": true,
                "autoPlayOnFeed": true,
                "mode": "director_api"
            }
        },
        "capabilities": { "required": [], "optional": [] },
        "network": { "allowHosts": [] }
    }))
    .unwrap();
    let mut builder = fabushi_harness::apps::package::FappPackageBuilder::new(scene_manifest.clone()).unwrap();
    builder
        .add_file(
            "ui/web/index.html",
            b"<!doctype html><html><head><title>Crystal Orbit</title></head><body><canvas></canvas><script>new OrbitControls();</script></body></html>".to_vec(),
        )
        .unwrap();
    let fapp_bytes = builder.build_signed(&sk, "dev-key-orbit").unwrap();
    let fapp_sha = fabushi_harness::apps::package::sha256_hex(&fapp_bytes);

    let fapp_bytes_arc = Arc::new(fapp_bytes);
    let fapp_sha_clone = fapp_sha.clone();
    let manifest_json = serde_json::to_value(&scene_manifest).unwrap();
    let mock_url = start_mock_raw_server(move |_method, path| {
        if path == "/api/v1/status" {
            return (
                200,
                "application/json".into(),
                vec![],
                br#"{"status":"healthy","version":"2.64.0"}"#.to_vec(),
            );
        }
        if path.starts_with("/api/v1/fabushi/apps/catalog/community.showcase.crystal-orbit") {
            let body = serde_json::to_vec(&json!({
                "id": "community.showcase.crystal-orbit",
                "slug": "crystal-orbit",
                "name": "Crystal Orbit 3D",
                "version": "1.0.0",
                "description": "3D Three.js scene",
                "category": "entertainment",
                "trustTier": "community",
                "platforms": ["desktop"],
                "sha256": fapp_sha_clone,
                "downloadUrl": "/api/v1/fabushi/apps/packages/community.showcase.crystal-orbit/1.0.0.zip",
                "installCount": 0,
                "distributionKind": "fappBundle",
                "hasUi": true,
                "interactive": manifest_json["interactive"],
                "manifest": manifest_json
            }))
            .unwrap();
            return (200, "application/json".into(), vec![], body);
        }
        if path.starts_with("/api/v1/fabushi/apps/packages/community.showcase.crystal-orbit/1.0.0") {
            return (
                200,
                "application/zip".into(),
                vec![
                    ("X-Fabushi-Package-Sha256".into(), fapp_sha_clone.clone()),
                    ("ETag".into(), format!("\"{fapp_sha_clone}\"")),
                ],
                (*fapp_bytes_arc).clone(),
            );
        }
        if path == "/api/v1/fabushi/scenes/sc_demo_1/bundle" {
            return (
                200,
                "text/html; charset=utf-8".into(),
                vec![],
                b"<!doctype html><html><body><canvas></canvas><script>console.log('scene');</script></body></html>".to_vec(),
            );
        }
        (404, "application/json".into(), vec![], br#"{"error":"not_found"}"#.to_vec())
    });

    let ep = dispatch(&host, "auth.setEndpoint", json!({ "server_url": mock_url }));
    assert_eq!(ep["ok"], true);

    // 1. scenes.prepareSwipeItem hydrates `platforms: ["desktop"]` .fapp ephemerally with ZERO plugin_installer mutation!
    let prep = dispatch(
        &host,
        "scenes.prepareSwipeItem",
        json!({
            "app_id": "community.showcase.crystal-orbit",
            "version": "1.0.0",
            "sha256": fapp_sha,
            "interaction": "browse",
            "autoplay_tour": true,
            "dpr": "extreme"
        }),
    );
    assert_eq!(prep["ok"], true, "prepareSwipeItem failed: {prep}");
    assert_eq!(prep["data"]["hydrated_ephemeral"], true);
    assert_eq!(prep["data"]["distribution_kind"], "fappBundle");
    assert_eq!(prep["data"]["tour_supported"], true);
    assert_eq!(prep["data"]["auto_play_tour"], true);
    assert_eq!(prep["data"]["launch_url"], prep["data"]["scene_url"]);
    assert!(
        host.plugin_installer
            .get_installed("community.showcase.crystal-orbit")
            .is_none(),
        "ephemeral swipe hydration must NOT pollute plugin_installer"
    );

    let swipe_url = prep["data"]["launch_url"].as_str().unwrap();
    let html = host.runtime.block_on(async {
        let resp = reqwest::get(swipe_url).await.expect("GET hydrated swipe HTML");
        assert_eq!(resp.status().as_u16(), 200);
        resp.text().await.unwrap()
    });
    assert!(
        html.contains("__FABUSHI_WEBGL_GOVERNOR__") && html.contains("__FABUSHI_SCENE_HOST__"),
        "hydrated swipe HTML must inject WebGL2 Governor and Scene Host bridge"
    );
    assert!(
        host.app_data_dir.join("cache").join("scenes").exists()
            && host.app_data_dir.join("cache").join("scenes_prepared").exists(),
        "Android-writable scene disk caches must exist under app_data_dir"
    );

    // 2. scenes.getBundle returns BOTH `scene_url` and `launch_url`
    let bundle = dispatch(
        &host,
        "scenes.getBundle",
        json!({ "scene_id": "sc_demo_1", "slug": "demo-wave" }),
    );
    assert_eq!(bundle["ok"], true, "scenes.getBundle failed: {bundle}");
    assert_eq!(bundle["data"]["scene_url"], bundle["data"]["launch_url"]);
    assert!(bundle["data"]["launch_url"].as_str().unwrap().starts_with("http://127.0.0.1:"));

    // 3. Three.js r180 newly synced addons (`ConvexGeometry.js` & `ConvexHull.js`) serve HTTP 200
    let srv = mahayana_app_host::plugins::ensure_scene_server(&host).unwrap();
    host.runtime.block_on(async {
        for rel in [
            "examples/jsm/geometries/ConvexGeometry.js",
            "examples/jsm/math/ConvexHull.js",
        ] {
            let u = format!("{}/s/{}/vendor/three@0.180.0/{rel}", srv.base_url(), srv.token());
            let resp = reqwest::get(&u).await.expect("GET three.js addon");
            assert_eq!(resp.status().as_u16(), 200, "missing Three.js addon {rel}");
            let js = resp.text().await.unwrap();
            assert!(js.len() > 200, "empty Three.js addon {rel}");
        }
    });

    // 4. FirstFrameReady event emits BOTH `slug` and `scene_id` plus FPS/DPR/capability telemetry
    let events_url = format!("{}/s/{}/events", srv.base_url(), srv.token());
    host.runtime.block_on(async {
        let resp = reqwest::Client::new()
            .post(&events_url)
            .json(&json!({
                "slug": "crystal-orbit",
                "kind": "first_frame_ready",
                "detail": "rendered",
                "fps": 60,
                "dpr_scale": 0.85,
                "capability": "interactive_3d",
                "frame_ms": 16.2,
                "drs_scale": 0.9,
                "governor_active": true
            }))
            .send()
            .await
            .expect("POST first_frame_ready");
        assert_eq!(resp.status().as_u16(), 204);
        tokio::time::sleep(std::time::Duration::from_millis(40)).await;
    });

    let polled = dispatch(&host, "sync.pollEvents", json!({ "cursor": 0 }));
    let evs = polled["data"]["events"].as_array().unwrap();
    let ffr = evs
        .iter()
        .find(|e| e["type"] == "scene_bridge_event" && e["kind"] == "first_frame_ready")
        .expect("expected first_frame_ready scene_bridge_event");
    assert_eq!(ffr["slug"], "crystal-orbit");
    assert_eq!(ffr["scene_id"], "crystal-orbit");
    assert_eq!(ffr["fps"], 60);
    assert_eq!(ffr["capability"], "interactive_3d");
    assert_eq!(ffr["governor_active"], true);
}

#[test]
fn v320_hosted_set_enabled_prepare_swipe_metadata_and_moderation_report_aliases() {
    use gpui_telegram_proto::moderation_contracts::{ModerationContentDomain, ReportReasonCategory};
    use mahayana_app_host::plugins::parse_moderation_report_request;

    // 1. moderation.report accepts BOTH canonical proto strings AND legacy shorthand aliases
    let r_canon = parse_moderation_report_request(&json!({
        "domain": "mini_app",
        "target_id": "com.fabushi.global-dharma",
        "reason_category": "spam_or_low_quality",
        "reason_detail": "test detail"
    }))
    .expect("canonical moderation report must parse");
    assert_eq!(r_canon.domain, ModerationContentDomain::MiniApp);
    assert_eq!(r_canon.reason_category, ReportReasonCategory::SpamOrLowQuality);
    assert_eq!(r_canon.reason_detail, "test detail");

    let r_alias = parse_moderation_report_request(&json!({
        "domain": "fapp_app",
        "target_id": "io.fabushi.showcase.world-slices-xl-sonnet",
        "reason_category": "nsfw",
        "detail": "legacy alias"
    }))
    .expect("legacy alias moderation report must parse");
    assert_eq!(r_alias.domain, ModerationContentDomain::MiniApp);
    assert_eq!(r_alias.reason_category, ReportReasonCategory::NsfwOrViolence);
    assert_eq!(r_alias.reason_detail, "legacy alias");

    let r_spam = parse_moderation_report_request(&json!({
        "domain": "code_scene",
        "target_id": "sc_1",
        "reason_category": "spam"
    }))
    .expect("code_scene + spam must parse");
    assert_eq!(r_spam.domain, ModerationContentDomain::CodeScene);
    assert_eq!(r_spam.reason_category, ReportReasonCategory::SpamOrLowQuality);

    // 2. plugins.setEnabled toggles installed HostedUrl app AND scenes.prepareSwipeItem returns canonical_origin + attribution_text
    let dir = tempfile::tempdir().unwrap();
    let host = AndroidHost::new(dir.path(), true).unwrap();
    let hosted_manifest: fabushi_harness::apps::FabushiAppManifestV1 = serde_json::from_value(json!({
        "schema": "fabushi.app/v1",
        "id": "web.thirdparty.com.sarvakosa",
        "slug": "sarvakosa-com",
        "name": "梵音宝典",
        "version": "1.0.0",
        "description": "梵文陀罗尼资料库",
        "author": { "name": "Sarvakosa" },
        "category": "reference",
        "trustTier": "community",
        "distributionKind": "hostedUrl",
        "platforms": ["desktop", "android", "web"],
        "minHostApi": "1.0.0",
        "entry": {},
        "hostedWeb": {
            "launchUrl": "https://sarvakosa.com/",
            "canonicalOrigin": "https://sarvakosa.com",
            "allowedNavOrigins": ["https://sarvakosa.com"],
            "ownershipMode": "thirdPartyDirectory",
            "attributionText": "Third-party website hosted at sarvakosa.com",
            "iconUrl": "https://sarvakosa.com/favicon.svg",
            "bridgeInjection": "none"
        },
        "capabilities": { "required": [], "optional": [] },
        "network": { "allowHosts": [] }
    }))
    .unwrap();
    host.hosted_installer
        .install_or_update(&hosted_manifest, false)
        .unwrap();

    let prep_hosted = dispatch(
        &host,
        "scenes.prepareSwipeItem",
        json!({ "app_id": "web.thirdparty.com.sarvakosa" }),
    );
    assert_eq!(prep_hosted["ok"], true, "prepareSwipeItem hostedUrl failed: {prep_hosted}");
    assert_eq!(prep_hosted["data"]["canonical_origin"], "https://sarvakosa.com");
    assert_eq!(
        prep_hosted["data"]["attribution_text"],
        "Third-party website hosted at sarvakosa.com"
    );

    let dis = dispatch(
        &host,
        "plugins.setEnabled",
        json!({ "app_id": "web.thirdparty.com.sarvakosa", "enabled": false }),
    );
    assert_eq!(dis["ok"], true, "plugins.setEnabled disable hostedUrl failed: {dis}");
    assert_eq!(dis["data"]["plugin"]["enabled"], false);
    assert_eq!(dis["data"]["plugin"]["status"], "disabled");

    let launch_dis = dispatch(
        &host,
        "plugins.launchInfo",
        json!({ "app_id": "web.thirdparty.com.sarvakosa" }),
    );
    assert_eq!(launch_dis["ok"], false);
    assert_eq!(launch_dis["error"]["code"], "plugin_disabled");

    let reen = dispatch(
        &host,
        "plugins.setEnabled",
        json!({ "app_id": "web.thirdparty.com.sarvakosa", "enabled": true }),
    );
    assert_eq!(reen["ok"], true, "plugins.setEnabled reenable hostedUrl failed: {reen}");
    assert_eq!(reen["data"]["plugin"]["enabled"], true);

    let launch_ok = dispatch(
        &host,
        "plugins.launchInfo",
        json!({ "app_id": "web.thirdparty.com.sarvakosa" }),
    );
    assert_eq!(launch_ok["ok"], true);
}




