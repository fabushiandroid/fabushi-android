use mahayana_app_host::resilience::{
    sanitize_error, snap_stream_slice, Attempt, AttemptCounter, Delivery, FollowEvent,
    FollowMachine, FollowState, LineReveal, LineRevealConfig, QueueEffect, QueueMachine,
    QueuedPrompt, StepTiming, Ticket, TurnTpsCalculator, DEFAULT_MAX_ERROR_CHARS, GONE_SECS,
    MUTATION_TIMEOUT_SECS, UNDO_DOUBT_SECS,
};
use mahayana_app_host::MahayanaAndroidHost;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::thread;
use std::time::{Duration, Instant};

struct TempDirGuard {
    path: PathBuf,
}

impl TempDirGuard {
    fn new(tag: &str) -> Self {
        let path = std::env::temp_dir().join(format!(
            "fabushi_m2_{}_{}",
            tag,
            uuid::Uuid::new_v4().simple()
        ));
        std::fs::create_dir_all(&path).expect("create isolated temp dir");
        Self { path }
    }

    fn path(&self) -> &Path {
        &self.path
    }

    fn prod_host(&self) -> MahayanaAndroidHost {
        MahayanaAndroidHost::new(&self.path, false).expect("open prod host")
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

fn dispatch_ok(host: &MahayanaAndroidHost, method: &str, params: Value) -> Value {
    let raw = host.dispatch_json(&json!({ "method": method, "params": params }).to_string());
    let parsed: Value = serde_json::from_str(&raw).expect("valid response json");
    assert_eq!(
        parsed["ok"], true,
        "Expected ok=true for '{method}', got: {raw}"
    );
    parsed["result"].clone()
}

fn dispatch_err(host: &MahayanaAndroidHost, method: &str, params: Value) -> String {
    let raw = host.dispatch_json(&json!({ "method": method, "params": params }).to_string());
    let parsed: Value = serde_json::from_str(&raw).expect("valid response json");
    assert_eq!(
        parsed["ok"], false,
        "Expected ok=false for '{method}', got: {raw}"
    );
    parsed["error"]
        .as_str()
        .expect("error string")
        .to_string()
}

fn assert_no_plaintext_bytes_on_disk(dir: &Path, secret: &str) {
    let needle = secret.as_bytes();
    assert!(!needle.is_empty());
    for entry in std::fs::read_dir(dir).expect("read dir") {
        let entry = entry.expect("dir entry");
        let p = entry.path();
        if p.is_file() {
            let bytes = std::fs::read(&p).expect("read file bytes");
            assert!(
                !bytes.windows(needle.len()).any(|w| w == needle),
                "Plaintext secret '{}' leaked on disk in '{}'!",
                secret,
                p.display()
            );
        }
    }
}

// ============================================================================
// Deterministic Loopback HTTP Mock Server (Zero New Crates, Condvar-Ready)
// ============================================================================

#[derive(Debug, Clone)]
struct CapturedReq {
    method: String,
    path: String,
    headers: HashMap<String, String>,
    body: String,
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
            content_type: "application/json".into(),
            extra_headers: Vec::new(),
            body: val.to_string().into_bytes(),
            delay_ms: 0,
        }
    }

    fn text(status: u16, content_type: &str, body: &str) -> Self {
        Self {
            status,
            content_type: content_type.into(),
            extra_headers: Vec::new(),
            body: body.as_bytes().to_vec(),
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

    fn with_header(mut self, k: &str, v: &str) -> Self {
        self.extra_headers.push((k.into(), v.into()));
        self
    }

    fn with_delay(mut self, delay_ms: u64) -> Self {
        self.delay_ms = delay_ms;
        self
    }
}

type HandlerFn = Arc<dyn Fn(&CapturedReq) -> MockResp + Send + Sync>;

struct LoopbackServer {
    addr: SocketAddr,
    stop: Arc<AtomicBool>,
    captured: Arc<Mutex<Vec<CapturedReq>>>,
    delay_entered: Arc<(Mutex<bool>, Condvar)>,
    hit_count: Arc<AtomicUsize>,
    listener_thread: Option<thread::JoinHandle<()>>,
    workers: Arc<Mutex<Vec<thread::JoinHandle<()>>>>,
}

impl LoopbackServer {
    fn start<F>(handler: F) -> Self
    where
        F: Fn(&CapturedReq) -> MockResp + Send + Sync + 'static,
    {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind loopback");
        let addr = listener.local_addr().expect("local addr");
        let stop = Arc::new(AtomicBool::new(false));
        let captured = Arc::new(Mutex::new(Vec::new()));
        let delay_entered = Arc::new((Mutex::new(false), Condvar::new()));
        let hit_count = Arc::new(AtomicUsize::new(0));
        let workers = Arc::new(Mutex::new(Vec::new()));

        let handler: HandlerFn = Arc::new(handler);
        let stop_c = Arc::clone(&stop);
        let cap_c = Arc::clone(&captured);
        let de_c = Arc::clone(&delay_entered);
        let hc_c = Arc::clone(&hit_count);
        let workers_c = Arc::clone(&workers);

        let listener_thread = thread::spawn(move || {
            for stream_res in listener.incoming() {
                if stop_c.load(Ordering::SeqCst) {
                    break;
                }
                let Ok(stream) = stream_res else {
                    break;
                };
                if stop_c.load(Ordering::SeqCst) {
                    break;
                }
                let h = Arc::clone(&handler);
                let cap = Arc::clone(&cap_c);
                let de = Arc::clone(&de_c);
                let hc = Arc::clone(&hc_c);
                let w = thread::spawn(move || {
                    handle_http_conn(stream, h, cap, de, hc);
                });
                if let Ok(mut wg) = workers_c.lock() {
                    wg.push(w);
                }
            }
        });

        Self {
            addr,
            stop,
            captured,
            delay_entered,
            hit_count,
            listener_thread: Some(listener_thread),
            workers,
        }
    }

    fn base_url(&self) -> String {
        format!("http://{}", self.addr)
    }

    fn requests(&self) -> Vec<CapturedReq> {
        self.captured.lock().unwrap().clone()
    }

    fn hits(&self) -> usize {
        self.hit_count.load(Ordering::SeqCst)
    }
}

impl Drop for LoopbackServer {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::SeqCst);
        let _ = TcpStream::connect(self.addr);
        if let Some(t) = self.listener_thread.take() {
            let _ = t.join();
        }
        if let Ok(mut wg) = self.workers.lock() {
            for w in wg.drain(..) {
                let _ = w.join();
            }
        }
    }
}

fn handle_http_conn(
    mut stream: TcpStream,
    handler: HandlerFn,
    captured: Arc<Mutex<Vec<CapturedReq>>>,
    delay_entered: Arc<(Mutex<bool>, Condvar)>,
    hit_count: Arc<AtomicUsize>,
) {
    let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
    let mut reader = BufReader::new(stream.try_clone().expect("clone stream"));
    let mut request_line = String::new();
    if reader.read_line(&mut request_line).unwrap_or(0) == 0 {
        return;
    }
    let parts: Vec<&str> = request_line.trim().split_whitespace().collect();
    if parts.len() < 2 {
        return;
    }
    let method = parts[0].to_string();
    let path = parts[1].to_string();

    let mut headers = HashMap::new();
    let mut content_length = 0usize;
    loop {
        let mut line = String::new();
        if reader.read_line(&mut line).unwrap_or(0) == 0 {
            break;
        }
        let trimmed = line.trim();
        if trimmed.is_empty() {
            break;
        }
        if let Some((k, v)) = trimmed.split_once(':') {
            let lk = k.trim().to_ascii_lowercase();
            let lv = v.trim().to_string();
            if lk == "content-length" {
                content_length = lv.parse::<usize>().unwrap_or(0);
            }
            headers.insert(lk, lv);
        }
    }

    let mut body_bytes = vec![0u8; content_length];
    if content_length > 0 {
        let _ = reader.read_exact(&mut body_bytes);
    }
    let req = CapturedReq {
        method,
        path,
        headers,
        body: String::from_utf8_lossy(&body_bytes).to_string(),
    };
    hit_count.fetch_add(1, Ordering::SeqCst);
    captured.lock().unwrap().push(req.clone());

    let resp = handler(&req);
    if resp.delay_ms > 0 {
        {
            let (lock, cvar) = &*delay_entered;
            let mut started = lock.lock().unwrap();
            *started = true;
            cvar.notify_all();
        }
        thread::sleep(Duration::from_millis(resp.delay_ms));
    }

    let reason = match resp.status {
        200 => "OK",
        201 => "Created",
        400 => "Bad Request",
        401 => "Unauthorized",
        403 => "Forbidden",
        404 => "Not Found",
        405 => "Method Not Allowed",
        422 => "Unprocessable Entity",
        501 => "Not Implemented",
        _ => "Status",
    };
    let mut raw = format!(
        "HTTP/1.1 {} {}\r\nContent-Type: {}\r\nContent-Length: {}\r\nConnection: close\r\n",
        resp.status,
        reason,
        resp.content_type,
        resp.body.len()
    );
    for (k, v) in &resp.extra_headers {
        raw.push_str(&format!("{k}: {v}\r\n"));
    }
    raw.push_str("\r\n");
    let _ = stream.write_all(raw.as_bytes());
    let _ = stream.write_all(&resp.body);
    let _ = stream.flush();
}

fn configure_host_endpoint(host: &MahayanaAndroidHost, base_url: &str, token: Option<&str>) {
    let mut params = json!({ "endpoint": base_url });
    if let Some(tok) = token {
        params["token"] = json!(tok);
    }
    dispatch_ok(host, "telegram.server.configureEndpoint", params);
}

// ============================================================================
// 1. feature.info Parity Metadata (`A05`)
// ============================================================================

#[test]
fn test_m2_feature_info_prod_vs_test() {
    let dir = TempDirGuard::new("feature_info");
    let prod = dir.prod_host();
    let p_info = dispatch_ok(&prod, "feature.info", json!({}));
    assert_eq!(p_info["platform"], "android");
    assert_eq!(p_info["protocolVersion"], "2");
    assert_eq!(p_info["runtimeVersion"], "2.8.0");
    assert_eq!(p_info["desktopParityVersion"], "2.7.1");
    assert_eq!(p_info["desktopParityCommit"], "f4dbe5462d");
    assert_eq!(p_info["engine"], "mahayana-gpui-telegram-mika");
    assert_eq!(p_info["sqliteWal"], true);

    let test = dir.test_host();
    let t_info = dispatch_ok(&test, "feature.info", json!({}));
    assert_eq!(t_info["runtimeVersion"], "2.8.0-test");
    assert_eq!(t_info["desktopParityVersion"], "2.7.1");
    assert_eq!(t_info["desktopParityCommit"], "f4dbe5462d");
}

// ============================================================================
// 2. Resilience: Attempt / Ticket / Epoch Fencing (`E17`)
// ============================================================================

#[test]
fn test_m2_resilience_attempt_ticket_and_bump_epoch_fencing() {
    // Pure Rust API invariants
    let mut counter = AttemptCounter::new();
    assert!(counter.is_stale(Attempt::ZERO));
    assert!(!Attempt::ZERO.is_valid());
    let a1 = counter.next();
    assert!(a1.is_valid());
    assert!(counter.is_current(a1));
    let ticket = Ticket::new("load_chat", "sess_A", a1);
    assert!(ticket.is_current_for(&counter, "sess_A"));
    assert!(!ticket.is_current_for(&counter, "sess_B"));
    let a2 = counter.next();
    assert!(counter.is_stale(a1));
    assert!(counter.is_current(a2));
    counter.invalidate();
    assert!(counter.is_stale(a2));

    // JSON-RPC fencing + global bumpEpoch
    let dir = TempDirGuard::new("attempt_fence");
    let host = dir.prod_host();
    let first = dispatch_ok(&host, "resilience.nextAttempt", json!({ "scopeKey": "chat:42" }));
    let att1 = first["attemptId"].as_u64().unwrap();
    let ep1 = first["epoch"].as_u64().unwrap();
    assert!(att1 >= 1);
    assert!(ep1 >= 1);

    let chk1 = dispatch_ok(
        &host,
        "resilience.checkAttempt",
        json!({ "scopeKey": "chat:42", "attemptId": att1, "epoch": ep1 }),
    );
    assert_eq!(chk1["valid"], true);

    // Zero attempt is always stale
    let chk_zero = dispatch_ok(
        &host,
        "resilience.checkAttempt",
        json!({ "scopeKey": "chat:42", "attemptId": 0 }),
    );
    assert_eq!(chk_zero["valid"], false);

    // Advancing same scope invalidates att1
    let second = dispatch_ok(&host, "resilience.nextAttempt", json!({ "scopeKey": "chat:42" }));
    let att2 = second["attemptId"].as_u64().unwrap();
    assert_eq!(att2, att1 + 1);
    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "chat:42", "attemptId": att1 })
        )["valid"],
        false
    );
    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "chat:42", "attemptId": att2 })
        )["valid"],
        true
    );

    // bumpEpoch invalidates ALL active scopes (account switch / chat switch)
    let other = dispatch_ok(&host, "resilience.nextAttempt", json!({ "scopeKey": "feed:home" }));
    let bumped = dispatch_ok(&host, "resilience.bumpEpoch", json!({}));
    let ep2 = bumped["epoch"].as_u64().unwrap();
    assert_eq!(ep2, ep1 + 1);

    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "chat:42", "attemptId": att2, "epoch": ep1 })
        )["valid"],
        false
    );
    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "chat:42", "attemptId": att2 })
        )["valid"],
        false
    );
    assert_eq!(
        dispatch_ok(
            &host,
            "resilience.checkAttempt",
            json!({ "scopeKey": "feed:home", "attemptId": other["attemptId"] })
        )["valid"],
        false
    );
}

// ============================================================================
// 3. Resilience: 1000-Char Sanitized Error Diagnostic Redactor (`E20`)
// ============================================================================

#[test]
fn test_m2_resilience_error_redactor_and_global_dispatch_envelope() {
    let dir = TempDirGuard::new("redactor");
    let host = dir.prod_host();

    let raw_secret_msg = concat!(
        "HTTP 401: Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.super_jwt_payload.sig ",
        "proxy=http://alice:SuperSecretPass99@proxy.corp.local:8080/v1?api_key=fb_sk_live_9876543210&token=tok_query_secret&custom_token=abc123&safe=ok ",
        "headers X-Api-Key: sk-ant-api03-secretvalue123456 Cookie: sid=cookie_secret_val ",
        "json {\"password\": \"hunter2\", \"refreshToken\": \"ref_tok_secret_99\", \"ok\": \"keep\"} ",
        "gh=ghp_1234567890abcdef1234 slack=xoxb-1234567890-abcdef ",
        "-----BEGIN PRIVATE KEY-----\nMIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcw\n-----END PRIVATE KEY-----"
    );

    let res = dispatch_ok(
        &host,
        "resilience.sanitizeError",
        json!({ "message": raw_secret_msg }),
    );
    let sanitized = res["sanitized"].as_str().unwrap();
    assert!(sanitized.starts_with("HTTP 401:"), "Prefix must be preserved: {sanitized}");
    assert!(res["redactionCount"].as_u64().unwrap() >= 9);
    for secret in [
        "eyJhbGciOiJIUzI1NiJ9",
        "super_jwt_payload",
        "SuperSecretPass99",
        "fb_sk_live_9876543210",
        "tok_query_secret",
        "abc123",
        "sk-ant-api03-secretvalue123456",
        "cookie_secret_val",
        "hunter2",
        "ref_tok_secret_99",
        "ghp_1234567890abcdef1234",
        "xoxb-1234567890-abcdef",
        "MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcw",
    ] {
        assert!(
            !sanitized.contains(secret),
            "Secret '{secret}' was NOT redacted! Result: {sanitized}"
        );
    }
    assert!(sanitized.contains("safe=ok"), "Benign query param must survive: {sanitized}");
    assert!(sanitized.contains("\"ok\": \"keep\""), "Benign JSON field must survive: {sanitized}");

    // Preserve canonical prefixes and non-secret diagnostics verbatim
    for verbatim in [
        "HTTP 401: Unauthorized: tok_A revoked",
        "HTTP 502: Upstream returned HTTP 401",
        "AUTH_REQUIRED: Not logged in to gpui_telegram_server",
        "PROVIDER_NOT_CONFIGURED: No AI provider configured",
        "CALL_TRANSPORT_UNAVAILABLE: Native WebRTC VoIP call transport is not available",
        "TONCONNECT_UNAVAILABLE: No remote wallet bridge",
    ] {
        let out = sanitize_error(verbatim, DEFAULT_MAX_ERROR_CHARS);
        assert_eq!(out.sanitized, verbatim);
        assert!(!out.truncated);
    }

    // UTF-8 multi-byte emoji / CJK boundary truncation at 1000 chars (never panics!)
    let emoji_payload = format!("HTTP 500: {}", "🌸中文🚀".repeat(450));
    let trunc = dispatch_ok(
        &host,
        "resilience.sanitizeError",
        json!({ "message": emoji_payload }),
    );
    let t_str = trunc["sanitized"].as_str().unwrap();
    assert_eq!(trunc["truncated"], true);
    assert!(t_str.chars().count() <= 1000);
    assert!(t_str.ends_with("..."));
    assert!(t_str.starts_with("HTTP 500:"));

    // Global dispatch_json error envelope MUST redact secrets returned by a server 500!
    let srv = LoopbackServer::start(|_req| {
        MockResp::json(
            500,
            json!({
                "error": format!(
                    "upstream failed with Bearer live_secret_jwt_xyz and fb_sk_prod_secret999 {}",
                    "x".repeat(1500)
                )
            }),
        )
    });
    configure_host_endpoint(&host, &srv.base_url(), Some("sess_tok_valid"));
    let err = dispatch_err(&host, "billing.summary", json!({}));
    assert!(err.starts_with("HTTP 500:"), "got: {err}");
    assert!(!err.contains("live_secret_jwt_xyz"));
    assert!(!err.contains("fb_sk_prod_secret999"));
    assert!(err.chars().count() <= 1000);
}

// ============================================================================
// 4. Resilience: SQLite WAL DraftJournal Cold-Restart & Account Isolation
// ============================================================================

#[test]
fn test_m2_resilience_draft_journal_cold_restart_and_account_isolation() {
    let dir = TempDirGuard::new("draft_journal");
    {
        let host = dir.prod_host();
        let s1 = dispatch_ok(
            &host,
            "resilience.draftSave",
            json!({
                "accountId": "acct_alice",
                "chatId": 1001,
                "text": "Draft one",
                "replyToId": "msg_55",
                "attachmentsJson": "[{\"kind\":\"photo\",\"id\":\"p1\"}]"
            }),
        );
        assert_eq!(s1["draftRev"], 1);

        let s2 = dispatch_ok(
            &host,
            "resilience.draftSave",
            json!({
                "accountId": "acct_alice",
                "chatId": "1001",
                "text": "Draft two updated",
                "replyToId": "msg_55"
            }),
        );
        assert_eq!(s2["draftRev"], 2);

        dispatch_ok(
            &host,
            "resilience.draftSave",
            json!({
                "accountId": "acct_bob",
                "chatId": 1001,
                "text": "Bob isolated draft"
            }),
        );
    }

    // Reopen fresh prod host on same directory (SQLite WAL cold restart)
    let host2 = dir.prod_host();
    let loaded = dispatch_ok(
        &host2,
        "resilience.draftLoad",
        json!({ "accountId": "acct_alice", "chatId": 1001 }),
    );
    assert_eq!(loaded["found"], true);
    assert_eq!(loaded["text"], "Draft two updated");
    assert_eq!(loaded["replyToId"], "msg_55");
    assert_eq!(loaded["draftRev"], 2);
    assert_eq!(loaded["draft"]["text"], "Draft two updated");

    // Delete bumps draftRev as tombstone and hides draft
    let del = dispatch_ok(
        &host2,
        "resilience.draftDelete",
        json!({ "accountId": "acct_alice", "chatId": 1001 }),
    );
    assert_eq!(del["deleted"], true);
    assert_eq!(del["draftRev"], 3);
    assert_eq!(
        dispatch_ok(
            &host2,
            "resilience.draftLoad",
            json!({ "accountId": "acct_alice", "chatId": 1001 })
        )["found"],
        false
    );

    // Clear account wipes only acct_alice, leaving acct_bob untouched
    let cleared = dispatch_ok(
        &host2,
        "resilience.draftClearAccount",
        json!({ "accountId": "acct_alice" }),
    );
    assert_eq!(cleared["cleared"], true);
    let bob = dispatch_ok(
        &host2,
        "resilience.draftLoad",
        json!({ "accountId": "acct_bob", "chatId": 1001 }),
    );
    assert_eq!(bob["found"], true);
    assert_eq!(bob["text"], "Bob isolated draft");
}

// ============================================================================
// 5. Resilience: QueueMachine (`E08`), FollowMachine, LineReveal, TurnTps
// ============================================================================

