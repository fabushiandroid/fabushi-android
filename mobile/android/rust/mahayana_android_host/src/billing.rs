//! V51 Self-Hosted Paid Subscriptions, Multi-Rail Billing & Metered AI Gateway
//! (`25fd2165`, `F28`, `E19`).
//!
//! All 22 `billing.*` RPCs are strictly Tier-1 lock-free: SQLite `Mutex<Connection>` is
//! acquired only for a microsecond snapshot of `(endpoint, token)` and released BEFORE
//! any blocking `ureq` HTTP I/O. Uses non-wiping auth transport so scoped API key `401`
//! or workspace mismatch `403` errors never corrupt the primary Telegram session.

use crate::telegram_ext::{
    authed_http_status_no_wipe, authed_http_text, insert_opt_bool, insert_opt_i64, insert_opt_str,
    insert_opt_u64, insert_opt_val, optional_auth_http_json, param_bool, param_str, param_u64,
    url_encode_path_segment, url_encode_query,
};
use rusqlite::Connection;
use serde_json::{json, Map, Value};
use std::sync::Mutex;

const MICROS_PER_CENT: i64 = 10_000;

fn normalize_plan_id(raw: &str) -> Result<&'static str, String> {
    let lower = raw.trim().to_ascii_lowercase().replace('-', "_");
    match lower.as_str() {
        "free" => Ok("free"),
        "go" => Ok("go"),
        "go_plus" | "goplus" => Ok("go_plus"),
        "go_team" | "go_teams" | "goteam" | "goteams" | "team" | "teams" => Ok("go_team"),
        "credits" | "credit" => Ok("credits"),
        other => Err(format!(
            "INVALID_PLAN_ID: Unsupported billing plan '{other}'; expected free|go|go_plus|go_team|credits"
        )),
    }
}

fn validate_payment_rail(raw: &str) -> Result<&'static str, String> {
    let lower = raw.trim().to_ascii_lowercase().replace('-', "_");
    match lower.as_str() {
        "stripe" => Ok("stripe"),
        "alipay" => Ok("alipay"),
        "wechat" | "wechat_pay" | "wechatpay" => Ok("wechat"),
        "credit" | "credits" => Ok("credit"),
        "google_play" | "googleplay" | "play" => Ok("google_play"),
        "apple_iap" | "apple" | "app_store" => Ok("apple_iap"),
        "redeem" => Ok("redeem"),
        other => Err(format!(
            "INVALID_PAYMENT_RAIL: Unsupported payment rail '{other}'"
        )),
    }
}

fn workspace_headers<'a>(params: &'a Value) -> Vec<(&'static str, &'a str)> {
    let mut hdrs = Vec::new();
    if let Some(ws) = param_str(params, &["workspaceId", "workspace_id", "orgId", "org_id"]) {
        hdrs.push(("x-workspace-id", ws));
    }
    hdrs
}

fn call_authed_json(
    db: &Mutex<Connection>,
    params: &Value,
    method: &str,
    path: &str,
    body: Option<Value>,
    timeout_secs: u64,
) -> Result<Value, String> {
    let hdrs = workspace_headers(params);
    let outcome = authed_http_status_no_wipe(db, params, method, path, body, &hdrs, timeout_secs)?;
    outcome.into_result(path)
}

fn call_authed_with_fallback(
    db: &Mutex<Connection>,
    params: &Value,
    primary_method: &str,
    primary_path: &str,
    fallback_method: &str,
    fallback_path: &str,
    body: Option<Value>,
    timeout_secs: u64,
) -> Result<Value, String> {
    let hdrs = workspace_headers(params);
    let primary = authed_http_status_no_wipe(
        db,
        params,
        primary_method,
        primary_path,
        body.clone(),
        &hdrs,
        timeout_secs,
    )?;
    if primary.is_not_found_or_not_allowed() {
        let fallback = authed_http_status_no_wipe(
            db,
            params,
            fallback_method,
            fallback_path,
            body,
            &hdrs,
            timeout_secs,
        )?;
        fallback.into_result(fallback_path)
    } else {
        primary.into_result(primary_path)
    }
}

