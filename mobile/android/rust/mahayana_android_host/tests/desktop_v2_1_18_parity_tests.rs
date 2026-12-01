use mahayana_app_host::MahayanaAndroidHost;
use serde_json::{json, Value};
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::Duration;

fn temp_dir(tag: &str) -> PathBuf {
    std::env::temp_dir().join(format!(
        "fabushi_v250_parity_{}_{}",
        tag,
        uuid::Uuid::new_v4().simple()
    ))
}

#[derive(Debug, Clone)]
struct CapturedReq {
    method: String,
    path: String,
    body: String,
}

fn read_req(stream: &mut TcpStream) -> Option<CapturedReq> {
    let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
    let mut buf = Vec::with_capacity(4096);
    let mut chunk = [0u8; 4096];
    let header_end;
    loop {
        let n = stream.read(&mut chunk).ok()?;
        if n == 0 {
            return None;
        }
        buf.extend_from_slice(&chunk[..n]);
        if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
            header_end = pos + 4;
            break;
        }
    }
    let header_str = String::from_utf8_lossy(&buf[..header_end]).to_string();
    let mut lines = header_str.lines();
    let first = lines.next()?;
    let mut parts = first.split_whitespace();
    let method = parts.next()?.to_string();
    let path = parts.next()?.to_string();
    let mut content_length = 0usize;
    for line in lines {
        if let Some((k, v)) = line.split_once(':') {
            if k.trim().eq_ignore_ascii_case("content-length") {
                content_length = v.trim().parse().unwrap_or(0);
            }
        }
    }
    while buf.len() < header_end + content_length {
        let n = stream.read(&mut chunk).ok()?;
        if n == 0 {
            break;
        }
        buf.extend_from_slice(&chunk[..n]);
    }
    let body = String::from_utf8_lossy(
        &buf[header_end..(header_end + content_length).min(buf.len())],
    )
    .to_string();
    Some(CapturedReq { method, path, body })
}

struct MockDesktopV2118Server {
    base_url: String,
    recorded: Arc<Mutex<Vec<CapturedReq>>>,
    stop: Arc<AtomicBool>,
    handle: Option<thread::JoinHandle<()>>,
}