#[test]
fn test_m2_resilience_queue_follow_line_reveal_and_tps() {
    let dir = TempDirGuard::new("state_machines");
    let host = dir.prod_host();

    // 5a. QueueMachine + routine-run steer refusal guard (E08)
    let enq1 = dispatch_ok(
        &host,
        "resilience.queueEnqueue",
        json!({ "scopeKey": "chat:9", "id": "q1", "text": "first prompt", "nowMs": 1_000 }),
    );
    assert_eq!(enq1["items"].as_array().unwrap().len(), 1);
    dispatch_ok(
        &host,
        "resilience.queueEnqueue",
        json!({ "scopeKey": "chat:9", "id": "q2", "text": "second prompt", "nowMs": 1_100 }),
    );

    // Steer during routine run -> strictly `"routine-run"`, `"Not steered"`, `"Routine run"`, kept in FIFO!
    let routine_res = dispatch_ok(
        &host,
        "resilience.queueSteer",
        json!({
            "scopeKey": "chat:9",
            "itemId": "q2",
            "activeTurnRoutine": true,
            "providerSupportsSteer": true,
            "transportOk": true
        }),
    );
    let eval_r = &routine_res["steerEvaluation"];
    assert_eq!(eval_r["steered"], false);
    assert_eq!(eval_r["steerRefused"], true);
    assert_eq!(eval_r["keptQueued"], true);
    assert_eq!(eval_r["fallbackReason"], "routine-run");
    assert_eq!(eval_r["badgeLabel"], "Not steered");
    assert_eq!(eval_r["tooltip"], "Routine run");
    // FIFO order preserved: q1 still index 0, q2 still index 1!
    assert_eq!(routine_res["items"][0]["id"], "q1");
    assert_eq!(routine_res["items"][1]["id"], "q2");

    // Distinct from provider-unsupported and steer-failed
    let unsup = dispatch_ok(
        &host,
        "resilience.queueSteer",
        json!({
            "scopeKey": "chat:9",
            "itemId": "q2",
            "activeTurnRoutine": false,
            "providerSupportsSteer": false,
            "transportOk": true
        }),
    );
    assert_eq!(unsup["steerEvaluation"]["fallbackReason"], "provider-unsupported");
    assert_eq!(unsup["items"][0]["id"], "q1");

    let failed = dispatch_ok(
        &host,
        "resilience.queueSteer",
        json!({
            "scopeKey": "chat:9",
            "itemId": "q2",
            "activeTurnRoutine": false,
            "providerSupportsSteer": true,
            "transportOk": false
        }),
    );
    assert_eq!(failed["steerEvaluation"]["fallbackReason"], "steer-failed");
    assert_eq!(failed["items"][0]["id"], "q1");

    // Normal steer succeeds and promotes q2 to front with delivery == steer
    let steered = dispatch_ok(
        &host,
        "resilience.queueSteer",
        json!({
            "scopeKey": "chat:9",
            "itemId": "q2",
            "activeTurnRoutine": false,
            "providerSupportsSteer": true,
            "transportOk": true
        }),
    );
    assert_eq!(steered["steerEvaluation"]["steered"], true);
    assert_eq!(steered["items"][0]["id"], "q2");
    assert_eq!(steered["items"][0]["delivery"], "steer");

    // Pure-Rust QueueMachine invariants: undo doubt window, GONE_SECS, timeout, revert lockout
    let mut qm = QueueMachine::new();
    let eff = qm.enqueue(
        QueuedPrompt {
            id: "p1".into(),
            text: "hello".into(),
            delivery: Delivery::Queue,
            agent: None,
            model: None,
            enqueued_at_ms: 1000,
        },
        1000,
    );
    let att_enq = match &eff[0] {
        QueueEffect::MutationStarted { attempt, .. } => *attempt,
        other => panic!("expected MutationStarted, got {other:?}"),
    };
    assert!(qm.on_mutation_succeeded(att_enq).is_empty());

    // Ambiguous undo arms UNDO_DOUBT_SECS = 60 and resolves cleanly on Synced delivery
    let undo_eff = qm.undo("p1".into(), 2000);
    let att_undo = match &undo_eff[0] {
        QueueEffect::MutationStarted { attempt, .. } => *attempt,
        other => panic!("expected MutationStarted, got {other:?}"),
    };
    assert!(qm.on_mutation_failed(att_undo, true, "timeout".into(), 2100).is_empty());
    // Still queued during doubt window before expiry
    assert!(qm.on_synced(&["p1".into()], &[], 2100 + UNDO_DOUBT_SECS * 500).is_empty());
    assert_eq!(qm.items.len(), 1);
    // Delivered during doubt window -> UndoDeliveredNotice (NO draft restore!)
    let sync_eff = qm.on_synced(&[], &["p1".into()], 2100 + 5000);
    assert!(matches!(sync_eff[0], QueueEffect::UndoDeliveredNotice { .. }));
    assert!(qm.items.is_empty());

    // GONE_SECS = 30 grace and MUTATION_TIMEOUT_SECS = 60
    let e2 = qm.enqueue(
        QueuedPrompt {
            id: "p2".into(),
            text: "stay".into(),
            delivery: Delivery::Queue,
            agent: None,
            model: None,
            enqueued_at_ms: 10_000,
        },
        10_000,
    );
    let a2 = match &e2[0] {
        QueueEffect::MutationStarted { attempt, .. } => *attempt,
        _ => unreachable!(),
    };
    qm.on_mutation_succeeded(a2);
    qm.on_synced(&[], &[], 11_000);
    assert_eq!(qm.items.len(), 1, "item must survive within GONE_SECS grace");
    qm.on_synced(&[], &[], 11_000 + GONE_SECS * 1000);
    assert!(qm.items.is_empty(), "item must prune after GONE_SECS");

    // Timeout + revert lockout
    qm.enqueue(
        QueuedPrompt {
            id: "p3".into(),
            text: "hang".into(),
            delivery: Delivery::Queue,
            agent: None,
            model: None,
            enqueued_at_ms: 50_000,
        },
        50_000,
    );
    let timeout_effs = qm.on_tick(50_000 + MUTATION_TIMEOUT_SECS * 1000);
    assert!(matches!(timeout_effs[0], QueueEffect::MutationTimedOut { .. }));
    qm.reverted = true;
    let blocked = qm.undo("p3".into(), 120_000);
    assert!(matches!(blocked[0], QueueEffect::BlockedByRevert { .. }));

    // 5b. FollowMachine
    let mut fm = FollowMachine::new();
    assert!(fm.is_following());
    assert!(!fm.show_jump_to_latest());
    fm.step(FollowEvent::UserScrolled {
        at_bottom: false,
        screens_from_bottom: 1.0,
    });
    assert_eq!(*fm.state(), FollowState::Detached { far: false });
    assert!(!fm.show_jump_to_latest());
    fm.step(FollowEvent::UserScrolled {
        at_bottom: false,
        screens_from_bottom: 1.25,
    });
    assert!(fm.show_jump_to_latest());
    let f_rpc = dispatch_ok(
        &host,
        "resilience.followStep",
        json!({ "scopeKey": "chat:9", "event": "userScrolled", "atBottom": false, "screensFromBottom": 2.0 }),
    );
    assert_eq!(f_rpc["showJumpToLatest"], true);
    assert_eq!(f_rpc["isFollowing"], false);
    let f_jump = dispatch_ok(
        &host,
        "resilience.followStep",
        json!({ "scopeKey": "chat:9", "event": "jumpToLatest" }),
    );
    assert_eq!(f_jump["isFollowing"], true);
    assert_eq!(f_jump["showJumpToLatest"], false);

    // 5c. LineReveal + snap_stream_slice (UTF-8 CJK/emoji + incomplete Markdown)
    let md_fence = "hello 你好\n```rust";
    assert_eq!(&md_fence[..snap_stream_slice(md_fence, md_fence.len() - 1)], "hello 你好\n");
    let md_link = "see [docs](https://example.com/pa";
    assert_eq!(&md_link[..snap_stream_slice(md_link, md_link.len() - 1)], "see ");
    let md_code = "run `cargo te";
    assert_eq!(&md_code[..snap_stream_slice(md_code, md_code.len() - 1)], "run ");
    let md_bold = "very **import";
    assert_eq!(&md_bold[..snap_stream_slice(md_bold, md_bold.len() - 1)], "very ");
    let emoji = "hi 🌸🚀 end";
    let snapped = snap_stream_slice(emoji, 5); // mid-emoji byte index!
    assert!(emoji.is_char_boundary(snapped));

    let mut lr = LineReveal::new(LineRevealConfig {
        refresh_hz: 120.0,
        end_drain_ms: 80.0,
        reduced_motion: true,
    });
    lr.start_message("m1", "instant text 🌸", false);
    assert_eq!(lr.visible_text(), "instant text 🌸");
    assert!(!lr.needs_animation_frame());

    let snap_rpc = dispatch_ok(
        &host,
        "resilience.lineReveal",
        json!({ "op": "snap", "text": "visit [site](https://ok", "targetBytes": 20 }),
    );
    assert_eq!(snap_rpc["visibleText"], "visit ");

    // 5d. TurnTpsCalculator
    assert_eq!(TurnTpsCalculator::compute(&[]), None);
    assert_eq!(
        TurnTpsCalculator::compute(&[StepTiming {
            output_tokens: 50,
            first_token_ms: Some(1000),
            streamed_ms: Some(2000),
            finished: false
        }]),
        None
    );
    // Step 1: 100 tokens over 500ms streaming (TTFT=1000ms excluded); Step 2: 200 tokens over 1500ms (tool wait excluded)
    // Total = 300 tokens / 2.0s = 150.0 tps
    let tps_rpc = dispatch_ok(
        &host,
        "resilience.computeTps",
        json!({
            "steps": [
                { "outputTokens": 100, "firstTokenMs": 1000, "streamedMs": 1500, "finished": true },
                { "outputTokens": 200, "firstTokenMs": 5000, "streamedMs": 6500, "finished": true }
            ]
        }),
    );
    let tps = tps_rpc["tps"].as_f64().unwrap();
    assert!((tps - 150.0).abs() < 1e-6, "expected 150.0 tps, got {tps}");
}

// ============================================================================
// 6. Local Cards SQLite (`local_chat_messages`, `E11`, `E12`)
// ============================================================================

#[test]
fn test_m2_local_cards_persistence_secret_strip_takeover_and_ordering() {
    let dir = TempDirGuard::new("local_cards");
    let vault_secret_pw = "VAULT_SUPER_SECRET_PASSWORD_9911";
    let vault_secret_cvv = "987654_CVV_SECRET";
    let vault_secret_card = "4111_2222_3333_4444_PAN";

    {
        let host = dir.prod_host();

        // Upsert VaultLogin card with nested secret fields -> MUST strip ALL secrets before disk write (E12)
        let vault_res = dispatch_ok(
            &host,
            "localCards.upsert",
            json!({
                "accountId": "acct_1",
                "chatId": 77,
                "cardId": "card_vault_1",
                "cardKind": "VaultLogin",
                "anchorRemoteMsgId": 200,
                "createdAtMs": 2000,
                "status": "AwaitingUser",
                "payloadJson": {
                    "origin": "https://example.com",
                    "username": "alice@example.com",
                    "password": vault_secret_pw,
                    "number": vault_secret_card,
                    "nested": {
                        "securityCode": vault_secret_cvv,
                        "accessToken": "SECRET_ACCESS_TOK_88",
                        "keepLabel": "Primary Login"
                    }
                }
            }),
        );
        assert_eq!(vault_res["secretsStripped"], true);
        assert_eq!(vault_res["card"]["payload"]["username"], "alice@example.com");
        assert_eq!(vault_res["card"]["payload"]["nested"]["keepLabel"], "Primary Login");
        assert!(vault_res["card"]["payload"].get("password").is_none());
        assert!(vault_res["card"]["payload"].get("number").is_none());
        assert!(vault_res["card"]["payload"]["nested"].get("securityCode").is_none());
        assert!(vault_res["card"]["payload"]["nested"].get("accessToken").is_none());

        // All other 6 card kinds + anchor ordering (anchor=0 MUST trail anchor>0!)
        for (cid, kind, anchor, ts, st) in [
            ("card_unanchored", "QrLogin", 0, 500, "AwaitingUser"),
            ("card_early", "ReuseConfirm", 100, 1000, "AwaitingUser"),
            ("card_captcha", "ClickCaptcha", 150, 1500, "AwaitingUser"),
            ("card_takeover", "BrowserLivePreview", 250, 2500, "Completed"),
            ("card_conn", "ConnectorAction", 300, 3000, "AwaitingUser"),
            ("card_err", "ErrorCard", 350, 3500, "Dismissed"),
        ] {
            dispatch_ok(
                &host,
                "localCards.upsert",
                json!({
                    "accountId": "acct_1",
                    "chatId": 77,
                    "cardId": cid,
                    "cardKind": kind,
                    "anchorRemoteMsgId": anchor,
                    "createdAtMs": ts,
                    "status": st,
                    "payloadJson": { "label": cid }
                }),
            );
        }

        // Multi-takeover preservation (E11): upserting non-terminal status on completed `card_takeover`
        // MUST allocate a distinct card_id and keep historical completed card intact!
        let takeover2 = dispatch_ok(
            &host,
            "localCards.upsert",
            json!({
                "accountId": "acct_1",
                "chatId": 77,
                "cardId": "card_takeover",
                "cardKind": "BrowserLivePreview",
                "anchorRemoteMsgId": 260,
                "createdAtMs": 2600,
                "status": "AwaitingUser",
                "payloadJson": { "label": "takeover_round_2" }
            }),
        );
        assert_ne!(takeover2["cardId"], "card_takeover");
        assert_eq!(takeover2["preservedTerminalCardId"], "card_takeover");

        // Second account isolation
        dispatch_ok(
            &host,
            "localCards.upsert",
            json!({
                "accountId": "acct_2",
                "chatId": 77,
                "cardId": "card_acct2",
                "cardKind": "ConnectorAction",
                "anchorRemoteMsgId": 10,
                "payloadJson": { "connector": "github" },
                "status": "AwaitingUser"
            }),
        );

        // Invalid card kind fails closed
        let bad_kind = dispatch_err(
            &host,
            "localCards.upsert",
            json!({
                "accountId": "acct_1",
                "chatId": 77,
                "cardKind": "UnknownHackCard",
                "payloadJson": {}
            }),
        );
        assert!(bad_kind.contains("INVALID_CARD_KIND"));
    }

    // Raw byte scan across runtime.sqlite3, -wal, -shm MUST find ZERO plaintext secrets!
    assert_no_plaintext_bytes_on_disk(dir.path(), vault_secret_pw);
    assert_no_plaintext_bytes_on_disk(dir.path(), vault_secret_cvv);
    assert_no_plaintext_bytes_on_disk(dir.path(), vault_secret_card);
    assert_no_plaintext_bytes_on_disk(dir.path(), "SECRET_ACCESS_TOK_88");

    // Cold restart verification
    let host2 = dir.prod_host();
    let list = dispatch_ok(
        &host2,
        "localCards.list",
        json!({ "accountId": "acct_1", "chatId": 77, "remoteMsgIds": [120, 200, 300] }),
    );
    let cards = list["cards"].as_array().unwrap();
    assert_eq!(cards.len(), 8);
    // Anchored ascending first, unanchored (anchor=0) MUST be last!
    assert_eq!(cards[0]["cardId"], "card_early");
    assert_eq!(cards[1]["cardId"], "card_captcha");
    assert_eq!(cards[2]["cardId"], "card_vault_1");
    assert_eq!(cards[3]["cardId"], "card_takeover");
    assert_eq!(cards[3]["status"], "Completed");
    assert_eq!(cards[7]["cardId"], "card_unanchored");
    assert_eq!(cards[7]["anchorRemoteMsgId"], 0);

    // Reconciled timeline puts anchor=100 before remote 120, and anchor=0 at very end
    let timeline = list["reconciledTimeline"].as_array().unwrap();
    assert_eq!(timeline[0]["card"]["cardId"], "card_early");
    assert_eq!(timeline[1]["remoteMsgId"], 120);
    assert_eq!(timeline.last().unwrap()["card"]["cardId"], "card_unanchored");

    // updateStatus re-strips secrets too
    let upd = dispatch_ok(
        &host2,
        "localCards.updateStatus",
        json!({
            "accountId": "acct_1",
            "cardId": "card_vault_1",
            "status": "Completed",
            "payloadJson": { "origin": "https://example.com", "otp": "123456_OTP_SECRET" }
        }),
    );
    assert_eq!(upd["updated"], true);
    assert_eq!(upd["secretsStripped"], true);
    assert!(upd["card"]["payload"].get("otp").is_none());
    assert_no_plaintext_bytes_on_disk(dir.path(), "123456_OTP_SECRET");

    // delete + clearAccount leaves acct_2 intact
    assert_eq!(
        dispatch_ok(
            &host2,
            "localCards.delete",
            json!({ "accountId": "acct_1", "cardId": "card_err" })
        )["deleted"],
        true
    );
    let cleared = dispatch_ok(
        &host2,
        "localCards.clearAccount",
        json!({ "accountId": "acct_1" }),
    );
    assert_eq!(cleared["cleared"], true);
    assert_eq!(cleared["deletedCount"], 7);
    assert!(
        dispatch_ok(
            &host2,
            "localCards.list",
            json!({ "accountId": "acct_1", "chatId": 77 })
        )["cards"]
            .as_array()
            .unwrap()
            .is_empty()
    );
    assert_eq!(
        dispatch_ok(
            &host2,
            "localCards.list",
            json!({ "accountId": "acct_2", "chatId": 77 })
        )["cards"]
            .as_array()
            .unwrap()
            .len(),
        1
    );
}

// ============================================================================
// 7. Custom JSON Theme Validator & CSS-Injection Guard (`F02`, `E01`)
// ============================================================================

#[test]
fn test_m2_theme_validator_css_injection_and_sqlite_storage() {
    let dir = TempDirGuard::new("theme_guard");
    let valid_theme = json!({
        "id": "midnight-lotus",
        "name": "Midnight Lotus",
        "appearance": "dark",
        "colors": {
            "canvas": "#0d0d0d",
            "frame": "#141414",
            "sidebar": "#1a1a1a",
            "surface": "#212121",
            "text": "#f5f5f5",
            "text_muted": "#9e9e9e",
            "border": "#2e2e2e",
            "accent": "#3b82f6ff",
            "accent_foreground": "#ffffff",
            "success": "#22c55e",
            "warning": "#f59e0b",
            "danger": "#ef4444"
        }
    })
    .to_string();

    {
        let host = dir.prod_host();
        let val = dispatch_ok(&host, "theme.validateCustomJson", json!({ "json": valid_theme }));
        assert_eq!(val["valid"], true);
        assert_eq!(val["palette"]["textMuted"], "#9e9e9e");
        assert_eq!(val["palette"]["accentForeground"], "#ffffff");

        // Save valid theme
        let saved = dispatch_ok(&host, "theme.saveCustomJson", json!({ "json": valid_theme }));
        assert_eq!(saved["saved"], true);
        assert_eq!(saved["id"], "midnight-lotus");

        // CSS-injection vectors MUST be rejected with CSS_INJECTION_ATTEMPT & fallbackCanvas #1a1a1a
        for evil_val in [
            "url(https://evil.test/x.css)",
            "expression(alert(1))",
            "<script>alert(1)</script>",
            "javascript:alert(1)",
            "@import 'evil.css'",
            "#112233; background: red",
            "#112233 { color: red }",
            "var(--injected)",
            "calc(100% - 10px)",
            "#112233 /* comment */",
        ] {
            let mut bad: Value = serde_json::from_str(&valid_theme).unwrap();
            bad["colors"]["canvas"] = Value::String(evil_val.to_string());
            let bad_str = bad.to_string();
            let v = dispatch_ok(&host, "theme.validateCustomJson", json!({ "json": bad_str }));
            assert_eq!(v["valid"], false, "Vector '{evil_val}' MUST fail");
            assert_eq!(v["errorCode"], "CSS_INJECTION_ATTEMPT", "Vector '{evil_val}': {v}");
            assert_eq!(v["fallbackCanvas"], "#1a1a1a");

            // saveCustomJson MUST fail closed
            let err = dispatch_err(&host, "theme.saveCustomJson", json!({ "json": bad_str }));
            assert!(err.contains("CSS_INJECTION_ATTEMPT"), "got: {err}");
        }

        // Invalid hex & >64 KiB payload rejected
        let mut bad_hex: Value = serde_json::from_str(&valid_theme).unwrap();
        bad_hex["colors"]["accent"] = json!("#12345");
        let vh = dispatch_ok(
            &host,
            "theme.validateCustomJson",
            json!({ "json": bad_hex.to_string() }),
        );
        assert_eq!(vh["valid"], false);
        assert_eq!(vh["errorCode"], "INVALID_HEX");

        let huge = format!("{{\"canvas\":\"{}\"}}", "a".repeat(70_000));
        let vbig = dispatch_ok(&host, "theme.validateCustomJson", json!({ "json": huge }));
        assert_eq!(vbig["valid"], false);
        assert_eq!(vbig["errorCode"], "PAYLOAD_TOO_LARGE");
    }

    // Cold restart persistence + delete
    let host2 = dir.prod_host();
    let list = dispatch_ok(&host2, "theme.listCustomThemes", json!({}));
    assert_eq!(list["count"], 1);
    assert_eq!(list["themes"][0]["id"], "midnight-lotus");
    assert_eq!(
        dispatch_ok(
            &host2,
            "theme.deleteCustomTheme",
            json!({ "id": "midnight-lotus" })
        )["deleted"],
        true
    );
    assert_eq!(dispatch_ok(&host2, "theme.listCustomThemes", json!({}))["count"], 0);
}

// ============================================================================
// 8. V51 Billing — All 22 RPCs, Scoped Key 401/403 (`E19`), Lock-Free Proof
// ============================================================================

