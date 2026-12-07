//! Integration tests for Fabushi Android v2.8.0 Rust Core deliverables:
//! - R1 (`BC-1`): Positive 63-bit integer `client_nonce` encoding across `sendMessage`, `createPoll`, `flushOutbox`
//! - R2 (`BC-2`): Canonical `MessageContent::Text` (`/content/data/text` String) extraction in `ingest_sync_item`
//! - R4 (`BC-5`): `GET /api/v1/bots/inline-query` + `sendChatCallback` default `message_id: 0`
//! - R5 (`RC-2`, `RC-6`): Shared pooled HTTP/1.1 Keep-Alive `ureq::Agent` reuse + per-connection `init_schema` fast path + batched transactions
//! - R6 (`RC-3`): Persistent `tg_server_messages` cache, `getCachedBootstrap`, `getCachedMessages`, `cacheMessages` (pruning to 200), delete/clear/leave cleanup, and synchronous logout/401 wipe isolation
//! - R8 (`RC-5`): `syncDifference` merging `new_messages` + `messages` and `other_updates` + `updates`, with write-through into `tg_server_messages`

use mahayana_app_host::MahayanaAndroidHost;
use serde_json::{json, Value};
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::Arc;
use std::thread;
use std::time::{Duration, Instant};

struct TempDirGuard(PathBuf);

impl TempDirGuard {
    fn new(tag: &str) -> Self {
        let p = std::env::temp_dir().join(format!(
            "fabushi_v280_{}_{}",
            tag,
            uuid::Uuid::new_v4().simple()
        ));
        Self(p)
    }

    fn host(&self) -> MahayanaAndroidHost {
        MahayanaAndroidHost::new(&self.0, false).expect("create prod host")
    }
}

impl Drop for TempDirGuard {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

#[derive(Debug, Clone)]
struct RecordedReq {
    method: String,
    path: String,
    body_json: Value,
}

fn read_one_http_request(stream: &mut TcpStream) -> Option<RecordedReq> {
    let mut buf = Vec::with_capacity(4096);
    let mut chunk = [0u8; 4096];
    let header_end;
    loop {
        let n = match stream.read(&mut chunk) {
            Ok(0) => return None,
            Ok(n) => n,
            Err(_) => return None,
        };
        buf.extend_from_slice(&chunk[..n]);
        if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
            header_end = pos + 4;
            break;
        }
    }

    let head = String::from_utf8_lossy(&buf[..header_end - 4]);
    let mut lines = head.lines();
    let first = lines.next().unwrap_or("");
    let mut parts = first.split_whitespace();
    let method = parts.next().unwrap_or("GET").to_string();
    let path = parts.next().unwrap_or("/").to_string();

    let mut content_len = 0usize;
    for line in lines {
        if let Some((k, v)) = line.split_once(':') {
            if k.trim().eq_ignore_ascii_case("content-length") {
                content_len = v.trim().parse().unwrap_or(0);
            }
        }
    }

    while buf.len() < header_end + content_len {
        let n = match stream.read(&mut chunk) {
            Ok(0) => break,
            Ok(n) => n,
            Err(_) => break,
        };
        buf.extend_from_slice(&chunk[..n]);
    }

    let end = (header_end + content_len).min(buf.len());
    let body_str = String::from_utf8_lossy(&buf[header_end..end]);
    let body_json = serde_json::from_str(&body_str).unwrap_or(Value::Null);
    Some(RecordedReq {
        method,
        path,
        body_json,
    })
}

struct KeepAliveMockServer {
    base_url: String,
    stop: Arc<AtomicBool>,
    accept_count: Arc<AtomicUsize>,
    request_count: Arc<AtomicUsize>,
    handle: Option<thread::JoinHandle<()>>,
}