impl MockDesktopV2118Server {
    fn start() -> Self {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind loopback");
        let port = listener.local_addr().unwrap().port();
        listener.set_nonblocking(true).unwrap();
        let stop = Arc::new(AtomicBool::new(false));
        let recorded = Arc::new(Mutex::new(Vec::new()));
        let stop_c = Arc::clone(&stop);
        let rec_c = Arc::clone(&recorded);

        let handle = thread::spawn(move || {
            while !stop_c.load(Ordering::Relaxed) {
                match listener.accept() {
                    Ok((mut stream, _)) => {
                        if let Some(req) = read_req(&mut stream) {
                            rec_c.lock().unwrap().push(req.clone());
                            let (status, resp_json): (u16, Value) = match (req.method.as_str(), req.path.as_str()) {
                                ("GET", p) if p.starts_with("/api/v1/auth/kdf-params") => (
                                    200,
                                    json!({ "auth_version": 1, "auth_salt_b64": "", "kdf_params": { "m_cost_kib": 1024, "t_cost": 1, "p_cost": 1 } }),
                                ),
                                ("POST", "/api/v1/auth/login") => (
                                    200,
                                    json!({
                                        "token": "tok_v250_test",
                                        "user_id": 42,
                                        "username": "alice",
                                        "first_name": "Alice",
                                        "session_id": "sess_v250"
                                    }),
                                ),
                                ("GET", p) if p.starts_with("/api/v1/marketplace/catalog") => (
                                    200,
                                    json!({
                                        "apps": [{
                                            "appId": "connector:github",
                                            "slug": "github",
                                            "kind": "connector",
                                            "name": "GitHub",
                                            "tagline": "Repos, PRs & Actions",
                                            "description": "Connect GitHub repositories",
                                            "category": "Developer",
                                            "creatorName": "Fabushi",
                                            "version": "1.0.0",
                                            "brandHex": "#24292E",
                                            "serverName": "github",
                                            "transport": "http",
                                            "authKind": "link",
                                            "verified": true,
                                            "installCount": 128,
                                            "publishedAtMs": 1764000000000_i64
                                        }],
                                        "agents": [{
                                            "slug": "research-analyst",
                                            "name": "Research Analyst",
                                            "title": "Deep web synthesis",
                                            "description": "Synthesizes reports",
                                            "category": "Research",
                                            "creatorName": "Fabushi",
                                            "avatarHue": 220,
                                            "skills": ["web-search"],
                                            "verified": true,
                                            "featured": true,
                                            "version": 1,
                                            "installCount": 89
                                        }],
                                        "skills": [{
                                            "slug": "code-review",
                                            "name": "Code Review",
                                            "description": "Reviews pull requests",
                                            "category": "Developer",
                                            "creatorName": "Fabushi",
                                            "source": "official",
                                            "verified": true,
                                            "featured": false,
                                            "version": 1,
                                            "installCount": 64,
                                            "skillMd": "# Code Review"
                                        }],
                                        "connections": [],
                                        "totalApps": 1,
                                        "totalConnectors": 1,
                                        "totalPlugins": 0,
                                        "totalPublishedCustom": 0,
                                        "syncedAtMs": 1764000000000_i64
                                    }),
                                ),
                                ("GET", "/api/v1/marketplace/connections") => (
                                    200,
                                    json!({ "connections": [] }),
                                ),
                                ("POST", "/api/v1/marketplace/connections/connect") => {
                                    let body: Value = serde_json::from_str(&req.body).unwrap_or(Value::Null);
                                    (
                                        200,
                                        json!({
                                            "connection": {
                                                "appId": body.get("appId").and_then(Value::as_str).unwrap_or("connector:github"),
                                                "kind": "connector",
                                                "name": "GitHub",
                                                "status": "connected",
                                                "accountLabel": "@alice",
                                                "transport": "http",
                                                "discoveredTools": [{ "name": "github_list_repos", "description": "List repos", "inputSchema": {} }],
                                                "connectedAtMs": 1764000000000_i64
                                            }
                                        }),
                                    )
                                }
                                ("POST", "/api/v1/marketplace/connections/connector:github/probe")
                                | ("POST", "/api/v1/marketplace/connections/connector%3Agithub/probe") => (
                                    200,
                                    json!({ "ok": true, "toolsCount": 16 }),
                                ),
                                ("DELETE", "/api/v1/marketplace/connections/connector:github")
                                | ("DELETE", "/api/v1/marketplace/connections/connector%3Agithub") => (
                                    200,
                                    json!({ "disconnected": true }),
                                ),
                                ("POST", "/api/v1/marketplace/agents/research-analyst/install") => (
                                    200,
                                    json!({ "ok": true, "slug": "research-analyst", "botUserId": 9101, "username": "research_analyst_bot", "companionChatId": 5001 }),
                                ),
                                ("POST", "/api/v1/marketplace/skills/code-review/install") => (
                                    200,
                                    json!({ "ok": true, "slug": "code-review", "installed": true }),
                                ),
                                ("POST", "/api/v1/marketplace/oauth/github/start") => (
                                    200,
                                    json!({ "attemptId": "oauth_att_1", "authorizeUrl": "https://github.com/login/oauth/authorize?client_id=fabushi", "status": "pending" }),
                                ),
                                ("GET", "/api/v1/marketplace/oauth/attempts/oauth_att_1") => (
                                    200,
                                    json!({ "attemptId": "oauth_att_1", "status": "completed", "connection": { "appId": "connector:github", "status": "connected" } }),
                                ),
                                ("GET", p) if p.starts_with("/api/v1/hermes/usage") => (
                                    200,
                                    json!({
                                        "days": 7,
                                        "totals": {
                                            "processedTokens": 124500,
                                            "uncachedInput": 82000,
                                            "cachedInput": 21500,
                                            "output": 21000,
                                            "estimatedCostUsd": 0.42,
                                            "sessions": 12,
                                            "userMessages": 34,
                                            "assistantMessages": 36
                                        },
                                        "daily": [
                                            { "date": "2026-11-30", "processedTokens": 60000, "cachedInput": 10000, "estimatedCostUsd": 0.20, "sessions": 6 },
                                            { "date": "2026-12-01", "processedTokens": 64500, "cachedInput": 11500, "estimatedCostUsd": 0.22, "sessions": 6 }
                                        ]
                                    }),
                                ),
                                ("GET", "/api/v1/hermes/cron") => (
                                    200,
                                    json!({ "jobs": [{ "id": "cron_1", "name": "Daily Digest", "schedule": "0 9 * * *", "prompt": "Summarize inbox", "enabled": true }] }),
                                ),
                                ("POST", "/api/v1/hermes/cron") => (
                                    200,
                                    json!({ "job": { "id": "cron_2", "name": "Nightly Check", "schedule": "0 22 * * *", "prompt": "Check CI", "enabled": true } }),
                                ),
                                ("PATCH", "/api/v1/hermes/cron/cron_1") => (
                                    200,
                                    json!({ "job": { "id": "cron_1", "enabled": false } }),
                                ),
                                ("POST", "/api/v1/hermes/cron/cron_1/run") => (
                                    200,
                                    json!({ "ok": true, "runId": "run_99" }),
                                ),
                                ("DELETE", "/api/v1/hermes/cron/cron_1") => (
                                    200,
                                    json!({ "deleted": true }),
                                ),
                                ("GET", "/api/v1/hermes/approvals") => (
                                    200,
                                    json!({ "approvals": [{ "id": "appr_1", "tool_name": "github_create_pr", "summary": "Create PR #12", "risk_tier": "R3", "status": "pending" }] }),
                                ),
                                ("POST", "/api/v1/hermes/approvals/appr_1/decide") => (
                                    200,
                                    json!({ "id": "appr_1", "status": "approved" }),
                                ),
                                ("GET", "/api/v1/tasks") => (
                                    200,
                                    json!({ "tasks": [{ "id": "task_1", "title": "Monitor build", "state": "running", "progress_percent": 60 }] }),
                                ),
                                ("POST", "/api/v1/tasks") => (
                                    200,
                                    json!({ "task": { "id": "task_2", "title": "Nightly audit", "state": "queued" } }),
                                ),
                                ("POST", "/api/v1/tasks/task_1/approve") => (
                                    200,
                                    json!({ "task": { "id": "task_1", "state": "running", "approved": true } }),
                                ),
                                ("GET", "/api/v1/wallet/balance") => (
                                    200,
                                    json!({ "stars": 2500, "credits": 120.5, "currency": "USD" }),
                                ),
                                ("GET", p) if p.starts_with("/api/v1/wallet/transactions") => (
                                    200,
                                    json!({ "transactions": [{ "id": "tx_1", "amount": 500, "kind": "topup", "title": "Stars Top-up" }] }),
                                ),
                                _ => (404, json!({ "error": format!("unhandled {} {}", req.method, req.path) })),
                            };

                            let body_bytes = resp_json.to_string().into_bytes();
                            let header = format!(
                                "HTTP/1.1 {status} OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                                body_bytes.len()
                            );
                            let _ = stream.write_all(header.as_bytes());
                            let _ = stream.write_all(&body_bytes);
                            let _ = stream.flush();
                        }
                    }
                    Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                        thread::sleep(Duration::from_millis(8));
                    }
                    Err(_) => break,
                }
            }
        });