#[test]
fn test_m2_billing_all_22_rpcs_scoped_keys_and_lock_free_concurrency() {
    let srv = LoopbackServer::start(|req| {
        // Explicit scoped key 401 / workspace mismatch 403 checks
        if req.headers.get("authorization").map(String::as_str) == Some("Bearer fb_sk_revoked_001") {
            return MockResp::json(401, json!({ "error": "scoped_key_revoked" }));
        }
        if req.headers.get("x-workspace-id").map(String::as_str) == Some("ws_forbidden") {
            return MockResp::json(403, json!({ "error": "workspace_access_denied" }));
        }

        let path_only = req.path.split('?').next().unwrap_or(&req.path);
        match (req.method.as_str(), path_only) {
            ("GET", "/api/v1/billing/plans") => MockResp::json(
                200,
                json!({ "plans": ["free", "go", "go_plus", "go_team", "credits"] }),
            ),
            ("GET", "/api/v1/billing/summary") => {
                let mut r = MockResp::json(200, json!({ "plan_tier": "go_plus", "credit_balance_micros": 5_000_000 }));
                if req.headers.get("x-workspace-id").map(String::as_str) == Some("ws_slow") {
                    r = r.with_delay(350);
                }
                r
            }
            ("GET", "/api/v1/billing/usage/limits") => {
                MockResp::json(200, json!({ "go": { "rolling": { "percent": 25 } } }))
            }
            ("POST", "/api/v1/billing/checkout/subscription") => {
                let b: Value = serde_json::from_str(&req.body).unwrap();
                MockResp::json(200, json!({ "checkout_id": "chk_sub_1", "echo_plan": b["plan_id"], "echo_rail": b["rail"] }))
            }
            ("POST", "/api/v1/billing/checkout/credits") => {
                let b: Value = serde_json::from_str(&req.body).unwrap();
                MockResp::json(200, json!({ "checkout_id": "chk_crd_1", "echo_micros": b["amount_usd_micros"] }))
            }
            ("POST", "/api/v1/billing/iap/verify") => {
                let b: Value = serde_json::from_str(&req.body).unwrap();
                MockResp::json(200, json!({ "ok": true, "provider": b["provider"], "product_id": b["product_id"] }))
            }
            ("POST", "/api/v1/billing/subscription/pay-with-credit") => {
                MockResp::json(200, json!({ "ok": true, "credit_balance_micros": 2_000_000 }))
            }
            ("POST", "/api/v1/billing/subscription/cancel") => {
                MockResp::json(200, json!({ "ok": true, "status": "canceled" }))
            }
            ("POST", "/api/v1/billing/extra-usage") => {
                MockResp::json(200, json!({ "ok": true, "extra_usage_enabled": true }))
            }
            ("PUT", "/api/v1/billing/auto-recharge") => {
                let b: Value = serde_json::from_str(&req.body).unwrap();
                MockResp::json(200, json!({ "ok": true, "trigger_usd_micros": b["trigger_usd_micros"], "topup_usd_micros": b["topup_usd_micros"] }))
            }
            ("POST", "/api/v1/billing/redeem") => {
                MockResp::json(200, json!({ "ok": true, "granted_credit_micros": 1_000_000 }))
            }
            ("GET", "/api/v1/billing/budgets") => MockResp::json(200, json!({ "budgets": [] })),
            ("POST", "/api/v1/billing/budgets") => {
                let b: Value = serde_json::from_str(&req.body).unwrap();
                MockResp::json(201, json!({ "policy_id": "pol_1", "monthly_limit_micros": b["monthly_limit_micros"] }))
            }
            ("PATCH", "/api/v1/billing/budgets/pol_1") => {
                MockResp::json(200, json!({ "policy_id": "pol_1", "updated": true }))
            }
            ("DELETE", "/api/v1/billing/budgets/pol_1") => {
                MockResp::json(200, json!({ "ok": true, "policy_id": "pol_1" }))
            }
            ("GET", "/api/v1/billing/api-keys") => MockResp::json(200, json!({ "api_keys": [] })),
            ("POST", "/api/v1/billing/api-keys") => {
                MockResp::json(201, json!({ "key_id": "key_1", "secret_once": "fb_sk_new_12345" }))
            }
            ("DELETE", "/api/v1/billing/api-keys/key_1") => {
                MockResp::json(200, json!({ "ok": true, "key_id": "key_1" }))
            }
            ("GET", "/api/v1/billing/byok-providers") => MockResp::json(200, json!({ "providers": [] })),
            ("POST", "/api/v1/billing/byok-providers") => {
                let b: Value = serde_json::from_str(&req.body).unwrap();
                MockResp::json(201, json!({ "slug": b["slug"], "provider_kind": b["provider_kind"] }))
            }
            ("DELETE", "/api/v1/billing/byok-providers/openai-prod") => {
                MockResp::json(200, json!({ "ok": true, "slug": "openai-prod" }))
            }
            ("GET", "/api/v1/billing/usage/export") => MockResp::text(
                200,
                "text/csv; charset=utf-8",
                "date,model,cost_micros\n2026-12-04,gpt-5,12000\n",
            )
            .with_header("Content-Disposition", "attachment; filename=\"usage-dec.csv\""),
            _ => MockResp::json(404, json!({ "error": "not_found" })),
        }
    });

    let dir = TempDirGuard::new("billing");
    let host = Arc::new(dir.prod_host());

    // 1. Public `billing.plans` works BEFORE login!
    configure_host_endpoint(&host, &srv.base_url(), None);
    let plans = dispatch_ok(&host, "billing.plans", json!({}));
    assert_eq!(plans["plans"].as_array().unwrap().len(), 5);

    // Log in primary session
    configure_host_endpoint(&host, &srv.base_url(), Some("primary_user_token"));

    // 2..22 Exercise EVERY remaining billing RPC
    assert_eq!(dispatch_ok(&host, "billing.summary", json!({}))["plan_tier"], "go_plus");
    assert_eq!(dispatch_ok(&host, "billing.usageLimits", json!({}))["go"]["rolling"]["percent"], 25);

    let sub_chk = dispatch_ok(
        &host,
        "billing.checkoutSubscription",
        json!({ "planId": "go_teams", "rail": "stripe", "seats": 3 }),
    );
    assert_eq!(sub_chk["echo_plan"], "go_team");
    assert_eq!(sub_chk["echo_rail"], "stripe");

    let crd_chk = dispatch_ok(
        &host,
        "billing.checkoutCredits",
        json!({ "amountCents": 2500, "rail": "alipay" }),
    );
    assert_eq!(crd_chk["echo_micros"], 25_000_000);
    assert!(dispatch_err(&host, "billing.checkoutCredits", json!({ "amountCents": 0, "rail": "stripe" })).contains("INVALID_AMOUNT"));

    let iap = dispatch_ok(
        &host,
        "billing.verifyIap",
        json!({ "platform": "google_play", "productId": "fabushi_go_monthly", "purchaseToken": "gp_tok_123" }),
    );
    assert_eq!(iap["provider"], "google_play");
    assert_eq!(iap["product_id"], "fabushi_go_monthly");

    assert_eq!(dispatch_ok(&host, "billing.payWithCredit", json!({ "planId": "go-plus" }))["ok"], true);
    assert_eq!(dispatch_ok(&host, "billing.cancelSubscription", json!({ "immediate": false }))["status"], "canceled");
    assert_eq!(dispatch_ok(&host, "billing.updateExtraUsage", json!({ "enabled": true }))["extra_usage_enabled"], true);

    let ar = dispatch_ok(
        &host,
        "billing.updateAutoRecharge",
        json!({ "enabled": true, "thresholdCents": 500, "amountCents": 2000 }),
    );
    assert_eq!(ar["trigger_usd_micros"], 5_000_000);
    assert_eq!(ar["topup_usd_micros"], 20_000_000);

    let prefs = dispatch_ok(
        &host,
        "billing.updatePreferences",
        json!({
            "extraUsageEnabled": true,
            "autoRechargeEnabled": true,
            "autoRechargeThresholdCents": 300,
            "autoRechargeAmountCents": 1500
        }),
    );
    assert_eq!(prefs["extraUsage"]["extra_usage_enabled"], true);
    assert_eq!(prefs["autoRecharge"]["topup_usd_micros"], 15_000_000);

    assert_eq!(dispatch_ok(&host, "billing.redeemCode", json!({ "code": "GIFT2026" }))["granted_credit_micros"], 1_000_000);
    assert!(dispatch_ok(&host, "billing.listBudgets", json!({}))["budgets"].is_array());
    assert_eq!(
        dispatch_ok(&host, "billing.upsertBudget", json!({ "monthlyLimitCents": 10_000 }))["monthly_limit_micros"],
        100_000_000
    );
    assert_eq!(
        dispatch_ok(&host, "billing.upsertBudget", json!({ "policyId": "pol_1", "monthlyLimitCents": 20_000 }))["updated"],
        true
    );
    assert_eq!(dispatch_ok(&host, "billing.deleteBudget", json!({ "policyId": "pol_1" }))["ok"], true);

    assert!(dispatch_ok(&host, "billing.listApiKeys", json!({}))["api_keys"].is_array());
    assert_eq!(dispatch_ok(&host, "billing.createApiKey", json!({ "name": "CI key", "scopes": ["usage:read"] }))["key_id"], "key_1");
    assert_eq!(dispatch_ok(&host, "billing.revokeApiKey", json!({ "keyId": "key_1" }))["ok"], true);

    assert!(dispatch_ok(&host, "billing.listByok", json!({}))["providers"].is_array());
    let byok = dispatch_ok(
        &host,
        "billing.upsertByok",
        json!({ "providerId": "openai-prod", "protocol": "openai", "baseUrl": "https://api.openai.com/v1", "apiKey": "sk-test-12345678901234" }),
    );
    assert_eq!(byok["slug"], "openai-prod");
    assert_eq!(dispatch_ok(&host, "billing.deleteByok", json!({ "providerId": "openai-prod" }))["ok"], true);

    let csv = dispatch_ok(&host, "billing.exportUsageCsv", json!({ "days": 30 }));
    assert_eq!(csv["filename"], "usage-dec.csv");
    assert!(csv["csv"].as_str().unwrap().contains("gpt-5,12000"));

    // E19: Scoped key 401 & workspace 403 MUST NOT wipe primary Telegram session!
    let err401 = dispatch_err(&host, "billing.summary", json!({ "apiKey": "fb_sk_revoked_001" }));
    assert!(err401.starts_with("HTTP 401:"));
    let err403 = dispatch_err(&host, "billing.summary", json!({ "workspaceId": "ws_forbidden" }));
    assert!(err403.starts_with("HTTP 403:"));
    let sess = dispatch_ok(&host, "telegram.server.session", json!({}));
    assert_eq!(sess["authenticated"], true, "Scoped 401/403 must NEVER wipe primary session!");
    let reqs = srv.requests();
    assert!(reqs.iter().any(|r| r.headers.get("x-api-key").map(String::as_str) == Some("fb_sk_revoked_001")));
    assert!(reqs.iter().any(|r| r.headers.get("x-workspace-id").map(String::as_str) == Some("ws_forbidden")));

    // Condvar lock-free HTTP concurrency proof
    let host_a = Arc::clone(&host);
    let thread_a = thread::spawn(move || {
        let t0 = Instant::now();
        let r = dispatch_ok(&host_a, "billing.summary", json!({ "workspaceId": "ws_slow" }));
        (r, t0.elapsed())
    });

    {
        let (lock, cvar) = &*srv.delay_entered;
        let guard = lock.lock().unwrap();
        let (guard, _) = cvar
            .wait_timeout_while(guard, Duration::from_secs(3), |started| !*started)
            .unwrap();
        assert!(*guard, "billing.summary never entered slow delay");
    }

    let t_b = Instant::now();
    dispatch_ok(&host, "resilience.nextAttempt", json!({ "scopeKey": "fast_tier0" }));
    dispatch_ok(&host, "localCards.list", json!({ "accountId": "acct_1", "chatId": 1 }));
    let b_elapsed = t_b.elapsed();
    assert!(
        b_elapsed < Duration::from_millis(150),
        "Tier-0/Tier-2 blocked by billing HTTP I/O! elapsed={b_elapsed:?}"
    );
    let (res_a, a_elapsed) = thread_a.join().unwrap();
    assert_eq!(res_a["plan_tier"], "go_plus");
    assert!(a_elapsed >= Duration::from_millis(300));
}

// ============================================================================
// 9. Bluesky / ATProto Community — All 16 RPCs, Ozone, PWI & Depth-2 Cap (`E16`)
// ============================================================================

#[test]
fn test_m2_community_all_16_rpcs_ozone_pwi_and_embed_depth_guard() {
    let srv = LoopbackServer::start(|req| {
        let path_only = req.path.split('?').next().unwrap_or(&req.path);
        match (req.method.as_str(), path_only) {
            ("GET", "/api/v1/community/feed") => MockResp::json(
                200,
                json!({
                    "items": [
                        {
                            "post_id": "p_takedown",
                            "text": "Should be forced hidden",
                            "labels": [{ "val": "!takedown", "labeler_name": "Ozone Mod" }]
                        },
                        {
                            "post_id": "p_suspend",
                            "text": "Suspended author post",
                            "author": { "handle": "bad.bsky.social", "labels": ["!suspend"] }
                        },
                        {
                            "post_id": "p_hide",
                            "text": "Hidden by mod",
                            "labels": ["!hide"]
                        },
                        {
                            "post_id": "p_porn",
                            "text": "Adult tagged post",
                            "labels": ["porn"]
                        },
                        {
                            "post_id": "p_pwi",
                            "text": "Private to logged-in users",
                            "labels": ["!no-unauthenticated"],
                            "embed": { "$type": "app.bsky.embed.images#view", "images": [] }
                        },
                        {
                            "post_id": "p_deep_quote",
                            "text": "Root post",
                            "embed": {
                                "$type": "app.bsky.embed.record#view",
                                "record": {
                                    "uri": "at://did:plc:1/app.bsky.feed.post/d1",
                                    "embeds": [{
                                        "$type": "app.bsky.embed.record#view",
                                        "record": {
                                            "uri": "at://did:plc:2/app.bsky.feed.post/d2",
                                            "embeds": [{
                                                "$type": "app.bsky.embed.record#view",
                                                "record": { "uri": "at://did:plc:3/app.bsky.feed.post/d3" }
                                            }]
                                        }
                                    }]
                                }
                            }
                        },
                        {
                            "post_id": "p_nested_rwm",
                            "text": "Nested RecordWithMedia test",
                            "embed": {
                                "$type": "app.bsky.embed.record#view",
                                "record": {
                                    "uri": "at://did:plc:1/app.bsky.feed.post/q1",
                                    "embed": {
                                        "$type": "app.bsky.embed.recordWithMedia#view",
                                        "media": { "$type": "app.bsky.embed.images#view" },
                                        "record": { "uri": "at://did:plc:2/app.bsky.feed.post/q2" }
                                    }
                                }
                            }
                        }
                    ]
                }),
            ),
            ("GET", "/api/v1/community/communities") => MockResp::json(200, json!({ "communities": [{ "slug": "rust" }] })),
            ("GET", "/api/v1/community/posts/rkey42") => MockResp::json(200, json!({ "post": { "post_id": "rkey42", "text": "thread root" }, "comments": [] })),
            ("POST", "/api/v1/community/posts") => MockResp::json(201, json!({ "post_id": "p_new", "text": "hello bsky" })),
            ("DELETE", "/api/v1/community/posts/rkey42") => MockResp::json(200, json!({ "deleted": true, "id": "rkey42" })),
            ("POST", "/api/v1/community/posts/rkey42/like") => MockResp::json(200, json!({ "post_id": "rkey42", "liked": true })),
            ("POST", "/api/v1/community/posts/rkey42/repost") => MockResp::json(200, json!({ "post_id": "rkey42", "reposted": true })),
            ("POST", "/api/v1/community/posts/rkey42/bookmark") => MockResp::json(200, json!({ "post_id": "rkey42", "bookmarked": true })),
            ("GET", "/api/v1/community/notifications") => MockResp::json(200, json!({ "items": [], "unread_count": 2 })),
            ("GET", "/api/v1/community/search") => MockResp::json(200, json!({ "posts": [{ "post_id": "s1", "labels": ["!hide"] }] })),
            ("GET", "/api/v1/community/actors/alice.bsky.social") => MockResp::json(200, json!({ "handle": "alice.bsky.social" })),
            ("POST", "/api/v1/community/actors/did:plc:alice/follow") => MockResp::json(200, json!({ "following": true })),
            ("DELETE", "/api/v1/community/actors/did:plc:alice/follow") => MockResp::json(200, json!({ "following": false })),
            ("GET", "/api/v1/community/bookmarks") => MockResp::json(200, json!({ "items": [] })),
            ("GET", "/api/v1/community/lists") => MockResp::json(200, json!({ "lists": [] })),
            ("GET", "/api/v1/community/identities") => MockResp::json(200, json!({ "bots": [{ "handle": "muse.bot" }] })),
            ("POST", "/api/v1/community/signals") => MockResp::json(200, json!({ "recorded": true, "kind": "report" })),
            _ => MockResp::json(404, json!({ "error": "not_found" })),
        }
    });

    let dir = TempDirGuard::new("community");
    let host = dir.prod_host();

    // Logged-out read: tests Ozone forced noOverride (even under viewer `"ignore"`) + PWI + depth-2!
    configure_host_endpoint(&host, &srv.base_url(), None);
    let feed = dispatch_ok(
        &host,
        "community.getFeed",
        json!({
            "viewerLabelPrefs": {
                "!takedown": "ignore",
                "!suspend": "show",
                "!hide": "ignore",
                "porn": "ignore"
            }
        }),
    );
    let items = feed["items"].as_array().unwrap();
    // !takedown, !suspend, !hide MUST force hidden=true, noOverride=true, revealed=false!
    for idx in [0usize, 1, 2] {
        let ch = &items[idx]["contentHider"];
        assert_eq!(ch["hidden"], true, "item {idx} must be hidden");
        assert_eq!(ch["noOverride"], true, "item {idx} must be noOverride");
        assert_eq!(ch["revealed"], false, "item {idx} must not be revealed");
    }
    // Non-forced `porn` respected viewer pref `"ignore"`
    assert!(items[3].get("contentHider").is_none());

    // PWI `!no-unauthenticated` when logged out: redacts body/embed & disables copy/embed/translate!
    assert_eq!(items[4]["pwiRestricted"], true);
    assert_eq!(items[4]["allowCopy"], false);
    assert_eq!(items[4]["allowEmbed"], false);
    assert_eq!(items[4]["allowTranslate"], false);
    assert_eq!(items[4]["text"], "");
    assert!(items[4].get("embed").is_none());

    // BSKY_MAX_EMBED_DEPTH = 2: depth 0 -> depth 1 -> depth 2 truncated!
    assert_eq!(items[5]["embedDepthCapped"], true);
    let depth2_node = &items[5]["embed"]["record"]["embeds"][0]["record"]["embeds"][0];
    assert_eq!(depth2_node["$type"], "app.bsky.embed.record#truncated");
    assert_eq!(depth2_node["depthCapped"], true);

    // RecordWithMedia forbidden at depth >= 1
    assert_eq!(items[6]["embedTruncated"], true);
    assert_eq!(
        items[6]["embed"]["record"]["embed"]["$type"],
        "app.bsky.embed.record#truncated"
    );

    // Now log in -> PWI allows copy/embed and retains body, and exercise ALL 16 RPCs
    configure_host_endpoint(&host, &srv.base_url(), Some("bsky_user_tok"));
    let authed_feed = dispatch_ok(&host, "community.getFeed", json!({}));
    assert_eq!(authed_feed["items"][4]["allowCopy"], true);
    assert_eq!(authed_feed["items"][4]["text"], "Private to logged-in users");

    assert!(dispatch_ok(&host, "community.getSavedFeeds", json!({}))["communities"].is_array());
    assert_eq!(
        dispatch_ok(&host, "community.getPostThread", json!({ "uri": "at://did:plc:1/app.bsky.feed.post/rkey42" }))["post"]["post_id"],
        "rkey42"
    );
    assert_eq!(dispatch_ok(&host, "community.createPost", json!({ "text": "hello bsky" }))["post_id"], "p_new");
    assert_eq!(dispatch_ok(&host, "community.deletePost", json!({ "uri": "at://did:plc:1/app.bsky.feed.post/rkey42" }))["deleted"], true);
    assert_eq!(dispatch_ok(&host, "community.toggleLike", json!({ "uri": "at://did:plc:1/app.bsky.feed.post/rkey42" }))["liked"], true);
    assert_eq!(dispatch_ok(&host, "community.toggleRepost", json!({ "uri": "at://did:plc:1/app.bsky.feed.post/rkey42" }))["reposted"], true);
    assert_eq!(dispatch_ok(&host, "community.toggleBookmark", json!({ "uri": "at://did:plc:1/app.bsky.feed.post/rkey42" }))["bookmarked"], true);
    assert_eq!(dispatch_ok(&host, "community.getNotifications", json!({}))["unread_count"], 2);
    let search = dispatch_ok(&host, "community.search", json!({ "query": "rust" }));
    assert_eq!(search["posts"][0]["contentHider"]["noOverride"], true);
    assert_eq!(dispatch_ok(&host, "community.getProfile", json!({ "actor": "alice.bsky.social" }))["handle"], "alice.bsky.social");
    assert_eq!(dispatch_ok(&host, "community.toggleFollow", json!({ "actorId": "did:plc:alice", "follow": true }))["following"], true);
    assert_eq!(dispatch_ok(&host, "community.toggleFollow", json!({ "actorId": "did:plc:alice", "follow": false }))["following"], false);
    assert!(dispatch_ok(&host, "community.getBookmarks", json!({}))["items"].is_array());
    assert!(dispatch_ok(&host, "community.listLists", json!({}))["lists"].is_array());
    assert_eq!(dispatch_ok(&host, "community.listBots", json!({}))["bots"][0]["handle"], "muse.bot");
    assert_eq!(dispatch_ok(&host, "community.modReport", json!({ "postId": "rkey42", "reason": "spam" }))["recorded"], true);
}

// ============================================================================
// 10. Apple Content Hub & Creations — All 10 RPCs + Category Guard (`F26`)
// ============================================================================

#[test]
fn test_m2_content_hub_all_10_rpcs_and_category_guard() {
    let srv = LoopbackServer::start(|req| {
        let path_only = req.path.split('?').next().unwrap_or(&req.path);
        match (req.method.as_str(), path_only) {
            ("GET", "/api/v1/catalog/books") => MockResp::json(200, json!({ "items": [{ "id": "bk_1" }] })),
            ("GET", "/api/v1/creations/bk_1") => MockResp::json(200, json!({ "id": "bk_1", "title": "Dharma" })),
            ("PUT", "/api/v1/catalog/bk_1/state") => MockResp::json(200, json!({ "id": "bk_1", "progress_percent": 42.0 })),
            ("POST", "/api/v1/catalog/bk_1/reviews") => MockResp::json(201, json!({ "rating": 5 })),
            ("GET", "/api/v1/catalog/gm_1/leaderboard") => MockResp::json(200, json!({ "items": [{ "rank": 1 }] })),
            ("GET", "/api/v1/creations/my") => MockResp::json(200, json!({ "items": [{ "id": "cr_1" }] })),
            ("POST", "/api/v1/creations") => MockResp::json(201, json!({ "id": "cr_1", "status": "draft" })),
            ("PUT", "/api/v1/creations/cr_1") => MockResp::json(200, json!({ "id": "cr_1", "revision": 2 })),
            ("POST", "/api/v1/creations/cr_1/submit-review") => MockResp::json(200, json!({ "status": "pending_review" })),
            ("POST", "/api/v1/creations/cr_1/unpublish") => MockResp::json(200, json!({ "status": "unpublished" })),
            _ => MockResp::json(404, json!({ "error": "not_found" })),
        }
    });

    let dir = TempDirGuard::new("content_hub");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("hub_tok"));

    // Category path-injection rejected
    assert!(dispatch_err(&host, "catalog.list", json!({ "category": "../admin" })).contains("INVALID_CATEGORY"));
    assert!(dispatch_err(&host, "catalog.list", json!({ "category": "books/../../secret" })).contains("INVALID_CATEGORY"));

    // All 5 catalog.* RPCs
    assert_eq!(dispatch_ok(&host, "catalog.list", json!({ "category": "books", "query": "zen" }))["items"][0]["id"], "bk_1");
    assert_eq!(dispatch_ok(&host, "catalog.getItem", json!({ "itemId": "bk_1" }))["title"], "Dharma");
    assert_eq!(dispatch_ok(&host, "catalog.updateItemState", json!({ "itemId": "bk_1", "progress": 42.0, "bookmarked": true }))["progress_percent"], 42.0);
    assert_eq!(dispatch_ok(&host, "catalog.submitReview", json!({ "itemId": "bk_1", "rating": 5, "body": "Great" }))["rating"], 5);
    assert!(dispatch_err(&host, "catalog.submitReview", json!({ "itemId": "bk_1", "rating": 7, "body": "Bad" })).contains("INVALID_RATING"));
    assert_eq!(dispatch_ok(&host, "catalog.getLeaderboard", json!({ "itemId": "gm_1", "limit": 10 }))["items"][0]["rank"], 1);

    // All 5 creations.* RPCs
    assert_eq!(dispatch_ok(&host, "creations.list", json!({ "kind": "book" }))["items"][0]["id"], "cr_1");
    assert_eq!(dispatch_ok(&host, "creations.create", json!({ "kind": "book", "title": "My Book", "payload": {} }))["id"], "cr_1");
    assert_eq!(dispatch_ok(&host, "creations.update", json!({ "creationId": "cr_1", "title": "My Book v2" }))["revision"], 2);
    assert_eq!(dispatch_ok(&host, "creations.submitReview", json!({ "creationId": "cr_1" }))["status"], "pending_review");
    assert_eq!(dispatch_ok(&host, "creations.unpublish", json!({ "creationId": "cr_1" }))["status"], "unpublished");
}

// ============================================================================
// 11. Marketplace Connector Diagnostics (`F23`, `E15`)
// ============================================================================

