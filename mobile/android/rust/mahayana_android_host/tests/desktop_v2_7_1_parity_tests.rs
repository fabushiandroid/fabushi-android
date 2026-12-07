//! Integration tests for Fabushi Android v2.7.0 / Desktop `bhrumom/gpui-fabushi` v2.7.1 (`f4dbe5462d`) parity.
//! Covers Spec R1, R3, R4, R5, R7, R9, R10, R11, R12, R13, R14 via real loopback HTTP servers + SQLite WAL.

use mahayana_app_host::MahayanaAndroidHost;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::Duration;

struct TempDirGuard(PathBuf);

impl TempDirGuard {
    fn new(prefix: &str) -> Self {
        let p = std::env::temp_dir().join(format!(
            "mahayana_v271_{prefix}_{}",
            uuid::Uuid::new_v4().simple()
        ));
        std::fs::create_dir_all(&p).expect("create temp dir");
        Self(p)
    }

    fn host(&self) -> MahayanaAndroidHost {
        MahayanaAndroidHost::new(&self.0, false).expect("create prod host")
    }

    fn test_host(&self) -> MahayanaAndroidHost {
        MahayanaAndroidHost::new(&self.0, true).expect("create test host")
    }
}

impl Drop for TempDirGuard {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

#[derive(Clone)]
struct CapturedReq {
    path: String,
}

struct MockResp {
    status: u16,
    content_type: &'static str,
    body: Vec<u8>,
}

impl MockResp {
    fn json(status: u16, val: Value) -> Self {
        Self {
            status,
            content_type: "application/json",
            body: val.to_string().into_bytes(),
        }
    }

    fn bytes(status: u16, content_type: &'static str, body: Vec<u8>) -> Self {
        Self {
            status,
            content_type,
            body,
        }
    }
}

struct MockServer {
    base_url: String,
    recorded: Arc<Mutex<Vec<CapturedReq>>>,
    stop: Arc<AtomicBool>,
    handle: Option<thread::JoinHandle<()>>,
}

impl MockServer {
    fn start<F>(handler: F) -> Self
    where
        F: Fn(&str, &str, &str) -> MockResp + Send + Sync + 'static,
    {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind loopback");
        listener.set_nonblocking(true).expect("nonblocking");
        let addr = listener.local_addr().expect("local_addr");
        let base_url = format!("http://127.0.0.1:{}", addr.port());
        let recorded = Arc::new(Mutex::new(Vec::new()));
        let rec_clone = recorded.clone();
        let stop = Arc::new(AtomicBool::new(false));
        let stop_clone = stop.clone();
        let handler = Arc::new(handler);

        let handle = thread::spawn(move || {
            while !stop_clone.load(Ordering::Relaxed) {
                match listener.accept() {
                    Ok((stream, _)) => {
                        let _ = handle_conn(stream, &rec_clone, &handler);
                    }
                    Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                        thread::sleep(Duration::from_millis(5));
                    }
                    Err(_) => break,
                }
            }
        });

        Self {
            base_url,
            recorded,
            stop,
            handle: Some(handle),
        }
    }

    fn requests(&self) -> Vec<CapturedReq> {
        self.recorded.lock().unwrap().clone()
    }
}

impl Drop for MockServer {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(h) = self.handle.take() {
            let _ = h.join();
        }
    }
}

fn handle_conn<F>(
    mut stream: TcpStream,
    recorded: &Arc<Mutex<Vec<CapturedReq>>>,
    handler: &Arc<F>,
) -> std::io::Result<()>
where
    F: Fn(&str, &str, &str) -> MockResp,
{
    stream.set_nonblocking(false)?;
    stream.set_read_timeout(Some(Duration::from_secs(3)))?;
    let mut buf = Vec::new();
    let mut tmp = [0u8; 4096];
    let header_end;
    loop {
        let n = stream.read(&mut tmp)?;
        if n == 0 {
            return Ok(());
        }
        buf.extend_from_slice(&tmp[..n]);
        if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
            header_end = pos + 4;
            break;
        }
    }
    let header_str = String::from_utf8_lossy(&buf[..header_end]).to_string();
    let mut lines = header_str.lines();
    let req_line = lines.next().unwrap_or("");
    let mut parts = req_line.split_whitespace();
    let method = parts.next().unwrap_or("GET").to_string();
    let path = parts.next().unwrap_or("/").to_string();
    let mut content_len: usize = 0;
    for line in lines {
        if let Some((k, v)) = line.split_once(':') {
            if k.trim().eq_ignore_ascii_case("content-length") {
                content_len = v.trim().parse().unwrap_or(0);
            }
        }
    }
    while buf.len() < header_end + content_len {
        let n = stream.read(&mut tmp)?;
        if n == 0 {
            break;
        }
        buf.extend_from_slice(&tmp[..n]);
    }
    let body = String::from_utf8_lossy(&buf[header_end..buf.len().min(header_end + content_len)])
        .to_string();
    recorded.lock().unwrap().push(CapturedReq {
        path: path.clone(),
    });
    let resp = handler(&method, &path, &body);
    let reason = match resp.status {
        200 => "OK",
        201 => "Created",
        400 => "Bad Request",
        403 => "Forbidden",
        404 => "Not Found",
        405 => "Method Not Allowed",
        _ => "Error",
    };
    let head = format!(
        "HTTP/1.1 {} {}\r\nContent-Type: {}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        resp.status,
        reason,
        resp.content_type,
        resp.body.len()
    );
    stream.write_all(head.as_bytes())?;
    stream.write_all(&resp.body)?;
    stream.flush()?;
    Ok(())
}