fn cents_to_micros_checked(cents: i64, field: &str) -> Result<i64, String> {
    cents
        .checked_mul(MICROS_PER_CENT)
        .ok_or_else(|| format!("INVALID_AMOUNT: '{field}' overflow"))
}

/// Strictly parses an optional 64-bit signed integer billing value with a caller-specified error code.
/// Unlike lenient `param_i64`, ANY present non-null value that overflows `i64` (e.g. `u64::MAX`),
/// is a float, boolean, object/array, or malformed string fails closed with `err_code`.
fn opt_param_i64_strict_code(
    params: &Value,
    keys: &[&str],
    err_code: &str,
    field: &str,
) -> Result<Option<i64>, String> {
    for k in keys {
        if let Some(v) = params.get(*k) {
            if v.is_null() {
                continue;
            }
            let parsed = v
                .as_i64()
                .or_else(|| v.as_u64().and_then(|u| i64::try_from(u).ok()))
                .or_else(|| v.as_str().and_then(|s| s.trim().parse::<i64>().ok()));
            return match parsed {
                Some(n) => Ok(Some(n)),
                None => Err(format!(
                    "{err_code}: '{field}' must be a valid 64-bit integer"
                )),
            };
        }
    }
    Ok(None)
}

fn opt_param_i64_strict(params: &Value, keys: &[&str], field: &str) -> Result<Option<i64>, String> {
    opt_param_i64_strict_code(params, keys, "INVALID_AMOUNT", field)
}

fn build_auto_recharge_body(params: &Value) -> Result<Map<String, Value>, String> {
    let enabled = param_bool(
        params,
        &["autoRechargeEnabled", "auto_recharge_enabled", "enabled"],
    )
    .unwrap_or(false);

    let trigger_micros_raw = opt_param_i64_strict(
        params,
        &[
            "triggerUsdMicros",
            "trigger_usd_micros",
            "thresholdUsdMicros",
            "threshold_usd_micros",
        ],
        "triggerUsdMicros",
    )?;
    let trigger_cents_raw = opt_param_i64_strict(
        params,
        &[
            "autoRechargeThresholdCents",
            "auto_recharge_threshold_cents",
            "thresholdCents",
            "threshold_cents",
            "triggerCents",
            "trigger_cents",
        ],
        "autoRechargeThresholdCents",
    )?;
    let trigger_micros = if let Some(m) = trigger_micros_raw {
        m
    } else if let Some(c) = trigger_cents_raw {
        cents_to_micros_checked(c, "autoRechargeThresholdCents")?
    } else {
        0
    };

    let topup_micros_raw = opt_param_i64_strict(
        params,
        &[
            "topupUsdMicros",
            "topup_usd_micros",
            "amountUsdMicros",
            "amount_usd_micros",
        ],
        "topupUsdMicros",
    )?;
    let topup_cents_raw = opt_param_i64_strict(
        params,
        &[
            "autoRechargeAmountCents",
            "auto_recharge_amount_cents",
            "amountCents",
            "amount_cents",
            "topupCents",
            "topup_cents",
        ],
        "autoRechargeAmountCents",
    )?;
    let topup_micros = if let Some(m) = topup_micros_raw {
        m
    } else if let Some(c) = topup_cents_raw {
        cents_to_micros_checked(c, "autoRechargeAmountCents")?
    } else {
        0
    };

    if trigger_micros < 0 {
        return Err("INVALID_AMOUNT: auto-recharge trigger amount cannot be negative".into());
    }
    if topup_micros < 0 {
        return Err("INVALID_AMOUNT: auto-recharge topup amount cannot be negative".into());
    }
    if enabled && topup_micros <= 0 {
        return Err("INVALID_AMOUNT: enabled auto-recharge requires positive topup amount".into());
    }

    let mut body = Map::new();
    body.insert("enabled".into(), Value::Bool(enabled));
    body.insert("trigger_usd_micros".into(), json!(trigger_micros));
    body.insert("topup_usd_micros".into(), json!(topup_micros));
    body.insert("threshold_cents".into(), json!(trigger_micros / MICROS_PER_CENT));
    body.insert("amount_cents".into(), json!(topup_micros / MICROS_PER_CENT));
    insert_opt_str(
        &mut body,
        "disabled_reason",
        params,
        &["disabledReason", "disabled_reason"],
    );
    Ok(body)
}