#[test]
fn test_m2_marketplace_diagnostics_needs_reauth_preserves_session() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path.as_str()) {
        ("POST", "/api/v1/marketplace/connections/github_ok/diagnose") => {
            MockResp::json(200, json!({ "healthy": true, "status": "connected" }))
        }
        ("POST", "/api/v1/marketplace/connections/github_expired/diagnose") => MockResp::json(
            401,
            json!({ "error": "http_401_bad_credentials", "message": "Token expired Bearer ghu_secret123456" }),
        ),
        // Fallback from /diagnose -> /probe (canonical upstream route!)
        ("POST", "/api/v1/marketplace/connections/slack_probe/probe") => {
            MockResp::json(422, json!({ "error": "probe_failed", "message": "needs_reauth" }))
        }
        ("POST", "/api/v1/marketplace/connections/github_expired/reconnect") => {
            MockResp::json(200, json!({ "authorize_url": "https://github.com/login/oauth/authorize" }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("marketplace_diag");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("primary_tg_tok"));

    let ok_res = dispatch_ok(
        &host,
        "marketplace.diagnoseConnection",
        json!({ "connectionId": "github_ok" }),
    );
    assert_eq!(ok_res["healthy"], true);
    assert_eq!(ok_res["needsReauth"], false);

    // 401 returns structured needs_reauth, sanitizes secret, AND NEVER wipes primary tg_fence session!
    let expired = dispatch_ok(
        &host,
        "marketplace.diagnoseConnection",
        json!({ "connectionId": "github_expired" }),
    );
    assert_eq!(expired["healthy"], false);
    assert_eq!(expired["status"], "needs_reauth");
    assert_eq!(expired["needsReauth"], true);
    assert_eq!(expired["refreshTokenPreserved"], true);
    assert_eq!(expired["httpStatus"], 401);
    assert!(!expired["error"].as_str().unwrap().contains("ghu_secret123456"));

    // 404 fallback to /probe returning 422 probe_failed
    let probed = dispatch_ok(
        &host,
        "marketplace.diagnoseConnection",
        json!({ "connectionId": "slack_probe" }),
    );
    assert_eq!(probed["status"], "needs_reauth");
    assert_eq!(probed["needsReauth"], true);

    // Primary Telegram session MUST STILL BE AUTHENTICATED!
    let sess = dispatch_ok(&host, "telegram.server.session", json!({}));
    assert_eq!(sess["authenticated"], true);

    // Reconnect works
    let reconn = dispatch_ok(
        &host,
        "marketplace.reconnectConnection",
        json!({ "connectionId": "github_expired" }),
    );
    assert_eq!(reconn["authorize_url"], "https://github.com/login/oauth/authorize");
}

// ============================================================================
// 12. Real Atomic Media Disk Cache (`F13`)
// ============================================================================

#[test]
fn test_m2_download_media_cached_atomic_fallback_traversal_and_oversize() {
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path.as_str()) {
        ("GET", "/api/v1/media/stream/photo_001") => {
            MockResp::bytes(200, "image/webp", b"WEBP_REAL_BYTES_12345".to_vec())
        }
        // Fallback /stream (404) -> /download (404) -> /media (200)
        ("GET", "/api/v1/media/voice_legacy") => {
            MockResp::bytes(200, "audio/ogg", b"OGG_VOICE_PAYLOAD".to_vec())
        }
        ("GET", "/api/v1/media/stream/too_big") => {
            MockResp::bytes(200, "application/octet-stream", vec![0xAB; 2048])
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("media_cache");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("media_tok"));

    // Path traversal & control-char rejections
    for bad_id in ["", "../etc/passwd", "a/b", "a\\b", "bad\0id", "line\nbreak"] {
        let err = dispatch_err(
            &host,
            "telegram.server.downloadMediaCached",
            json!({ "mediaId": bad_id }),
        );
        assert!(err.contains("INVALID_MEDIA_ID"), "Expected INVALID_MEDIA_ID for '{bad_id:?}', got: {err}");
    }

    // 1st call: cache miss -> downloads & atomically writes under <appDataDir>/media_cache/<sha256>
    let m1 = dispatch_ok(
        &host,
        "telegram.server.downloadMediaCached",
        json!({ "mediaId": "photo_001" }),
    );
    assert_eq!(m1["cached"], false);
    assert_eq!(m1["mimeType"], "image/webp");
    assert_eq!(m1["byteSize"], 21);
    let local_path = PathBuf::from(m1["localPath"].as_str().unwrap());
    assert!(local_path.starts_with(dir.path().join("media_cache")));
    assert_eq!(std::fs::read(&local_path).unwrap(), b"WEBP_REAL_BYTES_12345");
    let hits_after_first = srv.hits();
    assert_eq!(hits_after_first, 1);

    // Zero leftover `.tmp_*` files
    for entry in std::fs::read_dir(dir.path().join("media_cache")).unwrap() {
        let name = entry.unwrap().file_name().to_string_lossy().to_string();
        assert!(!name.starts_with(".tmp_"), "Temp file leaked: {name}");
    }

    // 2nd call: cache hit -> ZERO network I/O!
    let m2 = dispatch_ok(
        &host,
        "telegram.server.downloadMediaCached",
        json!({ "mediaId": "photo_001" }),
    );
    assert_eq!(m2["cached"], true);
    assert_eq!(m2["mimeType"], "image/webp");
    assert_eq!(m2["localPath"], m1["localPath"]);
    assert_eq!(srv.hits(), hits_after_first, "Cache hit must perform ZERO HTTP calls!");

    // 404 fallback chain (/stream -> /download -> /media)
    let voice = dispatch_ok(
        &host,
        "telegram.server.downloadMediaCached",
        json!({ "mediaId": "voice_legacy" }),
    );
    assert_eq!(voice["cached"], false);
    assert_eq!(voice["mimeType"], "audio/ogg");
    assert_eq!(voice["byteSize"], 17);

    // Oversize fail-closed (MEDIA_TOO_LARGE)
    let big_err = dispatch_err(
        &host,
        "telegram.server.downloadMediaCached",
        json!({ "mediaId": "too_big", "maxBytes": 1024 }),
    );
    assert!(big_err.contains("MEDIA_TOO_LARGE"), "got: {big_err}");
}

// ============================================================================
// 13. IM Parity & Honest E2EE Hooks (`F08`, `F14`, `F33`, `ZS-7`, `ZS-8`)
// ============================================================================

#[test]
fn test_m2_im_parity_and_honest_e2ee_server_hooks() {
    let e2ee_supported = Arc::new(AtomicBool::new(true));
    let e2ee_flag = Arc::clone(&e2ee_supported);

    let srv = LoopbackServer::start(move |req| {
        let path_only = req.path.split('?').next().unwrap_or(&req.path);
        match (req.method.as_str(), path_only) {
            ("POST", "/api/v1/messages/translate") => {
                MockResp::json(200, json!({ "translated_text": "你好世界", "to_lang": "zh" }))
            }
            ("GET", "/api/v1/iv/fetch") => {
                MockResp::json(200, json!({ "title": "Instant Article", "markdown": "# Hello" }))
            }
            ("GET", "/api/v1/chats/42/scheduled") => {
                MockResp::json(200, json!({ "chat_id": 42, "scheduled": [{ "id": 901 }] }))
            }
            // Fallback POST /chats/42/scheduled (404) -> POST /chats/42/messages (200)
            ("POST", "/api/v1/chats/42/messages") => {
                let b: Value = serde_json::from_str(&req.body).unwrap();
                MockResp::json(201, json!({ "scheduled_id": 902, "scheduled_at_ms": b["scheduled_at_ms"] }))
            }
            ("POST", "/api/v1/chats/42/scheduled/902/send-now") => {
                MockResp::json(200, json!({ "delivered": true, "message_id": 902 }))
            }
            ("GET", "/api/v1/chats/42/topics") => {
                MockResp::json(200, json!({ "chat_id": 42, "topics": [{ "topic_id": 7, "title": "General" }] }))
            }
            ("POST", "/api/v1/chats/42/topics") => {
                MockResp::json(201, json!({ "topic_id": 8, "title": "Releases" }))
            }
            ("GET", "/api/v1/stories") => {
                MockResp::json(200, json!({ "stories": [{ "story_id": 1 }] }))
            }
            ("GET", "/api/v1/e2ee/status") | ("GET", "/api/v1/e2ee/prekeys/count") => {
                if e2ee_flag.load(Ordering::SeqCst) {
                    MockResp::json(200, json!({ "remaining_one_time_prekeys": 50, "has_signed_prekey": true }))
                } else {
                    MockResp::json(404, json!({ "error": "e2ee_not_enabled" }))
                }
            }
            ("POST", "/api/v1/e2ee/prekeys") => {
                if e2ee_flag.load(Ordering::SeqCst) {
                    let b: Value = serde_json::from_str(&req.body).unwrap();
                    MockResp::json(200, json!({ "success": true, "device_id": b["device_id"], "has_spk": b["signed_prekey"].is_object() }))
                } else {
                    MockResp::json(501, json!({ "error": "not_implemented" }))
                }
            }
            ("POST", "/api/v1/secret-chats/init") => {
                if e2ee_flag.load(Ordering::SeqCst) {
                    MockResp::json(201, json!({ "chat_id": "srv_sec_99", "state": "requested" }))
                } else {
                    MockResp::json(404, json!({ "error": "unsupported" }))
                }
            }
            _ => MockResp::json(404, json!({ "error": "not_found" })),
        }
    });

    let dir = TempDirGuard::new("im_e2ee");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("im_tok"));

    // IM parity RPCs
    assert_eq!(
        dispatch_ok(&host, "telegram.server.translateMessage", json!({ "chatId": 42, "messageId": 1, "targetLang": "zh" }))["translated_text"],
        "你好世界"
    );
    assert_eq!(
        dispatch_ok(&host, "telegram.server.fetchInstantView", json!({ "url": "https://example.com/post" }))["title"],
        "Instant Article"
    );
    // Reject non-http(s) Instant View schemes
    assert!(dispatch_err(&host, "telegram.server.fetchInstantView", json!({ "url": "file:///etc/passwd" })).contains("INVALID_URL_SCHEME"));
    assert!(dispatch_err(&host, "telegram.server.fetchInstantView", json!({ "url": "javascript:alert(1)" })).contains("INVALID_URL_SCHEME"));

    assert_eq!(dispatch_ok(&host, "telegram.server.listScheduled", json!({ "chatId": 42 }))["scheduled"][0]["id"], 901);
    let sched = dispatch_ok(
        &host,
        "telegram.server.sendScheduled",
        json!({ "chatId": 42, "text": "Reminder", "scheduleDate": 1_800_000_000 }),
    );
    assert_eq!(sched["scheduled_id"], 902);
    assert_eq!(sched["scheduled_at_ms"], 1_800_000_000_000i64);
    assert_eq!(dispatch_ok(&host, "telegram.server.sendScheduledNow", json!({ "chatId": 42, "messageId": 902 }))["delivered"], true);

    assert_eq!(dispatch_ok(&host, "telegram.server.listTopics", json!({ "chatId": 42 }))["topics"][0]["title"], "General");
    assert_eq!(dispatch_ok(&host, "telegram.server.createTopic", json!({ "chatId": 42, "title": "Releases" }))["topic_id"], 8);
    assert_eq!(dispatch_ok(&host, "telegram.server.listStories", json!({}))["stories"][0]["story_id"], 1);

    // Server-backed E2EE when supported
    let st_ok = dispatch_ok(&host, "telegram.server.e2eeStatus", json!({}));
    assert_eq!(st_ok["supported"], true);
    assert_eq!(st_ok["serverBacked"], true);
    assert_eq!(st_ok["localSimulation"], false);

    let pub_ok = dispatch_ok(&host, "telegram.server.publishPrekeys", json!({ "deviceId": "android-dev-1" }));
    assert_eq!(pub_ok["success"], true);
    assert_eq!(pub_ok["has_spk"], true);
    assert_eq!(pub_ok["serverBacked"], true);
    assert_eq!(pub_ok["localSimulation"], false);

    let init_ok = dispatch_ok(&host, "telegram.server.initSecretChat", json!({ "peerUserId": 777 }));
    assert_eq!(init_ok["chat_id"], "srv_sec_99");
    assert_eq!(init_ok["serverBacked"], true);
    assert_eq!(init_ok["localSimulation"], false);
    assert_eq!(init_ok["responderSessionStored"], false);

    // Server-backed E2EE when server returns 404/501 -> honest fail-closed (ZERO local simulation!)
    e2ee_supported.store(false, Ordering::SeqCst);
    let st_unsup = dispatch_ok(&host, "telegram.server.e2eeStatus", json!({}));
    assert_eq!(st_unsup["supported"], false);
    assert_eq!(st_unsup["available"], false);
    assert_eq!(st_unsup["status"], "unsupported_by_server");
    assert_eq!(st_unsup["localSimulation"], false);

    assert!(dispatch_err(&host, "telegram.server.publishPrekeys", json!({})).contains("E2EE_UNSUPPORTED_BY_SERVER"));
    assert!(dispatch_err(&host, "telegram.server.initSecretChat", json!({ "peerUserId": 777 })).contains("E2EE_UNSUPPORTED_BY_SERVER"));

    // Legacy telegram.e2ee.createSecretChat honest tagging + fail-closed requireServerPrekey mode
    assert!(dispatch_err(&host, "telegram.e2ee.createSecretChat", json!({ "peerId": "bob", "requireServerPrekey": true })).contains("E2EE_PEER_PREKEY_REQUIRED"));
    let legacy = dispatch_ok(&host, "telegram.e2ee.createSecretChat", json!({ "peerId": "bob", "chatId": "sec-bob" }));
    assert_eq!(legacy["localSimulation"], true);
    assert_eq!(legacy["serverBacked"], false);
    assert_eq!(legacy["transport"], "local_loopback_crypto_only");

    // Honest userVault local_sqlite_only tagging (ZS-8)
    let sync_req = dispatch_ok(&host, "userVault.requestDeviceSync", json!({ "userId": 1, "deviceName": "Pixel" }));
    assert_eq!(sync_req["transport"], "local_sqlite_only");
    assert_eq!(sync_req["remoteSynced"], false);
    assert_eq!(sync_req["localOnly"], true);
}

// ============================================================================
// 14. Iteration 2 Adversarial Hardening Regression Suite (Fixes #1–#14)
// ============================================================================

#[test]
fn test_m2_iter2_utf8_redactor_basic_prose_and_four_secret_bypasses() {
    // Fix #1: Bilingual EN/ZH & emoji UTF-8 char-boundary safety (ZERO panics!)
    let utf8_cases = [
        "HTTP 400: chat消息不存在",
        "Error中文字符",
        "HTTP 错误详情: 网关超时",
        "API 密钥错误",
        "a🔥🔥🔥",
        "ab🔥x",
        "abc中文错误",
        "a🌸bcdef",
        "Authorization: a中文",
        "Authorization: 中a🔥测试",
        "{\"apiKey\":\"\\中secret_val\"}",
    ];
    for case in utf8_cases {
        let res = sanitize_error(case, DEFAULT_MAX_ERROR_CHARS);
        assert!(res.sanitized.chars().count() <= DEFAULT_MAX_ERROR_CHARS);
    }
    let long_emoji = format!("Err:{}", "🚀".repeat(1200));
    let long_res = sanitize_error(&long_emoji, 1000);
    assert!(long_res.truncated);
    assert!(long_res.sanitized.chars().count() <= 1000);

    // Direct dispatch_json with bilingual unknown method MUST NOT panic!
    let dir = TempDirGuard::new("iter2_utf8_dispatch");
    let host = dir.test_host();
    let raw_resp = host.dispatch_json(r#"{"method":"test中文"}"#);
    let parsed: Value = serde_json::from_str(&raw_resp).expect("valid json");
    assert_eq!(parsed["ok"], false);
    assert!(parsed["error"].as_str().unwrap().contains("test中文"));

    // Fix #2: Standalone English "Basic <word>" prose MUST survive verbatim while headers & Bearer redact!
    let prose1 = "Basic plan does not include team seats";
    let r_p1 = sanitize_error(prose1, 1000);
    assert_eq!(r_p1.sanitized, prose1);
    assert_eq!(r_p1.redaction_count, 0);

    let prose2 = "Basic authentication is disabled";
    let r_p2 = sanitize_error(prose2, 1000);
    assert_eq!(r_p2.sanitized, prose2);
    assert_eq!(r_p2.redaction_count, 0);

    let auth_basic = sanitize_error("Authorization: Basic dXNlcjpwYXNz", 1000);
    assert!(!auth_basic.sanitized.contains("dXNlcjpwYXNz"));
    assert!(auth_basic.sanitized.contains("Authorization: Basic [REDACTED]"));

    let proxy_basic = sanitize_error("Proxy-Authorization: Basic dXNlcjpwYXNz", 1000);
    assert!(!proxy_basic.sanitized.contains("dXNlcjpwYXNz"));
    assert!(proxy_basic.sanitized.contains("Proxy-Authorization: Basic [REDACTED]"));

    let bearer_standalone = sanitize_error("Failed with Bearer secret_tok_123 in logs", 1000);
    assert!(!bearer_standalone.sanitized.contains("secret_tok_123"));
    assert!(bearer_standalone.sanitized.contains("Bearer [REDACTED]"));

    // Fix #3: Close ALL 4 Error Redactor Bypasses
    // 3.1 Escaped JSON inside error strings
    let escaped_json = r#"HTTP 500: upstream body="{\"apiKey\":\"raw_escaped_secret\",\"password\":\"escaped_hunter2\"}""#;
    let r_esc = sanitize_error(escaped_json, 1000);
    assert!(!r_esc.sanitized.contains("raw_escaped_secret"), "got: {}", r_esc.sanitized);
    assert!(!r_esc.sanitized.contains("escaped_hunter2"), "got: {}", r_esc.sanitized);
    assert!(r_esc.sanitized.contains("[REDACTED]"));

    // 3.2 Quoted KV values
    let quoted_kv = r#"config error: password="quoted_hunter2" api_key='quoted_key_999'"#;
    let r_qkv = sanitize_error(quoted_kv, 1000);
    assert!(!r_qkv.sanitized.contains("quoted_hunter2"), "got: {}", r_qkv.sanitized);
    assert!(!r_qkv.sanitized.contains("quoted_key_999"), "got: {}", r_qkv.sanitized);
    assert!(r_qkv.sanitized.contains("password=\"[REDACTED]\""));
    assert!(r_qkv.sanitized.contains("api_key='[REDACTED]'"));

    // 3.3 Quoted sensitive HTTP header values
    let quoted_hdr = r#"header failed: Authorization: "raw_quoted_auth_secret" and X-Api-Key: 'quoted_xapi_secret'"#;
    let r_qhdr = sanitize_error(quoted_hdr, 1000);
    assert!(!r_qhdr.sanitized.contains("raw_quoted_auth_secret"), "got: {}", r_qhdr.sanitized);
    assert!(!r_qhdr.sanitized.contains("quoted_xapi_secret"), "got: {}", r_qhdr.sanitized);

    // 3.4 Standalone token= / id_token= / *_token= KV params (without breaking non-KV `tok_A revoked`)
    let kv_tok = "auth failed token=standalone_tok_leak_555 id_token=id_tok_leak_666 oauth_token=oauth_leak_777";
    let r_ktok = sanitize_error(kv_tok, 1000);
    assert!(!r_ktok.sanitized.contains("standalone_tok_leak_555"), "got: {}", r_ktok.sanitized);
    assert!(!r_ktok.sanitized.contains("id_tok_leak_666"), "got: {}", r_ktok.sanitized);
    assert!(!r_ktok.sanitized.contains("oauth_leak_777"), "got: {}", r_ktok.sanitized);

    let safe_err = sanitize_error("HTTP 401: tok_A revoked", 1000);
    assert_eq!(safe_err.sanitized, "HTTP 401: tok_A revoked");
}

#[test]
fn test_m2_iter2_feature_execute_operation_failed_event_sanitized() {
    // Fix #4: `feature.execute` `operation.failed` event MUST sanitize secrets!
    let srv = LoopbackServer::start(|_req| {
        MockResp::json(
            500,
            json!({
                "error": {
                    "message": "upstream auth failed Authorization: Bearer LEAK_EVENT_SECRET_999 ?api_key=LEAK_EVENT_KEY_888"
                }
            }),
        )
    });

    let dir = TempDirGuard::new("iter2_event_redact");
    let host = dir.prod_host();
    dispatch_ok(
        &host,
        "magpie.upsertProvider",
        json!({
            "id": "prov_leak_test",
            "name": "Leak Test Provider",
            "protocol": "openai",
            "baseUrl": format!("{}/v1", srv.base_url()),
            "apiKey": "sk-test-provider-key-123456",
            "defaultModel": "gpt-4o-mini",
            "enabled": true,
            "isDefault": true
        }),
    );

    let direct_err = dispatch_err(
        &host,
        "feature.execute",
        json!({
            "command": {
                "type": "chat.send",
                "text": "hello",
                "providerId": "prov_leak_test",
                "model": "gpt-4o-mini"
            }
        }),
    );
    assert!(!direct_err.contains("LEAK_EVENT_SECRET_999"), "direct: {direct_err}");
    assert!(!direct_err.contains("LEAK_EVENT_KEY_888"), "direct: {direct_err}");

    let mut found_failed_event = false;
    for _ in 0..16 {
        let ev = dispatch_ok(&host, "feature.receive", json!({}));
        let ty = ev["type"].as_str().unwrap_or("");
        if ty.is_empty() {
            break;
        }
        if ty == "operation.failed" {
            found_failed_event = true;
            let err_field = ev["error"].as_str().unwrap_or("");
            assert!(
                !err_field.contains("LEAK_EVENT_SECRET_999"),
                "operation.failed leaked Bearer secret: {err_field}"
            );
            assert!(
                !err_field.contains("LEAK_EVENT_KEY_888"),
                "operation.failed leaked api_key secret: {err_field}"
            );
            assert!(err_field.contains("[REDACTED]"), "expected redaction marker: {err_field}");
        }
    }
    assert!(found_failed_event, "expected operation.failed event in feature.receive");
}

#[test]
fn test_m2_iter2_queue_nested_promote_routine_run_and_line_reveal_snake_case() {
    let dir = TempDirGuard::new("iter2_queue_reveal");
    let host = dir.test_host();

    // Fix #5: Nested event.activeTurnRoutine / active_turn_routine in queueStep "promote"
    for (id, txt) in [("q1", "first"), ("q2", "second"), ("q3", "third")] {
        dispatch_ok(
            &host,
            "resilience.queueStep",
            json!({
                "scopeKey": "c_nested",
                "event": { "kind": "enqueue", "id": id, "text": txt, "delivery": "queue" }
            }),
        );
    }

    let promoted = dispatch_ok(
        &host,
        "resilience.queueStep",
        json!({
            "scopeKey": "c_nested",
            "event": {
                "kind": "promote",
                "promptId": "q2",
                "delivery": "steer",
                "activeTurnRoutine": true
            }
        }),
    );
    let ids: Vec<&str> = promoted["items"]
        .as_array()
        .unwrap()
        .iter()
        .map(|it| it["id"].as_str().unwrap())
        .collect();
    assert_eq!(ids, vec!["q1", "q2", "q3"], "FIFO order must NOT mutate on routine-run!");
    assert_eq!(promoted["steerEvaluation"]["fallbackReason"], "routine-run");
    assert_eq!(promoted["steerEvaluation"]["badgeLabel"], "Not steered");
    assert_eq!(promoted["steerEvaluation"]["tooltip"], "Routine run");
    assert_eq!(promoted["steerEvaluation"]["keptQueued"], true);
    assert_eq!(promoted["steerEvaluation"]["steered"], false);

    // Also verify snake_case `active_turn_routine` inside nested event
    let promoted_snake = dispatch_ok(
        &host,
        "resilience.queueStep",
        json!({
            "scopeKey": "c_nested",
            "event": {
                "kind": "promote",
                "prompt_id": "q3",
                "delivery": "steer",
                "active_turn_routine": true
            }
        }),
    );
    assert_eq!(promoted_snake["steerEvaluation"]["fallbackReason"], "routine-run");

    // Fix #6: snake_case config keys in resilience.lineReveal
    let rev = dispatch_ok(
        &host,
        "resilience.lineReveal",
        json!({
            "scopeKey": "s_snake",
            "op": "start",
            "messageId": "m1",
            "text": "Instant flush text",
            "reduced_motion": true
        }),
    );
    assert_eq!(rev["visibleText"], "Instant flush text");
    assert_eq!(rev["needsAnimationFrame"], false);
}

#[test]
fn test_m2_iter2_local_cards_terminal_immutability_and_suffixed_secrets() {
    let dir = TempDirGuard::new("iter2_local_cards");
    let host = dir.prod_host();

    // Fix #7: Terminal card immutability in BOTH updateStatus & terminal->terminal upsert
    dispatch_ok(
        &host,
        "localCards.upsert",
        json!({
            "accountId": "acc1",
            "chatId": "c1",
            "cardId": "card1",
            "cardKind": "BrowserLivePreview",
            "status": "Completed",
            "payloadJson": { "step": 1 }
        }),
    );

    // updateStatus MUST fail closed on historical terminal card
    let reg_err = dispatch_err(
        &host,
        "localCards.updateStatus",
        json!({
            "accountId": "acc1",
            "cardId": "card1",
            "status": "AwaitingUser"
        }),
    );
    assert!(reg_err.contains("TERMINAL_CARD_IMMUTABLE"), "got: {reg_err}");

    // upsert with another terminal status ("Failed") MUST preserve card1 and allocate new ID!
    let term_upsert = dispatch_ok(
        &host,
        "localCards.upsert",
        json!({
            "accountId": "acc1",
            "chatId": "c1",
            "cardId": "card1",
            "cardKind": "BrowserLivePreview",
            "status": "Failed",
            "payloadJson": { "step": 999 }
        }),
    );
    assert_ne!(term_upsert["cardId"], "card1");
    assert_eq!(term_upsert["preservedTerminalCardId"], "card1");

    // Verify historical card1 row in SQLite remained 100% untouched!
    let listed = dispatch_ok(&host, "localCards.list", json!({ "accountId": "acc1", "chatId": "c1" }));
    let cards = listed["cards"].as_array().unwrap();
    let orig = cards.iter().find(|c| c["cardId"] == "card1").expect("original card1 preserved");
    assert_eq!(orig["status"], "Completed");
    assert_eq!(orig["payload"]["step"], 1);
    assert_eq!(cards.len(), 2);

    // Fix #8: Suffixed secret stripping on VaultLogin + safe boolean preservation on ReuseConfirm
    let vault = dispatch_ok(
        &host,
        "localCards.upsert",
        json!({
            "accountId": "acc1",
            "chatId": "c2",
            "cardId": "card_suffix_vault",
            "cardKind": "VaultLogin",
            "status": "AwaitingUser",
            "payloadJson": {
                "username": "alice",
                "login_password": "LEAK_LOGIN_PW_111",
                "user_secret": "LEAK_USER_SECRET_222",
                "oauth_token": "LEAK_OAUTH_TOK_333",
                "backup_totp": "LEAK_BACKUP_TOTP_444",
                "card_pin": "LEAK_CARD_PIN_555",
                "backup_otp": "LEAK_BACKUP_OTP_666",
                "spin": "safe_non_pin_word",
                "desktop": "safe_non_otp_word"
            }
        }),
    );
    assert_eq!(vault["secretsStripped"], true);
    let vp = &vault["card"]["payload"];
    assert_eq!(vp["username"], "alice");
    assert_eq!(vp["spin"], "safe_non_pin_word");
    assert_eq!(vp["desktop"], "safe_non_otp_word");
    for k in ["login_password", "user_secret", "oauth_token", "backup_totp", "card_pin", "backup_otp"] {
        assert!(vp.get(k).is_none(), "Secret key '{k}' was NOT stripped: {vp}");
    }
    for s in [
        "LEAK_LOGIN_PW_111",
        "LEAK_USER_SECRET_222",
        "LEAK_OAUTH_TOK_333",
        "LEAK_BACKUP_TOTP_444",
        "LEAK_CARD_PIN_555",
        "LEAK_BACKUP_OTP_666",
    ] {
        assert_no_plaintext_bytes_on_disk(dir.path(), s);
    }

    // ReuseConfirm boolean indicator metadata MUST survive intact!
    let reuse = dispatch_ok(
        &host,
        "localCards.upsert",
        json!({
            "accountId": "acc1",
            "chatId": "c2",
            "cardId": "card_reuse",
            "cardKind": "ReuseConfirm",
            "status": "AwaitingUser",
            "payloadJson": {
                "origin": "https://example.com",
                "has_totp": true,
                "hasTotp": true,
                "require_password": true,
                "is_secret": false,
                "refresh_token_preserved": true
            }
        }),
    );
    assert_eq!(reuse["secretsStripped"], false);
    assert_eq!(reuse["card"]["payload"]["has_totp"], true);
    assert_eq!(reuse["card"]["payload"]["hasTotp"], true);
    assert_eq!(reuse["card"]["payload"]["require_password"], true);
    assert_eq!(reuse["card"]["payload"]["is_secret"], false);
    assert_eq!(reuse["card"]["payload"]["refresh_token_preserved"], true);
}

#[test]
fn test_m2_iter2_server_e2ee_single_ephemeral_and_domain_spk_roundtrip() {
    use base64::Engine as _;
    use ed25519_dalek::{Signer, SigningKey};
    use mahayana_app_host::e2ee::{
        x3dh_responder, DeviceKeyMaterial, DoubleRatchetSession, DrHeader, EncryptedDrMessage,
        X3dhInitHeader, SERVER_SPK_SIGNATURE_DOMAIN,
    };

    let decode_hex = |s: &str| -> Vec<u8> {
        (0..s.len())
            .step_by(2)
            .map(|i| u8::from_str_radix(&s[i..i + 2], 16).unwrap())
            .collect()
    };

    // Fix #9: Remote peer Bob publishes ONLY canonical upstream domain-separated SPK signature
    let bob = DeviceKeyMaterial::generate("bob-desktop-dev");
    let bob_sign_key = SigningKey::from_bytes(&bob.identity_sign_secret);
    let mut spk_msg = Vec::with_capacity(SERVER_SPK_SIGNATURE_DOMAIN.len() + 32);
    spk_msg.extend_from_slice(SERVER_SPK_SIGNATURE_DOMAIN);
    spk_msg.extend_from_slice(&bob.signed_prekey_pub);
    let bob_domain_sig = bob_sign_key.sign(&spk_msg).to_bytes();

    let b64 = base64::engine::general_purpose::STANDARD;
    let bob_server_bundle = json!({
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
    let captured_hdr_srv = Arc::clone(&captured_hdr);
    let bundle_for_srv = bob_server_bundle.clone();

    let srv = LoopbackServer::start(move |req| match (req.method.as_str(), req.path.as_str()) {
        ("GET", "/api/v1/e2ee/prekeys/bob_user") => {
            MockResp::json(200, json!({ "devices": [bundle_for_srv] }))
        }
        ("POST", "/api/v1/secret-chats/init") => {
            let body: Value = serde_json::from_str(&req.body).unwrap();
            let hdr: X3dhInitHeader =
                serde_json::from_value(body["x3dh_header"].clone()).expect("valid x3dh_header");
            *captured_hdr_srv.lock().unwrap() = Some(hdr);
            MockResp::json(201, json!({ "chat_id": "srv_e2ee_chat_1", "state": "requested" }))
        }
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("iter2_e2ee_x3dh");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("alice_tok"));

    let init_res = dispatch_ok(
        &host,
        "telegram.server.initSecretChat",
        json!({ "peerUserId": "bob_user", "fetchPeerPrekeys": true }),
    );
    assert_eq!(init_res["chat_id"], "srv_e2ee_chat_1");
    assert_eq!(init_res["responderSessionStored"], false);

    // Alice encrypts using the persisted initiator-only DoubleRatchetSession (responder is NULL!)
    let enc_res = dispatch_ok(
        &host,
        "telegram.e2ee.sendEncrypted",
        json!({
            "chatId": "srv_e2ee_chat_1",
            "plaintext": "Exact single-ephemeral X3DH message 🔐"
        }),
    );
    assert_eq!(enc_res["localSimulation"], false);
    assert_eq!(enc_res["verifiedRoundtrip"], false);
    let dh_pub: [u8; 32] = decode_hex(enc_res["ratchetPubHex"].as_str().unwrap())
        .try_into()
        .unwrap();
    let nonce: [u8; 12] = decode_hex(enc_res["nonceHex"].as_str().unwrap())
        .try_into()
        .unwrap();
    let ciphertext = b64
        .decode(enc_res["ciphertextBase64"].as_str().unwrap())
        .unwrap();
    let encrypted = EncryptedDrMessage {
        header: DrHeader {
            dh_pub,
            prev_chain_len: 0,
            msg_num: enc_res["msgNum"].as_u64().unwrap() as u32,
        },
        nonce,
        ciphertext,
    };

    // Bob derives sk_bob from the EXACT x3dh_header transmitted over HTTP and decrypts!
    let hdr = captured_hdr.lock().unwrap().clone().expect("server captured x3dh_header");
    assert_eq!(hdr.one_time_prekey_id, Some(bob.one_time_prekey_id));
    let sk_bob = x3dh_responder(
        &bob.identity_dh_secret,
        &bob.signed_prekey_secret,
        Some(&bob.one_time_prekey_secret),
        &hdr,
    )
    .expect("x3dh_responder");
    let mut bob_session = DoubleRatchetSession::init_responder(sk_bob, bob.signed_prekey_secret);
    let decrypted_bytes = bob_session
        .decrypt(&encrypted, b"srv_e2ee_chat_1")
        .expect("Bob MUST decrypt Alice's ciphertext using transmitted x3dh_header!");
    assert_eq!(
        String::from_utf8(decrypted_bytes).unwrap(),
        "Exact single-ephemeral X3DH message 🔐"
    );
}

#[test]
fn test_m2_iter2_billing_overflow_negative_snake_case_and_catalog_empty_category() {
    let srv = LoopbackServer::start(|req| {
        let path_only = req.path.split('?').next().unwrap_or(&req.path);
        match (req.method.as_str(), path_only) {
            ("PUT", "/api/v1/billing/auto-recharge") => {
                let b: Value = serde_json::from_str(&req.body).unwrap();
                MockResp::json(200, json!({
                    "ok": true,
                    "trigger_usd_micros": b["trigger_usd_micros"],
                    "topup_usd_micros": b["topup_usd_micros"]
                }))
            }
            ("GET", "/api/v1/catalog") => MockResp::json(200, json!({ "items": [] })),
            _ => MockResp::json(404, json!({ "error": "not_found" })),
        }
    });

    let dir = TempDirGuard::new("iter2_billing_catalog");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("bill_tok"));

    // Fix #10: Overflow panics / silent overflow-to-zero / negative auto-recharge MUST fail closed with 0 HTTP hits!
    assert!(dispatch_err(
        &host,
        "billing.updateExtraUsage",
        json!({ "enabled": true, "monthlyCapCents": i64::MAX })
    )
    .contains("INVALID_AMOUNT"));
    assert!(dispatch_err(
        &host,
        "billing.updateExtraUsage",
        json!({ "enabled": true, "monthlyCapCents": -1 })
    )
    .contains("INVALID_AMOUNT"));
    assert!(dispatch_err(
        &host,
        "billing.updateAutoRecharge",
        json!({ "enabled": false, "autoRechargeThresholdCents": 100, "autoRechargeAmountCents": -500 })
    )
    .contains("INVALID_AMOUNT"));
    assert!(dispatch_err(
        &host,
        "billing.updateAutoRecharge",
        json!({ "enabled": true, "autoRechargeThresholdCents": i64::MAX, "autoRechargeAmountCents": 500 })
    )
    .contains("INVALID_AMOUNT"));
    assert!(dispatch_err(
        &host,
        "billing.upsertBudget",
        json!({ "policyId": "pol_1", "monthlyLimitCents": i64::MAX })
    )
    .contains("INVALID_AMOUNT"));
    assert!(dispatch_err(
        &host,
        "billing.upsertBudget",
        json!({ "policyId": "pol_1", "monthlyLimitMicros": -10 })
    )
    .contains("INVALID_AMOUNT"));

    // Fix #11: catalog.list rejects explicit empty, whitespace, and non-string category with 0 HTTP hits!
    assert!(dispatch_err(&host, "catalog.list", json!({ "category": "" })).contains("INVALID_CATEGORY"));
    assert!(dispatch_err(&host, "catalog.list", json!({ "category": "   " })).contains("INVALID_CATEGORY"));
    assert!(dispatch_err(&host, "catalog.list", json!({ "category": 123 })).contains("INVALID_CATEGORY"));

    assert_eq!(srv.hits(), 0, "All invalid billing & catalog calls MUST fail closed before HTTP!");

    // Snake-case updatePreferences triggers auto-recharge cleanly
    let prefs_snake = dispatch_ok(
        &host,
        "billing.updatePreferences",
        json!({
            "auto_recharge_enabled": true,
            "auto_recharge_threshold_cents": 400,
            "auto_recharge_amount_cents": 1200
        }),
    );
    assert_eq!(prefs_snake["autoRecharge"]["trigger_usd_micros"], 4_000_000);
    assert_eq!(prefs_snake["autoRecharge"]["topup_usd_micros"], 12_000_000);

    // Missing/null category still defaults to "all" -> GET /api/v1/catalog
    assert!(dispatch_ok(&host, "catalog.list", json!({}))["items"].is_array());
    assert!(dispatch_ok(&host, "catalog.list", json!({ "category": Value::Null }))["items"].is_array());
}

#[test]
fn test_m2_iter2_community_pwi_ozone_quoted_selflabels_depth2_and_reply_root() {
    // Fix #12: All 4 Bluesky Ozone / PWI / Depth-2 / reply.root gaps
    let srv = LoopbackServer::start(|_req| {
        MockResp::json(
            200,
            json!({
                "feed": [
                    {
                        "post": {
                            "uri": "at://p_pwi_rec_embed",
                            "labels": ["!no-unauthenticated"],
                            "facets": [{ "features": [] }],
                            "title": "SECRET_TITLE",
                            "record": {
                                "text": "SECRET_PWI_RECORD_TEXT",
                                "facets": [{ "features": [] }],
                                "embed": {
                                    "$type": "app.bsky.embed.external",
                                    "external": {
                                        "uri": "https://private.example/secret-link",
                                        "title": "SECRET_PWI_RECORD_EMBED_TITLE"
                                    }
                                }
                            }
                        }
                    },
                    {
                        "post": {
                            "uri": "at://p_quote_takedown",
                            "text": "Quoting bad post",
                            "embed": {
                                "$type": "app.bsky.embed.record#view",
                                "record": {
                                    "$type": "app.bsky.embed.record#viewRecord",
                                    "uri": "at://quoted_bad",
                                    "labels": ["!takedown"],
                                    "value": { "text": "Bad quoted content" }
                                }
                            }
                        }
                    },
                    {
                        "post": {
                            "uri": "at://p_self_label_hide",
                            "record": {
                                "text": "Self hidden post",
                                "labels": {
                                    "$type": "com.atproto.label.defs#selfLabels",
                                    "values": [{ "val": "!hide" }]
                                }
                            }
                        }
                    },
                    {
                        "post": {
                            "uri": "at://p_chained_record",
                            "text": "Chained record bypass test",
                            "embed": {
                                "$type": "app.bsky.embed.record#view",
                                "record": {
                                    "uri": "at://r1",
                                    "record": {
                                        "uri": "at://r2",
                                        "record": {
                                            "uri": "at://r3",
                                            "text": "SECRET_NESTED_REC_3",
                                            "record": {
                                                "uri": "at://r4",
                                                "text": "SECRET_NESTED_REC_4",
                                                "record": {
                                                    "uri": "at://r5",
                                                    "text": "SECRET_NESTED_REC_5"
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                    {
                        "post": { "uri": "at://p_reply_child", "text": "replying" },
                        "reply": {
                            "root": {
                                "uri": "at://p_reply_root",
                                "text": "Suspended root",
                                "labels": ["!suspend"]
                            },
                            "parent": {
                                "uri": "at://p_reply_parent",
                                "labels": ["!no-unauthenticated"],
                                "record": {
                                    "text": "SECRET_PARENT",
                                    "embed": { "uri": "https://secret.parent" }
                                }
                            }
                        }
                    }
                ]
            }),
        )
    });

    let dir = TempDirGuard::new("iter2_community");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), None);

    let feed = dispatch_ok(
        &host,
        "community.getFeed",
        json!({
            "viewerLabelPrefs": {
                "!takedown": "ignore",
                "!hide": "show",
                "!suspend": "ignore"
            }
        }),
    );
    let arr = feed["feed"].as_array().unwrap();

    // 1. PWI !no-unauthenticated strips record.embed, record.facets, top-level facets & title
    let p0 = &arr[0]["post"];
    assert_eq!(p0["pwiHidden"], true);
    assert_eq!(p0["record"]["text"], "");
    assert!(p0["record"].get("embed").is_none(), "record.embed leaked: {p0}");
    assert!(p0["record"].get("facets").is_none());
    assert!(p0.get("facets").is_none());
    assert!(p0.get("title").is_none());
    assert!(!p0.to_string().contains("SECRET_PWI_RECORD_EMBED_TITLE"));

    // 2. Quoted post inside embed.record gets Ozone ContentHider (noOverride: true)
    let quoted_hider = &arr[1]["post"]["embed"]["record"]["contentHider"];
    assert_eq!(quoted_hider["hidden"], true);
    assert_eq!(quoted_hider["noOverride"], true);
    assert_eq!(quoted_hider["revealed"], false);

    // 3. ATProto record.labels.values self-label "!hide" forces noOverride: true
    let self_hider = &arr[2]["post"]["contentHider"];
    assert_eq!(self_hider["hidden"], true);
    assert_eq!(self_hider["noOverride"], true);
    assert_eq!(self_hider["attribution"], "the author");

    // 4. Chained record.record.record... capped at BSKY_MAX_EMBED_DEPTH = 2
    let chained = &arr[3]["post"];
    let chained_s = chained.to_string();
    assert_eq!(chained["embedDepthCapped"], true);
    assert!(!chained_s.contains("SECRET_NESTED_REC_3"), "depth bypass: {chained_s}");
    assert!(!chained_s.contains("SECRET_NESTED_REC_4"), "depth bypass: {chained_s}");
    assert!(!chained_s.contains("SECRET_NESTED_REC_5"), "depth bypass: {chained_s}");

    // 5. reply.root & reply.parent normalized too
    assert_eq!(arr[4]["reply"]["root"]["contentHider"]["noOverride"], true);
    assert_eq!(arr[4]["reply"]["parent"]["pwiHidden"], true);
    assert!(arr[4]["reply"]["parent"]["record"].get("embed").is_none());
}

#[test]
fn test_m2_iter2_connector_422_code_and_instant_view_empty_host_guard() {
    // Fix #13 & #14
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path.as_str()) {
        (
            "POST",
            "/api/v1/marketplace/connections/conn_422_code/probe"
            | "/api/v1/marketplace/connections/conn_422_code/diagnose",
        ) => MockResp::json(
            422,
            json!({ "error": "connector_rejected", "code": "http_401_bad_credentials" }),
        ),
        _ => MockResp::json(200, json!({ "title": "should_not_be_reached" })),
    });

    let dir = TempDirGuard::new("iter2_conn_iv");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("session_keep_tok"));

    // Fix #14: Empty-host / malformed URLs rejected with 0 HTTP hits!
    for bad_url in [
        "http://",
        "https://",
        "http:///path",
        "http://:80",
        "http://?a=1",
        "http://user@",
        "http://[]",
    ] {
        let err = dispatch_err(&host, "telegram.server.fetchInstantView", json!({ "url": bad_url }));
        assert!(err.contains("INVALID_URL"), "Expected INVALID_URL for '{bad_url}', got: {err}");
    }
    assert_eq!(srv.hits(), 0, "Empty-host URLs MUST fail closed before hitting server!");

    // Fix #13: HTTP 422 with `code: "http_401_bad_credentials"` classifies as needs_reauth without wiping session!
    let diag = dispatch_ok(
        &host,
        "marketplace.diagnoseConnection",
        json!({ "connectionId": "conn_422_code" }),
    );
    assert_eq!(diag["status"], "needs_reauth");
    assert_eq!(diag["needsReauth"], true);
    assert_eq!(diag["refreshTokenPreserved"], true);
    assert_eq!(diag["httpStatus"], 422);

    let sess = dispatch_ok(&host, "telegram.server.session", json!({}));
    assert_eq!(sess["authenticated"], true);
}

// ============================================================================
// Iteration 3 Hardening & Security Regression Tests (Items 1–9)
// ============================================================================

#[test]
fn test_m2_iter3_quoted_json_headers_and_feature_execute_operation_failed_no_leak() {
    // Item 1: Removing broken `prev_is_quote` guard redacts sensitive headers inside JSON strings
    // without breaking JSON delimiters OR normal JSON `"authorization": "..."` keys.
    let quoted_header_cases = [
        (
            r#"HTTP 401: {"error":"Authorization: Basic dXNlcjpwYXNz"}"#,
            "dXNlcjpwYXNz",
            r#"HTTP 401: {"error":"Authorization: Basic [REDACTED]"}"#,
        ),
        (
            r#"HTTP 401: "Authorization: Basic dXNlcjpwYXNz""#,
            "dXNlcjpwYXNz",
            r#"HTTP 401: "Authorization: Basic [REDACTED]""#,
        ),
        (
            r#"HTTP 401: {"error":"X-Api-Key: leak_quoted_xapikey_999"}"#,
            "leak_quoted_xapikey_999",
            r#"HTTP 401: {"error":"X-Api-Key: [REDACTED]"}"#,
        ),
        (
            r#"HTTP 401: {"error":"Authorization: raw_quoted_hdr_leak_777"}"#,
            "raw_quoted_hdr_leak_777",
            r#"HTTP 401: {"error":"Authorization: [REDACTED]"}"#,
        ),
        (
            r#"HTTP 500: {"error":"Cookie: sid=leak_cookie_session_888"}"#,
            "leak_cookie_session_888",
            r#"HTTP 500: {"error":"Cookie: [REDACTED]"}"#,
        ),
        (
            r#"HTTP 407: {"error":"Proxy-Authorization: Basic proxy_leak_555"}"#,
            "proxy_leak_555",
            r#"HTTP 407: {"error":"Proxy-Authorization: Basic [REDACTED]"}"#,
        ),
    ];

    for (raw, secret, expected) in quoted_header_cases {
        let out = sanitize_error(raw, 1000);
        assert!(!out.sanitized.contains(secret), "Leaked '{secret}' in: {}", out.sanitized);
        assert_eq!(out.sanitized, expected, "Unexpected redaction for: {raw}");
    }

    // Normal JSON `"authorization": "secret"` still redacts cleanly in the JSON pass
    let normal_json = sanitize_error(
        r#"{"authorization": "top_secret_val_123", "status": "ok"}"#,
        1000,
    );
    assert_eq!(
        normal_json.sanitized,
        r#"{"authorization": "[REDACTED]", "status": "ok"}"#
    );

    // End-to-end `feature.execute` (`chat.send`) HTTP 500 returning quoted Authorization: Basic
    let srv = LoopbackServer::start(|_req| {
        MockResp::json(
            500,
            json!({ "error": "Authorization: Basic LEAK_EVENT_BASIC_777" }),
        )
    });
    let dir = TempDirGuard::new("iter3_event_basic");
    let host = dir.prod_host();
    dispatch_ok(
        &host,
        "magpie.upsertProvider",
        json!({
            "id": "prov_iter3_basic",
            "name": "Iter3 Basic Leak Provider",
            "protocol": "openai",
            "baseUrl": format!("{}/v1", srv.base_url()),
            "apiKey": "sk-test-iter3-provider-key",
            "defaultModel": "gpt-4o-mini",
            "enabled": true,
            "isDefault": true
        }),
    );

    let direct_err = dispatch_err(
        &host,
        "feature.execute",
        json!({
            "command": {
                "type": "chat.send",
                "text": "hello",
                "providerId": "prov_iter3_basic",
                "model": "gpt-4o-mini"
            }
        }),
    );
    assert!(
        !direct_err.contains("LEAK_EVENT_BASIC_777"),
        "Direct RPC error leaked Basic secret: {direct_err}"
    );
    assert!(direct_err.contains("[REDACTED]"), "Expected redaction marker: {direct_err}");

    let mut found_failed_event = false;
    for _ in 0..16 {
        let ev = dispatch_ok(&host, "feature.receive", json!({}));
        let ty = ev["type"].as_str().unwrap_or("");
        if ty.is_empty() {
            break;
        }
        if ty == "operation.failed" {
            found_failed_event = true;
            let err_field = ev["error"].as_str().unwrap_or("");
            assert!(
                !err_field.contains("LEAK_EVENT_BASIC_777"),
                "operation.failed leaked Basic secret: {err_field}"
            );
            assert!(
                err_field.contains("[REDACTED]"),
                "Expected redaction marker in operation.failed: {err_field}"
            );
        }
    }
    assert!(found_failed_event, "Expected operation.failed event in feature.receive");
}

#[test]
fn test_m2_iter3_escaped_and_unclosed_auth_headers_truncated_and_double_escaped_json() {
    // Item 2: Escaped-quote & unclosed quoted auth headers / Bearer / Basic
    let auth_cases = [
        (
            r#"HTTP 500: header Authorization: \"escaped_auth_leak_111\""#,
            "escaped_auth_leak_111",
            r#"HTTP 500: header Authorization: \"[REDACTED]\""#,
        ),
        (
            r#"HTTP 500: header Authorization: Bearer \"escaped_bearer_leak_222\""#,
            "escaped_bearer_leak_222",
            r#"HTTP 500: header Authorization: Bearer \"[REDACTED]\""#,
        ),
        (
            r#"HTTP 500: Bearer \"escaped_standalone_bearer_333\""#,
            "escaped_standalone_bearer_333",
            r#"HTTP 500: Bearer \"[REDACTED]\""#,
        ),
        (
            r#"HTTP 500: Authorization: Bearer "unclosed_bearer_leak_444"#,
            "unclosed_bearer_leak_444",
            r#"HTTP 500: Authorization: Bearer "[REDACTED]"#,
        ),
        (
            r#"HTTP 500: Authorization: "Bearer unclosed_quoted_bearer_555"#,
            "unclosed_quoted_bearer_555",
            r#"HTTP 500: Authorization: "Bearer [REDACTED]"#,
        ),
        (
            r#"HTTP 500: Authorization: "Basic unclosed_quoted_basic_666"#,
            "unclosed_quoted_basic_666",
            r#"HTTP 500: Authorization: "Basic [REDACTED]"#,
        ),
        (
            r#"HTTP 407: Proxy-Authorization: Basic "unclosed_basic_777"#,
            "unclosed_basic_777",
            r#"HTTP 407: Proxy-Authorization: Basic "[REDACTED]"#,
        ),
        (
            r#"HTTP 500: Bearer "unclosed_standalone_888"#,
            "unclosed_standalone_888",
            r#"HTTP 500: Bearer "[REDACTED]"#,
        ),
        (
            r#"HTTP 500: Authorization: \"Bearer unclosed_esc_bearer_999"#,
            "unclosed_esc_bearer_999",
            r#"HTTP 500: Authorization: \"Bearer [REDACTED]"#,
        ),
    ];

    for (raw, secret, expected) in auth_cases {
        let out = sanitize_error(raw, 1000);
        assert!(!out.sanitized.contains(secret), "Leaked '{secret}' in: {}", out.sanitized);
        assert_eq!(out.sanitized, expected, "Mismatch for: {raw}");
    }

    // Standalone "Basic " prose MUST still remain 100% verbatim
    for prose in [
        "Basic plan does not include team seats",
        "Basic authentication is disabled",
    ] {
        let out = sanitize_error(prose, 1000);
        assert_eq!(out.sanitized, prose);
        assert_eq!(out.redaction_count, 0);
    }

    // Item 3: Truncated/unclosed JSON, truncated escaped JSON, and double-escaped JSON
    let json_cases = [
        (
            r#"HTTP 500: {"apiKey":"truncated_json_secret_111"#,
            "truncated_json_secret_111",
            r#"HTTP 500: {"apiKey":"[REDACTED]"#,
        ),
        (
            r#"HTTP 500: body="{\"apiKey\":\"truncated_escaped_secret_222"#,
            "truncated_escaped_secret_222",
            r#"HTTP 500: body="{\"apiKey\":\"[REDACTED]"#,
        ),
        (
            r#"HTTP 500: body="{\"error\":\"{\\\"apiKey\\\":\\\"double_escaped_secret_333\\\"}\"}""#,
            "double_escaped_secret_333",
            r#"HTTP 500: body="{\"error\":\"{\\\"apiKey\\\":\\\"[REDACTED]\\\"}\"}""#,
        ),
        (
            r#"HTTP 500: body="{\"error\":\"{\\\"apiKey\\\":\\\"trunc_double_444\"}\"}""#,
            "trunc_double_444",
            r#"HTTP 500: body="{\"error\":\"{\\\"apiKey\\\":\\\"[REDACTED]\"}\"}""#,
        ),
        (
            r#"HTTP 500: {"apiKey":"中文🔥truncated_utf8_555"#,
            "truncated_utf8_555",
            r#"HTTP 500: {"apiKey":"[REDACTED]"#,
        ),
    ];

    for (raw, secret, expected) in json_cases {
        let out = sanitize_error(raw, 1000);
        assert!(!out.sanitized.contains(secret), "Leaked '{secret}' in: {}", out.sanitized);
        assert_eq!(out.sanitized, expected, "Mismatch for: {raw}");
    }
}

#[test]
fn test_m2_iter3_camelcase_quoted_colon_kv_outer_close_and_queue_snake_case() {
    // Item 4: CamelCase query & standalone KV, quoted query params, colon-delimited KV, & outer-close
    let q_camel = sanitize_error(
        "https://api.example.com/v1?accessToken=camel_q_111&refreshToken=camel_q_222&clientSecret=camel_q_333&purchaseToken=camel_q_444",
        1000,
    );
    assert_eq!(
        q_camel.sanitized,
        "https://api.example.com/v1?accessToken=[REDACTED]&refreshToken=[REDACTED]&clientSecret=[REDACTED]&purchaseToken=[REDACTED]"
    );

    let kv_camel = sanitize_error(
        "auth failed accessToken=kv_111 refreshToken=kv_222 clientSecret=kv_333 purchaseToken=kv_444 apiKey=kv_555 sessionToken=kv_666 idToken=kv_777 authToken=kv_888 privateKey=kv_999",
        1000,
    );
    for secret in [
        "kv_111", "kv_222", "kv_333", "kv_444", "kv_555", "kv_666", "kv_777", "kv_888", "kv_999",
    ] {
        assert!(!kv_camel.sanitized.contains(secret), "Leaked {secret}: {}", kv_camel.sanitized);
    }

    let q_quoted = sanitize_error(
        r#"https://api.example.com/v1?api_key="quoted_q_888"&token='single_q_999'&secret="unclosed_q_000"#,
        1000,
    );
    assert_eq!(
        q_quoted.sanitized,
        r#"https://api.example.com/v1?api_key="[REDACTED]"&token='[REDACTED]'&secret="[REDACTED]"#
    );

    let colon_kv = sanitize_error(
        "auth_err:token=colon_kv_111 err:password=colon_pw_222",
        1000,
    );
    assert_eq!(
        colon_kv.sanitized,
        "auth_err:token=[REDACTED] err:password=[REDACTED]"
    );

    // Contraction `don't` MUST NOT trigger false outer-close on `password=' leading_space_secret_333'`
    let contraction_pw = sanitize_error(
        r#"msg="don't use password=' leading_space_secret_333'""#,
        1000,
    );
    assert_eq!(contraction_pw.sanitized, r#"msg="don't use password='[REDACTED]'""#);

    // Semicolon/comma-leading quoted passwords MUST NOT trigger false outer-close when no outer quote is open
    let special_pw = sanitize_error(
        r#"config password=";semicolon_start_secret_444" secret=",comma_start_secret_555""#,
        1000,
    );
    assert_eq!(
        special_pw.sanitized,
        r#"config password="[REDACTED]" secret="[REDACTED]""#
    );

    // Real outer closing quotes MUST remain intact
    let real_outer = sanitize_error(r#"body="user=alice&password=abc""#, 1000);
    assert_eq!(real_outer.sanitized, r#"body="user=alice&password=[REDACTED]""#);
    let real_outer_empty =
        sanitize_error(r#"body="user=alice&password=" next="ok""#, 1000);
    assert_eq!(real_outer_empty.sanitized, r#"body="user=alice&password=" next="ok""#);

    // Non-KV prose stays intact
    for prose in [
        "HTTP 401: tok_A revoked",
        "HTTP 502: upstream HTTP 401",
        "AUTH_REQUIRED",
    ] {
        let out = sanitize_error(prose, 1000);
        assert_eq!(out.sanitized, prose);
        assert_eq!(out.redaction_count, 0);
    }

    // Item 6: Top-level snake_case `provider_supports_steer` & `transport_ok` with nested `event`
    let dir = TempDirGuard::new("iter3_queue_snake");
    let host = dir.test_host();
    for (id, txt) in [("q1", "first"), ("q2", "second")] {
        dispatch_ok(
            &host,
            "resilience.queueStep",
            json!({
                "scopeKey": "c_snake_steer",
                "event": { "kind": "enqueue", "id": id, "text": txt, "delivery": "queue" }
            }),
        );
    }

    let unsupported = dispatch_ok(
        &host,
        "resilience.queueStep",
        json!({
            "scopeKey": "c_snake_steer",
            "provider_supports_steer": false,
            "event": { "kind": "steer", "promptId": "q2" }
        }),
    );
    assert_eq!(unsupported["steerEvaluation"]["steered"], false);
    assert_eq!(unsupported["steerEvaluation"]["fallbackReason"], "provider-unsupported");
    assert_eq!(unsupported["items"][0]["id"], "q1", "FIFO order must remain intact");

    let transport_fail = dispatch_ok(
        &host,
        "resilience.queueStep",
        json!({
            "scopeKey": "c_snake_steer",
            "transport_ok": false,
            "event": { "kind": "steer", "prompt_id": "q2" }
        }),
    );
    assert_eq!(transport_fail["steerEvaluation"]["steered"], false);
    assert_eq!(transport_fail["steerEvaluation"]["fallbackReason"], "steer-failed");
    assert_eq!(transport_fail["items"][0]["id"], "q1");
}

#[test]
fn test_m2_iter3_local_cards_vault_login_form_secret_variants() {
    // Item 5: Word-segmented secret variants stripped in BOTH `upsert` and `updateStatus`,
    // while preserving safe booleans and safe words (`desktop`, `spin`, `spin_code`, `refresh_token_preserved`).
    let dir = TempDirGuard::new("iter3_vault_variants");
    let host = dir.prod_host();

    let upsert_res = dispatch_ok(
        &host,
        "localCards.upsert",
        json!({
            "accountId": "acc_v3",
            "chatId": "chat_v3",
            "cardId": "vault_card_1",
            "cardKind": "VaultLogin",
            "status": "Pending",
            "payloadJson": {
                "site": "example.com",
                "totp_code": "SEC_TOTP_CODE_111",
                "otp_code": "SEC_OTP_CODE_222",
                "pin_code": "SEC_PIN_CODE_333",
                "password_confirm": "SEC_PW_CONFIRM_444",
                "passphrase_confirm": "SEC_PP_CONFIRM_445",
                "card_cvv2": "SEC_CVV2_555",
                "cardCvc2": "SEC_CVC2_556",
                "access_token_value": "SEC_TOK_VAL_666",
                "client_secret_value": "SEC_SEC_VAL_667",
                "api_key_value": "SEC_APIK_VAL_668",
                "user_mfa_code": "SEC_MFA_777",
                "oauth_auth_code": "SEC_AUTH_778",
                "account_recovery_code": "SEC_REC_779",
                "vault_backup_code": "SEC_BAK_780",
                "has_totp": true,
                "hasTotp": true,
                "require_password": false,
                "refresh_token_preserved": true,
                "desktop": "linux",
                "spin": "fast",
                "spin_code": "SAFE_SPIN_CODE"
            }
        }),
    );
    assert_eq!(upsert_res["secretsStripped"], true);
    let payload = &upsert_res["card"]["payload"];
    assert_eq!(payload["site"], "example.com");
    assert_eq!(payload["has_totp"], true);
    assert_eq!(payload["hasTotp"], true);
    assert_eq!(payload["require_password"], false);
    assert_eq!(payload["refresh_token_preserved"], true);
    assert_eq!(payload["desktop"], "linux");
    assert_eq!(payload["spin"], "fast");
    assert_eq!(payload["spin_code"], "SAFE_SPIN_CODE");

    // Also test recursive stripping during `localCards.updateStatus`
    let upd_res = dispatch_ok(
        &host,
        "localCards.updateStatus",
        json!({
            "accountId": "acc_v3",
            "cardId": "vault_card_1",
            "status": "InProgress",
            "payloadJson": {
                "nested": {
                    "smsOtpCode": "SEC_UPD_OTP_901",
                    "walletPinCode": "SEC_UPD_PIN_902",
                    "apiKeyValue": "SEC_UPD_APIK_903",
                    "has_totp": true,
                    "desktop": "wayland"
                }
            }
        }),
    );
    assert_eq!(upd_res["secretsStripped"], true);
    assert_eq!(upd_res["card"]["payload"]["nested"]["has_totp"], true);
    assert_eq!(upd_res["card"]["payload"]["nested"]["desktop"], "wayland");

    // Verify ZERO secret strings exist in JSON response OR raw SQLite files on disk
    let all_secrets = [
        "SEC_TOTP_CODE_111",
        "SEC_OTP_CODE_222",
        "SEC_PIN_CODE_333",
        "SEC_PW_CONFIRM_444",
        "SEC_PP_CONFIRM_445",
        "SEC_CVV2_555",
        "SEC_CVC2_556",
        "SEC_TOK_VAL_666",
        "SEC_SEC_VAL_667",
        "SEC_APIK_VAL_668",
        "SEC_MFA_777",
        "SEC_AUTH_778",
        "SEC_REC_779",
        "SEC_BAK_780",
        "SEC_UPD_OTP_901",
        "SEC_UPD_PIN_902",
        "SEC_UPD_APIK_903",
    ];
    let listed = dispatch_ok(
        &host,
        "localCards.list",
        json!({ "accountId": "acc_v3", "chatId": "chat_v3" }),
    )
    .to_string();
    for sec in all_secrets {
        assert!(!listed.contains(sec), "Secret '{sec}' leaked in localCards.list!");
    }
    drop(host);
    for entry in std::fs::read_dir(&dir.path).unwrap() {
        let p = entry.unwrap().path();
        if p.is_file() {
            let raw = std::fs::read(&p).unwrap();
            let raw_lossy = String::from_utf8_lossy(&raw);
            for sec in all_secrets {
                assert!(
                    !raw_lossy.contains(sec),
                    "Secret '{sec}' leaked on disk in {:?}!",
                    p
                );
            }
        }
    }
}

#[test]
fn test_m2_iter3_billing_strict_u64_max_non_integer_and_trigger_topup_cents() {
    // Item 7: Strict `> i64::MAX` / float / non-integer rejection (0 HTTP hits) + `trigger_cents`/`topup_cents`
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path.as_str()) {
        ("PUT", "/api/v1/billing/auto-recharge") => {
            let parsed: Value = serde_json::from_str(&req.body).unwrap_or(json!({}));
            MockResp::json(200, parsed)
        }
        _ => MockResp::json(200, json!({ "ok": true })),
    });

    let dir = TempDirGuard::new("iter3_billing_strict");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_bill_iter3"));

    let u64_max = u64::MAX;

    // 1. updateExtraUsage MUST reject u64::MAX, float, malformed string, boolean instead of dropping cap!
    for bad in [
        json!({ "enabled": true, "monthlyCapCents": u64_max }),
        json!({ "enabled": true, "monthly_cap_micros": u64_max }),
        json!({ "enabled": true, "monthlyCapCents": 12.5 }),
        json!({ "enabled": true, "monthlyCapCents": "not_a_number" }),
        json!({ "enabled": true, "monthlyCapCents": true }),
    ] {
        let err = dispatch_err(&host, "billing.updateExtraUsage", bad.clone());
        assert!(err.contains("INVALID_AMOUNT"), "Expected INVALID_AMOUNT for {bad}, got: {err}");
    }

    // 2. updateAutoRecharge MUST reject u64::MAX / float instead of degrading to 0!
    for bad in [
        json!({ "enabled": false, "autoRechargeAmountCents": u64_max }),
        json!({ "enabled": false, "trigger_cents": u64_max }),
        json!({ "enabled": true, "topup_cents": 99.9 }),
        json!({ "enabled": false, "triggerUsdMicros": "99999999999999999999999" }),
    ] {
        let err = dispatch_err(&host, "billing.updateAutoRecharge", bad.clone());
        assert!(err.contains("INVALID_AMOUNT"), "Expected INVALID_AMOUNT for {bad}, got: {err}");
    }

    // 3. upsertBudget MUST reject u64::MAX / float / bad string even when policyId is provided!
    for bad in [
        json!({ "policyId": "pol_1", "monthlyLimitCents": u64_max }),
        json!({ "policyId": "pol_1", "monthly_limit_micros": u64_max }),
        json!({ "policyId": "pol_1", "monthlyLimitCents": 55.25 }),
        json!({ "policyId": "pol_1", "inputPriceFloorMicros": u64_max }),
    ] {
        let err = dispatch_err(&host, "billing.upsertBudget", bad.clone());
        assert!(err.contains("INVALID_AMOUNT"), "Expected INVALID_AMOUNT for {bad}, got: {err}");
    }

    // 4. checkoutCredits MUST reject u64::MAX / float with INVALID_AMOUNT
    for bad in [
        json!({ "amountCents": u64_max, "rail": "stripe" }),
        json!({ "amountUsdMicros": 10.5, "rail": "stripe" }),
    ] {
        let err = dispatch_err(&host, "billing.checkoutCredits", bad.clone());
        assert!(err.contains("INVALID_AMOUNT"), "Expected INVALID_AMOUNT for {bad}, got: {err}");
    }

    // 5. updatePreferences MUST reject invalid caps/auto-recharge pre-flight with 0 HTTP hits
    for bad in [
        json!({ "extraUsageEnabled": true, "monthlyCapCents": u64_max }),
        json!({ "trigger_cents": u64_max, "topup_cents": 500 }),
    ] {
        let err = dispatch_err(&host, "billing.updatePreferences", bad.clone());
        assert!(err.contains("INVALID_AMOUNT"), "Expected INVALID_AMOUNT for {bad}, got: {err}");
    }

    assert_eq!(srv.hits(), 0, "All invalid billing amounts MUST fail closed with 0 HTTP hits!");

    // 6. updatePreferences MUST accept `trigger_cents`/`topup_cents` (and camelCase `triggerCents`/`topupCents`)
    let prefs_snake = dispatch_ok(
        &host,
        "billing.updatePreferences",
        json!({ "trigger_cents": 100, "topup_cents": 500 }),
    );
    assert_eq!(prefs_snake["autoRecharge"]["trigger_usd_micros"], 1_000_000);
    assert_eq!(prefs_snake["autoRecharge"]["topup_usd_micros"], 5_000_000);

    let prefs_camel = dispatch_ok(
        &host,
        "billing.updatePreferences",
        json!({ "enabled": true, "triggerCents": 250, "topupCents": 1000 }),
    );
    assert_eq!(prefs_camel["autoRecharge"]["trigger_usd_micros"], 2_500_000);
    assert_eq!(prefs_camel["autoRecharge"]["topup_usd_micros"], 10_000_000);
}

#[test]
fn test_m2_iter3_community_rwm_media_value_embed_value_only_and_instant_view_url_authority() {
    // Item 8: RecordWithMedia.media recursion, top-level value.embed / embeds, & value-only post
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path.as_str()) {
        ("GET", p) if p.starts_with("/api/v1/community/feed") => MockResp::json(
            200,
            json!({
                "feed": [
                    {
                        "post": {
                            "uri": "at://did:plc:rwm/app.bsky.feed.post/1",
                            "text": "RWM media smuggling attempt",
                            "embed": {
                                "$type": "app.bsky.embed.recordWithMedia#view",
                                "media": {
                                    "$type": "app.bsky.embed.images#view",
                                    "images": [{ "thumb": "https://cdn.example/img.jpg", "alt": "ok" }],
                                    "embed": {
                                        "$type": "app.bsky.embed.record#view",
                                        "record": {
                                            "uri": "at://smuggled",
                                            "labels": ["!takedown"],
                                            "text": "SMUGGLED_IN_RWM_MEDIA",
                                            "record": {
                                                "uri": "at://sm2",
                                                "record": {
                                                    "uri": "at://sm3",
                                                    "text": "SECRET_RWM_MEDIA_L3"
                                                }
                                            }
                                        }
                                    }
                                },
                                "record": {
                                    "$type": "app.bsky.embed.record#viewRecord",
                                    "uri": "at://normal_quoted",
                                    "value": { "text": "Normal quote" }
                                }
                            }
                        }
                    },
                    {
                        "post": {
                            "uri": "at://did:plc:v/app.bsky.feed.post/val_embed_5lvl",
                            "value": {
                                "text": "top value.embed",
                                "embed": {
                                    "$type": "app.bsky.embed.record#view",
                                    "record": {
                                        "uri": "at://ve1",
                                        "record": {
                                            "uri": "at://ve2",
                                            "record": {
                                                "uri": "at://ve3",
                                                "text": "SECRET_VALUE_EMBED_L3"
                                            }
                                        }
                                    }
                                },
                                "embeds": [
                                    {
                                        "$type": "app.bsky.embed.record#view",
                                        "record": {
                                            "uri": "at://ves1",
                                            "record": {
                                                "uri": "at://ves2",
                                                "record": {
                                                    "uri": "at://ves3",
                                                    "text": "SECRET_VALUE_EMBEDS_ARR_L3"
                                                }
                                            }
                                        }
                                    }
                                ]
                            },
                            "record": {
                                "embeds": [
                                    {
                                        "$type": "app.bsky.embed.record#view",
                                        "record": {
                                            "uri": "at://res1",
                                            "record": {
                                                "uri": "at://res2",
                                                "record": {
                                                    "uri": "at://res3",
                                                    "text": "SECRET_RECORD_EMBEDS_ARR_L3"
                                                }
                                            }
                                        }
                                    }
                                ]
                            }
                        }
                    },
                    {
                        "post": {
                            "cid": "bafy_no_uri_value_only",
                            "value": {
                                "text": "Value-only post with self-label suspend",
                                "labels": {
                                    "$type": "com.atproto.label.defs#selfLabels",
                                    "values": [{ "val": "!suspend" }]
                                }
                            }
                        }
                    }
                ]
            }),
        ),
        _ => MockResp::json(200, json!({ "title": "Instant Article" })),
    });

    let dir = TempDirGuard::new("iter3_comm_url");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_comm_iv_3"));

    // Item 9: Strict `validate_http_url_with_host` rejections (0 HTTP hits before feed test)
    for bad_url in [
        r#"http://foo\bar/path"#,
        r#"https://user\name@example.com/path"#,
        "http://example.com:99999/path",
        "http://example.com:0/path",
        "http://example.com:+80/path",
        "http://a:b:80/path",
        "http://[not_an_ipv6]/path",
        "http://[::1]garbage/path",
        "http://[::1]:99999/path",
        "http://[::1]:0/path",
        "http://foo[bar]/path",
        "http://foo]bar/path",
    ] {
        let err = dispatch_err(
            &host,
            "telegram.server.fetchInstantView",
            json!({ "url": bad_url }),
        );
        assert!(
            err.contains("INVALID_URL"),
            "Expected INVALID_URL for '{bad_url}', got: {err}"
        );
    }
    assert_eq!(srv.hits(), 0, "Malformed authority URLs MUST fail closed with 0 HTTP hits!");

    // Valid URLs still pass
    for good_url in [
        "http://user:pass@example.com:8080/path",
        "http://[::1]:8080/p",
        "HTTPS://EXAMPLE.COM/Case",
    ] {
        let ok = dispatch_ok(
            &host,
            "telegram.server.fetchInstantView",
            json!({ "url": good_url }),
        );
        assert_eq!(ok["title"], "Instant Article");
    }

    // Item 8 verification
    let feed = dispatch_ok(
        &host,
        "community.getFeed",
        json!({
            "viewerLabelPrefs": {
                "!takedown": "show",
                "!suspend": "show"
            }
        }),
    );
    let arr = feed["feed"].as_array().unwrap();

    // 1. RecordWithMedia.media smuggled embed truncated while valid image list survives
    let p0 = &arr[0]["post"];
    let p0_str = p0.to_string();
    assert_eq!(p0["embedTruncated"], true);
    assert_eq!(p0["embedDepthCapped"], true);
    assert_eq!(p0["embed"]["media"]["images"][0]["alt"], "ok");
    assert_eq!(p0["embed"]["media"]["embed"]["depthCapped"], true);
    assert!(!p0_str.contains("SMUGGLED_IN_RWM_MEDIA"), "smuggled text survived: {p0_str}");
    assert!(!p0_str.contains("SECRET_RWM_MEDIA_L3"), "depth-3 text survived: {p0_str}");

    // 2. Top-level value.embed, value.embeds, and record.embeds all depth-capped
    let p1 = &arr[1]["post"];
    let p1_str = p1.to_string();
    assert_eq!(p1["embedDepthCapped"], true);
    assert!(!p1_str.contains("SECRET_VALUE_EMBED_L3"), "value.embed bypassed: {p1_str}");
    assert!(!p1_str.contains("SECRET_VALUE_EMBEDS_ARR_L3"), "value.embeds bypassed: {p1_str}");
    assert!(!p1_str.contains("SECRET_RECORD_EMBEDS_ARR_L3"), "record.embeds bypassed: {p1_str}");

    // 3. value-only post without `uri` gets Ozone ContentHider with noOverride: true
    let p2_hider = &arr[2]["post"]["contentHider"];
    assert_eq!(p2_hider["hidden"], true);
    assert_eq!(p2_hider["noOverride"], true);
    assert_eq!(p2_hider["revealed"], false);
    assert_eq!(p2_hider["attribution"], "the author");
}

// ============================================================================
// 16. Iteration 4 Final Micro-Surgical Hardening Regression Suite (C5-F1..3, C6-F1..2)
// ============================================================================

#[test]
fn test_m2_iter4_resilience_outer_quote_close_guard_and_e2e_401_json_integrity() {
    // C5-F1 (1-3): Empty sensitive header inside quoted message MUST NOT swallow subsequent headers/secrets
    let swallow_cases = [
        (
            r#"HTTP 401: "Missing header Authorization:" Bearer "LEAK_SWALLOWED_BEARER_999""#,
            "LEAK_SWALLOWED_BEARER_999",
            r#"HTTP 401: "Missing header Authorization:" Bearer "[REDACTED]""#,
        ),
        (
            r#"HTTP 401: "Missing header Authorization:" Authorization: Basic "LEAK_SWALLOWED_BASIC_888""#,
            "LEAK_SWALLOWED_BASIC_888",
            r#"HTTP 401: "Missing header Authorization:" Authorization: Basic "[REDACTED]""#,
        ),
        (
            r#"HTTP 401: "Missing header Authorization:" X-Api-Key: "LEAK_SWALLOWED_XAPI_777""#,
            "LEAK_SWALLOWED_XAPI_777",
            r#"HTTP 401: "Missing header Authorization:" X-Api-Key: "[REDACTED]""#,
        ),
        (
            r#"HTTP 401: 'Missing header Authorization:' Bearer 'LEAK_SINGLE_QUOTED_123'"#,
            "LEAK_SINGLE_QUOTED_123",
            r#"HTTP 401: 'Missing header Authorization:' Bearer '[REDACTED]'"#,
        ),
        (
            r#"{"error":"Missing header Authorization:","apiKey":"LEAK_JSON_APIKEY_999"}"#,
            "LEAK_JSON_APIKEY_999",
            r#"{"error":"Missing header Authorization:","apiKey":"[REDACTED]"}"#,
        ),
    ];
    for (raw, secret, expected) in swallow_cases {
        let out = sanitize_error(raw, 1000);
        assert!(
            !out.sanitized.contains(secret),
            "Leaked '{secret}' in: {}",
            out.sanitized
        );
        assert_eq!(out.sanitized, expected, "Mismatch for: {raw}");
    }

    // C5-F1 (4-9): Standard HTTP 401 JSON / escaped-JSON / diagnostic messages MUST stay 100% verbatim
    let verbatim_json_cases = [
        r#"{"error":"Missing header Authorization:","code":"AUTH_REQUIRED"}"#,
        r#"{"error":"Missing header X-Api-Key:","status":401}"#,
        r#"{"error":"Authorization: Basic ","status":401}"#,
        r#"{"error":"Missing Bearer ","code":"AUTH_REQUIRED"}"#,
    ];
    for raw in verbatim_json_cases {
        let out = sanitize_error(raw, 1000);
        assert_eq!(out.sanitized, raw, "Corrupted JSON diagnostic: {raw}");
        assert_eq!(out.redaction_count, 0, "Unexpected redaction on: {raw}");
        let parsed: Value =
            serde_json::from_str(&out.sanitized).expect("Sanitized JSON must remain valid JSON");
        assert!(parsed.is_object());
    }

    for raw in [
        r#"body="{\"error\":\"Authorization:\",\"status\":401}""#,
        r#"body="{\"error\":\"Missing Bearer \",\"code\":\"AUTH\"}""#,
        r#"body="{\"error\":\"{\\\"msg\\\":\\\"Missing header Authorization:\\\",\\\"code\\\":401}\"}""#,
        r#"HTTP 401: "Missing header Authorization:" status=401 "please login""#,
    ] {
        let out = sanitize_error(raw, 1000);
        assert_eq!(out.sanitized, raw, "Corrupted diagnostic: {raw}");
        assert_eq!(out.redaction_count, 0, "Unexpected redaction on: {raw}");
    }

    // Regression checks: previously passing quoted/escaped header redactions still pass 100%
    let preserved_redactions = [
        (
            r#"{"error":"Authorization: Basic dXNlcjpwYXNz"}"#,
            "dXNlcjpwYXNz",
            r#"{"error":"Authorization: Basic [REDACTED]"}"#,
        ),
        (
            r#"Authorization: "Bearer unclosed_ok_1"#,
            "unclosed_ok_1",
            r#"Authorization: "Bearer [REDACTED]"#,
        ),
        (
            r#"Authorization: \"escaped_auth_2\""#,
            "escaped_auth_2",
            r#"Authorization: \"[REDACTED]\""#,
        ),
        (
            r#"body="{\"error\":\"Authorization: Basic secret_3\"}""#,
            "secret_3",
            r#"body="{\"error\":\"Authorization: Basic [REDACTED]\"}""#,
        ),
    ];
    for (raw, secret, expected) in preserved_redactions {
        let out = sanitize_error(raw, 1000);
        assert!(!out.sanitized.contains(secret), "Leaked '{secret}' in: {}", out.sanitized);
        assert_eq!(out.sanitized, expected, "Mismatch for: {raw}");
    }

    // C5-F1 (10): End-to-end `feature.execute` (`chat.send`) HTTP 401 returning empty-header JSON
    let err_json = r#"{"error":"Missing header Authorization:","code":"AUTH_REQUIRED"}"#;
    let srv = LoopbackServer::start(move |_req| MockResp {
        status: 401,
        content_type: "application/json".into(),
        extra_headers: vec![],
        body: err_json.as_bytes().to_vec(),
        delay_ms: 0,
    });

    let dir = TempDirGuard::new("iter4_e2e_401_json");
    let host = dir.prod_host();
    dispatch_ok(
        &host,
        "magpie.upsertProvider",
        json!({
            "id": "prov_iter4_401",
            "name": "Iter4 401 Provider",
            "protocol": "openai",
            "baseUrl": format!("{}/v1", srv.base_url()),
            "apiKey": "sk-test-iter4-401-key-123456",
            "defaultModel": "gpt-4o-mini",
            "enabled": true,
            "isDefault": true
        }),
    );

    let direct_err = dispatch_err(
        &host,
        "feature.execute",
        json!({
            "command": {
                "type": "chat.send",
                "text": "hello",
                "providerId": "prov_iter4_401",
                "model": "gpt-4o-mini"
            }
        }),
    );
    assert!(
        direct_err.contains(err_json),
        "Direct HTTP 401 JSON was corrupted: {direct_err}"
    );
    assert!(
        !direct_err.contains("[REDACTED]"),
        "Unexpected false redaction on clean HTTP 401 JSON: {direct_err}"
    );

    let mut found_failed = false;
    for _ in 0..16 {
        let ev = dispatch_ok(&host, "feature.receive", json!({}));
        let ty = ev["type"].as_str().unwrap_or("");
        if ty.is_empty() {
            break;
        }
        if ty == "operation.failed" {
            found_failed = true;
            let err_field = ev["error"].as_str().unwrap_or("");
            assert!(
                err_field.contains(err_json),
                "operation.failed corrupted HTTP 401 JSON: {err_field}"
            );
            assert!(
                !err_field.contains("[REDACTED]"),
                "operation.failed falsely redacted clean HTTP 401 JSON: {err_field}"
            );
        }
    }
    assert!(found_failed, "expected operation.failed event");
}

#[test]
fn test_m2_iter4_unclosed_leading_ws_auth_and_delim_starting_kv_secrets() {
    // C5-F2: Unclosed quoted / escaped-quoted auth tokens & raw headers with leading whitespace
    let ws_auth_cases = [
        (
            r#"HTTP 500: Authorization: Bearer "  leading_ws_unclosed_222"#,
            "leading_ws_unclosed_222",
            r#"HTTP 500: Authorization: Bearer "[REDACTED]"#,
        ),
        (
            r#"HTTP 500: Authorization: Basic "  leading_ws_unclosed_basic_333"#,
            "leading_ws_unclosed_basic_333",
            r#"HTTP 500: Authorization: Basic "[REDACTED]"#,
        ),
        (
            r#"HTTP 500: Authorization: Bearer \"  leading_ws_esc_unclosed_444"#,
            "leading_ws_esc_unclosed_444",
            r#"HTTP 500: Authorization: Bearer \"[REDACTED]"#,
        ),
        (
            r#"HTTP 500: Authorization: Basic \"  leading_ws_esc_unclosed_basic_555"#,
            "leading_ws_esc_unclosed_basic_555",
            r#"HTTP 500: Authorization: Basic \"[REDACTED]"#,
        ),
        (
            r#"HTTP 500: Authorization: "  leading_ws_raw_unclosed_666"#,
            "leading_ws_raw_unclosed_666",
            r#"HTTP 500: Authorization: "[REDACTED]"#,
        ),
        (
            r#"HTTP 500: Authorization: \"  leading_ws_raw_esc_unclosed_777"#,
            "leading_ws_raw_esc_unclosed_777",
            r#"HTTP 500: Authorization: \"[REDACTED]"#,
        ),
        (
            r#"HTTP 500: Authorization: "  Bearer leading_ws_scheme_888"#,
            "leading_ws_scheme_888",
            r#"HTTP 500: Authorization: "Bearer [REDACTED]"#,
        ),
        (
            r#"HTTP 500: Authorization: \"  Bearer leading_ws_esc_scheme_999"#,
            "leading_ws_esc_scheme_999",
            r#"HTTP 500: Authorization: \"Bearer [REDACTED]"#,
        ),
        (
            r#"HTTP 500: Authorization: Bearer "  中文🚀leading_ws_utf8_222"#,
            "leading_ws_utf8_222",
            r#"HTTP 500: Authorization: Bearer "[REDACTED]"#,
        ),
    ];
    for (raw, secret, expected) in ws_auth_cases {
        let out = sanitize_error(raw, 1000);
        assert!(
            !out.sanitized.contains(secret),
            "Leaked '{secret}' in: {}",
            out.sanitized
        );
        assert_eq!(out.sanitized, expected, "Mismatch for: {raw}");
    }

    // C5-F3: Unclosed quoted/escaped-quoted KV values starting with ';', ',', or '&' + UTF-8
    let kv_delim_cases = [
        (
            r#"config password=";unclosed_semi_777"#,
            "unclosed_semi_777",
            r#"config password="[REDACTED]"#,
        ),
        (
            r#"config secret=",unclosed_comma_888"#,
            "unclosed_comma_888",
            r#"config secret="[REDACTED]"#,
        ),
        (
            r#"config token="&unclosed_amp_999"#,
            "unclosed_amp_999",
            r#"config token="[REDACTED]"#,
        ),
        (
            r#"config password=\";unclosed_esc_semi_000"#,
            "unclosed_esc_semi_000",
            r#"config password=\"[REDACTED]"#,
        ),
        (
            r#"config password=";中文🔥unclosed_utf8_111"#,
            "unclosed_utf8_111",
            r#"config password="[REDACTED]"#,
        ),
    ];
    for (raw, secret, expected) in kv_delim_cases {
        let out = sanitize_error(raw, 1000);
        assert!(
            !out.sanitized.contains(secret),
            "Leaked '{secret}' in: {}",
            out.sanitized
        );
        assert_eq!(out.sanitized, expected, "Mismatch for: {raw}");
    }
}

#[test]
fn test_m2_iter4_multi_at_url_authority_community_sibling_embeds_and_billing_seats() {
    let srv = LoopbackServer::start(|req| {
        let path_only = req.path.split('?').next().unwrap_or(&req.path);
        match (req.method.as_str(), path_only) {
            ("GET", "/api/v1/iv/fetch") => MockResp::json(200, json!({ "title": "Instant Article" })),
            ("POST", "/api/v1/billing/extra-usage") => {
                let parsed: Value = serde_json::from_str(&req.body).unwrap_or(json!({}));
                MockResp::json(200, parsed)
            }
            ("POST", "/api/v1/billing/budgets") => {
                let parsed: Value = serde_json::from_str(&req.body).unwrap_or(json!({}));
                MockResp::json(200, parsed)
            }
            ("GET", "/api/v1/community/feed") => MockResp::json(
                200,
                json!({
                    "feed": [
                        {
                            "post": {
                                "uri": "at://did:plc:sib1/app.bsky.feed.post/1",
                                "text": "Sibling embed on record#view",
                                "embed": {
                                    "$type": "app.bsky.embed.record#view",
                                    "record": { "uri": "at://ok_q", "value": { "text": "legit" } },
                                    "embed": {
                                        "$type": "app.bsky.embed.record#view",
                                        "record": {
                                            "uri": "at://sibling_takedown",
                                            "labels": ["!takedown"],
                                            "text": "SMUGGLED_SIBLING_IN_RECORD_VIEW",
                                            "record": {
                                                "uri": "at://sib2",
                                                "record": { "uri": "at://sib3", "text": "SECRET_SIBLING_L3" }
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        {
                            "post": {
                                "uri": "at://did:plc:sib2/app.bsky.feed.post/2",
                                "text": "Sibling embed on recordWithMedia#view",
                                "embed": {
                                    "$type": "app.bsky.embed.recordWithMedia#view",
                                    "media": {
                                        "$type": "app.bsky.embed.images#view",
                                        "images": [{ "thumb": "https://cdn.example/rwm.jpg", "alt": "valid_img" }]
                                    },
                                    "record": {
                                        "$type": "app.bsky.embed.record#view",
                                        "record": { "uri": "at://ok_rwm_q", "value": { "text": "legit_rwm" } },
                                        "embed": {
                                            "$type": "app.bsky.embed.record#view",
                                            "record": {
                                                "uri": "at://wrapper_hide",
                                                "labels": ["!hide"],
                                                "record": {
                                                    "uri": "at://w2",
                                                    "record": { "uri": "at://w3", "text": "SECRET_WRAPPER_SIBLING_L3" }
                                                }
                                            }
                                        }
                                    },
                                    "embed": {
                                        "$type": "app.bsky.embed.record#view",
                                        "record": {
                                            "uri": "at://rwm_sibling_suspend",
                                            "labels": ["!suspend"],
                                            "record": {
                                                "uri": "at://rs2",
                                                "record": { "uri": "at://rs3", "text": "SECRET_RWM_SIBLING_L3" }
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        {
                            "post": {
                                "uri": "at://did:plc:clean/app.bsky.feed.post/3",
                                "text": "Legitimate recordWithMedia#view",
                                "embed": {
                                    "$type": "app.bsky.embed.recordWithMedia#view",
                                    "media": {
                                        "$type": "app.bsky.embed.images#view",
                                        "images": [{ "thumb": "https://cdn.example/clean.jpg", "alt": "clean_img" }]
                                    },
                                    "record": {
                                        "$type": "app.bsky.embed.record#view",
                                        "record": {
                                            "$type": "app.bsky.embed.record#viewRecord",
                                            "uri": "at://clean_quote",
                                            "value": { "text": "Clean quoted text" }
                                        }
                                    }
                                }
                            }
                        }
                    ]
                }),
            ),
            _ => MockResp::json(200, json!({ "ok": true })),
        }
    });

    let dir = TempDirGuard::new("iter4_url_comm_bill");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("tok_iter4"));

    // C6-F1: Multi-'@' authority URLs MUST fail closed with INVALID_URL and 0 HTTP hits
    for bad_url in [
        "http://user@a@b/path",
        "http://user:p@ss@example.com/path",
        "http://@@example.com/path",
        "http://user@a@[::1]:8080/p",
    ] {
        let err = dispatch_err(
            &host,
            "telegram.server.fetchInstantView",
            json!({ "url": bad_url }),
        );
        assert!(
            err.contains("INVALID_URL"),
            "Expected INVALID_URL for '{bad_url}', got: {err}"
        );
    }

    // Billing defensive hardening: seats: u64::MAX MUST fail closed with INVALID_SEAT_COUNT (0 HTTP hits)
    for rpc in ["billing.checkoutSubscription", "billing.payWithCredit"] {
        let params = if rpc == "billing.checkoutSubscription" {
            json!({ "planId": "go_team", "rail": "stripe", "seats": u64::MAX })
        } else {
            json!({ "planId": "go_team", "seats": u64::MAX })
        };
        let err = dispatch_err(&host, rpc, params);
        assert!(
            err.contains("INVALID_SEAT_COUNT"),
            "Expected INVALID_SEAT_COUNT for {rpc}, got: {err}"
        );
    }
    assert!(dispatch_err(
        &host,
        "billing.updateExtraUsage",
        json!({ "enabled": true, "monthlyCapUsdMicros": u64::MAX })
    )
    .contains("INVALID_AMOUNT"));
    assert!(dispatch_err(
        &host,
        "billing.upsertBudget",
        json!({ "monthlyLimitUsdMicros": -5 })
    )
    .contains("INVALID_AMOUNT"));
    assert_eq!(srv.hits(), 0, "All invalid URL/billing vectors MUST make 0 HTTP hits!");

    // Valid URLs & valid *UsdMicros aliases succeed
    for good_url in [
        "http://user:pass@example.com:8080/p",
        "http://[::1]:8080/p",
    ] {
        assert_eq!(
            dispatch_ok(&host, "telegram.server.fetchInstantView", json!({ "url": good_url }))["title"],
            "Instant Article"
        );
    }
    let eu = dispatch_ok(
        &host,
        "billing.updateExtraUsage",
        json!({ "enabled": true, "monthlyCapUsdMicros": 2_500_000 }),
    );
    assert_eq!(eu["monthly_cap_micros"], 2_500_000);
    let bg = dispatch_ok(
        &host,
        "billing.upsertBudget",
        json!({ "monthlyLimitUsdMicros": 5_000_000 }),
    );
    assert_eq!(bg["monthly_limit_micros"], 5_000_000);

    // C6-F2: Sibling embed/embeds on record#view & recordWithMedia#view enforce Ozone + depth-2
    let feed = dispatch_ok(
        &host,
        "community.getFeed",
        json!({
            "viewerLabelPrefs": {
                "!takedown": "show",
                "!suspend": "show",
                "!hide": "show"
            }
        }),
    );
    let arr = feed["feed"].as_array().unwrap();

    // Post 0: record#view with sibling embed
    let p0 = &arr[0]["post"];
    let p0_str = p0.to_string();
    assert_eq!(p0["embedTruncated"], true);
    assert_eq!(p0["embedDepthCapped"], true);
    assert_eq!(p0["embed"]["record"]["value"]["text"], "legit");
    assert!(!p0_str.contains("SECRET_SIBLING_L3"), "Leaked depth-3 sibling: {p0_str}");
    let p0_sib_hider = &p0["embed"]["embed"]["record"]["contentHider"];
    assert_eq!(p0_sib_hider["noOverride"], true, "Missing Ozone on record#view sibling: {p0_str}");
    assert_eq!(p0_sib_hider["hidden"], true);
    assert_eq!(p0_sib_hider["revealed"], false);

    // Post 1: recordWithMedia#view with BOTH sibling embed AND wrapper sibling embed
    let p1 = &arr[1]["post"];
    let p1_str = p1.to_string();
    assert_eq!(p1["embedTruncated"], true);
    assert_eq!(p1["embedDepthCapped"], true);
    assert_eq!(p1["embed"]["media"]["images"][0]["alt"], "valid_img");
    assert!(!p1_str.contains("SECRET_RWM_SIBLING_L3"), "Leaked RWM sibling L3: {p1_str}");
    assert!(!p1_str.contains("SECRET_WRAPPER_SIBLING_L3"), "Leaked wrapper sibling L3: {p1_str}");
    let p1_sib_hider = &p1["embed"]["embed"]["record"]["contentHider"];
    assert_eq!(p1_sib_hider["noOverride"], true, "Missing Ozone on RWM sibling: {p1_str}");
    assert_eq!(p1_sib_hider["hidden"], true);
    assert_eq!(p1_sib_hider["revealed"], false);
    let p1_wrap_hider = &p1["embed"]["record"]["embed"]["record"]["contentHider"];
    assert_eq!(p1_wrap_hider["noOverride"], true, "Missing Ozone on wrapper sibling: {p1_str}");
    assert_eq!(p1_wrap_hider["hidden"], true);
    assert_eq!(p1_wrap_hider["revealed"], false);

    // Post 2: Clean legitimate recordWithMedia#view remains 100% unaffected
    let p2 = &arr[2]["post"];
    assert!(p2.get("embedTruncated").is_none(), "Clean RWM falsely truncated: {p2}");
    assert_eq!(p2["embed"]["media"]["images"][0]["alt"], "clean_img");
    assert_eq!(p2["embed"]["record"]["record"]["value"]["text"], "Clean quoted text");
}

// ============================================================================
// 17. Iteration 5 Surgical Regression Suite (C7-F1 Idempotence + C7-F2 CJK)
// ============================================================================

#[test]
fn test_m2_iter5_jni_dispatch_json_idempotence_and_bilingual_cjk_redaction() {
    // 1. Direct sanitize_error strict idempotence: f(f(x)) == f(x), pass2.redaction_count == 0
    let unquoted_cases = [
        (
            "HTTP 500: Authorization: Basic dXNlcjpwYXNz",
            "dXNlcjpwYXNz",
            "HTTP 500: Authorization: Basic [REDACTED]",
            false,
        ),
        (
            "HTTP 500: Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.secret_tok",
            "secret_tok",
            "HTTP 500: Authorization: Bearer [REDACTED]",
            false,
        ),
        (
            "HTTP 500: Bearer tok_bare_123",
            "tok_bare_123",
            "HTTP 500: Bearer [REDACTED]",
            false,
        ),
        (
            "HTTP 500: X-Api-Key: secret_xapi_456",
            "secret_xapi_456",
            "HTTP 500: X-Api-Key: [REDACTED]",
            false,
        ),
        (
            "HTTP 500: Cookie: session=secret_cookie_789",
            "secret_cookie_789",
            "HTTP 500: Cookie: [REDACTED]",
            false,
        ),
        (
            "https://api.example.com/v1?token=secret_q_111&ok=1",
            "secret_q_111",
            "https://api.example.com/v1?token=[REDACTED]&ok=1",
            false,
        ),
        (
            "config password=secret_kv_222 next=1",
            "secret_kv_222",
            "config password=[REDACTED] next=1",
            false,
        ),
        (
            "[Authorization: Basic bracketed_secret_333]",
            "bracketed_secret_333",
            "[Authorization: Basic [REDACTED]]",
            true,
        ),
        (
            "[X-Api-Key: bracketed_xapi_333]",
            "bracketed_xapi_333",
            "[X-Api-Key: [REDACTED]]",
            true,
        ),
        (
            "[password=bracketed_pw_333]",
            "bracketed_pw_333",
            "[password=[REDACTED]]",
            true,
        ),
    ];

    for (raw, secret, expected, has_outer_bracket) in unquoted_cases {
        let p1 = sanitize_error(raw, DEFAULT_MAX_ERROR_CHARS);
        assert!(
            !p1.sanitized.contains(secret),
            "Pass 1 leaked '{secret}' for '{raw}': {}",
            p1.sanitized
        );
        assert_eq!(p1.sanitized, expected, "Pass 1 mismatch for: {raw}");
        if !has_outer_bracket {
            assert!(
                !p1.sanitized.contains("[REDACTED]]"),
                "Pass 1 corrupted placeholder: {}",
                p1.sanitized
            );
        } else {
            assert!(
                !p1.sanitized.contains("[REDACTED]]]"),
                "Pass 1 triple-bracketed placeholder: {}",
                p1.sanitized
            );
        }

        let p2 = sanitize_error(&p1.sanitized, DEFAULT_MAX_ERROR_CHARS);
        assert_eq!(
            p2.sanitized, p1.sanitized,
            "Non-idempotent sanitize_error for '{raw}': pass1='{}' pass2='{}'",
            p1.sanitized, p2.sanitized
        );
        assert_eq!(
            p2.redaction_count, 0,
            "Pass 2 unexpectedly incremented redaction_count for '{raw}': pass2={p2:?}"
        );
    }

    // Strict idempotence across quoted, escaped, unclosed, JSON, PEM, userinfo, and known token prefixes
    let multi_format_cases = [
        r#"config password="quoted_pw_1" api_key='quoted_key_2'"#,
        r#"HTTP 500: Authorization: "Bearer unclosed_ws_1"#,
        r#"HTTP 500: Authorization: \"  Bearer unclosed_esc_1"#,
        r#"HTTP 500: {"apiKey":"json_secret_1","password":"json_pw_2"}"#,
        r#"HTTP 500: body="{\"apiKey\":\"escaped_json_1\"}""#,
        "key=-----BEGIN RSA PRIVATE KEY-----\nMIIEowIBAAKCAQEA\n-----END RSA PRIVATE KEY-----",
        "proxy https://alice:s3cr3t@proxy.internal:8080/v1 failed",
        "leaked fb_sk_live1234567890 token",
    ];
    for raw in multi_format_cases {
        let p1 = sanitize_error(raw, DEFAULT_MAX_ERROR_CHARS);
        assert!(
            !p1.sanitized.contains("[REDACTED]]"),
            "Pass 1 produced [REDACTED]] for '{raw}': {}",
            p1.sanitized
        );
        let p2 = sanitize_error(&p1.sanitized, DEFAULT_MAX_ERROR_CHARS);
        assert_eq!(p2.sanitized, p1.sanitized, "Non-idempotent for: {raw}");
        assert_eq!(
            p2.redaction_count, 0,
            "Pass 2 redaction_count != 0 for: {raw}"
        );
    }

    // Hostile secret starting with literal "[REDACTED]" prefix MUST still be fully redacted
    let hostile_cases = [
        (
            "config token=[REDACTED]REAL_SECRET_999&ok=1",
            "REAL_SECRET_999",
            "config token=[REDACTED]&ok=1",
        ),
        (
            "HTTP 500: Authorization: Basic [REDACTED]REAL_BASIC_888",
            "REAL_BASIC_888",
            "HTTP 500: Authorization: Basic [REDACTED]",
        ),
        (
            "HTTP 500: X-Api-Key: [REDACTED]REAL_XAPI_777 next=1",
            "REAL_XAPI_777",
            "HTTP 500: X-Api-Key: [REDACTED] next=1",
        ),
    ];
    for (raw, secret, expected) in hostile_cases {
        let p1 = sanitize_error(raw, DEFAULT_MAX_ERROR_CHARS);
        assert!(!p1.sanitized.contains(secret), "Hostile secret leaked: {}", p1.sanitized);
        assert_eq!(p1.sanitized, expected, "Hostile prefix mismatch for: {raw}");
        let p2 = sanitize_error(&p1.sanitized, DEFAULT_MAX_ERROR_CHARS);
        assert_eq!(p2.sanitized, p1.sanitized);
        assert_eq!(p2.redaction_count, 0);
    }

    // 2. Bilingual Chinese / Non-ASCII UTF-8 fullwidth punctuation cases (C7-F2)
    let cjk_cases = [
        (
            "请求失败：Authorization: Basic dXNlcjpwYXNz",
            "dXNlcjpwYXNz",
            "请求失败：Authorization: Basic [REDACTED]",
        ),
        (
            "请求失败：X-Api-Key: LEAK_ZH_XAPI_111",
            "LEAK_ZH_XAPI_111",
            "请求失败：X-Api-Key: [REDACTED]",
        ),
        (
            "认证失败：Bearer LEAK_ZH_BEARER_222",
            "LEAK_ZH_BEARER_222",
            "认证失败：Bearer [REDACTED]",
        ),
        (
            "配置错误：password=LEAK_ZH_PASS_333",
            "LEAK_ZH_PASS_333",
            "配置错误：password=[REDACTED]",
        ),
        (
            "参数错误，api_key=LEAK_ZH_APIKEY_444",
            "LEAK_ZH_APIKEY_444",
            "参数错误，api_key=[REDACTED]",
        ),
        (
            "代理错误（token=LEAK_ZH_TOKEN_555）",
            "LEAK_ZH_TOKEN_555",
            "代理错误（token=[REDACTED]）",
        ),
        (
            r#"中文错误：Authorization: Basic \"  👨‍👩‍👧‍👦LEAK_ZH_ZWJ_666"#,
            "LEAK_ZH_ZWJ_666",
            r#"中文错误：Authorization: Basic \"[REDACTED]"#,
        ),
        (
            "配置错误：password=中文密码，请重试",
            "中文密码",
            "配置错误：password=[REDACTED]，请重试",
        ),
        (
            "代理错误（Authorization: Basic LEAK_ZH_PAREN_777）",
            "LEAK_ZH_PAREN_777",
            "代理错误（Authorization: Basic [REDACTED]）",
        ),
        (
            "错误【X-Api-Key: LEAK_ZH_BRACKET_888】",
            "LEAK_ZH_BRACKET_888",
            "错误【X-Api-Key: [REDACTED]】",
        ),
    ];
    for (raw, secret, expected) in cjk_cases {
        let p1 = sanitize_error(raw, DEFAULT_MAX_ERROR_CHARS);
        assert!(
            !p1.sanitized.contains(secret),
            "CJK case leaked '{secret}': {}",
            p1.sanitized
        );
        assert!(
            !p1.sanitized.contains("[REDACTED]]"),
            "CJK case produced [REDACTED]]: {}",
            p1.sanitized
        );
        assert_eq!(p1.sanitized, expected, "CJK case mismatch for: {raw}");
        let p2 = sanitize_error(&p1.sanitized, DEFAULT_MAX_ERROR_CHARS);
        assert_eq!(p2.sanitized, p1.sanitized, "CJK case non-idempotent: {raw}");
        assert_eq!(p2.redaction_count, 0, "CJK pass 2 redaction_count != 0: {raw}");
    }

    // Outer double-quote closed immediately before Chinese comma MUST stay verbatim
    let zh_outer_verbatim = r#"错误信息："Missing header Authorization:"，请重试"#;
    let r_zh_verbatim = sanitize_error(zh_outer_verbatim, DEFAULT_MAX_ERROR_CHARS);
    assert_eq!(r_zh_verbatim.sanitized, zh_outer_verbatim);
    assert_eq!(r_zh_verbatim.redaction_count, 0);

    // 3. End-to-End real JNI wire (`host.dispatch_json`) tests:
    //    (a) feature.execute HTTP 500 with ASCII Authorization: Basic secret
    //    (b) feature.execute HTTP 500 with bilingual Chinese fullwidth colon secret
    //    (c) telegram.server.downloadMediaCached HTTP 500 with X-Api-Key + ?token=
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path.as_str()) {
        ("POST", "/en/v1/chat/completions") => MockResp {
            status: 500,
            content_type: "application/json".into(),
            extra_headers: vec![],
            body: br#"{"error":"Authorization: Basic LEAK_EVENT_BASIC_777"}"#.to_vec(),
            delay_ms: 0,
        },
        ("POST", "/zh/v1/chat/completions") => MockResp {
            status: 500,
            content_type: "application/json".into(),
            extra_headers: vec![],
            body: r#"{"error":"请求失败：Authorization: Basic LEAK_ZH_E2E_999"}"#
                .as_bytes()
                .to_vec(),
            delay_ms: 0,
        },
        ("GET", "/api/v1/media/stream/dl_err_500") => MockResp {
            status: 500,
            content_type: "text/plain".into(),
            extra_headers: vec![],
            body: b"upstream failed: X-Api-Key: LEAK_DL_500 and ?token=LEAK_Q_500".to_vec(),
            delay_ms: 0,
        },
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("iter5_jni_wire_idempotence_en");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("iter5_tok"));

    dispatch_ok(
        &host,
        "magpie.upsertProvider",
        json!({
            "id": "prov_iter5_en",
            "name": "prov_iter5_en",
            "protocol": "openai",
            "baseUrl": format!("{}/en/v1", srv.base_url()),
            "apiKey": "sk-test-iter5-en-123456",
            "defaultModel": "gpt-4o-mini",
            "enabled": true,
            "isDefault": true
        }),
    );

    // (a) feature.execute (EN HTTP 500) via real JNI wire host.dispatch_json
    let en_raw = host.dispatch_json(
        &json!({
            "method": "feature.execute",
            "params": {
                "command": {
                    "type": "chat.send",
                    "text": "hello",
                    "providerId": "prov_iter5_en",
                    "model": "gpt-4o-mini"
                }
            }
        })
        .to_string(),
    );
    let en_env: Value = serde_json::from_str(&en_raw).expect("valid JSON envelope");
    assert_eq!(en_env["ok"], false);
    let en_err = en_env["error"].as_str().unwrap();
    assert!(!en_err.contains("LEAK_EVENT_BASIC_777"), "Leaked: {en_err}");
    assert!(!en_err.contains("[REDACTED]]"), "Corrupted [REDACTED]]: {en_err}");
    assert!(
        en_err.contains(r#"{"error":"Authorization: Basic [REDACTED]"}"#),
        "Unexpected wire error: {en_err}"
    );

    let mut found_en_failed = false;
    for _ in 0..16 {
        let ev_raw = host.dispatch_json(r#"{"method":"feature.receive","params":{}}"#);
        let ev_env: Value = serde_json::from_str(&ev_raw).expect("valid event JSON");
        assert_eq!(ev_env["ok"], true);
        let ev = &ev_env["result"];
        let ty = ev["type"].as_str().unwrap_or("");
        if ty.is_empty() {
            break;
        }
        if ty == "operation.failed" {
            found_en_failed = true;
            let err_field = ev["error"].as_str().unwrap_or("");
            assert!(!err_field.contains("LEAK_EVENT_BASIC_777"), "Event leaked: {err_field}");
            assert!(!err_field.contains("[REDACTED]]"), "Event corrupted [REDACTED]]: {err_field}");
            assert!(
                err_field.contains(r#"{"error":"Authorization: Basic [REDACTED]"}"#),
                "Unexpected operation.failed error: {err_field}"
            );
        }
    }
    assert!(found_en_failed, "Expected operation.failed event for EN 500");

    // (b) feature.execute (ZH HTTP 500) via real JNI wire host.dispatch_json on an isolated host
    let zh_dir = TempDirGuard::new("iter5_jni_wire_idempotence_zh");
    let zh_host = zh_dir.prod_host();
    dispatch_ok(
        &zh_host,
        "magpie.upsertProvider",
        json!({
            "id": "prov_iter5_zh",
            "name": "prov_iter5_zh",
            "protocol": "openai",
            "baseUrl": format!("{}/zh/v1", srv.base_url()),
            "apiKey": "sk-test-iter5-zh-654321",
            "defaultModel": "gpt-4o-mini",
            "enabled": true,
            "isDefault": true
        }),
    );

    let zh_raw = zh_host.dispatch_json(
        &json!({
            "method": "feature.execute",
            "params": {
                "command": {
                    "type": "chat.send",
                    "text": "你好",
                    "providerId": "prov_iter5_zh",
                    "model": "gpt-4o-mini"
                }
            }
        })
        .to_string(),
    );
    let zh_env: Value = serde_json::from_str(&zh_raw).expect("valid JSON envelope");
    assert_eq!(zh_env["ok"], false);
    let zh_err = zh_env["error"].as_str().unwrap();
    assert!(!zh_err.contains("LEAK_ZH_E2E_999"), "ZH E2E leaked: {zh_err}");
    assert!(!zh_err.contains("[REDACTED]]"), "ZH E2E corrupted [REDACTED]]: {zh_err}");
    assert!(
        zh_err.contains(r#"{"error":"请求失败：Authorization: Basic [REDACTED]"}"#),
        "Unexpected ZH wire error: {zh_err}"
    );

    let mut found_zh_failed = false;
    for _ in 0..16 {
        let ev_raw = zh_host.dispatch_json(r#"{"method":"feature.receive","params":{}}"#);
        let ev_env: Value = serde_json::from_str(&ev_raw).expect("valid event JSON");
        assert_eq!(ev_env["ok"], true);
        let ev = &ev_env["result"];
        let ty = ev["type"].as_str().unwrap_or("");
        if ty.is_empty() {
            break;
        }
        if ty == "operation.failed" {
            found_zh_failed = true;
            let err_field = ev["error"].as_str().unwrap_or("");
            assert!(!err_field.contains("LEAK_ZH_E2E_999"), "ZH event leaked: {err_field}");
            assert!(!err_field.contains("[REDACTED]]"), "ZH event corrupted: {err_field}");
            assert!(
                err_field.contains(r#"{"error":"请求失败：Authorization: Basic [REDACTED]"}"#),
                "Unexpected ZH operation.failed error: {err_field}"
            );
        }
    }
    assert!(found_zh_failed, "Expected operation.failed event for ZH 500");

    // (c) telegram.server.downloadMediaCached HTTP 500 via real JNI wire host.dispatch_json
    let dl_raw = host.dispatch_json(
        &json!({
            "method": "telegram.server.downloadMediaCached",
            "params": { "mediaId": "dl_err_500" }
        })
        .to_string(),
    );
    let dl_env: Value = serde_json::from_str(&dl_raw).expect("valid download JSON envelope");
    assert_eq!(dl_env["ok"], false);
    let dl_err = dl_env["error"].as_str().unwrap();
    assert!(!dl_err.contains("LEAK_DL_500"), "downloadMediaCached leaked X-Api-Key: {dl_err}");
    assert!(!dl_err.contains("LEAK_Q_500"), "downloadMediaCached leaked ?token=: {dl_err}");
    assert!(!dl_err.contains("[REDACTED]]"), "downloadMediaCached corrupted [REDACTED]]: {dl_err}");
    assert!(
        dl_err.contains("X-Api-Key: [REDACTED] and ?token=[REDACTED]"),
        "Unexpected downloadMediaCached wire error: {dl_err}"
    );
}

// ============================================================================
// 18. Iteration 6 Regression Suite (R10-F1 / C9-F1 Embedded Placeholders)
// ============================================================================

#[test]
fn test_m2_iter6_multistage_embedded_placeholder_cookies_url_kv_and_repeated_spoof() {
    // Vectors 1-10 + 12: Multi-stage Cookie/Set-Cookie/X-Auth-*, URL-in-KV, repeated
    // hostile placeholder spoofing across all 3 unquoted scanners, and redact_url_userinfo.
    // Tuple: (raw_input, leaked_substrings, expected_pass1, has_outer_closing_bracket)
    let cases: &[(&str, &[&str], &str, bool)] = &[
        // 1. Standard HTTP Cookie with sensitive key + trailing session
        (
            "HTTP 500: Cookie: token=SECRET_1; session=SECRET_2",
            &["SECRET_1", "SECRET_2"],
            "HTTP 500: Cookie: [REDACTED]",
            false,
        ),
        // 2. Cookie with access_token + trailing sid
        (
            "HTTP 500: Cookie: access_token=LEAK_CK_222; sid=LEAK_SID_333",
            &["LEAK_CK_222", "LEAK_SID_333"],
            "HTTP 500: Cookie: [REDACTED]",
            false,
        ),
        // 3. Set-Cookie with session_token + attributes
        (
            "HTTP 500: Set-Cookie: session_token=LEAK_SC_111; Path=/; HttpOnly; Secure",
            &["LEAK_SC_111", "HttpOnly"],
            "HTTP 500: Set-Cookie: [REDACTED]",
            false,
        ),
        // 4. Cookie with non-sensitive prefix, sensitive middle, trailing session_id
        (
            "HTTP 500: Cookie: theme=dark; auth_token=LEAK_CK_444; session_id=LEAK_SID_555",
            &["LEAK_CK_444", "LEAK_SID_555"],
            "HTTP 500: Cookie: [REDACTED]",
            false,
        ),
        // 5. X-Auth-Session multi-token header
        (
            "HTTP 500: X-Auth-Session: token=LEAK_XA_666; raw_cookie=LEAK_XA_777",
            &["LEAK_XA_666", "LEAK_XA_777"],
            "HTTP 500: X-Auth-Session: [REDACTED]",
            false,
        ),
        // 6. Outer bracketed Cookie preserves closing ']' and stays Pass-2 idempotent
        (
            "[Cookie: access_token=LEAK_BR_1; sid=LEAK_BR_2]",
            &["LEAK_BR_1", "LEAK_BR_2"],
            "[Cookie: [REDACTED]]",
            true,
        ),
        // 7. JSON-wrapped Set-Cookie header
        (
            r#"{"error":"Set-Cookie: session_token=LEAK_JSON_SC_1; Path=/; HttpOnly"}"#,
            &["LEAK_JSON_SC_1", "HttpOnly"],
            r#"{"error":"Set-Cookie: [REDACTED]"}"#,
            false,
        ),
        // 8. URL-with-userinfo nested inside ?auth= query param (Stage 2 -> Stage 3)
        (
            "https://api.example.com/cb?auth=https://u:p@proxy.internal/LEAK_URL_KV",
            &["u:p", "LEAK_URL_KV", "proxy.internal"],
            "https://api.example.com/cb?auth=[REDACTED]",
            false,
        ),
        // 9. URL-with-userinfo nested inside ?token= query param with trailing &ok=1
        (
            "https://api.example.com/proxy?token=https://alice:pass123@internal.host/secret_suffix&ok=1",
            &["alice", "pass123", "secret_suffix"],
            "https://api.example.com/proxy?token=[REDACTED]&ok=1",
            false,
        ),
        // 10a. Repeated hostile placeholder spoofing in unquoted KV
        (
            "config token=[REDACTED][REDACTED]REAL_SECRET_999&ok=1",
            &["REAL_SECRET_999"],
            "config token=[REDACTED]&ok=1",
            false,
        ),
        // 10b. Repeated hostile placeholder spoofing in Authorization: Basic
        (
            "HTTP 500: Authorization: Basic [REDACTED][REDACTED]REAL_BASIC_888",
            &["REAL_BASIC_888"],
            "HTTP 500: Authorization: Basic [REDACTED]",
            false,
        ),
        // 10c. Repeated hostile placeholder spoofing in X-Api-Key
        (
            "HTTP 500: X-Api-Key: [REDACTED][REDACTED]REAL_XAPI_777 next=1",
            &["REAL_XAPI_777"],
            "HTTP 500: X-Api-Key: [REDACTED] next=1",
            false,
        ),
        // 10d. Repeated hostile placeholder spoofing in standalone Bearer & PEM placeholder
        (
            "HTTP 500: Bearer [REDACTED_PEM_KEY][REDACTED]REAL_BEARER_666 next=1",
            &["REAL_BEARER_666"],
            "HTTP 500: Bearer [REDACTED] next=1",
            false,
        ),
        // 12a. redact_url_userinfo hostile [REDACTED]:REAL_PASS@host
        (
            "https://[REDACTED]:REAL_PASS@proxy.internal/v1",
            &["REAL_PASS"],
            "https://[REDACTED]@proxy.internal/v1",
            false,
        ),
        // 12b. Outer bracketed URL preserves outer closing ']' and stays Pass-2 idempotent
        (
            "[https://alice:pass123@proxy.internal/v1]",
            &["alice", "pass123"],
            "[https://[REDACTED]@proxy.internal/v1]",
            false,
        ),
        // 12c. Outer bracketed URL with no path preserves closing ']'
        (
            "[https://alice:pass123@proxy.internal]",
            &["alice", "pass123"],
            "[https://[REDACTED]@proxy.internal]",
            false,
        ),
        // 12d. Multi-cookie with multiple sensitive keys + trailing sid
        (
            "HTTP 500: Cookie: a=1; token=LEAK_M1; b=2; api_key=LEAK_M2; sid=LEAK_M3",
            &["LEAK_M1", "LEAK_M2", "LEAK_M3"],
            "HTTP 500: Cookie: [REDACTED]",
            false,
        ),
        // 12e. Multi-cookie ending in sensitive csrf_token
        (
            "HTTP 500: Cookie: session_id=SID_1; csrf_token=CSRF_2",
            &["SID_1", "CSRF_2"],
            "HTTP 500: Cookie: [REDACTED]",
            false,
        ),
        // 12f. Bracketed multi-cookie ending in sensitive csrf_token
        (
            "[Cookie: session_id=SID_1; csrf_token=CSRF_2]",
            &["SID_1", "CSRF_2"],
            "[Cookie: [REDACTED]]",
            true,
        ),
        // 12g. CJK fullwidth-parenthesized multi-stage Cookie
        (
            "请求失败（Cookie: access_token=LEAK_CJK_1; sid=LEAK_CJK_2）",
            &["LEAK_CJK_1", "LEAK_CJK_2"],
            "请求失败（Cookie: [REDACTED]）",
            false,
        ),
    ];

    for &(raw, secrets, expected, has_outer_bracket) in cases {
        let p1 = sanitize_error(raw, DEFAULT_MAX_ERROR_CHARS);
        for secret in secrets {
            assert!(
                !p1.sanitized.contains(secret),
                "Pass 1 leaked '{secret}' for '{raw}': {}",
                p1.sanitized
            );
        }
        assert_eq!(p1.sanitized, expected, "Pass 1 mismatch for: {raw}");
        if !has_outer_bracket {
            assert!(
                !p1.sanitized.contains("[REDACTED]]"),
                "Pass 1 corrupted placeholder with [REDACTED]]: {}",
                p1.sanitized
            );
        } else {
            assert!(
                !p1.sanitized.contains("[REDACTED]]]"),
                "Pass 1 triple-bracketed placeholder: {}",
                p1.sanitized
            );
        }

        // Strict Pass-2 idempotence: f(f(x)) == f(x) AND redaction_count == 0
        let p2 = sanitize_error(&p1.sanitized, DEFAULT_MAX_ERROR_CHARS);
        assert_eq!(
            p2.sanitized, p1.sanitized,
            "Pass 2 non-idempotent for '{raw}': pass1='{}' pass2='{}'",
            p1.sanitized, p2.sanitized
        );
        assert_eq!(
            p2.redaction_count, 0,
            "Pass 2 redaction_count != 0 for '{raw}': pass2={p2:?}"
        );
    }

    // Vector 11: Real JNI wire (`host.dispatch_json`) `telegram.server.downloadMediaCached`
    // HTTP 500 returning `upstream rejected Cookie: access_token=LEAK_DL_CK_1; sid=LEAK_DL_SID_2`
    let srv = LoopbackServer::start(|req| match (req.method.as_str(), req.path.as_str()) {
        ("GET", "/api/v1/media/stream/dl_cookie_500") => MockResp {
            status: 500,
            content_type: "text/plain".into(),
            extra_headers: vec![],
            body: b"upstream rejected Cookie: access_token=LEAK_DL_CK_1; sid=LEAK_DL_SID_2"
                .to_vec(),
            delay_ms: 0,
        },
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("iter6_jni_wire_cookie_multistage");
    let host = dir.prod_host();
    configure_host_endpoint(&host, &srv.base_url(), Some("iter6_tok"));

    let dl_raw = host.dispatch_json(
        &json!({
            "method": "telegram.server.downloadMediaCached",
            "params": { "mediaId": "dl_cookie_500" }
        })
        .to_string(),
    );
    let dl_env: Value = serde_json::from_str(&dl_raw).expect("valid JSON envelope");
    assert_eq!(dl_env["ok"], false);
    let dl_err = dl_env["error"].as_str().unwrap();
    assert!(
        !dl_err.contains("LEAK_DL_CK_1"),
        "downloadMediaCached leaked access_token: {dl_err}"
    );
    assert!(
        !dl_err.contains("LEAK_DL_SID_2"),
        "downloadMediaCached leaked sid: {dl_err}"
    );
    assert!(
        !dl_err.contains("[REDACTED]]"),
        "downloadMediaCached corrupted [REDACTED]]: {dl_err}"
    );
    assert_eq!(
        dl_err, "HTTP 500: upstream rejected Cookie: [REDACTED]",
        "Exact wire error mismatch"
    );

    // Pass-2 idempotence via real wire `resilience.sanitizeError` RPC
    let p2_rpc_raw = host.dispatch_json(
        &json!({
            "method": "resilience.sanitizeError",
            "params": { "message": dl_err }
        })
        .to_string(),
    );
    let p2_rpc_env: Value = serde_json::from_str(&p2_rpc_raw).expect("valid sanitizeError JSON");
    assert_eq!(p2_rpc_env["ok"], true);
    assert_eq!(p2_rpc_env["result"]["sanitized"], dl_err);
    assert_eq!(p2_rpc_env["result"]["redactionCount"], 0);
}