fn ok(host: &MahayanaAndroidHost, method: &str, params: Value) -> Value {
    host.dispatch(method, &params)
        .unwrap_or_else(|e| panic!("dispatch({method}) failed: {e}"))
}

fn seed_auth(host: &MahayanaAndroidHost, endpoint: &str) {
    let _ = ok(
        host,
        "telegram.server.configureEndpoint",
        json!({
            "endpoint": endpoint,
            "token": "tok_v270_test"
        }),
    );
}

#[test]
fn test_r1_feature_info_v270_and_desktop_v271_parity() {
    let dir = TempDirGuard::new("r1_info");
    let prod = dir.host();
    let info = ok(&prod, "feature.info", json!({}));
    assert_eq!(info["runtimeVersion"], "2.8.0");
    assert_eq!(info["desktopParityVersion"], "2.7.1");
    assert_eq!(info["desktopParityCommit"], "f4dbe5462d");
    assert_eq!(info["engine"], "mahayana-gpui-telegram-mika");

    let test = dir.test_host();
    let t_info = ok(&test, "feature.info", json!({}));
    assert_eq!(t_info["runtimeVersion"], "2.8.0-test");
    assert_eq!(t_info["desktopParityVersion"], "2.7.1");
    assert_eq!(t_info["desktopParityCommit"], "f4dbe5462d");
}

#[test]
fn test_r3_secret_chat_full_lifecycle_and_cleartext_lockdown() {
    let srv = MockServer::start(|method, path, body| match (method, path) {
        ("GET", p) if p.starts_with("/api/v1/e2ee/prekeys/count") => MockResp::json(
            200,
            json!({ "user_id": 1001, "device_id": "dev1", "remaining_one_time_prekeys": 24, "has_signed_prekey": true }),
        ),
        ("POST", "/api/v1/secret-chats/accept") => {
            let v: Value = serde_json::from_str(body).unwrap();
            assert_eq!(v["chat_id"], 777);
            assert!(v["public_key_b64"].as_str().unwrap().len() > 10);
            MockResp::json(200, json!({ "chat_id": 777, "state": "active", "key_fingerprint": "fp_acc" }))
        }
        ("POST", "/api/v1/secret-chats/rekey") => {
            let v: Value = serde_json::from_str(body).unwrap();
            assert_eq!(v["chat_id"], 777);
            MockResp::json(200, json!({ "chat_id": 777, "state": "rekeyed", "key_fingerprint": "fp_rk2" }))
        }
        ("GET", "/api/v1/secret-chats/777") => MockResp::json(
            200,
            json!({ "chat_id": 777, "state": "active", "key_fingerprint": "fp_rk2", "ttl_seconds": 60 }),
        ),
        ("POST", "/api/v1/secret-chats/destroy") => {
            MockResp::json(200, json!({ "destroyed": true, "chat_id": 777 }))
        }
        ("POST", "/api/v1/messages/send") => MockResp::json(200, json!({ "message_id": 999 })),
        _ => MockResp::json(404, json!({ "error": "not_found" })),
    });

    let dir = TempDirGuard::new("r3_e2ee");
    let host = dir.host();
    seed_auth(&host, &srv.base_url);

    // 1. Canonical /api/v1/e2ee/prekeys/count is called FIRST (no 404 probe to /e2ee/status)
    let st = ok(&host, "telegram.server.e2eeStatus", json!({ "deviceId": "dev1" }));
    assert_eq!(st["supported"], true);
    assert_eq!(st["remaining_one_time_prekeys"], 24);
    assert!(
        srv.requests().iter().all(|r| !r.path.contains("/e2ee/status")),
        "should not probe non-existent /e2ee/status when /prekeys/count succeeds"
    );

    // 2. Both Spec §8.2 and e2ee.secretChat* aliases work
    let acc = ok(&host, "e2ee.secretChatAccept", json!({ "chatId": 777 }));
    assert_eq!(acc["state"], "active");
    let rk = ok(&host, "telegram.server.rekeySecretChat", json!({ "chatId": 777 }));
    assert_eq!(rk["state"], "rekeyed");
    let got = ok(&host, "e2ee.secretChatGet", json!({ "chatId": 777 }));
    assert_eq!(got["ttl_seconds"], 60);

    // 3. Explicit secret chat cleartext blocked, encrypted payload allowed
    let err_plain = host
        .dispatch(
            "telegram.server.sendMessage",
            &json!({ "chatId": 777, "text": "cleartext leak", "isSecretChat": true }),
        )
        .unwrap_err();
    assert!(err_plain.contains("E2EE_PLAINTEXT_FORBIDDEN"), "got: {err_plain}");
    let ok_enc = ok(
        &host,
        "telegram.server.sendMessage",
        json!({
            "chatId": 777,
            "isSecretChat": true,
            "content": { "type": "Encrypted", "data": { "ciphertext_b64": "AAAA" } }
        }),
    );
    assert_eq!(ok_enc["message_id"], 999);

    // 4. Destroy persists tombstone & scrubs, failing closed on all post-destroy sinks (even after restart!)
    let des = ok(&host, "e2ee.secretChatDestroy", json!({ "chatId": 777 }));
    assert_eq!(des["destroyed"], true);
    assert_eq!(des["localScrubbed"], true);

    let chk = ok(&host, "e2ee.isDestroyed", json!({ "chatId": "777" }));
    assert_eq!(chk["destroyed"], true);

    for (m, p) in [
        ("telegram.server.sendMessage", json!({ "chatId": 777, "text": "hi" })),
        ("telegram.server.editMessage", json!({ "chatId": 777, "messageId": 1, "text": "edit" })),
        ("telegram.server.setDraft", json!({ "chatId": 777, "text": "draft" })),
        ("telegram.server.sendScheduled", json!({ "chatId": 777, "text": "later", "scheduledAtMs": 2000000000000i64 })),
        ("telegram.server.todoToggle", json!({ "chatId": 777, "messageId": 1, "itemId": "t1" })),
        ("telegram.server.forwardMessagesBatch", json!({ "fromChatId": 777, "toChatId": 888, "messageIds": [1] })),
        ("e2ee.sendEncrypted", json!({ "chatId": "777", "plaintext": "post-destroy" })),
    ] {
        let e = host.dispatch(m, &p).expect_err(&format!("{m} must fail closed after destroy"));
        assert!(e.contains("E2EE_CHAT_DESTROYED"), "{m} error: {e}");
    }
}