impl KeepAliveMockServer {
    fn start<F>(keep_alive: bool, handler: F) -> Self
    where
        F: Fn(&RecordedReq) -> (u16, Value) + Send + Sync + 'static,
    {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind mock server");
        listener.set_nonblocking(true).expect("set nonblocking");
        let addr = listener.local_addr().unwrap();
        let base_url = format!("http://{addr}");
        let stop = Arc::new(AtomicBool::new(false));
        let stop_flag = Arc::clone(&stop);
        let accept_count = Arc::new(AtomicUsize::new(0));
        let accept_c = Arc::clone(&accept_count);
        let request_count = Arc::new(AtomicUsize::new(0));
        let req_c = Arc::clone(&request_count);
        let handler = Arc::new(handler);

        let handle = thread::spawn(move || {
            let mut workers: Vec<thread::JoinHandle<()>> = Vec::new();
            while !stop_flag.load(Ordering::Relaxed) {
                match listener.accept() {
                    Ok((mut stream, _)) => {
                        accept_c.fetch_add(1, Ordering::SeqCst);
                        let _ = stream.set_nonblocking(false);
                        let _ = stream.set_read_timeout(Some(Duration::from_millis(500)));
                        let stop_w = Arc::clone(&stop_flag);
                        let req_w = Arc::clone(&req_c);
                        let h_w = Arc::clone(&handler);
                        workers.push(thread::spawn(move || {
                            while !stop_w.load(Ordering::Relaxed) {
                                let Some(req) = read_one_http_request(&mut stream) else {
                                    break;
                                };
                                req_w.fetch_add(1, Ordering::SeqCst);
                                let (status, body) = h_w(&req);
                                let body_bytes = body.to_string().into_bytes();
                                let reason = match status {
                                    200 => "OK",
                                    400 => "Bad Request",
                                    401 => "Unauthorized",
                                    404 => "Not Found",
                                    405 => "Method Not Allowed",
                                    _ => "Error",
                                };
                                let conn_hdr = if keep_alive { "keep-alive" } else { "close" };
                                let head = format!(
                                    "HTTP/1.1 {status} {reason}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: {conn_hdr}\r\n\r\n",
                                    body_bytes.len()
                                );
                                if stream.write_all(head.as_bytes()).is_err()
                                    || stream.write_all(&body_bytes).is_err()
                                    || stream.flush().is_err()
                                {
                                    break;
                                }
                                if !keep_alive {
                                    break;
                                }
                            }
                        }));
                    }
                    Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                        thread::sleep(Duration::from_millis(5));
                    }
                    Err(_) => break,
                }
            }
            for w in workers {
                let _ = w.join();
            }
        });

        Self {
            base_url,
            stop,
            accept_count,
            request_count,
            handle: Some(handle),
        }
    }

    fn shutdown(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(h) = self.handle.take() {
            let _ = h.join();
        }
    }
}

impl Drop for KeepAliveMockServer {
    fn drop(&mut self) {
        self.shutdown();
    }
}

fn dispatch_ok(host: &MahayanaAndroidHost, method: &str, params: Value) -> Value {
    host.dispatch(method, &params)
        .unwrap_or_else(|e| panic!("{method} failed unexpectedly: {e}"))
}

fn login_to(host: &MahayanaAndroidHost, base_url: &str) {
    dispatch_ok(
        host,
        "telegram.server.login",
        json!({
            "endpoint": base_url,
            "username": "alice",
            "password": "secret"
        }),
    );
}

