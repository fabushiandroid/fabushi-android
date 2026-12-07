//! Account-scoped SQLite WAL persistence for local assist, browser takeover,
//! connector reconnect, and diagnostic error cards (`local_chat_messages`, `v2.1.25`).
//!
//! Guarantees:
//! - Recursive stripping of `UI_VAULT_SECRET_FIELDS` & credential keys before SQLite write
//! - Distinct multi-takeover card IDs (never overwriting completed/terminal cards)
//! - Chronological remote-anchor ordering (`anchor > 0` ascending, `anchor == 0` trailing)
//! - Atomic multi-account isolation & `clearAccount` wipe

use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Value};

pub const VALID_CARD_KINDS: [&str; 7] = [
    "QrLogin",
    "VaultLogin",
    "ReuseConfirm",
    "ClickCaptcha",
    "BrowserLivePreview",
    "ConnectorAction",
    "ErrorCard",
];

pub fn init_schema(conn: &Connection) -> Result<(), String> {
    crate::ensure_schema_bit(conn, crate::SCHEMA_BIT_LOCAL_CARDS, init_schema_inner)
}

fn init_schema_inner(conn: &Connection) -> Result<(), String> {
    conn.execute_batch(
        "CREATE TABLE IF NOT EXISTS local_chat_messages (
            account_id TEXT NOT NULL,
            chat_id TEXT NOT NULL,
            card_id TEXT NOT NULL,
            card_kind TEXT NOT NULL,
            anchor_remote_msg_id INTEGER NOT NULL DEFAULT 0,
            payload_json TEXT NOT NULL,
            status TEXT NOT NULL,
            created_at_ms INTEGER NOT NULL,
            updated_at_ms INTEGER NOT NULL,
            PRIMARY KEY (account_id, card_id)
        );
        CREATE INDEX IF NOT EXISTS idx_local_chat_messages_order
            ON local_chat_messages(
                account_id,
                chat_id,
                anchor_remote_msg_id ASC,
                created_at_ms ASC,
                card_id ASC
            );",
    )
    .map_err(|e| format!("Failed to initialize local_chat_messages schema: {e}"))
}

fn normalize_card_kind(raw: &str) -> Result<&'static str, String> {
    let trimmed = raw.trim();
    for &valid in &VALID_CARD_KINDS {
        if valid.eq_ignore_ascii_case(trimmed) {
            return Ok(valid);
        }
    }
    let compact: String = trimmed
        .chars()
        .filter(|c| *c != '_' && *c != '-')
        .map(|c| c.to_ascii_lowercase())
        .collect();
    match compact.as_str() {
        "qrlogin" => Ok("QrLogin"),
        "vaultlogin" => Ok("VaultLogin"),
        "reuseconfirm" => Ok("ReuseConfirm"),
        "clickcaptcha" => Ok("ClickCaptcha"),
        "browserlivepreview" => Ok("BrowserLivePreview"),
        "connectoraction" => Ok("ConnectorAction"),
        "errorcard" => Ok("ErrorCard"),
        _ => Err(format!(
            "INVALID_CARD_KIND: Unsupported cardKind '{trimmed}'; expected one of {}",
            VALID_CARD_KINDS.join(", ")
        )),
    }
}

pub fn is_terminal_status(status: &str) -> bool {
    matches!(
        status.trim().to_ascii_lowercase().as_str(),
        "completed" | "resolved" | "dismissed" | "cancelled" | "canceled" | "expired" | "failed"
    )
}

fn normalize_field_key(key: &str) -> String {
    key.chars()
        .filter(|c| *c != '_' && *c != '-')
        .map(|c| c.to_ascii_lowercase())
        .collect()
}