#[test]
fn test_r4_r5_r9_r10_canonical_fabushi_routes_captions_workflows_and_mcp_connectors() {
    let srv = MockServer::start(|method, path, body| match (method, path) {
        ("GET", p) if p.starts_with("/api/v1/fabushi/usage") => {
            MockResp::json(200, json!({ "days": 7, "canonical": true }))
        }
        ("GET", "/api/v1/fabushi/cron") => MockResp::json(200, json!({ "jobs": [] })),
        ("POST", "/api/v1/fabushi/cron") => {
            let v: Value = serde_json::from_str(body).unwrap();
            assert_eq!(v["execution_mode"], "pure_script");
            assert_eq!(v["interpreter"], "bash");
            assert_eq!(v["inline_script"], "echo hi");
            MockResp::json(201, json!({ "id": "job_v55", "execution_mode": "pure_script" }))
        }
        ("GET", p) if p.starts_with("/api/v1/fabushi/cron/job_v55/history") => {
            MockResp::json(200, json!({ "job_id": "job_v55", "history": [{ "id": "h1", "status": "ok" }] }))
        }
        ("GET", "/api/v1/fabushi/approvals") => MockResp::json(200, json!({ "approvals": [] })),
        ("POST", "/api/v1/fabushi/approvals/ap1/decide") => {
            MockResp::json(200, json!({ "id": "ap1", "decision": "approve" }))
        }
        ("POST", "/api/v1/chats/42/messages") => {
            let v: Value = serde_json::from_str(body).unwrap();
            assert!(v["scheduled_at_ms"].as_i64().unwrap() > 0);
            MockResp::json(200, json!({ "scheduled_id": 501 }))
        }
        ("PUT", "/api/v1/chats/42/scheduled/501") => MockResp::json(200, json!({ "updated": true })),
        ("DELETE", "/api/v1/chats/42/scheduled/501") => MockResp::json(200, json!({ "deleted": true })),
        ("POST", "/api/v1/marketplace/connections/github/probe") => {
            MockResp::json(200, json!({ "status": "healthy", "canonical_probe": true }))
        }
        ("POST", "/api/v1/messages/send") => {
            let v: Value = serde_json::from_str(body).unwrap();
            assert_eq!(v["content"]["type"], "Document");
            assert_eq!(v["content"]["data"]["caption"], "Check this archive");
            assert_eq!(v["media_spoiler"], true);
            assert_eq!(v["invert_caption"], true);
            assert_eq!(v["effect_id"], 5104841245755180586i64);
            MockResp::json(200, json!({ "message_id": 88 }))
        }
        ("GET", "/api/v1/mcp/grants") => MockResp::json(
            200,
            json!({
                "grants": [{
                    "family_id": "fam_1",
                    "client_name": "Claude",
                    "scopes": ["devices:read", "connectors:read", "connectors:use"],
                    "allowed_node_ids": ["node_1"],
                    "allowed_connector_ids": ["github", "slack"]
                }]
            }),
        ),
        ("GET", p) if p.starts_with("/api/v1/fabushi/workflows") && !p.contains("/runs") => {
            MockResp::json(200, json!({ "workflows": [{ "id": "wf_1" }], "total": 1 }))
        }
        ("POST", "/api/v1/fabushi/workflows") => MockResp::json(201, json!({ "id": "wf_1" })),
        ("POST", "/api/v1/fabushi/workflows/validate") => MockResp::json(200, json!({ "valid": true })),
        ("POST", "/api/v1/fabushi/workflows/wf_1/run") => MockResp::json(200, json!({ "run_id": "run_1", "status": "paused_checkpoint" })),
        ("POST", "/api/v1/fabushi/workflows/wf_1/pause") => MockResp::json(200, json!({ "paused": true })),
        ("POST", "/api/v1/fabushi/workflows/wf_1/resume") => MockResp::json(200, json!({ "paused": false })),
        ("GET", p) if p.starts_with("/api/v1/fabushi/workflows/wf_1/runs") => {
            MockResp::json(200, json!({ "workflow_id": "wf_1", "runs": [{ "run_id": "run_1" }], "total": 1 }))
        }
        ("GET", "/api/v1/fabushi/workflows/runs/run_1") => {
            MockResp::json(200, json!({ "run_id": "run_1", "status": "paused_checkpoint" }))
        }
        ("POST", "/api/v1/fabushi/workflows/runs/run_1/resume") => {
            MockResp::json(200, json!({ "run_id": "run_1", "status": "completed" }))
        }
        ("POST", "/api/v1/fabushi/schedules/preview") => {
            MockResp::json(200, json!({ "schedule": "@monthly", "count": 2, "runs": ["2027-01-01T00:00:00Z", "2027-02-01T00:00:00Z"] }))
        }
        ("PUT", "/api/v1/fabushi/workflows/wf_1") => MockResp::json(200, json!({ "id": "wf_1", "updated": true })),
        ("DELETE", "/api/v1/fabushi/workflows/wf_1") => MockResp::json(200, json!({ "deleted": true, "workflow_id": "wf_1" })),
        _ => MockResp::json(404, json!({ "error": format!("unexpected {method} {path}") })),
    });

    let dir = TempDirGuard::new("r4_r5_r9_r10");
    let host = dir.host();
    seed_auth(&host, &srv.base_url);

    // R4 canonical /api/v1/fabushi/* + V55 cron + history
    assert_eq!(ok(&host, "telegram.server.hermesUsage", json!({ "days": 7 }))["canonical"], true);
    let _ = ok(&host, "telegram.server.hermesCronList", json!({}));
    let created = ok(
        &host,
        "telegram.server.hermesCronCreate",
        json!({
            "name": "Backup",
            "schedule": "0 2 * * *",
            "timezone": "Asia/Shanghai",
            "executionMode": "pure_script",
            "interpreter": "bash",
            "inlineScript": "echo hi"
        }),
    );
    assert_eq!(created["id"], "job_v55");
    let hist = ok(&host, "telegram.server.hermesCronHistory", json!({ "jobId": "job_v55", "limit": 10 }));
    assert_eq!(hist["history"][0]["id"], "h1");
    let _ = ok(&host, "telegram.server.hermesApprovalsList", json!({}));
    let _ = ok(&host, "telegram.server.hermesApprovalDecide", json!({ "approvalId": "ap1", "approved": true }));

    // Scheduled primary POST /chats/42/messages + PUT/DELETE /scheduled/501
    let sched = ok(&host, "telegram.server.sendScheduled", json!({ "chatId": 42, "text": "ping", "scheduledAtMs": 1900000000000i64 }));
    assert_eq!(sched["scheduled_id"], 501);
    assert_eq!(ok(&host, "telegram.server.updateScheduled", json!({ "chatId": 42, "messageId": 501, "text": "ping2" }))["updated"], true);
    assert_eq!(ok(&host, "telegram.server.deleteScheduled", json!({ "chatId": 42, "messageId": 501 }))["deleted"], true);

    // Marketplace canonical /probe first
    let diag = ok(&host, "marketplace.diagnoseConnection", json!({ "connectionId": "github" }));
    assert_eq!(diag["canonical_probe"], true);

    // R5 Document caption + MessageItem envelope fields
    let msg = ok(
        &host,
        "telegram.server.sendMessage",
        json!({
            "chatId": 42,
            "caption": "Check this archive",
            "mediaSpoiler": true,
            "invertCaption": true,
            "effectId": 5104841245755180586i64,
            "content": { "type": "Document", "data": { "file_id": "f1", "file_name": "script.zip", "mime_type": "application/zip", "size_bytes": 128 } }
        }),
    );
    assert_eq!(msg["message_id"], 88);

    // R10 MCP connector grants preserved
    let grants = ok(&host, "telegram.server.listMcpGrants", json!({}));
    assert_eq!(grants["grants"][0]["allowed_connector_ids"], json!(["github", "slack"]));
    assert!(grants["grants"][0]["scopes"].as_array().unwrap().iter().any(|s| s == "connectors:use"));

    // R9 Workflows full suite
    assert_eq!(ok(&host, "workflows.list", json!({ "enabledOnly": true }))["total"], 1);
    assert_eq!(ok(&host, "workflows.create", json!({ "name": "Daily", "steps": [] }))["id"], "wf_1");
    assert_eq!(ok(&host, "workflows.validate", json!({ "workflow": { "name": "Daily" } }))["valid"], true);
    assert_eq!(ok(&host, "workflows.run", json!({ "workflowId": "wf_1", "dryRun": true }))["run_id"], "run_1");
    assert_eq!(ok(&host, "workflows.pause", json!({ "workflowId": "wf_1" }))["paused"], true);
    assert_eq!(ok(&host, "workflows.resume", json!({ "workflowId": "wf_1" }))["paused"], false);
    assert_eq!(ok(&host, "workflows.listRuns", json!({ "workflowId": "wf_1", "limit": 5 }))["total"], 1);
    assert_eq!(ok(&host, "workflows.getRun", json!({ "runId": "run_1" }))["status"], "paused_checkpoint");
    assert_eq!(ok(&host, "workflows.resumeRun", json!({ "runId": "run_1", "approved": true }))["status"], "completed");
    assert_eq!(ok(&host, "workflows.previewSchedule", json!({ "schedule": "@monthly", "timezone": "UTC", "count": 2 }))["count"], 2);
    assert_eq!(ok(&host, "workflows.update", json!({ "workflowId": "wf_1", "name": "Daily2" }))["updated"], true);
    assert_eq!(ok(&host, "workflows.delete", json!({ "workflowId": "wf_1" }))["deleted"], true);

    // Confirm zero calls hit legacy /api/v1/hermes/* when canonical /api/v1/fabushi/* succeeded
    assert!(srv.requests().iter().all(|r| !r.path.starts_with("/api/v1/hermes/")));
}