#[test]
fn test_v280_client_nonce_strict_positive_integer_encoding_and_idempotency() {
    let srv = KeepAliveMockServer::start(true, |req| match (req.method.as_str(), req.path.as_str()) {
        ("POST", "/api/v1/auth/login") => (
            200,
            json!({
                "user_id": 1001,
                "username": "alice",
                "first_name": "Alice",
                "session_id": "sess_nonce",
                "token": "tok_v280_nonce_1234567890"
            }),
        ),
        ("POST", "/api/v1/messages/send") => {
            if let Some(raw_nonce) = req.body_json.get("client_nonce").filter(|v| !v.is_null()) {
                if raw_nonce.as_i64().filter(|&n| n > 0).is_none() {
                    return (
                        400,
                        json!({
                            "error": "invalid_nonce",
                            "message": "client_nonce must be a positive integer"
                        }),
                    );
                }
            }
            (
                200,
                json!({
                    "message_id": 701,
                    "pts": 12,
                    "client_nonce": req.body_json.get("client_nonce"),
                    "status": "sent"
                }),
            )
        }
        ("POST", "/api/v1/chats/101/polls") => {
            let Some(nonce) = req
                .body_json
                .get("client_nonce")
                .and_then(Value::as_i64)
                .filter(|&n| n > 0)
            else {
                return (
                    400,
                    json!({
                        "error": "invalid_nonce",
                        "message": "client_nonce must be a positive integer"
                    }),
                );
            };
            (
                200,
                json!({ "poll_id": "p_nonce", "client_nonce": nonce, "ok": true }),
            )
        }
        _ => (200, json!({ "ok": true })),
    });

    let dir = TempDirGuard::new("client_nonce");
    let host = dir.host();
    login_to(&host, &srv.base_url);

    // 1. Numeric integer clientNonce
    let r1 = dispatch_ok(
        &host,
        "telegram.server.sendMessage",
        json!({ "chatId": 101, "text": "int nonce", "clientNonce": 1234567890123i64 }),
    );
    assert_eq!(r1["client_nonce"].as_i64(), Some(1234567890123i64));

    // 2. Decimal string clientNonce -> emitted as JSON Number
    let r2 = dispatch_ok(
        &host,
        "telegram.server.sendMessage",
        json!({ "chatId": 101, "text": "dec str nonce", "clientNonce": "9876543210123" }),
    );
    assert_eq!(r2["client_nonce"].as_i64(), Some(9876543210123i64));

    // 3. Non-numeric fallback string -> deterministic positive integer (retries match!)
    let r3a = dispatch_ok(
        &host,
        "telegram.server.sendMessage",
        json!({ "chatId": 101, "text": "legacy uuid", "clientNonce": "uuid-legacy-retry-key" }),
    );
    let r3b = dispatch_ok(
        &host,
        "telegram.server.sendMessage",
        json!({ "chatId": 101, "text": "legacy uuid", "clientNonce": "uuid-legacy-retry-key" }),
    );
    let hashed_a = r3a["client_nonce"].as_i64().expect("positive integer nonce");
    let hashed_b = r3b["client_nonce"].as_i64().expect("positive integer nonce");
    assert!(hashed_a > 0);
    assert_eq!(hashed_a, hashed_b);

    // 4. Zero / negative nonce -> omitted (never rejected with 400)
    let r4 = dispatch_ok(
        &host,
        "telegram.server.sendMessage",
        json!({ "chatId": 101, "text": "zero nonce", "clientNonce": "0" }),
    );
    assert!(r4["client_nonce"].is_null());

    // 5. createPoll with decimal string clientNonce -> emitted as positive integer
    let rp = dispatch_ok(
        &host,
        "telegram.server.createPoll",
        json!({
            "chatId": 101,
            "question": "Pick one",
            "options": ["A", "B"],
            "clientNonce": "555666777"
        }),
    );
    assert_eq!(rp["client_nonce"].as_i64(), Some(555666777));

    // 6. Outbox flush normalizes legacy string client_nonce to positive integer
    dispatch_ok(
        &host,
        "telegram.server.enqueueOutbox",
        json!({ "payload": { "chat_id": 101, "text": "queued", "client_nonce": "outbox-str-1" } }),
    );
    let flushed = dispatch_ok(&host, "telegram.server.flushOutbox", json!({}));
    assert_eq!(flushed["flushedCount"], 1);
}