fn split_identifier_words(raw_key: &str) -> Vec<String> {
    let chars: Vec<char> = raw_key.chars().collect();
    let mut words: Vec<String> = Vec::new();
    let mut cur = String::new();
    for (idx, &ch) in chars.iter().enumerate() {
        if ch == '_' || ch == '-' || ch == '.' || ch == ' ' {
            if !cur.is_empty() {
                words.push(std::mem::take(&mut cur));
            }
            continue;
        }
        if ch.is_ascii_uppercase() && !cur.is_empty() {
            let prev = chars[idx - 1];
            let next_is_lower = chars.get(idx + 1).is_some_and(|c| c.is_ascii_lowercase());
            if prev.is_ascii_lowercase()
                || prev.is_ascii_digit()
                || (prev.is_ascii_uppercase() && next_is_lower)
            {
                words.push(std::mem::take(&mut cur));
            }
        }
        cur.push(ch.to_ascii_lowercase());
    }
    if !cur.is_empty() {
        words.push(cur);
    }
    words
}

fn is_boolean_indicator_prefix(raw_key: &str, norm: &str) -> bool {
    const PREFIXES: &[&str] = &[
        "has", "is", "require", "requires", "need", "needs", "allow", "enable", "enabled", "use",
        "uses", "with", "without", "supports", "show", "hide", "can",
    ];
    for p in PREFIXES {
        if let Some(rest_norm) = norm.strip_prefix(p) {
            if !rest_norm.is_empty() {
                // Confirm word boundary in raw_key (e.g. `has_totp`, `hasTotp`, `is_secret`, `requirePassword`)
                let p_len = p.len();
                let b = raw_key.as_bytes();
                if b.len() > p_len && b[..p_len].eq_ignore_ascii_case(p.as_bytes()) {
                    let next = b[p_len];
                    if next == b'_' || next == b'-' || next.is_ascii_uppercase() {
                        return true;
                    }
                }
            }
        }
    }
    false
}

fn is_exact_secret_field(norm: &str) -> bool {
    matches!(
        norm,
        "password"
            | "passwd"
            | "passphrase"
            | "secret"
            | "token"
            | "pin"
            | "passcode"
            | "otp"
            | "totp"
            | "cvv"
            | "cvc"
            | "cvv2"
            | "cvc2"
            | "securitycode"
            | "totpcode"
            | "otpcode"
            | "pincode"
            | "mfacode"
            | "authcode"
            | "recoverycode"
            | "backupcode"
            | "passwordconfirm"
            | "passphraseconfirm"
            | "tokenvalue"
            | "secretvalue"
            | "apikeyvalue"
            | "privatekey"
            | "apikey"
            | "accesstoken"
            | "refreshtoken"
            | "sessiontoken"
            | "clientsecret"
            | "credential"
            | "authorization"
            | "creditcard"
            | "cardnumber"
            | "pan"
            | "secretkey"
            | "secretonce"
            | "signingkey"
            | "apikeysecret"
            | "purchasetoken"
    )
}

