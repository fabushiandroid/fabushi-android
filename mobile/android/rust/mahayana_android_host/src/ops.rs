//! Bots (`bots.*` — 7), Unified Workflows & Cron (`workflows.*` — 15), Phone Control / Computers
//! (`computers.*` — 7), Billing (`billing.*` — 11), Marketplace (`marketplace.*` — 7), Vault
//! (`vault.*` — 3), Resilience (`resilience.*` — 6), and App Preferences & Storage (`app.*` — 4).

use base64::Engine as _;
use base64::engine::general_purpose::STANDARD as B64;
use chrono::{Datelike, Local, TimeZone, Timelike};
use fabushi_harness::activity::{
    BotActivityKind, BotActivityStatus, RecordBotActivityInput,
};
use fabushi_harness::activity_topics::UpsertBotActivityTopicInput;
use fabushi_harness::marketplace::fabushi_marketplace_catalog;
use fabushi_ui_specs::contracts::activity::{
    ActivityFilterKind, ActivityStatusTone, ActivityTopicIconKind,
    classify_activity_topic_icon, classify_activity_topic_status,
    format_activity_day_bucket_ymd, format_activity_step_timestamp_parts,
    format_activity_topic_clipboard_text, truncate_activity_preview,
};
use gpui_telegram_client::net::api_computers::try_claim_local_command_execution;
use gpui_telegram_client::net::billing_client::{
    BillingClient, CreateApiKeyRequest, UpsertByokProviderRequest,
};
use gpui_telegram_client::net::fabushi_client::FabushiClient;
use gpui_telegram_client::net::hermes_client::{
    HermesApprovalDecisionRequest, HermesMemoryMutationRequest, HermesRollbackRequest,
    HermesSaveCronRequest, HermesSaveSkillRequest, HermesSoulDto, HermesUpdateToolsetsRequest,
};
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

fn bundled_catalog_value(query: Option<&str>, category: Option<&str>) -> Value {
    let cat_data = fabushi_marketplace_catalog();
    let mut apps: Vec<Value> = Vec::with_capacity(cat_data.connectors.len() + cat_data.plugins.len());
    for c in &cat_data.connectors {
        apps.push(json!({
            "id": c.id,
            "slug": c.slug,
            "name": c.name,
            "tagline": c.tagline,
            "zhTagline": c.zh_tagline,
            "description": c.description,
            "zhDescription": c.zh_description,
            "category": c.category,
            "kind": "connector",
            "creatorName": c.creator_name,
            "version": "1.0.0",
            "brandHex": c.brand_hex,
            "authKind": c.setup_kind,
            "authLabel": Value::Null,
            "installs": c.installs,
        }));
    }
    for p in &cat_data.plugins {
        apps.push(json!({
            "id": p.id,
            "slug": p.slug,
            "name": p.name,
            "tagline": p.tagline,
            "zhTagline": p.zh_tagline,
            "description": p.description,
            "zhDescription": p.zh_description,
            "category": p.category,
            "kind": "plugin",
            "creatorName": p.creator_name,
            "version": p.version,
            "brandHex": p.brand_hex,
            "transport": p.transport,
            "url": p.url,
            "authKind": p.auth_kind,
            "authLabel": p.auth_label,
            "installs": p.installs,
        }));
    }
    let mut agents: Vec<Value> = cat_data
        .agents
        .iter()
        .filter_map(|a| serde_json::to_value(a).ok())
        .collect();
    let mut skills: Vec<Value> = cat_data
        .skills
        .iter()
        .filter_map(|s| serde_json::to_value(s).ok())
        .collect();

    if let Some(q) = query {
        let ql = q.to_lowercase();
        let matches_val = |v: &Value| {
            let name = v.get("name").and_then(Value::as_str).unwrap_or("").to_lowercase();
            let desc = v.get("description").and_then(Value::as_str).unwrap_or("").to_lowercase();
            let zh_desc = v.get("zhDescription").and_then(Value::as_str).unwrap_or("").to_lowercase();
            let slug = v.get("slug").and_then(Value::as_str).unwrap_or("").to_lowercase();
            name.contains(&ql) || desc.contains(&ql) || zh_desc.contains(&ql) || slug.contains(&ql)
        };
        apps.retain(matches_val);
        agents.retain(matches_val);
        skills.retain(matches_val);
    }
    if let Some(cat) = category {
        let cl = cat.to_lowercase();
        let matches_cat = |v: &Value| {
            v.get("category")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_lowercase()
                == cl
        };
        apps.retain(matches_cat);
        agents.retain(matches_cat);
        skills.retain(matches_cat);
    }
    let total_apps = apps.len();
    let total_connectors = apps
        .iter()
        .filter(|a| a.get("kind").and_then(Value::as_str) == Some("connector"))
        .count();
    let total_plugins = apps.len().saturating_sub(total_connectors);
    json!({
        "apps": apps,
        "agents": agents,
        "skills": skills,
        "connections": [],
        "total_apps": total_apps,
        "total_connectors": total_connectors,
        "total_plugins": total_plugins,
        "total_published_custom": 0,
        "synced_at_ms": chrono::Utc::now().timestamp_millis(),
        "source": "bundled_offline",
    })
}