#[test]
fn test_v280_query_bot_inline_get_and_send_chat_callback_defaults() {
    let srv = KeepAliveMockServer::start(true, |req| match (req.method.as_str(), req.path.as_str()) {
        ("POST", "/api/v1/auth/login") => (
            200,
            json!({
                "user_id": 1002,
                "username": "alice",
                "first_name": "Alice",
                "session_id": "sess_bot",
                "token": "tok_v280_bot_1234567890"
            }),
        ),
        ("POST", "/api/v1/bots/inline-query") => (
            405,
            json!({ "error": "method_not_allowed", "message": "Use GET /api/v1/bots/inline-query" }),
        ),
        ("GET", p) if p.starts_with("/api/v1/bots/inline-query?") => (
            200,
            json!({
                "results": [{ "id": "inline_1", "title": "Zen Lotus" }],
                "received_path": p
            }),
        ),
        ("POST", "/api/v1/chats/42/callback") => {
            let Some(mid) = req.body_json.get("message_id").and_then(Value::as_i64) else {
                return (
                    400,
                    json!({ "error": "missing_message_id", "message": "message_id i64 is required" }),
                );
            };
            (
                200,
                json!({
                    "ok": true,
                    "message_id": mid,
                    "callback_data": req.body_json["callback_data"]
                }),
            )
        }
        _ => (404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("bot_inline_cb");
    let host = dir.host();
    login_to(&host, &srv.base_url);

    // GET /api/v1/bots/inline-query with leading @ stripped and query params encoded
    let inline_res = dispatch_ok(
        &host,
        "telegram.server.queryBotInline",
        json!({
            "botUsername": "@gif_bot",
            "query": "zen lotus",
            "offset": "p2",
            "chatId": 42
        }),
    );
    let path = inline_res["received_path"].as_str().unwrap();
    assert!(path.contains("bot_username=gif_bot"), "got: {path}");
    assert!(path.contains("query=zen%20lotus"), "got: {path}");
    assert!(path.contains("offset=p2"), "got: {path}");
    assert!(path.contains("chat_id=42"), "got: {path}");

    // sendChatCallback without messageId MUST default message_id = 0
    let cb0 = dispatch_ok(
        &host,
        "telegram.server.sendChatCallback",
        json!({ "chatId": 42, "callbackData": "hermes:open_ai_providers" }),
    );
    assert_eq!(cb0["message_id"].as_i64(), Some(0));

    // sendChatCallback with explicit messageId preserves it
    let cb77 = dispatch_ok(
        &host,
        "telegram.server.sendChatCallback",
        json!({ "chatId": 42, "messageId": 77, "callbackData": "approve:1" }),
    );
    assert_eq!(cb77["message_id"].as_i64(), Some(77));
}

#[test]
fn test_v280_pooled_http_keepalive_and_schema_fast_path() {
    let srv = KeepAliveMockServer::start(true, |req| match (req.method.as_str(), req.path.as_str()) {
        ("POST", "/api/v1/auth/login") => (
            200,
            json!({
                "user_id": 1003,
                "username": "alice",
                "first_name": "Alice",
                "session_id": "sess_pool",
                "token": "tok_v280_pool_1234567890"
            }),
        ),
        ("GET", "/api/v1/auth/me") => (
            200,
            json!({ "user_id": 1003, "username": "alice", "first_name": "Alice" }),
        ),
        ("GET", "/api/v1/chats") => (200, json!({ "chats": [] })),
        _ => (200, json!({ "ok": true })),
    });

    let dir = TempDirGuard::new("pool_keepalive");
    let host = dir.host();
    login_to(&host, &srv.base_url);

    for _ in 0..6 {
        let _ = dispatch_ok(&host, "telegram.server.me", json!({}));
        let _ = dispatch_ok(&host, "telegram.server.listChats", json!({}));
    }

    let reqs = srv.request_count.load(Ordering::SeqCst);
    let accepts = srv.accept_count.load(Ordering::SeqCst);
    assert!(reqs >= 13, "expected >= 13 HTTP requests, got {reqs}");
    assert!(
        accepts < reqs,
        "expected HTTP/1.1 Keep-Alive connection reuse (accepts={accepts} < reqs={reqs})"
    );

    // Schema fast-path latency check: 100 repeated session RPCs should finish well under 250ms
    let t0 = Instant::now();
    for _ in 0..100 {
        let sess = dispatch_ok(&host, "telegram.server.session", json!({}));
        assert_eq!(sess["authenticated"], true);
    }
    let elapsed_ms = t0.elapsed().as_millis();
    assert!(
        elapsed_ms < 250,
        "100 local session RPCs with schema fast-path took {elapsed_ms}ms (expected <250ms)"
    );
}

#[test]
fn test_v280_sqlite_cache_first_bootstrap_messages_pruning_and_wipe_isolation() {
    let mut srv = KeepAliveMockServer::start(true, |req| match (req.method.as_str(), req.path.as_str()) {
        ("POST", "/api/v1/auth/login") => (
            200,
            json!({
                "user_id": 2001,
                "username": "lotus",
                "first_name": "Lotus",
                "session_id": "sess_cache",
                "token": "tok_v280_cache_1234567890"
            }),
        ),
        ("GET", "/api/v1/chats") => (
            200,
            json!({
                "chats": [
                    { "id": 101, "title": "Older Unpinned", "is_pinned": false, "last_message_date_ms": 1000 },
                    { "id": 102, "title": "Pinned Bot", "is_pinned": true, "last_message_date_ms": 500 },
                    { "id": 103, "title": "Newer Unpinned", "is_pinned": false, "last_message_date_ms": 5000 }
                ]
            }),
        ),
        ("GET", "/api/v1/folders") => (
            200,
            json!({ "folders": [{ "id": 1, "title": "Bots", "sort_order": 0 }] }),
        ),
        ("GET", "/api/v1/bots/my") => (
            200,
            json!({ "bots": [{ "bot_id": "b1", "username": "my_bot" }] }),
        ),
        ("GET", "/api/v1/fabushi-bots") => (
            200,
            json!({ "bots": [{ "agent_id": "fb1", "username": "fabushi_bot" }] }),
        ),
        ("GET", p) if p.starts_with("/api/v1/chats/102/messages") => (
            200,
            json!({
                "chat_id": 102,
                "has_more": false,
                "messages": [
                    { "id": 20, "chat_id": 102, "sender_id": 99, "text": "Second", "date_ms": 2000 },
                    { "id": 10, "chat_id": 102, "sender_id": 2001, "text": "First", "date_ms": 1000 }
                ]
            }),
        ),
        ("GET", "/api/v1/chats/102/pins") => (
            200,
            json!({ "chat_id": 102, "pins": [{ "message_id": 10, "text": "First" }] }),
        ),
        ("PUT", "/api/v1/chats/102/draft") => (
            200,
            json!({ "chat_id": 102, "draft": { "text": "unsent note", "reply_to_msg_id": 10 } }),
        ),
        ("DELETE", "/api/v1/chats/102/messages/10") => (200, json!({ "deleted": true })),
        ("POST", "/api/v1/chats/102/clear") => (200, json!({ "cleared": true })),
        _ => (200, json!({ "ok": true })),
    });

    let dir = TempDirGuard::new("cache_first");
    let host = dir.host();

    // 1. Unauthenticated getCachedBootstrap returns empty fail-closed snapshot
    let unauth = dispatch_ok(&host, "telegram.server.getCachedBootstrap", json!({}));
    assert_eq!(unauth["hasAuthToken"], false);
    assert!(unauth["session"].is_null());
    assert!(unauth["chats"].as_array().unwrap().is_empty());
    assert_eq!(unauth["cached"], true);

    // 2. Authenticate and populate caches via normal network RPCs
    login_to(&host, &srv.base_url);
    dispatch_ok(&host, "telegram.server.listChats", json!({}));
    dispatch_ok(&host, "telegram.server.listFolders", json!({}));
    dispatch_ok(&host, "telegram.server.listMyBots", json!({}));
    dispatch_ok(&host, "telegram.server.listFabushiBots", json!({}));
    dispatch_ok(&host, "telegram.server.getMessages", json!({ "chatId": 102, "limit": 50 }));
    dispatch_ok(&host, "telegram.server.listPinnedMessages", json!({ "chatId": 102 }));
    dispatch_ok(
        &host,
        "telegram.server.setDraft",
        json!({ "chatId": 102, "text": "unsent note", "replyToMsgId": 10 }),
    );

    // 3. Shut down mock server completely — cached RPCs MUST still succeed purely from SQLite!
    srv.shutdown();

    let boot = dispatch_ok(&host, "telegram.server.getCachedBootstrap", json!({ "maxChats": 200 }));
    assert_eq!(boot["hasAuthToken"], true);
    assert_eq!(boot["cached"], true);
    assert_eq!(boot["session"]["user_id"], 2001);
    assert_eq!(boot["session"]["username"], "lotus");
    assert_eq!(boot["session"]["first_name"], "Lotus");
    assert_eq!(boot["session"]["session_id"], "sess_cache");
    let cached_chat_ids: Vec<i64> = boot["chats"]
        .as_array()
        .unwrap()
        .iter()
        .map(|c| c["id"].as_i64().unwrap())
        .collect();
    assert_eq!(cached_chat_ids, vec![102, 103, 101]);
    assert_eq!(boot["folders"].as_array().unwrap().len(), 1);
    assert_eq!(boot["myBots"].as_array().unwrap().len(), 1);
    assert_eq!(boot["fabushiBots"].as_array().unwrap().len(), 1);

    // getCachedMessages accepts string chatId and orders oldest -> newest
    let cached_msgs = dispatch_ok(
        &host,
        "telegram.server.getCachedMessages",
        json!({ "chatId": "102", "limit": 50 }),
    );
    assert_eq!(cached_msgs["chat_id"], 102);
    assert_eq!(cached_msgs["cached"], true);
    let msg_ids: Vec<i64> = cached_msgs["messages"]
        .as_array()
        .unwrap()
        .iter()
        .map(|m| m["id"].as_i64().unwrap())
        .collect();
    assert_eq!(msg_ids, vec![10, 20]);
    assert_eq!(cached_msgs["pinnedMessages"].as_array().unwrap().len(), 1);
    assert_eq!(cached_msgs["draft"]["text"], "unsent note");

    // 4. cacheMessages prunes strictly to newest 200 per chat inside one batched tx
    let bulk: Vec<Value> = (1..=250i64)
        .map(|i| json!({ "id": i, "chat_id": 103, "text": format!("m-{i}"), "date_ms": 1_700_000_000_000i64 + i }))
        .collect();
    let stored = dispatch_ok(
        &host,
        "telegram.server.cacheMessages",
        json!({ "chatId": 103, "messages": bulk, "replace": false }),
    );
    assert_eq!(stored["stored"], 250);
    let hydrated_103 = dispatch_ok(
        &host,
        "telegram.server.getCachedMessages",
        json!({ "chatId": 103, "limit": 200 }),
    );
    let ids_103: Vec<i64> = hydrated_103["messages"]
        .as_array()
        .unwrap()
        .iter()
        .map(|m| m["id"].as_i64().unwrap())
        .collect();
    assert_eq!(ids_103.len(), 200);
    assert_eq!(ids_103.first(), Some(&51));
    assert_eq!(ids_103.last(), Some(&250));

    // replace=true clears previous messages for that chat
    dispatch_ok(
        &host,
        "telegram.server.cacheMessages",
        json!({
            "chatId": 103,
            "messages": [{ "id": 999, "chat_id": 103, "text": "fresh", "date_ms": 1_800_000_000_000i64 }],
            "replace": true
        }),
    );
    let replaced_103 = dispatch_ok(
        &host,
        "telegram.server.getCachedMessages",
        json!({ "chatId": 103, "limit": 50 }),
    );
    assert_eq!(replaced_103["messages"].as_array().unwrap().len(), 1);
    assert_eq!(replaced_103["messages"][0]["id"], 999);

    // 5. Synchronous logout MUST wipe tg_server_messages + tg_server_chats + folders + bots (zero cross-account bleed!)
    dispatch_ok(&host, "telegram.server.logout", json!({}));
    let after_logout = dispatch_ok(&host, "telegram.server.getCachedBootstrap", json!({}));
    assert_eq!(after_logout["hasAuthToken"], false);
    assert!(after_logout["session"].is_null());
    assert!(after_logout["chats"].as_array().unwrap().is_empty());
    assert!(after_logout["folders"].as_array().unwrap().is_empty());
    assert!(after_logout["myBots"].as_array().unwrap().is_empty());
    assert!(after_logout["fabushiBots"].as_array().unwrap().is_empty());

    let msgs_102_after = dispatch_ok(
        &host,
        "telegram.server.getCachedMessages",
        json!({ "chatId": 102, "limit": 50 }),
    );
    assert!(msgs_102_after["messages"].as_array().unwrap().is_empty());
    assert!(msgs_102_after["pinnedMessages"].as_array().unwrap().is_empty());
    assert!(msgs_102_after["draft"].is_null());

    let msgs_103_after = dispatch_ok(
        &host,
        "telegram.server.getCachedMessages",
        json!({ "chatId": 103, "limit": 50 }),
    );
    assert!(msgs_103_after["messages"].as_array().unwrap().is_empty());
}

#[test]
fn test_v280_sync_difference_merges_new_messages_other_updates_and_text_content() {
    let srv = KeepAliveMockServer::start(true, |req| match (req.method.as_str(), req.path.as_str()) {
        ("POST", "/api/v1/auth/login") => (
            200,
            json!({
                "user_id": 3001,
                "username": "syncer",
                "first_name": "Syncer",
                "session_id": "sess_sync",
                "token": "tok_v280_sync_1234567890"
            }),
        ),
        ("POST", "/api/v1/sync/difference") => (
            200,
            json!({
                "chat_id": 101,
                "pts": 77,
                "current_pts": 77,
                "has_more": true,
                "snapshot_required": false,
                "new_messages": [
                    {
                        "id": 801,
                        "chat_id": 101,
                        "sender_id": 99,
                        "date_ms": 1_700_000_100_000i64,
                        "content": {
                            "type": "Text",
                            "data": {
                                "text": "CanonicalBotReplyNewMessages",
                                "entities": []
                            }
                        }
                    }
                ],
                "other_updates": [
                    {
                        "chat_id": 101,
                        "pts": 77,
                        "pts_count": 1,
                        "timestamp_ms": 1_700_000_200_000i64,
                        "event": {
                            "type": "NewMessage",
                            "data": {
                                "id": 802,
                                "chat_id": 101,
                                "sender_id": 99,
                                "date_ms": 1_700_000_200_000i64,
                                "content": {
                                    "type": "Text",
                                    "data": {
                                        "text": "CanonicalBotReplyOtherUpdates",
                                        "entities": []
                                    }
                                }
                            }
                        }
                    }
                ]
            }),
        ),
        _ => (200, json!({ "ok": true })),
    });

    let dir = TempDirGuard::new("sync_diff_v280");
    let host = dir.host();
    login_to(&host, &srv.base_url);

    let diff = dispatch_ok(
        &host,
        "telegram.server.syncDifference",
        json!({ "liveNetwork": true, "chatId": 101, "pts": 50 }),
    );
    assert_eq!(diff["pts"], 77);
    assert_eq!(diff["newPts"], 77);
    assert_eq!(diff["has_more"], true);
    assert_eq!(diff["new_messages"].as_array().unwrap().len(), 1);
    assert_eq!(diff["messages"].as_array().unwrap().len(), 1);
    assert_eq!(diff["other_updates"].as_array().unwrap().len(), 1);
    assert_eq!(diff["updates"].as_array().unwrap().len(), 1);
    assert_eq!(diff["ingestedMessages"], 2);

    // Verify FTS5 ingested canonical /content/data/text String from both new_messages & other_updates!
    let s1 = dispatch_ok(
        &host,
        "telegram.messaging.searchMessages",
        json!({ "query": "CanonicalBotReplyNewMessages" }),
    );
    assert!(s1["total"].as_u64().unwrap() >= 1);
    let s2 = dispatch_ok(
        &host,
        "telegram.messaging.searchMessages",
        json!({ "query": "CanonicalBotReplyOtherUpdates" }),
    );
    assert!(s2["total"].as_u64().unwrap() >= 1);

    // Verify write-through into tg_server_messages SQLite cache!
    let cached = dispatch_ok(
        &host,
        "telegram.server.getCachedMessages",
        json!({ "chatId": 101, "limit": 50 }),
    );
    let cached_ids: Vec<i64> = cached["messages"]
        .as_array()
        .unwrap()
        .iter()
        .map(|m| m["id"].as_i64().unwrap())
        .collect();
    assert_eq!(cached_ids, vec![801, 802]);
}

#[test]
fn test_v280_account_switch_atomically_wipes_server_caches_without_clearing_active_account() {
    let srv = KeepAliveMockServer::start(true, |req| match (req.method.as_str(), req.path.as_str()) {
        ("POST", "/api/v1/auth/login") => (
            200,
            json!({
                "user_id": 4001,
                "username": "acct_a",
                "first_name": "Account A",
                "session_id": "sess_a",
                "token": "tok_v280_acct_a_1234567890"
            }),
        ),
        ("GET", "/api/v1/chats") => (
            200,
            json!({
                "chats": [
                    { "id": 501, "title": "Account A Private Chat", "is_pinned": true, "last_message_date_ms": 9000 }
                ]
            }),
        ),
        ("GET", "/api/v1/folders") => (
            200,
            json!({ "folders": [{ "id": 11, "title": "Account A Folder", "sort_order": 0 }] }),
        ),
        ("GET", "/api/v1/bots/my") => (
            200,
            json!({ "bots": [{ "bot_id": "ba1", "username": "acct_a_bot" }] }),
        ),
        ("GET", p) if p.starts_with("/api/v1/chats/501/messages") => (
            200,
            json!({
                "chat_id": 501,
                "has_more": false,
                "messages": [
                    { "id": 901, "chat_id": 501, "sender_id": 4001, "text": "Account A secret message", "date_ms": 9000 }
                ]
            }),
        ),
        ("GET", "/api/v1/chats/501/pins") => (
            200,
            json!({ "chat_id": 501, "pins": [{ "message_id": 901, "text": "Account A secret message" }] }),
        ),
        ("PUT", "/api/v1/chats/501/draft") => (
            200,
            json!({ "chat_id": 501, "draft": { "text": "Account A draft" } }),
        ),
        _ => (200, json!({ "ok": true })),
    });

    let dir = TempDirGuard::new("acct_switch_cache_wipe");
    let host = dir.host();
    login_to(&host, &srv.base_url);

    // Populate Account A caches (chats, messages, folders, bots, pins, draft, outbox)
    dispatch_ok(&host, "telegram.server.listChats", json!({}));
    dispatch_ok(&host, "telegram.server.listFolders", json!({}));
    dispatch_ok(&host, "telegram.server.listMyBots", json!({}));
    dispatch_ok(&host, "telegram.server.getMessages", json!({ "chatId": 501, "limit": 50 }));
    dispatch_ok(&host, "telegram.server.listPinnedMessages", json!({ "chatId": 501 }));
    dispatch_ok(&host, "telegram.server.setDraft", json!({ "chatId": 501, "text": "Account A draft" }));
    dispatch_ok(
        &host,
        "telegram.server.enqueueOutbox",
        json!({ "payload": { "chat_id": 501, "text": "Account A queued" } }),
    );

    // Register two local accounts (Account A & Account B)
    let acc_a = dispatch_ok(
        &host,
        "telegram.auth.accountAdd",
        json!({ "displayName": "Account A", "username": "@acct_a", "phone": "" }),
    );
    let acc_b = dispatch_ok(
        &host,
        "telegram.auth.accountAdd",
        json!({ "displayName": "Account B", "username": "@acct_b", "phone": "" }),
    );
    let acc_b_id = acc_b["accountId"].as_str().unwrap().to_string();
    assert_ne!(acc_a["accountId"], acc_b["accountId"]);

    // Verify Account A caches are populated before switching
    let boot_before = dispatch_ok(&host, "telegram.server.getCachedBootstrap", json!({}));
    assert_eq!(boot_before["chats"].as_array().unwrap().len(), 1);
    let msgs_before = dispatch_ok(
        &host,
        "telegram.server.getCachedMessages",
        json!({ "chatId": 501, "limit": 50 }),
    );
    assert_eq!(msgs_before["messages"].as_array().unwrap().len(), 1);

    // Switch to Account B -> MUST atomically wipe all tg_server_* caches while keeping Account B active & auth_token intact
    let switched = dispatch_ok(
        &host,
        "telegram.auth.accountSwitch",
        json!({ "accountId": acc_b_id }),
    );
    assert_eq!(switched["activeAccountId"].as_str(), Some(acc_b_id.as_str()));

    let accounts_after = dispatch_ok(&host, "telegram.auth.accountsList", json!({}));
    let active_accounts: Vec<&Value> = accounts_after["accounts"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|a| a["active"] == true)
        .collect();
    assert_eq!(active_accounts.len(), 1);
    assert_eq!(active_accounts[0]["accountId"].as_str(), Some(acc_b_id.as_str()));

    // Zero cross-account cache bleed!
    let boot_after = dispatch_ok(&host, "telegram.server.getCachedBootstrap", json!({}));
    assert_eq!(boot_after["hasAuthToken"], true);
    assert!(boot_after["chats"].as_array().unwrap().is_empty());
    assert!(boot_after["folders"].as_array().unwrap().is_empty());
    assert!(boot_after["myBots"].as_array().unwrap().is_empty());
    assert!(boot_after["fabushiBots"].as_array().unwrap().is_empty());

    let msgs_after = dispatch_ok(
        &host,
        "telegram.server.getCachedMessages",
        json!({ "chatId": 501, "limit": 50 }),
    );
    assert!(msgs_after["messages"].as_array().unwrap().is_empty());
    assert!(msgs_after["pinnedMessages"].as_array().unwrap().is_empty());
    assert!(msgs_after["draft"].is_null());

    let status_after = dispatch_ok(&host, "telegram.server.status", json!({}));
    assert_eq!(status_after["pts"].as_i64(), Some(1));
    assert_eq!(status_after["pendingOutboxCount"].as_i64(), Some(0));
}

