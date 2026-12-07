//! Unified Internal Workflows & Pure-Script Scheduled Execution Engine RPCs
//! (`bhrumom/gpui-fabushi` v2.7.0 @ `2b507d16eb`, Migration V55, Spec `R9`).
//!
//! All `workflows.*` RPCs are strictly Tier-1 lock-free: SQLite `Mutex<Connection>`
//! is held only for the auth snapshot and released prior to blocking HTTP I/O.

use crate::telegram_ext::{
    authed_http_status_no_wipe, insert_opt_bool, insert_opt_str, insert_opt_u64, insert_opt_val,
    param_bool, param_str, param_u64, param_val, url_encode_path_segment, url_encode_query,
};
use rusqlite::Connection;
use serde_json::{json, Map, Value};
use std::sync::Mutex;

fn call_authed(
    db: &Mutex<Connection>,
    params: &Value,
    method: &str,
    path: &str,
    body: Option<Value>,
    timeout_secs: u64,
) -> Result<Value, String> {
    let outcome = authed_http_status_no_wipe(db, params, method, path, body, &[], timeout_secs)?;
    outcome.into_result(path)
}

fn workflow_body_from_params(params: &Value) -> Value {
    if let Some(wf) = param_val(params, &["workflow", "spec", "definition"])
        .filter(|v| v.is_object())
    {
        return wf.clone();
    }
    let mut body = Map::new();
    if let Some(obj) = params.as_object() {
        for (k, v) in obj {
            if matches!(
                k.as_str(),
                "workflowId" | "workflow_id" | "serverEndpoint" | "endpoint" | "authToken" | "token"
            ) {
                continue;
            }
            body.insert(k.clone(), v.clone());
        }
    }
    Value::Object(body)
}