fn is_always_secret_field(key: &str, val: &Value) -> bool {
    let norm = normalize_field_key(key);
    if is_exact_secret_field(&norm) {
        return true;
    }
    // Preserve safe non-secret boolean metadata flags like `has_totp: true`, `hasTotp: true`,
    // `is_secret: false`, `require_password: true`, `needs_totp: true`.
    if matches!(val, Value::Bool(_)) && is_boolean_indicator_prefix(key, &norm) {
        return false;
    }
    if norm.ends_with("password")
        || norm.ends_with("passwd")
        || norm.ends_with("passphrase")
        || norm.ends_with("secret")
        || norm.ends_with("token")
        || norm.ends_with("apikey")
        || norm.ends_with("privatekey")
        || norm.ends_with("passcode")
        || norm.ends_with("totp")
        || norm.ends_with("securitycode")
        || norm.ends_with("totpcode")
        || norm.ends_with("passwordconfirm")
        || norm.ends_with("passphraseconfirm")
        || norm.ends_with("tokenvalue")
        || norm.ends_with("secretvalue")
        || norm.ends_with("apikeyvalue")
        || norm.ends_with("recoverycode")
        || norm.ends_with("backupcode")
    {
        return true;
    }

    // Word-segmented checks for short/ambiguous qualifiers so `card_cvv2`/`sms_otp_code`/
    // `wallet_pin_code`/`user_mfa_code`/`oauth_auth_code` are stripped while safe words
    // like `desktop`, `spin`, `spin_code`, and `refresh_token_preserved` stay intact.
    let words = split_identifier_words(key);
    if let Some(last) = words.last().map(String::as_str) {
        if matches!(
            last,
            "cvv"
                | "cvc"
                | "cvv2"
                | "cvc2"
                | "pin"
                | "otp"
                | "totp"
                | "totpcode"
                | "otpcode"
                | "pincode"
                | "mfacode"
                | "authcode"
                | "recoverycode"
                | "backupcode"
                | "passwordconfirm"
                | "passphraseconfirm"
                | "tokenvalue"
                | "secretvalue"
                | "apikeyvalue"
        ) {
            return true;
        }
    }
    if words.len() >= 2 {
        let pair = (
            words[words.len() - 2].as_str(),
            words[words.len() - 1].as_str(),
        );
        if matches!(
            pair,
            ("totp", "code")
                | ("otp", "code")
                | ("pin", "code")
                | ("mfa", "code")
                | ("auth", "code")
                | ("recovery", "code")
                | ("backup", "code")
                | ("password", "confirm")
                | ("passphrase", "confirm")
                | ("token", "value")
                | ("secret", "value")
                | ("apikey", "value")
        ) {
            return true;
        }
    }
    if words.len() >= 3 {
        let triple = (
            words[words.len() - 3].as_str(),
            words[words.len() - 2].as_str(),
            words[words.len() - 1].as_str(),
        );
        if triple == ("api", "key", "value") {
            return true;
        }
    }
    false
}

fn looks_like_card_payment_object(map: &serde_json::Map<String, Value>) -> bool {
    map.keys().any(|k| {
        let norm = normalize_field_key(k);
        matches!(
            norm.as_str(),
            "nameoncard"
                | "expiry"
                | "expiration"
                | "securitycode"
                | "cvv"
                | "cvc"
                | "cvv2"
                | "cvc2"
                | "cardtype"
                | "billingzip"
                | "cardholder"
        )
    })
}

/// Recursively removes all secret/credential keys (`UI_VAULT_SECRET_FIELDS` + extended secret keys)
/// from `val` before persistence to SQLite WAL. Returns `true` if any key was stripped.
pub fn strip_secret_fields_recursive(val: &mut Value, strip_number_field: bool) -> bool {
    match val {
        Value::Object(map) => {
            let mut stripped = false;
            let strip_num_here = strip_number_field || looks_like_card_payment_object(map);
            let keys_to_remove: Vec<String> = map
                .iter()
                .filter(|(k, v)| {
                    let norm = normalize_field_key(k);
                    is_always_secret_field(k, v) || (strip_num_here && norm == "number")
                })
                .map(|(k, _)| k.clone())
                .collect();
            for k in keys_to_remove {
                map.remove(&k);
                stripped = true;
            }
            for child in map.values_mut() {
                if strip_secret_fields_recursive(child, strip_number_field) {
                    stripped = true;
                }
            }
            stripped
        }
        Value::Array(arr) => {
            let mut stripped = false;
            for item in arr.iter_mut() {
                if strip_secret_fields_recursive(item, strip_number_field) {
                    stripped = true;
                }
            }
            stripped
        }
        _ => false,
    }
}

fn parse_and_sanitize_payload(raw_val: Option<&Value>, card_kind: &str) -> Result<(Value, String, bool), String> {
    let mut parsed = match raw_val {
        None | Some(Value::Null) => json!({}),
        Some(Value::String(s)) => {
            if s.trim().is_empty() {
                json!({})
            } else {
                serde_json::from_str::<Value>(s)
                    .map_err(|e| format!("Invalid payloadJson string: {e}"))?
            }
        }
        Some(other) => other.clone(),
    };
    let strip_number = card_kind == "VaultLogin";
    let stripped = strip_secret_fields_recursive(&mut parsed, strip_number);
    let serialized = serde_json::to_string(&parsed)
        .map_err(|e| format!("Failed serializing sanitized payloadJson: {e}"))?;
    Ok((parsed, serialized, stripped))
}