pub fn handle_rpc(
    db: &Mutex<Connection>,
    submethod: &str,
    params: &Value,
) -> Result<Value, String> {
    match submethod {
        "plans" => optional_auth_http_json(db, params, "GET", "/api/v1/billing/plans", None, 20),

        "summary" => call_authed_json(db, params, "GET", "/api/v1/billing/summary", None, 20),

        "usageLimits" => {
            call_authed_json(db, params, "GET", "/api/v1/billing/usage/limits", None, 20)
        }

        "checkoutSubscription" => {
            let plan_raw = param_str(params, &["planId", "plan_id"])
                .ok_or_else(|| "billing.checkoutSubscription requires 'planId'".to_string())?;
            let plan_id = normalize_plan_id(plan_raw)?;
            let rail_raw = param_str(params, &["rail", "paymentRail", "payment_rail"])
                .ok_or_else(|| "billing.checkoutSubscription requires 'rail'".to_string())?;
            let rail = validate_payment_rail(rail_raw)?;

            let mut body = Map::new();
            body.insert("plan_id".into(), Value::String(plan_id.to_string()));
            body.insert("rail".into(), Value::String(rail.to_string()));
            if let Some(seats) = opt_param_i64_strict_code(
                params,
                &["seats", "seatCount", "seat_count"],
                "INVALID_SEAT_COUNT",
                "seats",
            )? {
                if seats < 1 {
                    return Err("INVALID_SEAT_COUNT: 'seats' must be >= 1".into());
                }
                body.insert("seat_count".into(), json!(seats));
                body.insert("seats".into(), json!(seats));
            }
            insert_opt_str(&mut body, "currency", params, &["currency"]);
            insert_opt_str(
                &mut body,
                "success_url",
                params,
                &["successUrl", "success_url", "returnUrl", "return_url"],
            );
            insert_opt_str(
                &mut body,
                "cancel_url",
                params,
                &["cancelUrl", "cancel_url"],
            );
            insert_opt_str(
                &mut body,
                "idempotency_key",
                params,
                &["idempotencyKey", "idempotency_key"],
            );

            call_authed_json(
                db,
                params,
                "POST",
                "/api/v1/billing/checkout/subscription",
                Some(Value::Object(body)),
                25,
            )
        }

        "checkoutCredits" => {
            let amount_micros_raw = opt_param_i64_strict(
                params,
                &["amountUsdMicros", "amount_usd_micros"],
                "amountUsdMicros",
            )?;
            let amount_cents_raw = opt_param_i64_strict(
                params,
                &["amountCents", "amount_cents"],
                "amountCents",
            )?;
            let amount_micros = if let Some(m) = amount_micros_raw {
                m
            } else if let Some(c) = amount_cents_raw {
                cents_to_micros_checked(c, "amountCents")?
            } else {
                return Err(
                    "billing.checkoutCredits requires positive 'amountCents' or 'amountUsdMicros'"
                        .to_string(),
                );
            };
            if amount_micros <= 0 {
                return Err("INVALID_AMOUNT: Credit top-up amount must be positive".into());
            }
            let rail_raw = param_str(params, &["rail", "paymentRail", "payment_rail"])
                .ok_or_else(|| "billing.checkoutCredits requires 'rail'".to_string())?;
            let rail = validate_payment_rail(rail_raw)?;

            let mut body = Map::new();
            body.insert("plan_id".into(), Value::String("credits".to_string()));
            body.insert("amount_usd_micros".into(), json!(amount_micros));
            body.insert("amount_cents".into(), json!(amount_micros / MICROS_PER_CENT));
            body.insert("rail".into(), Value::String(rail.to_string()));
            insert_opt_str(&mut body, "currency", params, &["currency"]);
            insert_opt_str(
                &mut body,
                "success_url",
                params,
                &["successUrl", "success_url", "returnUrl", "return_url"],
            );
            insert_opt_str(
                &mut body,
                "cancel_url",
                params,
                &["cancelUrl", "cancel_url"],
            );
            insert_opt_str(
                &mut body,
                "idempotency_key",
                params,
                &["idempotencyKey", "idempotency_key"],
            );

            call_authed_json(
                db,
                params,
                "POST",
                "/api/v1/billing/checkout/credits",
                Some(Value::Object(body)),
                25,
            )
        }

        "verifyIap" => {
            let provider_raw =
                param_str(params, &["provider", "platform"]).unwrap_or("google_play");
            let provider = match provider_raw.to_ascii_lowercase().as_str() {
                "google_play" | "googleplay" | "android" => "google_play",
                "apple_iap" | "apple" | "ios" => "apple_iap",
                other => {
                    return Err(format!(
                        "INVALID_IAP_PROVIDER: Unsupported IAP provider '{other}'"
                    ));
                }
            };
            let purchase_token = param_str(params, &["purchaseToken", "purchase_token"]);
            let purchase_data = param_str(params, &["purchaseData", "purchase_data"]);
            let signed_tx = param_str(params, &["signedTransactionInfo", "signed_transaction_info"]);
            let jws = param_str(params, &["jws"]);

            if purchase_token.is_none()
                && purchase_data.is_none()
                && signed_tx.is_none()
                && jws.is_none()
            {
                return Err(
                    "INVALID_IAP_PAYLOAD: billing.verifyIap requires 'purchaseToken', 'purchaseData', 'signedTransactionInfo', or 'jws'"
                        .into(),
                );
            }

            let mut body = Map::new();
            body.insert("provider".into(), Value::String(provider.to_string()));
            body.insert("platform".into(), Value::String(provider.to_string()));
            insert_opt_str(&mut body, "product_id", params, &["productId", "product_id"]);
            insert_opt_str(
                &mut body,
                "purchase_token",
                params,
                &["purchaseToken", "purchase_token"],
            );
            insert_opt_str(&mut body, "order_id", params, &["orderId", "order_id"]);
            insert_opt_str(
                &mut body,
                "purchase_data",
                params,
                &["purchaseData", "purchase_data"],
            );
            insert_opt_str(&mut body, "signature", params, &["signature"]);
            insert_opt_str(
                &mut body,
                "signed_transaction_info",
                params,
                &["signedTransactionInfo", "signed_transaction_info"],
            );
            insert_opt_str(&mut body, "jws", params, &["jws"]);

            call_authed_json(
                db,
                params,
                "POST",
                "/api/v1/billing/iap/verify",
                Some(Value::Object(body)),
                30,
            )
        }

        "payWithCredit" => {
            let plan_raw = param_str(params, &["planId", "plan_id"])
                .ok_or_else(|| "billing.payWithCredit requires 'planId'".to_string())?;
            let plan_id = normalize_plan_id(plan_raw)?;
            let mut body = Map::new();
            body.insert("plan_id".into(), Value::String(plan_id.to_string()));
            if let Some(seats) = opt_param_i64_strict_code(
                params,
                &["seats", "seatCount", "seat_count"],
                "INVALID_SEAT_COUNT",
                "seats",
            )? {
                if seats < 1 {
                    return Err("INVALID_SEAT_COUNT: 'seats' must be >= 1".into());
                }
                body.insert("seat_count".into(), json!(seats));
                body.insert("seats".into(), json!(seats));
            }
            call_authed_json(
                db,
                params,
                "POST",
                "/api/v1/billing/subscription/pay-with-credit",
                Some(Value::Object(body)),
                25,
            )
        }

        "cancelSubscription" => {
            let mut body = Map::new();
            insert_opt_bool(&mut body, "immediate", params, &["immediate"]);
            insert_opt_str(&mut body, "reason", params, &["reason"]);
            call_authed_json(
                db,
                params,
                "POST",
                "/api/v1/billing/subscription/cancel",
                Some(Value::Object(body)),
                20,
            )
        }

        "updateExtraUsage" => {
            let enabled = param_bool(params, &["enabled", "extraUsageEnabled", "extra_usage_enabled"])
                .ok_or_else(|| "billing.updateExtraUsage requires boolean 'enabled'".to_string())?;
            let mut body = Map::new();
            body.insert("enabled".into(), Value::Bool(enabled));
            let cap_micros_raw = opt_param_i64_strict(
                params,
                &[
                    "monthlyCapMicros",
                    "monthly_cap_micros",
                    "monthlyCapUsdMicros",
                    "monthly_cap_usd_micros",
                ],
                "monthlyCapMicros",
            )?;
            let cap_cents_raw = opt_param_i64_strict(
                params,
                &["monthlyCapCents", "monthly_cap_cents"],
                "monthlyCapCents",
            )?;
            if let Some(cap_micros) = cap_micros_raw {
                if cap_micros < 0 {
                    return Err("INVALID_AMOUNT: 'monthlyCapMicros' cannot be negative".into());
                }
                body.insert("monthly_cap_cents".into(), json!(cap_micros / MICROS_PER_CENT));
                body.insert("monthly_cap_micros".into(), json!(cap_micros));
            } else if let Some(cap_cents) = cap_cents_raw {
                if cap_cents < 0 {
                    return Err("INVALID_AMOUNT: 'monthlyCapCents' cannot be negative".into());
                }
                let cap_micros = cents_to_micros_checked(cap_cents, "monthlyCapCents")?;
                body.insert("monthly_cap_cents".into(), json!(cap_cents));
                body.insert("monthly_cap_micros".into(), json!(cap_micros));
            }
            call_authed_json(
                db,
                params,
                "POST",
                "/api/v1/billing/extra-usage",
                Some(Value::Object(body)),
                20,
            )
        }

        "updateAutoRecharge" => {
            let body = build_auto_recharge_body(params)?;
            call_authed_with_fallback(
                db,
                params,
                "PUT",
                "/api/v1/billing/auto-recharge",
                "POST",
                "/api/v1/billing/auto-recharge",
                Some(Value::Object(body)),
                20,
            )
        }

        "updatePreferences" => {
            let has_extra = params.get("extraUsageEnabled").is_some()
                || params.get("extra_usage_enabled").is_some();
            let has_auto = params.get("autoRechargeEnabled").is_some()
                || params.get("auto_recharge_enabled").is_some()
                || params.get("autoRechargeThresholdCents").is_some()
                || params.get("auto_recharge_threshold_cents").is_some()
                || params.get("autoRechargeAmountCents").is_some()
                || params.get("auto_recharge_amount_cents").is_some()
                || params.get("thresholdCents").is_some()
                || params.get("threshold_cents").is_some()
                || params.get("triggerCents").is_some()
                || params.get("trigger_cents").is_some()
                || params.get("amountCents").is_some()
                || params.get("amount_cents").is_some()
                || params.get("topupCents").is_some()
                || params.get("topup_cents").is_some()
                || params.get("triggerUsdMicros").is_some()
                || params.get("trigger_usd_micros").is_some()
                || params.get("topupUsdMicros").is_some()
                || params.get("topup_usd_micros").is_some()
                || params.get("thresholdUsdMicros").is_some()
                || params.get("threshold_usd_micros").is_some()
                || params.get("amountUsdMicros").is_some()
                || params.get("amount_usd_micros").is_some();
            if !has_extra && !has_auto {
                return Err(
                    "billing.updatePreferences requires 'extraUsageEnabled' and/or auto-recharge fields"
                        .into(),
                );
            }
            // Validate both bodies BEFORE issuing any HTTP request so invalid inputs fail closed with 0 HTTP calls
            let auto_body = if has_auto {
                Some(build_auto_recharge_body(params)?)
            } else {
                None
            };
            let extra_body = if has_extra {
                let enabled = param_bool(params, &["extraUsageEnabled", "extra_usage_enabled"])
                    .unwrap_or(false);
                let mut eb = Map::new();
                eb.insert("enabled".into(), Value::Bool(enabled));
                let cap_micros_raw = opt_param_i64_strict(
                    params,
                    &[
                        "monthlyCapMicros",
                        "monthly_cap_micros",
                        "monthlyCapUsdMicros",
                        "monthly_cap_usd_micros",
                    ],
                    "monthlyCapMicros",
                )?;
                let cap_cents_raw = opt_param_i64_strict(
                    params,
                    &["monthlyCapCents", "monthly_cap_cents"],
                    "monthlyCapCents",
                )?;
                if let Some(cap_micros) = cap_micros_raw {
                    if cap_micros < 0 {
                        return Err("INVALID_AMOUNT: 'monthlyCapMicros' cannot be negative".into());
                    }
                    eb.insert("monthly_cap_cents".into(), json!(cap_micros / MICROS_PER_CENT));
                    eb.insert("monthly_cap_micros".into(), json!(cap_micros));
                } else if let Some(cap_cents) = cap_cents_raw {
                    if cap_cents < 0 {
                        return Err("INVALID_AMOUNT: 'monthlyCapCents' cannot be negative".into());
                    }
                    let cap_micros = cents_to_micros_checked(cap_cents, "monthlyCapCents")?;
                    eb.insert("monthly_cap_cents".into(), json!(cap_cents));
                    eb.insert("monthly_cap_micros".into(), json!(cap_micros));
                }
                Some(eb)
            } else {
                None
            };

            let mut combined = Map::new();
            combined.insert("ok".into(), Value::Bool(true));

            if let Some(eb) = extra_body {
                let res = call_authed_json(
                    db,
                    params,
                    "POST",
                    "/api/v1/billing/extra-usage",
                    Some(Value::Object(eb)),
                    20,
                )?;
                combined.insert("extraUsage".into(), res);
            }

            if let Some(ab) = auto_body {
                let res = call_authed_with_fallback(
                    db,
                    params,
                    "PUT",
                    "/api/v1/billing/auto-recharge",
                    "POST",
                    "/api/v1/billing/auto-recharge",
                    Some(Value::Object(ab)),
                    20,
                )?;
                combined.insert("autoRecharge".into(), res);
            }
            Ok(Value::Object(combined))
        }

        "redeemCode" => {
            let code = param_str(params, &["code", "redeemCode", "redeem_code"])
                .ok_or_else(|| "billing.redeemCode requires non-empty 'code'".to_string())?;
            call_authed_json(
                db,
                params,
                "POST",
                "/api/v1/billing/redeem",
                Some(json!({ "code": code })),
                20,
            )
        }

        "listBudgets" => call_authed_json(db, params, "GET", "/api/v1/billing/budgets", None, 20),

        "upsertBudget" => {
            let limit_micros_raw = opt_param_i64_strict(
                params,
                &[
                    "monthlyLimitMicros",
                    "monthly_limit_micros",
                    "monthlyLimitUsdMicros",
                    "monthly_limit_usd_micros",
                ],
                "monthlyLimitMicros",
            )?;
            let limit_cents_raw = opt_param_i64_strict(
                params,
                &["monthlyLimitCents", "monthly_limit_cents"],
                "monthlyLimitCents",
            )?;
            let limit_micros = if let Some(m) = limit_micros_raw {
                Some(m)
            } else if let Some(c) = limit_cents_raw {
                Some(cents_to_micros_checked(c, "monthlyLimitCents")?)
            } else {
                None
            };
            if let Some(lim) = limit_micros {
                if lim <= 0 {
                    return Err("INVALID_AMOUNT: Budget monthly limit must be positive".into());
                }
            }
            let input_price_floor = opt_param_i64_strict(
                params,
                &["inputPriceFloorMicros", "input_price_floor_micros"],
                "inputPriceFloorMicros",
            )?;
            if let Some(floor) = input_price_floor {
                if floor < 0 {
                    return Err("INVALID_AMOUNT: 'inputPriceFloorMicros' cannot be negative".into());
                }
            }
            let policy_id = param_str(params, &["policyId", "policy_id", "budgetId", "budget_id", "id"]);
            if policy_id.is_none() && limit_micros.is_none() {
                return Err(
                    "billing.upsertBudget requires positive 'monthlyLimitCents' or 'monthlyLimitMicros'"
                        .into(),
                );
            }

            let mut body = Map::new();
            insert_opt_str(&mut body, "name", params, &["name"]);
            let audience = param_str(params, &["audienceType", "audience_type"]).unwrap_or("workspace");
            body.insert("audience_type".into(), Value::String(audience.to_string()));
            insert_opt_str(&mut body, "workspace_id", params, &["workspaceId", "workspace_id"]);
            if let Some(lim) = limit_micros {
                body.insert("monthly_limit_micros".into(), json!(lim));
                body.insert("monthly_limit_cents".into(), json!(lim / MICROS_PER_CENT));
            }
            insert_opt_u64(
                &mut body,
                "alert_threshold_pct",
                params,
                &["alertThresholdPct", "alert_threshold_pct"],
            );
            insert_opt_str(&mut body, "scope", params, &["scope"]);
            insert_opt_str(&mut body, "per", params, &["per"]);
            insert_opt_str(&mut body, "coverage", params, &["coverage"]);
            insert_opt_val(&mut body, "audience_targets", params, &["audienceTargets", "audience_targets"]);
            insert_opt_val(&mut body, "models", params, &["models"]);
            insert_opt_val(&mut body, "vendors", params, &["vendors"]);
            if let Some(floor) = input_price_floor {
                body.insert("input_price_floor_micros".into(), json!(floor));
            }
            insert_opt_bool(&mut body, "enabled", params, &["enabled"]);

            if let Some(pid) = policy_id {
                let enc = url_encode_path_segment(pid);
                call_authed_with_fallback(
                    db,
                    params,
                    "PATCH",
                    &format!("/api/v1/billing/budgets/{enc}"),
                    "POST",
                    "/api/v1/billing/budgets",
                    Some(Value::Object(body)),
                    20,
                )
            } else {
                call_authed_json(
                    db,
                    params,
                    "POST",
                    "/api/v1/billing/budgets",
                    Some(Value::Object(body)),
                    20,
                )
            }
        }

        "deleteBudget" => {
            let pid = param_str(params, &["policyId", "policy_id", "budgetId", "budget_id", "id"])
                .ok_or_else(|| "billing.deleteBudget requires 'policyId' or 'id'".to_string())?;
            let enc = url_encode_path_segment(pid);
            call_authed_json(
                db,
                params,
                "DELETE",
                &format!("/api/v1/billing/budgets/{enc}"),
                None,
                20,
            )
        }

        "listApiKeys" => call_authed_json(db, params, "GET", "/api/v1/billing/api-keys", None, 20),

        "createApiKey" => {
            let name = param_str(params, &["name"])
                .ok_or_else(|| "billing.createApiKey requires non-empty 'name'".to_string())?;
            let mut body = Map::new();
            body.insert("name".into(), Value::String(name.to_string()));
            insert_opt_str(&mut body, "account_kind", params, &["accountKind", "account_kind"]);
            insert_opt_str(
                &mut body,
                "permission_level",
                params,
                &["permissionLevel", "permission_level"],
            );
            insert_opt_val(&mut body, "scopes", params, &["scopes"]);
            insert_opt_str(&mut body, "workspace_id", params, &["workspaceId", "workspace_id"]);
            insert_opt_u64(
                &mut body,
                "expires_in_days",
                params,
                &["expiresInDays", "expires_in_days"],
            );
            insert_opt_i64(
                &mut body,
                "expires_at_ms",
                params,
                &["expiresAtMs", "expires_at_ms"],
            );
            insert_opt_str(&mut body, "expires_at", params, &["expiresAt", "expires_at"]);

            call_authed_json(
                db,
                params,
                "POST",
                "/api/v1/billing/api-keys",
                Some(Value::Object(body)),
                20,
            )
        }

        "revokeApiKey" => {
            let key_id = param_str(params, &["keyId", "key_id", "id"])
                .ok_or_else(|| "billing.revokeApiKey requires 'keyId'".to_string())?;
            let enc = url_encode_path_segment(key_id);
            call_authed_with_fallback(
                db,
                params,
                "DELETE",
                &format!("/api/v1/billing/api-keys/{enc}"),
                "POST",
                &format!("/api/v1/billing/api-keys/{enc}/revoke"),
                None,
                20,
            )
        }

        "listByok" => {
            call_authed_json(db, params, "GET", "/api/v1/billing/byok-providers", None, 20)
        }

        "upsertByok" => {
            let slug = param_str(params, &["slug", "providerId", "provider_id", "id"])
                .ok_or_else(|| "billing.upsertByok requires 'slug' or 'providerId'".to_string())?;
            let kind = param_str(params, &["providerKind", "provider_kind", "protocol"])
                .ok_or_else(|| "billing.upsertByok requires 'providerKind' or 'protocol'".to_string())?;
            let base_url = param_str(params, &["baseUrl", "base_url"])
                .ok_or_else(|| "billing.upsertByok requires 'baseUrl'".to_string())?;

            let mut body = Map::new();
            body.insert("slug".into(), Value::String(slug.to_string()));
            body.insert("provider_id".into(), Value::String(slug.to_string()));
            body.insert("provider_kind".into(), Value::String(kind.to_string()));
            body.insert("protocol".into(), Value::String(kind.to_string()));
            body.insert("base_url".into(), Value::String(base_url.to_string()));
            insert_opt_str(&mut body, "display_name", params, &["displayName", "display_name"]);
            if let Some(secret) = param_str(
                params,
                &["apiKeySecret", "api_key_secret", "byokApiKey", "apiKey", "api_key"],
            ) {
                body.insert("api_key_secret".into(), Value::String(secret.to_string()));
                body.insert("api_key".into(), Value::String(secret.to_string()));
            }
            insert_opt_bool(&mut body, "send_identity", params, &["sendIdentity", "send_identity"]);
            insert_opt_val(&mut body, "models", params, &["models"]);
            insert_opt_val(&mut body, "custom_cost", params, &["customCost", "custom_cost"]);
            insert_opt_bool(&mut body, "enabled", params, &["enabled"]);

            call_authed_json(
                db,
                params,
                "POST",
                "/api/v1/billing/byok-providers",
                Some(Value::Object(body)),
                20,
            )
        }

        "deleteByok" => {
            let slug = param_str(params, &["slug", "providerId", "provider_id", "id"])
                .ok_or_else(|| "billing.deleteByok requires 'slug' or 'providerId'".to_string())?;
            let enc = url_encode_path_segment(slug);
            call_authed_json(
                db,
                params,
                "DELETE",
                &format!("/api/v1/billing/byok-providers/{enc}"),
                None,
                20,
            )
        }

        "exportUsageCsv" => {
            let mut qs: Vec<String> = Vec::new();
            if let Some(days) = param_u64(params, &["days"]) {
                qs.push(format!("days={}", days.clamp(1, 365)));
            }
            let fmt = param_str(params, &["format"]).unwrap_or("csv");
            qs.push(format!("format={}", url_encode_query(fmt)));
            if let Some(from) = param_str(params, &["from"]) {
                qs.push(format!("from={}", url_encode_query(from)));
            }
            if let Some(to) = param_str(params, &["to"]) {
                qs.push(format!("to={}", url_encode_query(to)));
            }
            let path = format!("/api/v1/billing/usage/export?{}", qs.join("&"));
            let hdrs = workspace_headers(params);
            let (status, raw_text, filename_hdr, content_type) =
                authed_http_text(db, params, "GET", &path, &hdrs, 30)?;
            if !(200..300).contains(&status) {
                let detail = crate::telegram_ext::parse_http_error_detail(&raw_text);
                return Err(format!("HTTP {status}: {}", detail.trim()));
            }
            // Handle BOTH raw `text/csv` AND JSON `{ csv, filename }` / `{ rows }`
            if content_type.to_ascii_lowercase().contains("application/json") {
                if let Ok(parsed) = serde_json::from_str::<Value>(&raw_text) {
                    if let Some(csv_str) = parsed.get("csv").and_then(Value::as_str) {
                        let fname = parsed
                            .get("filename")
                            .and_then(Value::as_str)
                            .map(ToString::to_string)
                            .or(filename_hdr)
                            .unwrap_or_else(|| "fabushi-usage.csv".to_string());
                        return Ok(json!({
                            "csv": csv_str,
                            "filename": fname,
                            "contentType": content_type,
                        }));
                    }
                    return Ok(parsed);
                }
            }
            let filename = filename_hdr.unwrap_or_else(|| "fabushi-usage.csv".to_string());
            Ok(json!({
                "csv": raw_text,
                "filename": filename,
                "contentType": content_type,
            }))
        }

        "portal" | "billingPortal" => {
            let mut body = Map::new();
            insert_opt_str(&mut body, "return_url", params, &["returnUrl", "return_url"]);
            call_authed_json(
                db,
                params,
                "POST",
                "/api/v1/billing/portal",
                Some(Value::Object(body)),
                20,
            )
        }

        "goUsage" | "inferenceGoUsage" => {
            call_authed_json(db, params, "GET", "/api/v1/inference/go/v1/usage", None, 20)
        }

        other => Err(format!("Unsupported billing method: {other}")),
    }
}
