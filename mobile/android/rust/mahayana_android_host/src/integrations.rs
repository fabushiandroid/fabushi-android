//! OpenCode Integrations & Credentials API (`8f562bf3f2`), Agent Session Controls
//! (`bd73b0117d`), and Chrome Extension PKCE 3-Choice Sign-In Approval (`6daceccba5`).
//!
//! Covers Spec `R12` and `R14`. All handlers are strictly Tier-1 lock-free.

use crate::telegram_ext::{
    authed_http_status_no_wipe, insert_opt_str, insert_opt_val, param_str, param_u64, param_val,
    url_encode_path_segment,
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

fn forward_payload(params: &Value, skip_keys: &[&str]) -> Value {
    if let Some(payload) = param_val(params, &["payload"]).filter(|v| v.is_object()) {
        return payload.clone();
    }
    let mut map = Map::new();
    if let Some(obj) = params.as_object() {
        for (k, v) in obj {
            if matches!(
                k.as_str(),
                "serverEndpoint" | "endpoint" | "authToken" | "token"
            ) || skip_keys.contains(&k.as_str())
            {
                continue;
            }
            map.insert(k.clone(), v.clone());
        }
    }
    Value::Object(map)
}

/// `integrations.*` RPC dispatcher (`/api/v1/integrations*` & `/api/v1/credentials*`).
pub fn handle_integrations_rpc(
    db: &Mutex<Connection>,
    submethod: &str,
    params: &Value,
) -> Result<Value, String> {
    match submethod {
        "list" => call_authed(db, params, "GET", "/api/v1/integrations", None, 20),

        "get" => {
            let id = param_str(params, &["integrationId", "integration_id", "id"])
                .ok_or_else(|| "integrations.get requires 'integrationId'".to_string())?;
            let enc = url_encode_path_segment(id);
            call_authed(db, params, "GET", &format!("/api/v1/integrations/{enc}"), None, 20)
        }

        "wellknown" => {
            let mut body = Map::new();
            let origin = param_str(params, &["origin", "url"])
                .ok_or_else(|| "integrations.wellknown requires 'origin' or 'url'".to_string())?;
            body.insert("origin".into(), Value::String(origin.to_string()));
            body.insert("url".into(), Value::String(origin.to_string()));
            call_authed(
                db,
                params,
                "POST",
                "/api/v1/integrations/wellknown",
                Some(Value::Object(body)),
                20,
            )
        }

        "connectKey" => {
            let id = param_str(params, &["integrationId", "integration_id", "id"])
                .ok_or_else(|| "integrations.connectKey requires 'integrationId'".to_string())?;
            let enc = url_encode_path_segment(id);
            let mut body = Map::new();
            if let Some(k) = param_str(params, &["apiKey", "api_key", "key", "token"]) {
                body.insert("api_key".into(), Value::String(k.to_string()));
                body.insert("apiKey".into(), Value::String(k.to_string()));
            }
            insert_opt_str(&mut body, "base_url", params, &["baseUrl", "base_url"]);
            insert_opt_str(&mut body, "label", params, &["label", "name"]);
            insert_opt_val(&mut body, "metadata", params, &["metadata"]);
            call_authed(
                db,
                params,
                "POST",
                &format!("/api/v1/integrations/{enc}/connect/key"),
                Some(Value::Object(body)),
                25,
            )
        }

        "connectExternal" => {
            let id = param_str(params, &["integrationId", "integration_id", "id"])
                .ok_or_else(|| "integrations.connectExternal requires 'integrationId'".to_string())?;
            let enc = url_encode_path_segment(id);
            let body = forward_payload(params, &["integrationId", "integration_id", "id"]);
            call_authed(
                db,
                params,
                "POST",
                &format!("/api/v1/integrations/{enc}/connect/external"),
                Some(body),
                25,
            )
        }

        "connectOAuth" => {
            let id = param_str(params, &["integrationId", "integration_id", "id"])
                .ok_or_else(|| "integrations.connectOAuth requires 'integrationId'".to_string())?;
            let enc = url_encode_path_segment(id);
            let body = forward_payload(params, &["integrationId", "integration_id", "id"]);
            call_authed(
                db,
                params,
                "POST",
                &format!("/api/v1/integrations/{enc}/connect/oauth"),
                Some(body),
                25,
            )
        }

        "oauthStatus" => {
            let id = param_str(params, &["integrationId", "integration_id", "id"])
                .ok_or_else(|| "integrations.oauthStatus requires 'integrationId'".to_string())?;
            let attempt = param_str(params, &["attemptId", "attempt_id"])
                .ok_or_else(|| "integrations.oauthStatus requires 'attemptId'".to_string())?;
            let enc_id = url_encode_path_segment(id);
            let enc_att = url_encode_path_segment(attempt);
            call_authed(
                db,
                params,
                "GET",
                &format!("/api/v1/integrations/{enc_id}/connect/oauth/{enc_att}"),
                None,
                20,
            )
        }

        "oauthComplete" => {
            let id = param_str(params, &["integrationId", "integration_id", "id"])
                .ok_or_else(|| "integrations.oauthComplete requires 'integrationId'".to_string())?;
            let attempt = param_str(params, &["attemptId", "attempt_id"])
                .ok_or_else(|| "integrations.oauthComplete requires 'attemptId'".to_string())?;
            let enc_id = url_encode_path_segment(id);
            let enc_att = url_encode_path_segment(attempt);
            let body = forward_payload(
                params,
                &["integrationId", "integration_id", "id", "attemptId", "attempt_id"],
            );
            call_authed(
                db,
                params,
                "POST",
                &format!("/api/v1/integrations/{enc_id}/connect/oauth/{enc_att}/complete"),
                Some(body),
                25,
            )
        }

        "listCredentials" => call_authed(db, params, "GET", "/api/v1/credentials", None, 20),

        "activateCredential" => {
            let cid = param_str(params, &["credentialId", "credential_id", "id"])
                .ok_or_else(|| "integrations.activateCredential requires 'credentialId'".to_string())?;
            let enc = url_encode_path_segment(cid);
            call_authed(
                db,
                params,
                "POST",
                &format!("/api/v1/credentials/{enc}/activate"),
                Some(json!({})),
                20,
            )
        }

        "deleteCredential" => {
            let cid = param_str(params, &["credentialId", "credential_id", "id"])
                .ok_or_else(|| "integrations.deleteCredential requires 'credentialId'".to_string())?;
            let enc = url_encode_path_segment(cid);
            call_authed(
                db,
                params,
                "DELETE",
                &format!("/api/v1/credentials/{enc}"),
                None,
                20,
            )
        }

        other => Err(format!("Unsupported integrations method: {other}")),
    }
}

/// `sessions.*` RPC dispatcher (`/api/v1/fabushi/sessions/{id}/*`).
pub fn handle_sessions_rpc(
    db: &Mutex<Connection>,
    submethod: &str,
    params: &Value,
) -> Result<Value, String> {
    let session_id = param_str(params, &["sessionId", "session_id", "id"])
        .ok_or_else(|| format!("sessions.{submethod} requires 'sessionId'"))?;
    let enc = url_encode_path_segment(session_id);
    let body = forward_payload(params, &["sessionId", "session_id", "id"]);

    let suffix = match submethod {
        "fork" => "fork",
        "diff" => "diff",
        "revert" => "revert",
        "unrevert" => "unrevert",
        "takeBack" => "take-back",
        "share" => "share",
        "setMode" => "mode",
        "permissionReply" => "permission-reply",
        "btw" => "btw",
        "goal" => "goal",
        other => return Err(format!("Unsupported sessions method: {other}")),
    };

    call_authed(
        db,
        params,
        "POST",
        &format!("/api/v1/fabushi/sessions/{enc}/{suffix}"),
        Some(body),
        25,
    )
}

/// `extSignIn.*` RPC dispatcher (`/api/v1/fabushi/extension-sign-in/*`, Spec `R14`).
pub fn handle_ext_sign_in_rpc(
    db: &Mutex<Connection>,
    submethod: &str,
    params: &Value,
) -> Result<Value, String> {
    match submethod {
        "listRequests" => call_authed(
            db,
            params,
            "GET",
            "/api/v1/fabushi/extension-sign-in/requests",
            None,
            15,
        ),

        "answer" => {
            let req_id = param_str(params, &["requestId", "request_id", "id"])
                .ok_or_else(|| "extSignIn.answer requires 'requestId'".to_string())?;
            let num = param_u64(params, &["number", "chosenNumber", "chosen_number"])
                .ok_or_else(|| "extSignIn.answer requires numeric 'number'".to_string())?;
            if num > 99 {
                return Err("INVALID_NUMBER: Extension sign-in number must be 0..=99".to_string());
            }
            let enc = url_encode_path_segment(req_id);
            call_authed(
                db,
                params,
                "POST",
                &format!("/api/v1/fabushi/extension-sign-in/requests/{enc}/answer"),
                Some(json!({ "number": num as u8 })),
                15,
            )
        }

        "deny" => {
            let req_id = param_str(params, &["requestId", "request_id", "id"])
                .ok_or_else(|| "extSignIn.deny requires 'requestId'".to_string())?;
            let enc = url_encode_path_segment(req_id);
            let mut body = Map::new();
            insert_opt_str(&mut body, "snooze", params, &["snooze"]);
            call_authed(
                db,
                params,
                "POST",
                &format!("/api/v1/fabushi/extension-sign-in/requests/{enc}/deny"),
                Some(Value::Object(body)),
                15,
            )
        }

        "clearSnooze" => call_authed(
            db,
            params,
            "DELETE",
            "/api/v1/fabushi/extension-sign-in/snooze",
            None,
            15,
        ),

        other => Err(format!("Unsupported extSignIn method: {other}")),
    }
}