        Self {
            base_url: format!("http://127.0.0.1:{port}"),
            recorded,
            stop,
            handle: Some(handle),
        }
    }
}

impl Drop for MockDesktopV2118Server {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(h) = self.handle.take() {
            let _ = h.join();
        }
    }
}

fn call(host: &MahayanaAndroidHost, method: &str, params: Value) -> Value {
    let raw = host.dispatch_json(
        &json!({
            "id": "t1",
            "method": method,
            "params": params
        })
        .to_string(),
    );
    let v: Value = serde_json::from_str(&raw).expect("valid json");
    assert!(
        v.get("ok").and_then(Value::as_bool).unwrap_or(false),
        "RPC {method} failed: {v}"
    );
    v.get("result").cloned().unwrap_or(Value::Null)
}

#[test]
fn desktop_v2_1_18_marketplace_usage_cron_tasks_approvals_and_wallet_rpcs_roundtrip() {
    let server = MockDesktopV2118Server::start();
    let dir = temp_dir("all_rpcs");
    let host = MahayanaAndroidHost::new(&dir, true).expect("open host");

    call(
        &host,
        "telegram.server.configureEndpoint",
        json!({ "endpoint": server.base_url }),
    );
    call(
        &host,
        "telegram.server.login",
        json!({ "username": "alice", "password": "pw", "deviceName": "AndroidTest" }),
    );

    // 1. Marketplace catalog, connections, connect, probe, disconnect, install agent/skill, OAuth start/poll
    let catalog = call(
        &host,
        "telegram.server.marketplaceCatalog",
        json!({ "q": "github", "kind": "app" }),
    );
    assert_eq!(catalog["totalApps"].as_u64(), Some(1));
    assert_eq!(catalog["apps"][0]["appId"].as_str(), Some("connector:github"));

    let conns = call(&host, "telegram.server.marketplaceConnections", json!({}));
    assert!(conns["connections"].is_array());

    let connected = call(
        &host,
        "telegram.server.marketplaceConnect",
        json!({
            "appId": "connector:github",
            "kind": "connector",
            "name": "GitHub",
            "credential": "ghp_secret"
        }),
    );
    assert_eq!(connected["connection"]["status"].as_str(), Some("connected"));

    let probed = call(
        &host,
        "telegram.server.marketplaceProbe",
        json!({ "appId": "connector:github" }),
    );
    assert_eq!(probed["toolsCount"].as_u64(), Some(16));

    let disconnected = call(
        &host,
        "telegram.server.marketplaceDisconnect",
        json!({ "appId": "connector:github" }),
    );
    assert_eq!(disconnected["disconnected"].as_bool(), Some(true));

    let inst_agent = call(
        &host,
        "telegram.server.marketplaceInstallAgent",
        json!({ "slug": "research-analyst" }),
    );
    assert_eq!(inst_agent["companionChatId"].as_u64(), Some(5001));

    let inst_skill = call(
        &host,
        "telegram.server.marketplaceInstallSkill",
        json!({ "slug": "code-review", "botId": 9101 }),
    );
    assert_eq!(inst_skill["installed"].as_bool(), Some(true));

    let oauth_start = call(
        &host,
        "telegram.server.marketplaceOAuthStart",
        json!({ "connector": "connector:github" }),
    );
    assert_eq!(oauth_start["attemptId"].as_str(), Some("oauth_att_1"));

    let oauth_poll = call(
        &host,
        "telegram.server.marketplaceOAuthPoll",
        json!({ "attemptId": "oauth_att_1" }),
    );
    assert_eq!(oauth_poll["status"].as_str(), Some("completed"));

    // 2. Usage & Credits + Wallet
    let usage = call(&host, "telegram.server.hermesUsage", json!({ "days": 7 }));
    assert_eq!(usage["totals"]["processedTokens"].as_u64(), Some(124500));

    let balance = call(&host, "telegram.server.walletBalance", json!({}));
    assert_eq!(balance["stars"].as_u64(), Some(2500));

    let txs = call(&host, "telegram.server.walletTransactions", json!({ "limit": 10 }));
    assert_eq!(txs["transactions"][0]["id"].as_str(), Some("tx_1"));

    // 3. Cron Routines, Approvals & Background Tasks
    let crons = call(&host, "telegram.server.hermesCronList", json!({}));
    assert_eq!(crons["jobs"][0]["id"].as_str(), Some("cron_1"));

    let created_cron = call(
        &host,
        "telegram.server.hermesCronCreate",
        json!({ "name": "Nightly Check", "schedule": "0 22 * * *", "prompt": "Check CI" }),
    );
    assert_eq!(created_cron["job"]["id"].as_str(), Some("cron_2"));

    let patched_cron = call(
        &host,
        "telegram.server.hermesCronPatch",
        json!({ "id": "cron_1", "enabled": false }),
    );
    assert_eq!(patched_cron["job"]["enabled"].as_bool(), Some(false));

    let run_cron = call(&host, "telegram.server.hermesCronRun", json!({ "id": "cron_1" }));
    assert_eq!(run_cron["ok"].as_bool(), Some(true));

    let del_cron = call(&host, "telegram.server.hermesCronDelete", json!({ "id": "cron_1" }));
    assert_eq!(del_cron["deleted"].as_bool(), Some(true));

    let approvals = call(&host, "telegram.server.hermesApprovalsList", json!({}));
    assert_eq!(approvals["approvals"][0]["id"].as_str(), Some("appr_1"));

    let decided = call(
        &host,
        "telegram.server.hermesApprovalDecide",
        json!({ "id": "appr_1", "approved": true }),
    );
    assert_eq!(decided["status"].as_str(), Some("approved"));

    let tasks = call(&host, "telegram.server.tasksList", json!({}));
    assert_eq!(tasks["tasks"][0]["id"].as_str(), Some("task_1"));

    let created_task = call(
        &host,
        "telegram.server.tasksCreate",
        json!({ "title": "Nightly audit", "prompt": "Run full audit" }),
    );
    assert_eq!(created_task["task"]["id"].as_str(), Some("task_2"));

    let approved_task = call(
        &host,
        "telegram.server.tasksApprove",
        json!({ "taskId": "task_1", "approved": true }),
    );
    assert_eq!(approved_task["task"]["approved"].as_bool(), Some(true));

    // Verify percent-encoding & query parameters hit exact expected routes
    let reqs = server.recorded.lock().unwrap();
    assert!(reqs.iter().any(|r| r.method == "GET" && r.path == "/api/v1/marketplace/catalog?q=github&kind=app"));
    assert!(reqs.iter().any(|r| r.method == "POST" && r.path == "/api/v1/marketplace/oauth/github/start"));

    let _ = std::fs::remove_dir_all(&dir);
}