fn card_row_to_json(
    account_id: &str,
    chat_id: &str,
    card_id: &str,
    card_kind: &str,
    anchor_remote_msg_id: i64,
    payload_json: &str,
    status: &str,
    created_at_ms: i64,
    updated_at_ms: i64,
) -> Value {
    let payload: Value = serde_json::from_str(payload_json).unwrap_or_else(|_| json!({}));
    json!({
        "accountId": account_id,
        "chatId": chat_id,
        "cardId": card_id,
        "cardKind": card_kind,
        "anchorRemoteMsgId": anchor_remote_msg_id,
        "payloadJson": payload_json,
        "payload": payload,
        "status": status,
        "terminal": is_terminal_status(status),
        "createdAtMs": created_at_ms,
        "updatedAtMs": updated_at_ms,
    })
}

/// Reconciles sorted local cards against an ascending list of remote server message IDs
/// using Desktop `shell_truth.rs` 4-pass anchoring semantics (`anchor == 0` stays trailing!).
pub fn reconcile_cards_with_remote_ids(cards: &[Value], remote_msg_ids: &[i64]) -> Vec<Value> {
    if remote_msg_ids.is_empty() {
        return cards.to_vec();
    }
    let mut sorted_remote = remote_msg_ids.to_vec();
    sorted_remote.sort_unstable();
    sorted_remote.dedup();

    let first_remote = sorted_remote[0];
    let mut placed = vec![false; cards.len()];
    let mut timeline: Vec<Value> = Vec::with_capacity(cards.len() + sorted_remote.len());

    // Pass 1: Pre-window anchored cards (`anchor > 0 && anchor < first_remote`)
    for (idx, card) in cards.iter().enumerate() {
        let anchor = card["anchorRemoteMsgId"].as_i64().unwrap_or(0);
        if anchor > 0 && anchor < first_remote {
            timeline.push(json!({ "type": "local_card", "card": card }));
            placed[idx] = true;
        }
    }

    // Pass 2: Interleaved with remote messages (exact anchor OR deleted-anchor gap `s_id < anchor < next_id`)
    for (s_idx, &s_id) in sorted_remote.iter().enumerate() {
        timeline.push(json!({ "type": "remote_message", "remoteMsgId": s_id }));
        let next_id = sorted_remote.get(s_idx + 1).copied();
        for (idx, card) in cards.iter().enumerate() {
            if placed[idx] {
                continue;
            }
            let anchor = card["anchorRemoteMsgId"].as_i64().unwrap_or(0);
            if anchor <= 0 {
                continue;
            }
            let in_gap = match next_id {
                Some(next) => anchor == s_id || (anchor > s_id && anchor < next),
                None => anchor >= s_id,
            };
            if in_gap {
                timeline.push(json!({ "type": "local_card", "card": card }));
                placed[idx] = true;
            }
        }
    }

    // Pass 4: Trailing (including `anchor == 0` and any remaining unplaced)
    for (idx, card) in cards.iter().enumerate() {
        if !placed[idx] {
            timeline.push(json!({ "type": "local_card", "card": card }));
        }
    }

    timeline
}