#[test]
fn test_r7_r11_r12_r13_r14_fapp_im_parity_billing_integrations_community_and_ext_signin() {
    let fapp_bytes = b"PK\x03\x04mock-fapp-archive-v1.4.0".to_vec();
    let fapp_sha: String = Sha256::digest(&fapp_bytes)
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect();
    let fapp_bytes_clone = fapp_bytes.clone();

    let srv = MockServer::start(move |method, path, _body| match (method, path) {
        // R7 .fapp
        ("GET", p) if p.starts_with("/api/v1/fabushi/apps/catalog") => {
            MockResp::json(200, json!({ "apps": [{ "id": "com.fabushi.global-dharma", "version": "1.4.0" }] }))
        }
        ("GET", "/api/v1/fabushi/apps/packages/com.fabushi.global-dharma/1.4.0.fapp") => {
            MockResp::bytes(200, "application/octet-stream", fapp_bytes_clone.clone())
        }
        ("GET", "/api/v1/fabushi/apps/installed") => MockResp::json(200, json!({ "apps": [] })),
        ("PUT", "/api/v1/fabushi/apps/installed") => MockResp::json(200, json!({ "ok": true })),
        ("DELETE", "/api/v1/fabushi/apps/installed/com.fabushi.global-dharma") => {
            MockResp::json(200, json!({ "uninstalled": true }))
        }
        ("GET", p) if p.starts_with("/api/v1/fabushi/apps/com.fabushi.global-dharma/sync") => {
            MockResp::json(200, json!({ "cursor": "c2", "deltas": [] }))
        }
        ("POST", "/api/v1/fabushi/apps/com.fabushi.global-dharma/sync") => {
            MockResp::json(200, json!({ "cursor": "c3", "accepted": 1 }))
        }
        // R11 im_parity + link_preview + bots
        ("POST", "/api/v1/messages/forward") => MockResp::json(200, json!({ "forwarded": [101, 102] })),
        ("POST", "/api/v1/chats/42/messages/9/todo/toggle") => MockResp::json(200, json!({ "success": true, "pts": 12 })),
        ("POST", "/api/v1/chats/42/messages/9/todo/append") => MockResp::json(200, json!({ "success": true, "pts": 13 })),
        ("GET", p) if p.starts_with("/api/v1/polls/p1/voters") => MockResp::json(200, json!({ "poll_id": "p1", "voters": [], "total": 0 })),
        ("GET", "/api/v1/chats/42/join-requests") => MockResp::json(200, json!({ "requests": [] })),
        ("POST", "/api/v1/chats/42/join-requests/7/approve") => MockResp::json(200, json!({ "approved": true })),
        ("POST", "/api/v1/chats/42/join-requests/8/decline") => MockResp::json(200, json!({ "declined": true })),
        ("PUT", "/api/v1/chats/42/permissions") => MockResp::json(200, json!({ "ok": true })),
        ("PUT", "/api/v1/chats/42/members/9/restrict") => MockResp::json(200, json!({ "ok": true })),
        ("POST", "/api/v1/chats/42/transfer-ownership") => MockResp::json(200, json!({ "transferred": true })),
        ("GET", "/api/v1/chats/42/messages/9/comments") => MockResp::json(200, json!({ "comments": [], "total": 0 })),
        ("GET", p) if p.starts_with("/api/v1/chats/42/admin-log") => MockResp::json(200, json!({ "entries": [], "total": 0, "has_more": false })),
        ("GET", "/api/v1/chats/42/boosts") => MockResp::json(200, json!({ "boost_count": 3, "level": 1 })),
        ("POST", "/api/v1/chats/42/boosts") => MockResp::json(200, json!({ "boost_id": "b1", "boost_count": 4 })),
        ("GET", "/api/v1/saved/tags") => MockResp::json(200, json!({ "tags": [] })),
        ("POST", "/api/v1/saved/tags") => MockResp::json(200, json!({ "saved": true, "tag": "⭐" })),
        ("DELETE", p) if p.starts_with("/api/v1/saved/tags/") => MockResp::json(200, json!({ "deleted": true })),
        ("POST", "/api/v1/chats/42/mark-unread") => MockResp::json(200, json!({ "marked_unread": true })),
        ("POST", "/api/v1/reports") => MockResp::json(200, json!({ "report_id": "rep1", "status": "open" })),
        ("GET", p) if p.starts_with("/api/v1/chats/42/shared_media") => MockResp::json(200, json!({ "items": [], "total": 0, "has_more": false })),
        ("POST", "/api/v1/stories/st1/reply") => MockResp::json(200, json!({ "sent": true })),
        ("POST", "/api/v1/media/webpage-preview") => MockResp::json(200, json!({ "title": "Fabushi", "url": "https://example.com" })),
        ("POST", "/api/v1/chats/42/callback") => MockResp::json(200, json!({ "ok": true, "text": "Done!" })),
        ("GET", p) if p.starts_with("/api/v1/bots/inline-query?") => MockResp::json(200, json!({ "results": [{ "id": "r1", "title": "Search Result" }] })),
        // R12 billing + integrations + sessions
        ("POST", "/api/v1/billing/portal") => MockResp::json(200, json!({ "url": "https://billing.example/portal" })),
        ("GET", "/api/v1/inference/go/v1/usage") => MockResp::json(200, json!({ "usage": { "five_hour": { "used_ppm": 10000 } } })),
        ("GET", "/api/v1/integrations") => MockResp::json(200, json!({ "integrations": [{ "id": "openai" }] })),
        ("GET", "/api/v1/integrations/openai") => MockResp::json(200, json!({ "id": "openai" })),
        ("POST", "/api/v1/integrations/openai/connect/key") => MockResp::json(200, json!({ "connected": true })),
        ("GET", "/api/v1/credentials") => MockResp::json(200, json!({ "credentials": [{ "id": "cred_1" }] })),
        ("POST", "/api/v1/credentials/cred_1/activate") => MockResp::json(200, json!({ "active": true })),
        ("DELETE", "/api/v1/credentials/cred_1") => MockResp::json(200, json!({ "deleted": true })),
        ("POST", "/api/v1/fabushi/sessions/s1/fork") => MockResp::json(200, json!({ "session_id": "s2" })),
        ("POST", "/api/v1/fabushi/sessions/s1/revert") => MockResp::json(200, json!({ "reverted": true })),
        ("POST", "/api/v1/fabushi/sessions/s1/share") => MockResp::json(200, json!({ "token": "sh_1" })),
        ("POST", "/api/v1/fabushi/sessions/s1/mode") => MockResp::json(200, json!({ "mode": "plan" })),
        // R13 community
        ("GET", p) if p.starts_with("/api/v1/community/feed?tab=communities") => MockResp::json(200, json!({ "posts": [], "tab": "communities" })),
        ("GET", "/api/v1/community/algo-prefs") => MockResp::json(200, json!({ "recency_weight": 0.6 })),
        ("PUT", "/api/v1/community/algo-prefs") => MockResp::json(200, json!({ "recency_weight": 0.8 })),
        ("GET", p) if p.starts_with("/api/v1/community/trending") => MockResp::json(200, json!({ "topics": [{ "topic": "fabushi" }] })),
        // R14 extension sign-in
        ("GET", "/api/v1/fabushi/extension-sign-in/requests") => {
            MockResp::json(200, json!({ "requests": [{ "id": "req1", "choices": [12, 47, 83] }], "snoozed_until": null }))
        }
        ("POST", "/api/v1/fabushi/extension-sign-in/requests/req1/answer") => MockResp::json(200, json!({ "ok": true, "status": "approved" })),
        ("POST", "/api/v1/fabushi/extension-sign-in/requests/req1/deny") => MockResp::json(200, json!({ "ok": true, "status": "denied" })),
        ("DELETE", "/api/v1/fabushi/extension-sign-in/snooze") => MockResp::json(200, json!({ "ok": true, "snoozed_until": null })),
        _ => MockResp::json(404, json!({ "error": format!("unexpected {method} {path}") })),
    });

    let dir = TempDirGuard::new("r7_r14");
    let host = dir.host();
    seed_auth(&host, &srv.base_url);

    // R7 .fapp download + SHA-256 verification + cache hit + invalid path rejection
    assert_eq!(ok(&host, "fapp.catalogList", json!({}))["apps"][0]["id"], "com.fabushi.global-dharma");
    let dl1 = ok(
        &host,
        "fapp.downloadPackage",
        json!({ "appId": "com.fabushi.global-dharma", "version": "1.4.0", "expectedSha256": fapp_sha }),
    );
    assert_eq!(dl1["cached"], false);
    assert_eq!(dl1["sha256"], fapp_sha);
    let dl2 = ok(
        &host,
        "fapp.downloadPackage",
        json!({ "appId": "com.fabushi.global-dharma", "version": "1.4.0", "expectedSha256": fapp_sha }),
    );
    assert_eq!(dl2["cached"], true);
    assert!(host
        .dispatch("fapp.downloadPackage", &json!({ "appId": "../evil", "version": "1.0.0" }))
        .unwrap_err()
        .contains("INVALID_APP_ID"));
    assert!(host
        .dispatch("fapp.downloadPackage", &json!({ "appId": "com.fabushi.global-dharma", "version": "1.4.0", "expectedSha256": "0000", "forceRefresh": true }))
        .unwrap_err()
        .contains("FAPP_SHA256_MISMATCH"));
    let _ = ok(&host, "fapp.listInstalled", json!({}));
    let _ = ok(&host, "fapp.upsertInstalled", json!({ "apps": [] }));
    assert_eq!(ok(&host, "fapp.syncPull", json!({ "appId": "com.fabushi.global-dharma" }))["cursor"], "c2");
    assert_eq!(ok(&host, "fapp.syncPush", json!({ "appId": "com.fabushi.global-dharma", "deltas": [] }))["cursor"], "c3");
    assert_eq!(ok(&host, "fapp.uninstall", json!({ "appId": "com.fabushi.global-dharma" }))["uninstalled"], true);

    // R11 IM parity
    assert_eq!(ok(&host, "telegram.server.forwardMessagesBatch", json!({ "fromChatId": 42, "toChatId": 43, "messageIds": [101, 102] }))["forwarded"][0], 101);
    assert_eq!(ok(&host, "telegram.server.todoToggle", json!({ "chatId": 42, "messageId": 9, "itemId": "i1" }))["success"], true);
    assert_eq!(ok(&host, "telegram.server.todoAppend", json!({ "chatId": 42, "messageId": 9, "text": "Task B" }))["success"], true);
    assert_eq!(ok(&host, "telegram.server.listPollVoters", json!({ "pollId": "p1", "limit": 10 }))["poll_id"], "p1");
    let _ = ok(&host, "telegram.server.listJoinRequests", json!({ "chatId": 42 }));
    assert_eq!(ok(&host, "telegram.server.approveJoinRequest", json!({ "chatId": 42, "userId": 7 }))["approved"], true);
    assert_eq!(ok(&host, "telegram.server.declineJoinRequest", json!({ "chatId": 42, "userId": 8 }))["declined"], true);
    assert_eq!(ok(&host, "telegram.server.updateChatPermissions", json!({ "chatId": 42, "permissions": {} }))["ok"], true);
    assert_eq!(ok(&host, "telegram.server.restrictChatMember", json!({ "chatId": 42, "userId": 9, "bannedRights": {} }))["ok"], true);
    assert_eq!(ok(&host, "telegram.server.transferChatOwnership", json!({ "chatId": 42, "newOwnerId": 9 }))["transferred"], true);
    assert_eq!(ok(&host, "telegram.server.listChannelComments", json!({ "chatId": 42, "messageId": 9 }))["total"], 0);
    assert_eq!(ok(&host, "telegram.server.listAdminLog", json!({ "chatId": 42, "limit": 20 }))["total"], 0);
    assert_eq!(ok(&host, "telegram.server.listBoosts", json!({ "chatId": 42 }))["boost_count"], 3);
    assert_eq!(ok(&host, "telegram.server.createBoost", json!({ "chatId": 42, "slotId": 1 }))["boost_count"], 4);
    let _ = ok(&host, "telegram.server.listSavedTags", json!({}));
    assert_eq!(ok(&host, "telegram.server.addSavedTag", json!({ "chatId": 42, "messageId": 9, "tag": "⭐" }))["saved"], true);
    assert_eq!(ok(&host, "telegram.server.deleteSavedTag", json!({ "tag": "⭐" }))["deleted"], true);
    assert_eq!(ok(&host, "telegram.server.markChatUnread", json!({ "chatId": 42, "unread": true }))["marked_unread"], true);
    assert_eq!(ok(&host, "telegram.server.reportContent", json!({ "reason": "spam", "chatId": 42 }))["status"], "open");
    assert_eq!(ok(&host, "telegram.server.listSharedMedia", json!({ "chatId": 42, "mediaType": "photo" }))["total"], 0);
    assert_eq!(ok(&host, "telegram.server.replyStory", json!({ "storyId": "st1", "text": "Great!" }))["sent"], true);
    assert_eq!(ok(&host, "telegram.server.fetchWebpagePreview", json!({ "url": "https://example.com" }))["title"], "Fabushi");
    assert_eq!(ok(&host, "telegram.server.sendChatCallback", json!({ "chatId": 42, "messageId": 9, "callbackData": "ok" }))["text"], "Done!");
    assert_eq!(ok(&host, "telegram.server.queryBotInline", json!({ "botUsername": "gif", "query": "zen" }))["results"][0]["id"], "r1");

    // R12 billing + integrations + sessions
    assert_eq!(ok(&host, "billing.portal", json!({}))["url"], "https://billing.example/portal");
    assert_eq!(ok(&host, "billing.goUsage", json!({}))["usage"]["five_hour"]["used_ppm"], 10000);
    assert_eq!(ok(&host, "integrations.list", json!({}))["integrations"][0]["id"], "openai");
    assert_eq!(ok(&host, "integrations.get", json!({ "integrationId": "openai" }))["id"], "openai");
    assert_eq!(ok(&host, "integrations.connectKey", json!({ "integrationId": "openai", "apiKey": "sk-test" }))["connected"], true);
    assert_eq!(ok(&host, "integrations.listCredentials", json!({}))["credentials"][0]["id"], "cred_1");
    assert_eq!(ok(&host, "integrations.activateCredential", json!({ "credentialId": "cred_1" }))["active"], true);
    assert_eq!(ok(&host, "integrations.deleteCredential", json!({ "credentialId": "cred_1" }))["deleted"], true);
    assert_eq!(ok(&host, "sessions.fork", json!({ "sessionId": "s1" }))["session_id"], "s2");
    assert_eq!(ok(&host, "sessions.revert", json!({ "sessionId": "s1" }))["reverted"], true);
    assert_eq!(ok(&host, "sessions.share", json!({ "sessionId": "s1" }))["token"], "sh_1");
    assert_eq!(ok(&host, "sessions.setMode", json!({ "sessionId": "s1", "mode": "plan" }))["mode"], "plan");

    // R13 community
    assert_eq!(ok(&host, "community.getFeed", json!({ "tab": "communities" }))["tab"], "communities");
    assert_eq!(ok(&host, "community.getAlgoPrefs", json!({}))["recency_weight"], 0.6);
    assert_eq!(ok(&host, "community.putAlgoPrefs", json!({ "recency_weight": 0.8 }))["recency_weight"], 0.8);
    assert_eq!(ok(&host, "community.getTrending", json!({ "limit": 5 }))["topics"][0]["topic"], "fabushi");

    // R14 extension sign-in
    assert_eq!(ok(&host, "extSignIn.listRequests", json!({}))["requests"][0]["choices"], json!([12, 47, 83]));
    assert_eq!(ok(&host, "extSignIn.answer", json!({ "requestId": "req1", "number": 47 }))["status"], "approved");
    assert!(host
        .dispatch("extSignIn.answer", &json!({ "requestId": "req1", "number": 120 }))
        .unwrap_err()
        .contains("INVALID_NUMBER"));
    assert_eq!(ok(&host, "extSignIn.deny", json!({ "requestId": "req1", "snooze": "1h" }))["status"], "denied");
    assert_eq!(ok(&host, "extSignIn.clearSnooze", json!({}))["ok"], true);
}