pub fn handle_marketplace_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let client = host.client();

    if sub == "catalog" {
        let q = opt_str(params, &["query"]);
        let cat = opt_str(params, &["category"]);
        let token_opt = host.state.lock().active_token().map(str::to_string);
        if let Some(token) = token_opt {
            if let Ok(mut resp) = host
                .runtime
                .block_on(client.http_client.get_marketplace_catalog(&token))
            {
                if let Some(q_raw) = q {
                    let ql = q_raw.to_lowercase();
                    resp.apps.retain(|a| {
                        a.name.to_lowercase().contains(&ql)
                            || a.description.to_lowercase().contains(&ql)
                            || a.slug.to_lowercase().contains(&ql)
                    });
                    resp.agents.retain(|a| {
                        a.name.to_lowercase().contains(&ql)
                            || a.description.to_lowercase().contains(&ql)
                            || a.slug.to_lowercase().contains(&ql)
                            || a.title.to_lowercase().contains(&ql)
                    });
                    resp.skills.retain(|s| {
                        s.name.to_lowercase().contains(&ql)
                            || s.description.to_lowercase().contains(&ql)
                            || s.slug.to_lowercase().contains(&ql)
                    });
                }
                if let Some(c_raw) = cat {
                    let cl = c_raw.to_lowercase();
                    resp.apps.retain(|a| a.category.to_lowercase() == cl);
                    resp.agents.retain(|a| a.category.to_lowercase() == cl);
                    resp.skills.retain(|s| s.category.to_lowercase() == cl);
                }
                return serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()));
            }
        }
        return Ok(bundled_catalog_value(q, cat));
    }

    let token = host.require_token()?;

    match sub {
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
        "probeConnection" => {
            let id = opt_str(params, &["app_id", "appId", "connection_id", "id"])
                .ok_or_else(|| HostError::invalid_params("marketplace.probeConnection requires 'app_id'"))?;
            let res = host
                .runtime
                .block_on(client.http_client.probe_marketplace_connection(&token, id))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "disconnectApp" => {
            let id = opt_str(params, &["connection_id", "app_id", "appId", "id"])
                .ok_or_else(|| HostError::invalid_params("marketplace.disconnectApp requires 'connection_id'"))?;
            host.runtime.block_on(client.http_client.disconnect_marketplace_app(&token, id)).map_err(HostError::from_http)?;
            Ok(json!({ "disconnected": true }))
        }
        "deleteMcp" => {
            let id = opt_str(params, &["server_id", "serverId", "id"])
                .ok_or_else(|| HostError::invalid_params("marketplace.deleteMcp requires 'server_id'"))?;
            let res = host
                .runtime
                .block_on(client.http_client.delete_mcp_server(&token, id))
                .map_err(HostError::from_http)?;
            Ok(res)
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
                if let Some(v) = opt_bool(params, &["keep_awake_when_locked", "keepAwakeWhenLocked"]) {
                    st.preferences.keep_awake_when_locked = v;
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
        "checkpointWal" => {
            host.flush_and_checkpoint();
            Ok(json!({ "checkpointed": true }))
        }
        "storageStats" => {
            let db_bytes = dir_size_bytes(&host.app_data_dir.join("cache"));
            let media_cache_bytes = dir_size_bytes(&host.app_data_dir.join("media_cache"));
            let apps_bytes = dir_size_bytes(&host.app_data_dir.join("apps"));
            let cached_chats = host.client().local_store.get_cached_dialog_summaries().len();
            Ok(json!({
                "db_bytes": db_bytes,
                "media_cache_bytes": media_cache_bytes,
                "apps_bytes": apps_bytes,
                "total_bytes": db_bytes.saturating_add(media_cache_bytes).saturating_add(apps_bytes),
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

pub fn handle_hermes_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let token = host.require_token()?;
    let client = host.client();
    let bot_id = opt_u64(params, &["bot_id", "botId"]);

    match sub {
        "getSoul" => {
            let res = host
                .runtime
                .block_on(client.hermes.get_soul(&token, bot_id))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "saveSoul" => {
            let soul = HermesSoulDto {
                bot_id,
                chat_id: opt_i64(params, &["chat_id", "chatId"]),
                persona_name: opt_str(params, &["persona_name", "personaName"])
                    .unwrap_or("")
                    .to_string(),
                content: params
                    .get("content")
                    .or_else(|| params.get("soul_markdown"))
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string(),
                system_prompt: opt_str(params, &["system_prompt", "systemPrompt"]).map(str::to_string),
                welcome_message: opt_str(params, &["welcome_message", "welcomeMessage"]).map(str::to_string),
                model: opt_str(params, &["model", "preferred_model"]).map(str::to_string),
                updated_at_ms: 0,
            };
            let res = host
                .runtime
                .block_on(client.hermes.save_soul(&token, &soul))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "getMemory" => {
            let res = host
                .runtime
                .block_on(client.hermes.get_memory_for_bot(&token, bot_id))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "saveMemory" => {
            let memory_markdown = params
                .get("memory_markdown")
                .or_else(|| params.get("memoryMarkdown"))
                .or_else(|| params.get("content"))
                .and_then(Value::as_str)
                .unwrap_or("");
            let user_markdown = params
                .get("user_markdown")
                .or_else(|| params.get("userMarkdown"))
                .and_then(Value::as_str);
            let res = host
                .runtime
                .block_on(
                    client
                        .hermes
                        .save_memory_for_bot(&token, bot_id, memory_markdown, user_markdown),
                )
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "mutateMemory" => {
            let req: HermesMemoryMutationRequest = serde_json::from_value(params.clone())
                .map_err(|e| HostError::invalid_params(format!("Invalid mutateMemory params: {e}")))?;
            let res = host
                .runtime
                .block_on(client.hermes.mutate_memory_for_bot(&token, bot_id, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "listSkills" => {
            let skills = host
                .runtime
                .block_on(client.hermes.list_skills_for_bot(&token, bot_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "skills": skills }))
        }
        "saveSkill" => {
            let req: HermesSaveSkillRequest = serde_json::from_value(params.clone())
                .map_err(|e| HostError::invalid_params(format!("Invalid saveSkill params: {e}")))?;
            let res = host
                .runtime
                .block_on(client.hermes.save_skill_for_bot(&token, bot_id, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "patchSkill" => {
            let name = opt_str(params, &["name", "skill_name"])
                .ok_or_else(|| HostError::invalid_params("hermes.patchSkill requires 'name'"))?;
            let patch = params.get("patch").unwrap_or(params);
            let res = host
                .runtime
                .block_on(client.hermes.patch_skill_for_bot(&token, bot_id, name, patch))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "deleteSkill" => {
            let name = opt_str(params, &["name", "skill_name"])
                .ok_or_else(|| HostError::invalid_params("hermes.deleteSkill requires 'name'"))?;
            host.runtime
                .block_on(client.hermes.delete_skill_for_bot(&token, bot_id, name))
                .map_err(HostError::from_http)?;
            Ok(json!({ "deleted": true }))
        }
        "approveSkill" => {
            let name = opt_str(params, &["name", "skill_name"])
                .ok_or_else(|| HostError::invalid_params("hermes.approveSkill requires 'name'"))?;
            let res = host
                .runtime
                .block_on(client.hermes.approve_skill_for_bot(&token, bot_id, name))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "listToolsets" => {
            let toolsets = host
                .runtime
                .block_on(client.hermes.list_toolsets_for_bot(&token, bot_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "toolsets": toolsets }))
        }
        "updateToolsets" => {
            let req: HermesUpdateToolsetsRequest = serde_json::from_value(params.clone())
                .map_err(|e| HostError::invalid_params(format!("Invalid updateToolsets params: {e}")))?;
            let toolsets = host
                .runtime
                .block_on(client.hermes.update_toolsets_for_bot(&token, bot_id, &req))
                .map_err(HostError::from_http)?;
            Ok(json!({ "toolsets": toolsets }))
        }
        "getTurnEvents" => {
            let turn_id = opt_str(params, &["turn_id", "turnId"])
                .ok_or_else(|| HostError::invalid_params("hermes.getTurnEvents requires 'turn_id'"))?;
            let events = host
                .runtime
                .block_on(client.hermes.get_turn_events(&token, turn_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "events": events }))
        }
        "listApprovals" => {
            let approvals = host
                .runtime
                .block_on(client.hermes.list_approvals_for_bot(&token, bot_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "approvals": approvals }))
        }
        "decideApproval" => {
            let approval_id = opt_str(params, &["approval_id", "approvalId", "id"])
                .ok_or_else(|| HostError::invalid_params("hermes.decideApproval requires 'approval_id'"))?;
            let decision = opt_str(params, &["decision"])
                .unwrap_or_else(|| {
                    if opt_bool(params, &["approved"]).unwrap_or(false) {
                        "approve"
                    } else {
                        "deny"
                    }
                })
                .to_string();
            let req = HermesApprovalDecisionRequest {
                decision,
                reason: opt_str(params, &["reason", "note"]).map(str::to_string),
            };
            let res = host
                .runtime
                .block_on(client.hermes.decide_approval(&token, approval_id, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        "rollbackTurn" => {
            let req: HermesRollbackRequest = serde_json::from_value(params.clone())
                .map_err(|e| HostError::invalid_params(format!("Invalid rollbackTurn params: {e}")))?;
            let res = host
                .runtime
                .block_on(client.hermes.rollback_turn(&token, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }
        other => Err(HostError::invalid_params(format!(
            "Unsupported hermes method: hermes.{other}"
        ))),
    }
}

fn tone_to_str(tone: ActivityStatusTone) -> &'static str {
    match tone {
        ActivityStatusTone::Completed => "completed",
        ActivityStatusTone::Active => "active",
        ActivityStatusTone::NeedsInput => "needs_input",
        ActivityStatusTone::Failed => "failed",
    }
}

fn icon_to_str(icon: ActivityTopicIconKind) -> &'static str {
    match icon {
        ActivityTopicIconKind::Browser => "browser",
        ActivityTopicIconKind::Terminal => "terminal",
        ActivityTopicIconKind::Workflow => "workflow",
        ActivityTopicIconKind::Routine => "routine",
        ActivityTopicIconKind::Memory => "memory",
        ActivityTopicIconKind::Skill => "skill",
        ActivityTopicIconKind::Checkpoint => "checkpoint",
        ActivityTopicIconKind::Computer => "computer",
        ActivityTopicIconKind::Document => "document",
        ActivityTopicIconKind::General => "general",
    }
}

fn parse_filter_kind(raw: Option<&str>) -> ActivityFilterKind {
    match raw.unwrap_or("all").trim().to_ascii_lowercase().as_str() {
        "active" | "running" => ActivityFilterKind::Active,
        "needs_input" | "needsinput" | "paused" => ActivityFilterKind::NeedsInput,
        "completed" | "done" => ActivityFilterKind::Completed,
        "failed" | "error" => ActivityFilterKind::Failed,
        _ => ActivityFilterKind::All,
    }
}

fn ms_to_local_parts(ms: i64) -> ((i32, u32, u32), u32, u32) {
    let dt = Local
        .timestamp_millis_opt(ms)
        .single()
        .unwrap_or_else(Local::now);
    ((dt.year(), dt.month(), dt.day()), dt.hour(), dt.minute())
}

pub fn handle_activity_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    match sub {
        "listTopics" => {
            let bot_id = opt_str(params, &["bot_id", "botId"])
                .map(str::to_string)
                .or_else(|| opt_u64(params, &["bot_id", "botId"]).map(|v| v.to_string()))
                .ok_or_else(|| HostError::invalid_params("activity.listTopics requires 'bot_id'"))?;
            let filter = parse_filter_kind(opt_str(params, &["filter"]));
            let limit = opt_u64(params, &["limit"]).unwrap_or(50).clamp(1, 200) as usize;
            let is_zh = opt_bool(params, &["is_zh", "isZh"]).unwrap_or(true);

            let threads = host
                .activity_store
                .list_topics_for_bot(&bot_id, limit, is_zh)
                .map_err(|e| HostError::internal(format!("Failed reading activity topics: {e}")))?;

            let now = Local::now();
            let today_ymd = (now.year(), now.month(), now.day());
            let yesterday_ymd = (now - chrono::Duration::days(1))
                .date_naive()
                .let_ymd();

            let mut out_topics = Vec::new();
            for thread in threads {
                let raw_status = thread.topic.status.as_str();
                if !filter.matches_status(raw_status) {
                    continue;
                }
                let multi_step_active = thread.steps.len() > 1;
                let (tone, status_label) =
                    classify_activity_topic_status(raw_status, is_zh, multi_step_active);
                let icon = classify_activity_topic_icon(
                    thread.topic.kind.as_str(),
                    &thread.topic.title,
                    &thread.topic.summary,
                    thread.topic.source_ref.as_deref(),
                );
                let (topic_ymd, _, _) = ms_to_local_parts(thread.topic.updated_at_ms);
                let day_bucket =
                    format_activity_day_bucket_ymd(topic_ymd, today_ymd, Some(yesterday_ymd), is_zh);

                let mut prev_ymd: Option<(i32, u32, u32)> = None;
                let mut steps_json = Vec::with_capacity(thread.steps.len());
                let mut clipboard_steps = Vec::with_capacity(thread.steps.len());
                for step in &thread.steps {
                    let (ymd, hour, minute) = ms_to_local_parts(step.created_at_ms);
                    let ts_label =
                        format_activity_step_timestamp_parts(ymd, hour, minute, prev_ymd, is_zh);
                    prev_ymd = Some(ymd);
                    let (step_tone, step_status_label) =
                        classify_activity_topic_status(step.status.as_str(), is_zh, false);
                    clipboard_steps.push((
                        step.status.as_str().to_string(),
                        step.title.clone(),
                        step.detail.clone(),
                        ts_label.clone(),
                    ));
                    steps_json.push(json!({
                        "event_id": step.event_id,
                        "kind": step.kind.as_str(),
                        "title": step.title,
                        "detail": step.detail,
                        "status": step.status.as_str(),
                        "status_tone": tone_to_str(step_tone),
                        "status_label": step_status_label,
                        "source_ref": step.source_ref,
                        "created_at_ms": step.created_at_ms,
                        "timestamp_label": ts_label,
                    }));
                }

                let clipboard_text = format_activity_topic_clipboard_text(
                    &thread.topic.title,
                    status_label,
                    &thread.topic.summary,
                    &clipboard_steps,
                    is_zh,
                );
                out_topics.push(json!({
                    "topic_id": thread.topic.topic_id,
                    "bot_id": thread.topic.bot_id,
                    "kind": thread.topic.kind.as_str(),
                    "title": thread.topic.title,
                    "summary": thread.topic.summary,
                    "preview": truncate_activity_preview(&thread.topic.summary, 96),
                    "status": raw_status,
                    "status_tone": tone_to_str(tone),
                    "status_label": status_label,
                    "icon": icon_to_str(icon),
                    "day_bucket": day_bucket,
                    "is_scheduled": thread.topic.is_scheduled,
                    "is_synthetic": thread.is_synthetic,
                    "source_ref": thread.topic.source_ref,
                    "created_at_ms": thread.topic.created_at_ms,
                    "updated_at_ms": thread.topic.updated_at_ms,
                    "step_count": steps_json.len(),
                    "steps": steps_json,
                    "clipboard_text": clipboard_text,
                }));
            }

            Ok(json!({
                "bot_id": bot_id,
                "topics": out_topics,
            }))
        }
        "record" => {
            let bot_id = opt_str(params, &["bot_id", "botId"])
                .map(str::to_string)
                .or_else(|| opt_u64(params, &["bot_id", "botId"]).map(|v| v.to_string()))
                .ok_or_else(|| HostError::invalid_params("activity.record requires 'bot_id'"))?;
            let title = opt_str(params, &["title"])
                .ok_or_else(|| HostError::invalid_params("activity.record requires 'title'"))?
                .to_string();
            let kind = BotActivityKind::parse(opt_str(params, &["kind"]).unwrap_or("tool"));
            let status = BotActivityStatus::parse(opt_str(params, &["status"]).unwrap_or("completed"));
            let detail = opt_str(params, &["detail"]).unwrap_or("").to_string();
            let source_ref = opt_str(params, &["source_ref", "sourceRef"]).map(str::to_string);
            let topic_id = opt_str(params, &["topic_id", "topicId"]).map(str::to_string);
            let now_ms = opt_i64(params, &["created_at_ms"])
                .unwrap_or_else(|| chrono::Utc::now().timestamp_millis());

            if let Some(tid) = topic_id.as_deref() {
                let topic_title = opt_str(params, &["topic_title", "topicTitle"]).unwrap_or(&title);
                let _ = host.activity_store.upsert_topic(UpsertBotActivityTopicInput {
                    topic_id: tid.to_string(),
                    bot_id: bot_id.clone(),
                    kind,
                    title: topic_title.to_string(),
                    summary: opt_str(params, &["topic_summary", "topicSummary"])
                        .unwrap_or(&detail)
                        .to_string(),
                    status,
                    is_scheduled: opt_bool(params, &["is_scheduled"]).unwrap_or(false),
                    source_ref: source_ref.clone(),
                    created_at_ms: Some(now_ms),
                    updated_at_ms: Some(now_ms),
                });
            }

            let rec = host
                .activity_store
                .record(RecordBotActivityInput {
                    bot_id,
                    kind,
                    title,
                    detail,
                    status,
                    source_ref,
                    topic_id,
                    created_at_ms: Some(now_ms),
                })
                .map_err(|e| HostError::internal(format!("Failed recording activity: {e}")))?;
            serde_json::to_value(rec).map_err(|e| HostError::internal(e.to_string()))
        }
        "deleteTopic" => {
            let bot_id = opt_str(params, &["bot_id", "botId"])
                .map(str::to_string)
                .or_else(|| opt_u64(params, &["bot_id", "botId"]).map(|v| v.to_string()))
                .ok_or_else(|| HostError::invalid_params("activity.deleteTopic requires 'bot_id'"))?;
            let topic_id = opt_str(params, &["topic_id", "topicId"])
                .ok_or_else(|| HostError::invalid_params("activity.deleteTopic requires 'topic_id'"))?;
            let mut deleted = host
                .activity_store
                .delete_topic(&bot_id, topic_id)
                .map_err(|e| HostError::internal(format!("Failed deleting activity topic: {e}")))?;
            if let Some(arr) = params.get("event_ids").and_then(Value::as_array) {
                let ids: Vec<String> = arr
                    .iter()
                    .filter_map(Value::as_str)
                    .map(str::to_string)
                    .collect();
                if !ids.is_empty() {
                    deleted += host
                        .activity_store
                        .delete_events_for_bot(&bot_id, &ids)
                        .unwrap_or(0);
                }
            }
            Ok(json!({ "deleted": deleted }))
        }
        "clearForBot" => {
            let bot_id = opt_str(params, &["bot_id", "botId"])
                .map(str::to_string)
                .or_else(|| opt_u64(params, &["bot_id", "botId"]).map(|v| v.to_string()))
                .ok_or_else(|| HostError::invalid_params("activity.clearForBot requires 'bot_id'"))?;
            let deleted = host
                .activity_store
                .clear_for_bot(&bot_id)
                .map_err(|e| HostError::internal(format!("Failed clearing bot activity: {e}")))?;
            Ok(json!({ "deleted": deleted }))
        }
        other => Err(HostError::invalid_params(format!(
            "Unsupported activity method: activity.{other}"
        ))),
    }
}

trait NaiveDateExt {
    fn let_ymd(&self) -> (i32, u32, u32);
}

impl NaiveDateExt for chrono::NaiveDate {
    fn let_ymd(&self) -> (i32, u32, u32) {
        (self.year(), self.month(), self.day())
    }
}

