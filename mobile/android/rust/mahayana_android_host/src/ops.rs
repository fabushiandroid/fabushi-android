//! Bots (`bots.*` — 7), Unified Workflows & Cron (`workflows.*` — 15), Phone Control / Computers
//! (`computers.*` — 7), Billing (`billing.*` — 11), Marketplace (`marketplace.*` — 7), Vault
//! (`vault.*` — 3), Resilience (`resilience.*` — 6), and App Preferences & Storage (`app.*` — 4).

use base64::Engine as _;
use base64::engine::general_purpose::STANDARD as B64;
use gpui_telegram_client::net::api_computers::try_claim_local_command_execution;
use gpui_telegram_client::net::billing_client::{
    BillingClient, CreateApiKeyRequest, UpsertByokProviderRequest,
};
use gpui_telegram_client::net::fabushi_client::FabushiClient;
use gpui_telegram_client::net::hermes_client::HermesSaveCronRequest;
use gpui_telegram_client::net::http_client::percent_encode_rfc3986;
use gpui_telegram_client::net::proxy::{ClientProxyConfig, ClientProxyType};
use sha2::{Digest, Sha256};
use gpui_telegram_proto::billing::{BillingPaymentRail, CheckoutRequest, RedeemCodeRequest};
use gpui_telegram_proto::computer_contracts::{
    ComputerRunPolicy, RegisterLocalComputerRequest, RemoteComputerCommandResult,
    UpdateComputerPolicyRequest,
};
use gpui_telegram_proto::marketplace::{ConnectMarketplaceAppRequest, StartConnectorOAuthRequest};
use gpui_telegram_proto::miniapp_contracts::{CreateFabushiBotRequest, PatchFabushiBotRequest};
use gpui_telegram_proto::user_vault::{DeviceSyncRequestBody, UserVaultKeyEnvelopeDto};
use opencode_core::draft_journal::FlushReason;
use opencode_core::kernel::classify_http_response;
use reqwest::Method;
use serde_json::{Value, json};
use std::fs;
use std::path::Path;

use crate::state::{
    AndroidHost, HostError, HostResult, opt_bool, opt_i64, opt_str, opt_u64, redact_secrets,
    wire_kind_code, wire_kind_retryable,
};

fn dir_size_bytes(path: &Path) -> u64 {
    let Ok(meta) = fs::metadata(path) else {
        return 0;
    };
    if meta.is_file() {
        return meta.len();
    }
    let Ok(entries) = fs::read_dir(path) else {
        return 0;
    };
    entries
        .flatten()
        .map(|e| dir_size_bytes(&e.path()))
        .sum()
}