pub fn handle_rpc(db: &Mutex<Connection>, submethod: &str, params: &Value) -> Result<Value, String> {
    match submethod {
        "list" => {
            let mut qs: Vec<String> = Vec::new();
            if let Some(bot_id) = param_str(params, &["botId", "bot_id"]) {
                qs.push(format!("bot_id={}", url_encode_query(bot_id)));
            }
            if let Some(enabled_only) = param_bool(params, &["enabledOnly", "enabled_only"]) {
                qs.push(format!("enabled_only={enabled_only}"));
            }
            let path = if qs.is_empty() {
                "/api/v1/fabushi/workflows".to_string()
            } else {
                format!("/api/v1/fabushi/workflows?{}", qs.join("&"))
            };
            call_authed(db, params, "GET", &path, None, 20)
        }

        "create" => {
            let body = workflow_body_from_params(params);
            call_authed(db, params, "POST", "/api/v1/fabushi/workflows", Some(body), 20)
        }

        "get" => {
            let wf_id = param_str(params, &["workflowId", "workflow_id", "id"])
                .ok_or_else(|| "workflows.get requires 'workflowId'".to_string())?;
            let enc = url_encode_path_segment(wf_id);
            call_authed(
                db,
                params,
                "GET",
                &format!("/api/v1/fabushi/workflows/{enc}"),
                None,
                20,
            )
        }

        "update" => {
            let wf_id = param_str(params, &["workflowId", "workflow_id", "id"])
                .ok_or_else(|| "workflows.update requires 'workflowId'".to_string())?;
            let enc = url_encode_path_segment(wf_id);
            let body = workflow_body_from_params(params);
            call_authed(
                db,
                params,
                "PUT",
                &format!("/api/v1/fabushi/workflows/{enc}"),
                Some(body),
                20,
            )
        }

        "delete" => {
            let wf_id = param_str(params, &["workflowId", "workflow_id", "id"])
                .ok_or_else(|| "workflows.delete requires 'workflowId'".to_string())?;
            let enc = url_encode_path_segment(wf_id);
            call_authed(
                db,
                params,
                "DELETE",
                &format!("/api/v1/fabushi/workflows/{enc}"),
                None,
                20,
            )
        }

        "validate" => {
            let body = workflow_body_from_params(params);
            call_authed(
                db,
                params,
                "POST",
                "/api/v1/fabushi/workflows/validate",
                Some(body),
                20,
            )
        }

        "run" => {
            let wf_id = param_str(params, &["workflowId", "workflow_id", "id"])
                .ok_or_else(|| "workflows.run requires 'workflowId'".to_string())?;
            let enc = url_encode_path_segment(wf_id);
            let mut body = Map::new();
            insert_opt_bool(&mut body, "dry_run", params, &["dryRun", "dry_run"]);
            insert_opt_val(&mut body, "inputs", params, &["inputs"]);
            call_authed(
                db,
                params,
                "POST",
                &format!("/api/v1/fabushi/workflows/{enc}/run"),
                Some(Value::Object(body)),
                30,
            )
        }

        "pause" => {
            let wf_id = param_str(params, &["workflowId", "workflow_id", "id"])
                .ok_or_else(|| "workflows.pause requires 'workflowId'".to_string())?;
            let enc = url_encode_path_segment(wf_id);
            call_authed(
                db,
                params,
                "POST",
                &format!("/api/v1/fabushi/workflows/{enc}/pause"),
                Some(json!({})),
                20,
            )
        }

        "resume" => {
            let wf_id = param_str(params, &["workflowId", "workflow_id", "id"])
                .ok_or_else(|| "workflows.resume requires 'workflowId'".to_string())?;
            let enc = url_encode_path_segment(wf_id);
            call_authed(
                db,
                params,
                "POST",
                &format!("/api/v1/fabushi/workflows/{enc}/resume"),
                Some(json!({})),
                20,
            )
        }

        "listRuns" => {
            let wf_id = param_str(params, &["workflowId", "workflow_id", "id"])
                .ok_or_else(|| "workflows.listRuns requires 'workflowId'".to_string())?;
            let enc = url_encode_path_segment(wf_id);
            let path = if let Some(limit) = param_u64(params, &["limit"]) {
                format!(
                    "/api/v1/fabushi/workflows/{enc}/runs?limit={}",
                    limit.clamp(1, 200)
                )
            } else {
                format!("/api/v1/fabushi/workflows/{enc}/runs")
            };
            call_authed(db, params, "GET", &path, None, 20)
        }

        "getRun" => {
            let run_id = param_str(params, &["runId", "run_id", "id"])
                .ok_or_else(|| "workflows.getRun requires 'runId'".to_string())?;
            let enc = url_encode_path_segment(run_id);
            call_authed(
                db,
                params,
                "GET",
                &format!("/api/v1/fabushi/workflows/runs/{enc}"),
                None,
                20,
            )
        }

        "resumeRun" => {
            let run_id = param_str(params, &["runId", "run_id", "id"])
                .ok_or_else(|| "workflows.resumeRun requires 'runId'".to_string())?;
            let enc = url_encode_path_segment(run_id);
            let mut body = Map::new();
            insert_opt_bool(&mut body, "approved", params, &["approved"]);
            insert_opt_str(&mut body, "decision", params, &["decision"]);
            insert_opt_val(&mut body, "inputs", params, &["inputs"]);
            insert_opt_str(&mut body, "note", params, &["note", "reason"]);
            call_authed(
                db,
                params,
                "POST",
                &format!("/api/v1/fabushi/workflows/runs/{enc}/resume"),
                Some(Value::Object(body)),
                25,
            )
        }

        "previewSchedule" => {
            let mut body = Map::new();
            if let Some(sched) = param_val(params, &["schedule"]) {
                body.insert("schedule".into(), sched.clone());
            } else if let Some(expr) = param_str(params, &["cron", "expression", "scheduleExpr"]) {
                body.insert("schedule".into(), Value::String(expr.to_string()));
            } else {
                return Err("workflows.previewSchedule requires 'schedule'".to_string());
            }
            insert_opt_str(&mut body, "timezone", params, &["timezone", "tz"]);
            insert_opt_u64(&mut body, "count", params, &["count", "limit"]);
            call_authed(
                db,
                params,
                "POST",
                "/api/v1/fabushi/schedules/preview",
                Some(Value::Object(body)),
                15,
            )
        }

        other => Err(format!("Unsupported workflows method: {other}")),
    }
}