pub fn handle_rpc(conn: &Connection, submethod: &str, params: &Value) -> Result<Value, String> {
    init_schema(conn)?;
    match submethod {
        "upsert" => {
            let account_id = req_account_id(params)?;
            let chat_id = req_chat_id(params)?;
            let card_kind_raw = params
                .get("cardKind")
                .or_else(|| params.get("card_kind"))
                .and_then(Value::as_str)
                .ok_or_else(|| "localCards.upsert requires 'cardKind'".to_string())?;
            let card_kind = normalize_card_kind(card_kind_raw)?;
            let status = params
                .get("status")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or("AwaitingUser");
            let anchor_remote_msg_id = params
                .get("anchorRemoteMsgId")
                .or_else(|| params.get("anchor_remote_msg_id"))
                .and_then(|v| {
                    v.as_i64()
                        .or_else(|| v.as_u64().and_then(|u| i64::try_from(u).ok()))
                        .or_else(|| v.as_str().and_then(|s| s.trim().parse::<i64>().ok()))
                })
                .unwrap_or(0)
                .max(0);
            let allow_overwrite_terminal = params
                .get("allowOverwriteTerminal")
                .or_else(|| params.get("allow_overwrite_terminal"))
                .and_then(Value::as_bool)
                .unwrap_or(false);

            let (sanitized_val, payload_str, secrets_stripped) = parse_and_sanitize_payload(
                params
                    .get("payloadJson")
                    .or_else(|| params.get("payload_json"))
                    .or_else(|| params.get("payload")),
                card_kind,
            )?;

            let now = params
                .get("createdAtMs")
                .or_else(|| params.get("created_at_ms"))
                .and_then(Value::as_i64)
                .unwrap_or_else(|| chrono::Utc::now().timestamp_millis());
            let updated_now = chrono::Utc::now().timestamp_millis();

            let requested_card_id = params
                .get("cardId")
                .or_else(|| params.get("card_id"))
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty());

            let mut preserved_terminal_card_id: Option<String> = None;
            let final_card_id = match requested_card_id {
                Some(cid) => {
                    let existing_status: Option<String> = conn
                        .query_row(
                            "SELECT status FROM local_chat_messages WHERE account_id = ?1 AND card_id = ?2",
                            params![account_id, cid],
                            |r| r.get(0),
                        )
                        .optional()
                        .map_err(|e| e.to_string())?;
                    if let Some(prev) = existing_status {
                        if is_terminal_status(&prev) && !allow_overwrite_terminal {
                            // Multi-takeover & historical terminal-card immutability (E11):
                            // NEVER overwrite a completed/terminal card in place regardless of
                            // incoming status — preserve historical card and allocate a new ID!
                            preserved_terminal_card_id = Some(cid.to_string());
                            format!("{cid}_takeover_{}", uuid::Uuid::new_v4().simple())
                        } else {
                            cid.to_string()
                        }
                    } else {
                        cid.to_string()
                    }
                }
                None => format!(
                    "card_{}_{}",
                    card_kind.to_ascii_lowercase(),
                    uuid::Uuid::new_v4().simple()
                ),
            };

            let existing_created: Option<i64> = conn
                .query_row(
                    "SELECT created_at_ms FROM local_chat_messages WHERE account_id = ?1 AND card_id = ?2",
                    params![account_id, final_card_id],
                    |r| r.get(0),
                )
                .optional()
                .map_err(|e| e.to_string())?;
            let created_at_ms = existing_created.unwrap_or(now);

            conn.execute(
                "INSERT INTO local_chat_messages
                    (account_id, chat_id, card_id, card_kind, anchor_remote_msg_id, payload_json, status, created_at_ms, updated_at_ms)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
                 ON CONFLICT(account_id, card_id) DO UPDATE SET
                    chat_id = excluded.chat_id,
                    card_kind = excluded.card_kind,
                    anchor_remote_msg_id = excluded.anchor_remote_msg_id,
                    payload_json = excluded.payload_json,
                    status = excluded.status,
                    updated_at_ms = excluded.updated_at_ms",
                params![
                    account_id,
                    chat_id,
                    final_card_id,
                    card_kind,
                    anchor_remote_msg_id,
                    payload_str,
                    status,
                    created_at_ms,
                    updated_now,
                ],
            )
            .map_err(|e| e.to_string())?;

            let card = json!({
                "accountId": account_id,
                "chatId": chat_id,
                "cardId": final_card_id,
                "cardKind": card_kind,
                "anchorRemoteMsgId": anchor_remote_msg_id,
                "payloadJson": payload_str,
                "payload": sanitized_val,
                "status": status,
                "terminal": is_terminal_status(status),
                "createdAtMs": created_at_ms,
                "updatedAtMs": updated_now,
            });
            let mut out = json!({
                "upserted": true,
                "cardId": final_card_id,
                "secretsStripped": secrets_stripped,
                "card": card,
            });
            if let Some(preserved) = preserved_terminal_card_id {
                out["preservedTerminalCardId"] = Value::String(preserved);
            }
            Ok(out)
        }

        "list" => {
            let account_id = req_account_id(params)?;
            let chat_id = req_chat_id(params)?;
            let filter_status = params
                .get("status")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty());
            let filter_kind = match params
                .get("cardKind")
                .or_else(|| params.get("card_kind"))
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
            {
                Some(k) => Some(normalize_card_kind(k)?),
                None => None,
            };

            let mut stmt = conn
                .prepare(
                    "SELECT card_id, card_kind, anchor_remote_msg_id, payload_json, status, created_at_ms, updated_at_ms
                     FROM local_chat_messages
                     WHERE account_id = ?1 AND chat_id = ?2
                     ORDER BY
                        CASE WHEN anchor_remote_msg_id > 0 THEN 0 ELSE 1 END ASC,
                        anchor_remote_msg_id ASC,
                        created_at_ms ASC,
                        card_id ASC",
                )
                .map_err(|e| e.to_string())?;

            let rows = stmt
                .query_map(params![account_id, chat_id], |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, i64>(2)?,
                        r.get::<_, String>(3)?,
                        r.get::<_, String>(4)?,
                        r.get::<_, i64>(5)?,
                        r.get::<_, i64>(6)?,
                    ))
                })
                .map_err(|e| e.to_string())?;

            let mut cards = Vec::new();
            for row_res in rows {
                let (card_id, card_kind, anchor, payload_json, status, created, updated) =
                    row_res.map_err(|e| e.to_string())?;
                if let Some(fs) = filter_status {
                    if !status.eq_ignore_ascii_case(fs) {
                        continue;
                    }
                }
                if let Some(fk) = filter_kind {
                    if card_kind != fk {
                        continue;
                    }
                }
                cards.push(card_row_to_json(
                    account_id,
                    &chat_id,
                    &card_id,
                    &card_kind,
                    anchor,
                    &payload_json,
                    &status,
                    created,
                    updated,
                ));
            }

            let mut out = json!({
                "accountId": account_id,
                "chatId": chat_id,
                "count": cards.len(),
                "cards": cards,
            });
            if let Some(remote_arr) = params
                .get("remoteMsgIds")
                .or_else(|| params.get("remote_msg_ids"))
                .and_then(Value::as_array)
            {
                let remote_ids: Vec<i64> = remote_arr.iter().filter_map(Value::as_i64).collect();
                let timeline = reconcile_cards_with_remote_ids(
                    out["cards"].as_array().map(Vec::as_slice).unwrap_or(&[]),
                    &remote_ids,
                );
                out["reconciledTimeline"] = Value::Array(timeline);
            }
            Ok(out)
        }

        "updateStatus" => {
            let account_id = req_account_id(params)?;
            let card_id = params
                .get("cardId")
                .or_else(|| params.get("card_id"))
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "localCards.updateStatus requires 'cardId'".to_string())?;
            let status = params
                .get("status")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "localCards.updateStatus requires 'status'".to_string())?;

            let existing: Option<(String, String, i64, String, String, i64)> = conn
                .query_row(
                    "SELECT chat_id, card_kind, anchor_remote_msg_id, payload_json, status, created_at_ms
                     FROM local_chat_messages WHERE account_id = ?1 AND card_id = ?2",
                    params![account_id, card_id],
                    |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?)),
                )
                .optional()
                .map_err(|e| e.to_string())?;

            let Some((chat_id, card_kind, anchor, old_payload_str, existing_status, created_at_ms)) = existing else {
                return Ok(json!({
                    "updated": false,
                    "accountId": account_id,
                    "cardId": card_id,
                    "card": Value::Null,
                }));
            };

            let allow_overwrite_terminal = params
                .get("allowOverwriteTerminal")
                .or_else(|| params.get("allow_overwrite_terminal"))
                .and_then(Value::as_bool)
                .unwrap_or(false);

            if is_terminal_status(&existing_status) && !allow_overwrite_terminal {
                return Err(format!(
                    "TERMINAL_CARD_IMMUTABLE: Cannot mutate terminal card '{card_id}' without allowOverwriteTerminal=true"
                ));
            }

            let incoming_payload = params
                .get("payloadJson")
                .or_else(|| params.get("payload_json"))
                .or_else(|| params.get("payload"));
            let (final_payload_str, secrets_stripped) = if incoming_payload.is_some() {
                let (_, s, stripped) = parse_and_sanitize_payload(incoming_payload, &card_kind)?;
                (s, stripped)
            } else {
                (old_payload_str, false)
            };

            let updated_now = chrono::Utc::now().timestamp_millis();
            conn.execute(
                "UPDATE local_chat_messages
                 SET status = ?1, payload_json = ?2, updated_at_ms = ?3
                 WHERE account_id = ?4 AND card_id = ?5",
                params![status, final_payload_str, updated_now, account_id, card_id],
            )
            .map_err(|e| e.to_string())?;

            let card = card_row_to_json(
                account_id,
                &chat_id,
                card_id,
                &card_kind,
                anchor,
                &final_payload_str,
                status,
                created_at_ms,
                updated_now,
            );
            Ok(json!({
                "updated": true,
                "secretsStripped": secrets_stripped,
                "card": card,
            }))
        }

        "delete" => {
            let account_id = req_account_id(params)?;
            let card_id = params
                .get("cardId")
                .or_else(|| params.get("card_id"))
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "localCards.delete requires 'cardId'".to_string())?;
            let deleted = conn
                .execute(
                    "DELETE FROM local_chat_messages WHERE account_id = ?1 AND card_id = ?2",
                    params![account_id, card_id],
                )
                .map_err(|e| e.to_string())?;
            Ok(json!({
                "deleted": deleted > 0,
                "accountId": account_id,
                "cardId": card_id,
            }))
        }

        "clearAccount" => {
            let account_id = req_account_id(params)?;
            conn.execute_batch("BEGIN IMMEDIATE;")
                .map_err(|e| e.to_string())?;
            let del_res = conn.execute(
                "DELETE FROM local_chat_messages WHERE account_id = ?1",
                params![account_id],
            );
            match del_res {
                Ok(count) => {
                    conn.execute_batch("COMMIT;").map_err(|e| e.to_string())?;
                    Ok(json!({
                        "accountId": account_id,
                        "cleared": true,
                        "deletedCount": count,
                    }))
                }
                Err(e) => {
                    let _ = conn.execute_batch("ROLLBACK;");
                    Err(e.to_string())
                }
            }
        }

        other => Err(format!("Unsupported localCards method: {other}")),
    }
}

fn req_account_id(params: &Value) -> Result<&str, String> {
    params
        .get("accountId")
        .or_else(|| params.get("account_id"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "localCards RPC requires non-empty 'accountId'".to_string())
}

fn req_chat_id(params: &Value) -> Result<String, String> {
    params
        .get("chatId")
        .or_else(|| params.get("chat_id"))
        .and_then(|v| {
            v.as_i64()
                .map(|n| n.to_string())
                .or_else(|| v.as_u64().map(|n| n.to_string()))
                .or_else(|| {
                    v.as_str()
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .map(ToString::to_string)
                })
        })
        .ok_or_else(|| "localCards RPC requires non-empty 'chatId'".to_string())
}