pub fn handle_bots_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let token = host.require_token()?;
    let client = host.client();

    match sub {
        "list" => {
            let (fb_res, my_res) = host.runtime.block_on(async {
                tokio::join!(
                    client.http_client.list_fabushi_bots(&token),
                    client.http_client.list_my_bots(&token)
                )
            });
            let fabushi_bots = fb_res.map_err(HostError::from_http)?;
            let my_bots = my_res.unwrap_or_default();
            Ok(json!({
                "fabushi_bots": fabushi_bots,
                "my_bots": my_bots,
            }))
        }
        "create" => {
            let req: CreateFabushiBotRequest = serde_json::from_value(params.clone())
                .map_err(|e| HostError::invalid_params(format!("Invalid bots.create params: {e}")))?;
            let created = host
                .runtime
                .block_on(client.http_client.create_fabushi_bot(&token, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(created).map_err(|e| HostError::internal(e.to_string()))
        }
        "createFromNl" => {
            let prompt = opt_str(params, &["prompt"])
                .ok_or_else(|| HostError::invalid_params("bots.createFromNl requires 'prompt'"))?;
            let resp = host
                .runtime
                .block_on(client.http_client.create_from_natural_language(&token, prompt))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }
        "patch" => {
            let bot_id = opt_u64(params, &["bot_id", "botId"])
                .ok_or_else(|| HostError::invalid_params("bots.patch requires 'bot_id'"))?;
            let req: PatchFabushiBotRequest = serde_json::from_value(params.clone())
                .map_err(|e| HostError::invalid_params(format!("Invalid bots.patch params: {e}")))?;
            let updated = host
                .runtime
                .block_on(client.http_client.patch_fabushi_bot(&token, bot_id, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(updated).map_err(|e| HostError::internal(e.to_string()))
        }
        "profile" => {
            if let Some(username) = opt_str(params, &["username"]) {
                let prof = host
                    .runtime
                    .block_on(client.http_client.get_bot_public_profile(&token, username))
                    .map_err(HostError::from_http)?;
                serde_json::to_value(prof).map_err(|e| HostError::internal(e.to_string()))
            } else if let Some(bot_id) = opt_u64(params, &["bot_id", "botId"]) {
                let bot = host
                    .runtime
                    .block_on(client.http_client.get_fabushi_bot(&token, bot_id))
                    .map_err(HostError::from_http)?;
                serde_json::to_value(bot).map_err(|e| HostError::internal(e.to_string()))
            } else {
                Err(HostError::invalid_params(
                    "bots.profile requires 'bot_id' or 'username'",
                ))
            }
        }
        "setBotModel" => {
            let bot_id = opt_u64(params, &["bot_id", "botId"])
                .ok_or_else(|| HostError::invalid_params("bots.setBotModel requires 'bot_id'"))?;
            let preferred_model = opt_str(params, &["preferred_model", "model"])
                .ok_or_else(|| HostError::invalid_params("bots.setBotModel requires 'preferred_model'"))?;
            let patch_val = json!({
                "preferred_model": preferred_model,
                "thinking_level": opt_str(params, &["thinking_level"]),
            });
            let req: PatchFabushiBotRequest = serde_json::from_value(patch_val)
                .map_err(|e| HostError::internal(e.to_string()))?;
            let updated = host
                .runtime
                .block_on(client.http_client.patch_fabushi_bot(&token, bot_id, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(updated).map_err(|e| HostError::internal(e.to_string()))
        }
        "listModels" => {
            let billing = BillingClient::new(client.http_client.clone()).with_token(token);
            let (hosted_res, byok_res) = host.runtime.block_on(async {
                tokio::join!(billing.list_hosted_models(), billing.list_byok_providers())
            });
            let hosted_models = hosted_res
                .map(|r| r.models)
                .unwrap_or_default();
            let byok_providers = byok_res
                .map(|r| r.providers)
                .unwrap_or_default();
            Ok(json!({
                "hosted_models": hosted_models,
                "byok_providers": byok_providers,
            }))
        }
        other => Err(HostError::invalid_params(format!(
            "Unsupported bots method: bots.{other}"
        ))),
    }
}

pub fn handle_workflows_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let token = host.require_token()?;
    let client = host.client();
    let fc = FabushiClient::new(client.http_client.clone()).with_token(token.clone());

    match sub {
        "list" => {
            let mut qs = Vec::new();
            if let Some(bid) = opt_str(params, &["bot_id", "botId"]) {
                qs.push(format!("bot_id={}", percent_encode_rfc3986(bid)));
            }
            if let Some(en) = opt_bool(params, &["enabled_only", "enabledOnly"]) {
                qs.push(format!("enabled_only={en}"));
            }
            let path = if qs.is_empty() {
                "/api/v1/fabushi/workflows".to_string()
            } else {
                format!("/api/v1/fabushi/workflows?{}", qs.join("&"))
            };
            host.runtime
                .block_on(fc.send_json::<Value, Value>(Method::GET, &path, None))
                .map_err(HostError::from_fabushi)
        }
        "get" => {
            let id = opt_str(params, &["workflow_id", "id"])
                .ok_or_else(|| HostError::invalid_params("workflows.get requires 'workflow_id'"))?;
            let path = format!("/api/v1/fabushi/workflows/{}", percent_encode_rfc3986(id));
            host.runtime
                .block_on(fc.send_json::<Value, Value>(Method::GET, &path, None))
                .map_err(HostError::from_fabushi)
        }
        "create" => host
            .runtime
            .block_on(fc.send_json::<Value, Value>(
                Method::POST,
                "/api/v1/fabushi/workflows",
                Some(params),
            ))
            .map_err(HostError::from_fabushi),
        "update" => {
            let id = opt_str(params, &["workflow_id", "id"])
                .ok_or_else(|| HostError::invalid_params("workflows.update requires 'workflow_id'"))?;
            let path = format!("/api/v1/fabushi/workflows/{}", percent_encode_rfc3986(id));
            host.runtime
                .block_on(fc.send_json::<Value, Value>(Method::PATCH, &path, Some(params)))
                .map_err(HostError::from_fabushi)
        }
        "delete" => {
            let id = opt_str(params, &["workflow_id", "id"])
                .ok_or_else(|| HostError::invalid_params("workflows.delete requires 'workflow_id'"))?;
            let path = format!("/api/v1/fabushi/workflows/{}", percent_encode_rfc3986(id));
            let _ = host
                .runtime
                .block_on(fc.send_json::<Value, Value>(Method::DELETE, &path, None))
                .map_err(HostError::from_fabushi)?;
            Ok(json!({ "deleted": true }))
        }
        "pause" => {
            let id = opt_str(params, &["workflow_id", "id"])
                .ok_or_else(|| HostError::invalid_params("workflows.pause requires 'workflow_id'"))?;
            let path = format!("/api/v1/fabushi/workflows/{}/pause", percent_encode_rfc3986(id));
            host.runtime
                .block_on(fc.send_json::<Value, Value>(Method::POST, &path, Some(&json!({}))))
                .map_err(HostError::from_fabushi)
        }
        "resume" => {
            let id = opt_str(params, &["workflow_id", "id"])
                .ok_or_else(|| HostError::invalid_params("workflows.resume requires 'workflow_id'"))?;
            let path = format!("/api/v1/fabushi/workflows/{}/resume", percent_encode_rfc3986(id));
            host.runtime
                .block_on(fc.send_json::<Value, Value>(Method::POST, &path, Some(&json!({}))))
                .map_err(HostError::from_fabushi)
        }
        "run" => {
            let id = opt_str(params, &["workflow_id", "id"])
                .ok_or_else(|| HostError::invalid_params("workflows.run requires 'workflow_id'"))?;
            let path = format!("/api/v1/fabushi/workflows/{}/run", percent_encode_rfc3986(id));
            let body = json!({
                "dry_run": opt_bool(params, &["dry_run", "dryRun"]).unwrap_or(false),
                "inputs": params.get("inputs").cloned().unwrap_or_else(|| json!({})),
            });
            host.runtime
                .block_on(fc.send_json::<Value, Value>(Method::POST, &path, Some(&body)))
                .map_err(HostError::from_fabushi)
        }
        "listRuns" => {
            let id = opt_str(params, &["workflow_id", "id"])
                .ok_or_else(|| HostError::invalid_params("workflows.listRuns requires 'workflow_id'"))?;
            let limit = opt_u64(params, &["limit"]).unwrap_or(20).clamp(1, 100);
            let path = format!(
                "/api/v1/fabushi/workflows/{}/runs?limit={limit}",
                percent_encode_rfc3986(id)
            );
            let val: Value = host
                .runtime
                .block_on(fc.send_json::<Value, Value>(Method::GET, &path, None))
                .map_err(HostError::from_fabushi)?;
            if val.is_array() {
                Ok(json!({ "runs": val }))
            } else {
                Ok(val)
            }
        }
        "resumeRun" => {
            let run_id = opt_str(params, &["run_id", "runId"])
                .ok_or_else(|| HostError::invalid_params("workflows.resumeRun requires 'run_id'"))?;
            let path = format!(
                "/api/v1/fabushi/workflows/runs/{}/resume",
                percent_encode_rfc3986(run_id)
            );
            let body = json!({
                "approved": opt_bool(params, &["approved"]).unwrap_or(true),
                "note": opt_str(params, &["note"]),
                "inputs": params.get("inputs").cloned().unwrap_or_else(|| json!({})),
            });
            host.runtime
                .block_on(fc.send_json::<Value, Value>(Method::POST, &path, Some(&body)))
                .map_err(HostError::from_fabushi)
        }
        "previewSchedule" => {
            let expression = opt_str(params, &["expression", "schedule", "cron"])
                .ok_or_else(|| HostError::invalid_params("workflows.previewSchedule requires 'expression'"))?;
            let count = opt_u64(params, &["count"]).unwrap_or(5).clamp(1, 50);
            let body = json!({
                "expression": expression,
                "timezone": opt_str(params, &["timezone"]),
                "count": count,
            });
            host.runtime
                .block_on(fc.send_json::<Value, Value>(
                    Method::POST,
                    "/api/v1/fabushi/schedules/preview",
                    Some(&body),
                ))
                .map_err(HostError::from_fabushi)
        }
        "listCron" => {
            let bot_id = opt_u64(params, &["bot_id", "botId"]);
            let jobs = host
                .runtime
                .block_on(client.hermes.list_cron_for_bot(&token, bot_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "jobs": jobs }))
        }
        "saveCron" => {
            let bot_id = opt_u64(params, &["bot_id", "botId"]);
            let req = HermesSaveCronRequest {
                job_id: opt_str(params, &["job_id", "id"]).map(str::to_string),
                name: opt_str(params, &["name"])
                    .ok_or_else(|| HostError::invalid_params("workflows.saveCron requires 'name'"))?
                    .to_string(),
                schedule: opt_str(params, &["schedule", "expression"])
                    .ok_or_else(|| HostError::invalid_params("workflows.saveCron requires 'schedule'"))?
                    .to_string(),
                prompt: opt_str(params, &["prompt"])
                    .ok_or_else(|| HostError::invalid_params("workflows.saveCron requires 'prompt'"))?
                    .to_string(),
                chat_id: opt_i64(params, &["chat_id", "chatId"]),
                bot_id,
                enabled: opt_bool(params, &["enabled"]),
            };
            let saved = host
                .runtime
                .block_on(client.hermes.save_cron_for_bot(&token, bot_id, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(saved).map_err(|e| HostError::internal(e.to_string()))
        }
        "deleteCron" => {
            let job_id = opt_str(params, &["job_id", "id"])
                .ok_or_else(|| HostError::invalid_params("workflows.deleteCron requires 'job_id'"))?;
            let bot_id = opt_u64(params, &["bot_id", "botId"]);
            host.runtime
                .block_on(client.hermes.delete_cron_for_bot(&token, bot_id, job_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "deleted": true }))
        }
        "runCron" => {
            let job_id = opt_str(params, &["job_id", "id"])
                .ok_or_else(|| HostError::invalid_params("workflows.runCron requires 'job_id'"))?;
            let bot_id = opt_u64(params, &["bot_id", "botId"]);
            host.runtime
                .block_on(client.hermes.run_cron_for_bot(&token, bot_id, job_id))
                .map_err(HostError::from_http)
        }
        other => Err(HostError::invalid_params(format!(
            "Unsupported workflows method: workflows.{other}"
        ))),
    }
}

pub fn handle_computers_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    // `claimCommand` is pure in-process At-Most-Once execution fencing (no network token required).
    if sub == "claimCommand" {
        let command_id = opt_str(params, &["command_id", "commandId"])
            .ok_or_else(|| HostError::invalid_params("computers.claimCommand requires 'command_id'"))?;
        let guard = try_claim_local_command_execution(command_id);
        let claimed = guard.is_some();
        // Dropping `guard` immediately moves `command_id` into `recently_completed` (120s TTL),
        // ensuring subsequent duplicate WS/poll deliveries return `claimed: false`.
        drop(guard);
        return Ok(json!({ "claimed": claimed }));
    }

    let token = host.require_token()?;
    let client = host.client();

    match sub {
        "registerLocal" => {
            let device_id = opt_str(params, &["device_id", "deviceId"])
                .map(str::to_string)
                .unwrap_or_else(|| host.state.lock().device_id.clone());
            let display_name = opt_str(params, &["display_name", "displayName"])
                .unwrap_or("Fabushi Android")
                .to_string();
            let ip_address = opt_str(params, &["ip_address", "ipAddress"])
                .unwrap_or("127.0.0.1")
                .to_string();
            let os_name = opt_str(params, &["os_name", "osName"])
                .unwrap_or("Android")
                .to_string();
            let resolution = opt_str(params, &["resolution"])
                .unwrap_or("1080x2400")
                .to_string();
            let req = RegisterLocalComputerRequest {
                device_id,
                display_name,
                ip_address,
                os_name,
                resolution,
            };
            let node = host
                .runtime
                .block_on(client.http_client.register_local_computer(&token, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(node).map_err(|e| HostError::internal(e.to_string()))
        }
        "list" => {
            let list = host
                .runtime
                .block_on(client.http_client.list_computers(&token))
                .map_err(HostError::from_http)?;
            serde_json::to_value(list).map_err(|e| HostError::internal(e.to_string()))
        }
        "updatePolicy" => {
            let node_id = opt_str(params, &["node_id", "nodeId"])
                .ok_or_else(|| HostError::invalid_params("computers.updatePolicy requires 'node_id'"))?;
            let req: UpdateComputerPolicyRequest = serde_json::from_value(params.clone())
                .map_err(|e| HostError::invalid_params(format!("Invalid updatePolicy params: {e}")))?;
            let node = host
                .runtime
                .block_on(client.http_client.update_computer_policy(&token, node_id, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(node).map_err(|e| HostError::internal(e.to_string()))
        }
        "pollCommands" => {
            let commands = host
                .runtime
                .block_on(client.http_client.poll_local_computer_commands(&token))
                .map_err(HostError::from_http)?;
            Ok(json!({ "commands": commands }))
        }
        "approveCommand" => {
            let command_id = opt_str(params, &["command_id", "commandId"])
                .ok_or_else(|| HostError::invalid_params("computers.approveCommand requires 'command_id'"))?;
            let approved = opt_bool(params, &["approved"]).unwrap_or(false);
            let cmd = host
                .runtime
                .block_on(client.http_client.approve_computer_command(&token, command_id, approved))
                .map_err(HostError::from_http)?;
            serde_json::to_value(cmd).map_err(|e| HostError::internal(e.to_string()))
        }
        "completeCommand" => {
            let command_id = opt_str(params, &["command_id", "commandId"])
                .ok_or_else(|| HostError::invalid_params("computers.completeCommand requires 'command_id'"))?
                .to_string();
            let node_id = opt_str(params, &["node_id", "nodeId"])
                .ok_or_else(|| HostError::invalid_params("computers.completeCommand requires 'node_id'"))?
                .to_string();
            let entries: Vec<String> = params
                .get("entries")
                .and_then(Value::as_array)
                .map(|arr| {
                    arr.iter()
                        .filter_map(Value::as_str)
                        .map(str::to_string)
                        .collect()
                })
                .unwrap_or_default();
            let frame_data_url = opt_str(params, &["frame_data_url", "data_url"]).map(str::to_string);
            let device_id = host.state.lock().device_id.clone();
            let res = RemoteComputerCommandResult {
                command_id: command_id.clone(),
                node_id,
                ok: opt_bool(params, &["ok"]).unwrap_or(false),
                exit_code: opt_i64(params, &["exit_code"]).unwrap_or(0) as i32,
                stdout: params
                    .get("stdout")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string(),
                stderr: params
                    .get("stderr")
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string(),
                entries,
                frame_data_url,
                executed_by: format!("android:{device_id}"),
                duration_ms: opt_u64(params, &["duration_ms"]).unwrap_or(0),
            };
            host.runtime
                .block_on(client.http_client.complete_computer_command(&token, &command_id, &res))
                .map_err(HostError::from_http)?;
            Ok(json!({ "completed": true }))
        }
        other => Err(HostError::invalid_params(format!(
            "Unsupported computers method: computers.{other}"
        ))),
    }
}

pub fn handle_billing_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let token = host.require_token()?;
    let client = host.client();
    let billing = BillingClient::new(client.http_client.clone()).with_token(token);

    match sub {
        "plans" => {
            let res = host
                .runtime
                .block_on(billing.get_plans())
                .map_err(HostError::from_billing)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "summary" => {
            let res = host
                .runtime
                .block_on(billing.get_summary())
                .map_err(HostError::from_billing)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "usage" => {
            let (lim_res, go_res) = host
                .runtime
                .block_on(async { tokio::join!(billing.get_usage_limits(), billing.get_go_usage()) });
            let limits = lim_res.map_err(HostError::from_billing)?;
            let go_usage = go_res.ok();
            Ok(json!({
                "limits": limits,
                "go_usage": go_usage,
            }))
        }
        "listByok" => {
            let res = host
                .runtime
                .block_on(billing.list_byok_providers())
                .map_err(HostError::from_billing)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "upsertByok" => {
            let slug = opt_str(params, &["slug", "provider_id", "providerId"])
                .ok_or_else(|| HostError::invalid_params("billing.upsertByok requires 'provider_id'"))?
                .to_string();
            let models: Vec<String> = params
                .get("models")
                .and_then(Value::as_array)
                .map(|arr| {
                    arr.iter()
                        .filter_map(Value::as_str)
                        .map(str::to_string)
                        .collect()
                })
                .unwrap_or_default();
            let req = UpsertByokProviderRequest {
                slug: slug.clone(),
                provider_kind: opt_str(params, &["provider_kind"])
                    .unwrap_or("openai_compatible")
                    .to_string(),
                display_name: opt_str(params, &["display_name", "displayName"]).map(str::to_string),
                base_url: opt_str(params, &["base_url", "baseUrl"])
                    .unwrap_or("https://api.openai.com/v1")
                    .to_string(),
                api_key_secret: opt_str(params, &["api_key_secret", "api_key", "apiKey"])
                    .map(str::to_string),
                send_identity: opt_bool(params, &["send_identity"]).unwrap_or(false),
                models,
                custom_cost: None,
                enabled: opt_bool(params, &["enabled"]).or(Some(true)),
            };
            let res = host
                .runtime
                .block_on(billing.upsert_byok_provider(&req))
                .map_err(HostError::from_billing)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "deleteByok" => {
            let slug = opt_str(params, &["slug", "provider_id", "providerId"])
                .ok_or_else(|| HostError::invalid_params("billing.deleteByok requires 'provider_id'"))?;
            let res = host
                .runtime
                .block_on(billing.delete_byok_provider(slug))
                .map_err(HostError::from_billing)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "listApiKeys" => {
            let res = host.runtime.block_on(billing.list_api_keys()).map_err(HostError::from_billing)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "createApiKey" => {
            let req: CreateApiKeyRequest = serde_json::from_value(params.clone())
                .map_err(|e| HostError::invalid_params(format!("Invalid createApiKey params: {e}")))?;
            let key = host.runtime.block_on(billing.create_api_key(&req)).map_err(HostError::from_billing)?;
            let val = serde_json::to_value(&key).map_err(|e| HostError::internal(e.to_string()))?;
            let plaintext = val
                .get("secret_once")
                .or_else(|| val.get("plaintext_key"))
                .or_else(|| val.get("token"))
                .cloned()
                .unwrap_or(Value::Null);
            let key_prefix = val.get("key_prefix").or_else(|| val.get("prefix")).cloned().unwrap_or(Value::Null);
            Ok(json!({ "key": val, "plaintext_key": plaintext, "secret_once": plaintext, "key_prefix": key_prefix }))
        }
        "revokeApiKey" => {
            let key_id = opt_str(params, &["key_id", "keyId"])
                .ok_or_else(|| HostError::invalid_params("billing.revokeApiKey requires 'key_id'"))?;
            let res = host.runtime.block_on(billing.revoke_api_key(key_id)).map_err(HostError::from_billing)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "checkout" => {
            let kind = opt_str(params, &["kind"]).unwrap_or("subscription");
            let rail: BillingPaymentRail = params
                .get("payment_rail")
                .or_else(|| params.get("rail"))
                .and_then(|v| serde_json::from_value(v.clone()).ok())
                .unwrap_or(BillingPaymentRail::Stripe);
            let plan_id = params.get("plan_id").and_then(|v| serde_json::from_value(v.clone()).ok());
            let amount_usd_micros = opt_i64(params, &["amount_usd_micros"])
                .or_else(|| opt_i64(params, &["amount_cents"]).map(|c| c.saturating_mul(10_000)));
            let req = CheckoutRequest {
                plan_id,
                amount_usd_micros,
                seat_count: opt_u64(params, &["seat_count"]).map(|v| v as u32),
                rail,
                currency: opt_str(params, &["currency"]).map(str::to_string),
                success_url: opt_str(params, &["success_url"]).map(str::to_string),
                cancel_url: opt_str(params, &["cancel_url"]).map(str::to_string),
                idempotency_key: opt_str(params, &["idempotency_key"]).map(str::to_string),
                duration_days: opt_u64(params, &["duration_days"]).map(|v| v as u32),
            };
            let res = if kind == "credits" {
                host.runtime.block_on(billing.checkout_credits(&req)).map_err(HostError::from_billing)?
            } else {
                host.runtime.block_on(billing.checkout_subscription(&req)).map_err(HostError::from_billing)?
            };
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "redeemCode" => {
            let code = opt_str(params, &["code"])
                .ok_or_else(|| HostError::invalid_params("billing.redeemCode requires 'code'"))?
                .to_string();
            let res = host.runtime.block_on(billing.redeem_code(&RedeemCodeRequest { code })).map_err(HostError::from_billing)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        other => Err(HostError::invalid_params(format!("Unsupported billing method: billing.{other}"))),
    }
}

pub fn handle_marketplace_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let token = host.require_token()?;
    let client = host.client();

    match sub {
        "catalog" => {
            let mut resp = host.runtime.block_on(client.http_client.get_marketplace_catalog(&token)).map_err(HostError::from_http)?;
            if let Some(q) = opt_str(params, &["query"]).map(str::to_lowercase) {
                resp.apps.retain(|a| {
                    a.name.to_lowercase().contains(&q)
                        || a.description.to_lowercase().contains(&q)
                        || a.slug.to_lowercase().contains(&q)
                });
            }
            if let Some(cat) = opt_str(params, &["category"]).map(str::to_lowercase) {
                resp.apps.retain(|a| a.category.to_lowercase() == cat);
            }
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }
        "listApps" => {
            let conns = host.runtime.block_on(client.http_client.list_marketplace_connections(&token)).map_err(HostError::from_http)?;
            Ok(json!({ "connections": conns }))
        }
        "connectApp" => {
            let mut obj = params.as_object().cloned().unwrap_or_default();
            if let Some(cfg) = params.get("config").and_then(Value::as_object) {
                for (k, v) in cfg {
                    obj.entry(k.clone()).or_insert_with(|| v.clone());
                }
            }
            for (snake, camel) in [
                ("app_id", "appId"),
                ("account_label", "accountLabel"),
                ("refresh_token", "refreshToken"),
                ("auth_values", "authValues"),
                ("override_url", "overrideUrl"),
            ] {
                if !obj.contains_key(camel) {
                    if let Some(v) = obj.get(snake).cloned() {
                        obj.insert(camel.to_string(), v);
                    }
                }
            }
            let req: ConnectMarketplaceAppRequest = serde_json::from_value(Value::Object(obj))
                .map_err(|e| HostError::invalid_params(format!("Invalid connectApp params: {e}")))?;
            let res = host.runtime.block_on(client.http_client.connect_marketplace_app(&token, &req)).map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "disconnectApp" => {
            let id = opt_str(params, &["connection_id", "app_id", "appId", "id"])
                .ok_or_else(|| HostError::invalid_params("marketplace.disconnectApp requires 'connection_id'"))?;
            host.runtime.block_on(client.http_client.disconnect_marketplace_app(&token, id)).map_err(HostError::from_http)?;
            Ok(json!({ "disconnected": true }))
        }
        "installAgent" => {
            let slug = opt_str(params, &["agent_id", "slug"])
                .ok_or_else(|| HostError::invalid_params("marketplace.installAgent requires 'agent_id'"))?;
            let res = host.runtime.block_on(client.http_client.install_marketplace_agent(&token, slug)).map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "installSkill" => {
            let slug = opt_str(params, &["skill_id", "slug"])
                .ok_or_else(|| HostError::invalid_params("marketplace.installSkill requires 'skill_id'"))?;
            let res = host.runtime.block_on(client.http_client.install_marketplace_skill(&token, slug)).map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "startOAuth" => {
            let app_id = opt_str(params, &["app_id", "appId", "connector"])
                .ok_or_else(|| HostError::invalid_params("marketplace.startOAuth requires 'app_id'"))?;
            let req = StartConnectorOAuthRequest {
                return_url: opt_str(params, &["redirect_uri", "return_url"]).map(str::to_string),
                place: opt_str(params, &["place"]).map(str::to_string),
                custom_client_id: opt_str(params, &["custom_client_id"]).map(str::to_string),
                custom_client_secret: opt_str(params, &["custom_client_secret"]).map(str::to_string),
            };
            let res = host.runtime.block_on(client.http_client.start_connector_oauth(&token, app_id, &req)).map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        other => Err(HostError::invalid_params(format!("Unsupported marketplace method: marketplace.{other}"))),
    }
}

pub fn handle_vault_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let token = host.require_token()?;
    let client = host.client();

    match sub {
        "getEnvelope" => {
            let res = host.runtime.block_on(client.http_client.get_user_vault_envelope(&token)).map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "initEnvelope" => {
            let raw = params.get("envelope").unwrap_or(params);
            let env: UserVaultKeyEnvelopeDto = serde_json::from_value(raw.clone())
                .map_err(|e| HostError::invalid_params(format!("Invalid vault envelope: {e}")))?;
            let res = host.runtime.block_on(client.http_client.put_user_vault_envelope(&token, &env)).map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "requestDeviceSync" => {
            let device_name = opt_str(params, &["device_name", "device_label", "deviceLabel"])
                .unwrap_or("Fabushi Android")
                .to_string();
            let device_public_key_b64 = opt_str(params, &["device_public_key_b64", "public_key_b64"])
                .map(str::to_string)
                .unwrap_or_else(|| {
                    let dev_id = host.state.lock().device_id.clone();
                    let digest = Sha256::digest(format!("fabushi-android-device-sync-pk:{dev_id}").as_bytes());
                    B64.encode(digest)
                });
            let body = DeviceSyncRequestBody { device_name, device_public_key_b64 };
            let res = host.runtime.block_on(client.http_client.device_sync_request(&token, &body)).map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        other => Err(HostError::invalid_params(format!("Unsupported vault method: vault.{other}"))),
    }
}

pub fn handle_resilience_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    match sub {
        "sanitizeError" => {
            let status = opt_u64(params, &["status"]).unwrap_or(500) as u16;
            let body = params.get("body").or_else(|| params.get("message")).and_then(Value::as_str).unwrap_or("");
            let wire = classify_http_response(status, None, body, None).unwrap_or_else(|| {
                opencode_core::kernel::WireError::new(opencode_core::kernel::WireKind::HttpStatus(status), body)
            });
            Ok(json!({
                "kind": format!("{:?}", wire.kind),
                "code": wire_kind_code(&wire.kind),
                "message": redact_secrets(&wire.message),
                "retryable": wire_kind_retryable(&wire.kind),
            }))
        }
        "nextAttempt" => {
            let scope = opt_str(params, &["scope"]).unwrap_or("default").to_string();
            let attempt = host.attempts.lock().entry(scope.clone()).or_default().next();
            Ok(json!({ "scope": scope, "attempt": attempt.0 }))
        }
        "checkAttempt" => {
            let scope = opt_str(params, &["scope"]).unwrap_or("default");
            let attempt = opt_u64(params, &["attempt"]).unwrap_or(0);
            let current = host.attempts.lock().get(scope).is_some_and(|c| c.current().0 == attempt && attempt > 0);
            Ok(json!({ "current": current }))
        }
        "draftSave" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("resilience.draftSave requires 'chat_id'"))?;
            let text = params.get("text").and_then(Value::as_str).unwrap_or("");
            let reply_to = opt_i64(params, &["reply_to", "replyTo"]);
            let now = chrono::Utc::now().timestamp_millis().max(0) as u64;
            let payload = json!({ "text": text, "reply_to": reply_to }).to_string();
            let mut journal = host.drafts.lock();
            journal.record_edit(chat_id.to_string(), payload, now);
            let _ = journal.flush_now(FlushReason::Explicit);
            Ok(json!({ "saved": true }))
        }
        "draftLoad" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("resilience.draftLoad requires 'chat_id'"))?;
            let journal = host.drafts.lock();
            if let Some(entry) = journal.get(&chat_id.to_string()) {
                if !entry.text.is_empty() {
                    if let Ok(v) = serde_json::from_str::<Value>(&entry.text) {
                        return Ok(json!({
                            "text": v.get("text").and_then(Value::as_str),
                            "reply_to": v.get("reply_to").and_then(Value::as_i64),
                            "updated_at_ms": entry.updated_at_ms as i64,
                        }));
                    }
                    return Ok(json!({ "text": entry.text, "reply_to": Value::Null, "updated_at_ms": entry.updated_at_ms as i64 }));
                }
            }
            Ok(json!({ "text": Value::Null, "reply_to": Value::Null, "updated_at_ms": Value::Null }))
        }
        "draftDelete" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("resilience.draftDelete requires 'chat_id'"))?;
            let now = chrono::Utc::now().timestamp_millis().max(0) as u64;
            let mut journal = host.drafts.lock();
            journal.clear_draft(chat_id.to_string(), now);
            let _ = journal.flush_now(FlushReason::Explicit);
            Ok(json!({ "deleted": true }))
        }
        other => Err(HostError::invalid_params(format!("Unsupported resilience method: resilience.{other}"))),
    }
}

fn parse_proxy_config(pv: &Value) -> Result<ClientProxyConfig, HostError> {
    let raw_type = opt_str(pv, &["proxy_type", "type"]).unwrap_or("direct");
    let proxy_type = match raw_type.to_ascii_lowercase().as_str() {
        "direct" | "none" => ClientProxyType::Direct,
        "http" | "https" => ClientProxyType::Http,
        "socks5" | "socks" => ClientProxyType::Socks5,
        other => {
            return Err(HostError::invalid_params(format!(
                "Unsupported proxy type: '{other}' (expected direct, http, or socks5)"
            )));
        }
    };
    let host = opt_str(pv, &["host"]).unwrap_or("").to_string();
    let port = opt_u64(pv, &["port"]).unwrap_or(0) as u16;
    if proxy_type != ClientProxyType::Direct && (host.is_empty() || port == 0) {
        return Err(HostError::invalid_params("Non-direct proxy requires non-empty 'host' and 'port' > 0"));
    }
    Ok(ClientProxyConfig {
        proxy_type,
        host,
        port,
        username: opt_str(pv, &["username"]).map(str::to_string),
        password: opt_str(pv, &["password"]).map(str::to_string),
        fallback_to_direct: opt_bool(pv, &["fallback_to_direct"]).unwrap_or(false),
    })
}

pub fn handle_app_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    match sub {
        "getPreferences" => {
            let prefs = host.state.lock().preferences.clone();
            serde_json::to_value(prefs).map_err(|e| HostError::internal(e.to_string()))
        }
        "setPreferences" => {
            let mut proxy_changed = false;
            let updated_prefs = {
                let mut st = host.state.lock();
                if let Some(v) = opt_str(params, &["theme_mode", "themeMode"]) {
                    st.preferences.theme_mode = v.to_string();
                }
                if let Some(v) = opt_str(params, &["language"]) {
                    st.preferences.language = v.to_string();
                }
                if let Some(v) = opt_bool(params, &["notifications_enabled", "notificationsEnabled"]) {
                    st.preferences.notifications_enabled = v;
                }
                if let Some(v) = opt_bool(params, &["phone_control_enabled", "phoneControlEnabled"]) {
                    st.preferences.phone_control_enabled = v;
                }
                if let Some(pol_val) = params.get("phone_control_policy").or_else(|| params.get("phoneControlPolicy")) {
                    if let Ok(pol) = serde_json::from_value::<ComputerRunPolicy>(pol_val.clone()) {
                        st.preferences.phone_control_policy = pol;
                    }
                }
                if let Some(pv) = params.get("proxy") {
                    proxy_changed = true;
                    st.preferences.proxy = if pv.is_null() { None } else { Some(parse_proxy_config(pv)?) };
                }
                host.save_state(&st)?;
                st.preferences.clone()
            };

            if proxy_changed {
                let client = host.client();
                client.http_client.set_proxy(updated_prefs.proxy.clone()).map_err(HostError::from_http)?;
                client.ws_transport.set_proxy(updated_prefs.proxy.clone());
            }
            serde_json::to_value(updated_prefs).map_err(|e| HostError::internal(e.to_string()))
        }
        "storageStats" => {
            let db_bytes = dir_size_bytes(&host.app_data_dir.join("cache"));
            let media_cache_bytes = dir_size_bytes(&host.app_data_dir.join("media_cache"));
            let cached_chats = host.client().local_store.get_cached_dialog_summaries().len();
            Ok(json!({
                "db_bytes": db_bytes,
                "media_cache_bytes": media_cache_bytes,
                "total_bytes": db_bytes.saturating_add(media_cache_bytes),
                "cached_chats": cached_chats,
            }))
        }
        "clearCache" => {
            let include_media = opt_bool(params, &["include_media", "includeMedia"]).unwrap_or(true);
            let cache_dir = host.app_data_dir.join("cache");
            let media_dir = host.app_data_dir.join("media_cache");
            let before = dir_size_bytes(&cache_dir) + dir_size_bytes(&media_dir);
            host.client().local_store.clear_all();
            if include_media && media_dir.exists() {
                let _ = fs::remove_dir_all(&media_dir);
            }
            let after = dir_size_bytes(&cache_dir) + dir_size_bytes(&media_dir);
            Ok(json!({ "cleared_bytes": before.saturating_sub(after) }))
        }
        other => Err(HostError::invalid_params(format!("Unsupported app method: app.{other}"))),
    }
}
