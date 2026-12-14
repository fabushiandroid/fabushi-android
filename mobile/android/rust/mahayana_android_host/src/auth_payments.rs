//! Android Native Host Auth & Dual-Rail Payment bridge (`AndroidHostAuthPaymentDelegate`)
//! implementing Layer-1 [`fabushi_harness::apps::HostAuthPaymentDelegate`] directly against
//! [`gpui_telegram_client::TelegramClient`].
//!
//! Aligned 1:1 with Desktop `DesktopHostAuthPaymentDelegate`:
//! - Never exposes host `AuthBearer` tokens to MiniApps.
//! - Extracts `order_id` from `pay_token` exclusively as a lookup key; authoritative amount,
//!   currency, merchant, goods_type, and allowed rails come strictly from the server.
//! - Enforces cross-app `app_id` binding and Layer-0 compliance rail validation (`MiniAppPlatform::Android`).
//! - Fails closed whenever unauthenticated or compliance-blocked.

use std::str::FromStr;
use std::sync::Arc;

use async_trait::async_trait;
use base64::Engine as _;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use fabushi_harness::apps::{
    AppPlatform, AppTrustTier, FabushiEntitlementStore, HostAuthPaymentDelegate, HostDelegateError,
};
use fabushi_subscription::miniapp_payments::require_rail_allowed;
use gpui_telegram_client::TelegramClient;
use gpui_telegram_client::net::http_client::HttpClientError;
use gpui_telegram_proto::miniapp_auth_payments_contracts::{
    MiniAppAuthCodeRequest, MiniAppEntitlementIssueRequest, MiniAppInitDataMintRequest,
    MiniAppOrderDetailResponse, MiniAppPaymentRail, MiniAppPlatform, MiniAppScopeGrantRequest,
    PayMiniAppOrderRequest, PayMiniAppOrderResponse,
};
use parking_lot::RwLock;
use serde_json::{Value, json};

pub const fn harness_platform_to_miniapp_platform(platform: AppPlatform) -> MiniAppPlatform {
    match platform {
        AppPlatform::Desktop => MiniAppPlatform::Desktop,
        AppPlatform::Ios => MiniAppPlatform::Ios,
        AppPlatform::Android => MiniAppPlatform::Android,
        AppPlatform::Web | AppPlatform::Extension => MiniAppPlatform::Web,
    }
}

pub fn is_valid_payment_order_id(raw: &str) -> bool {
    let s = raw.trim();
    !s.is_empty()
        && s.len() <= 128
        && !s.contains("..")
        && !s.starts_with('.')
        && !s.ends_with('.')
        && s.bytes()
            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'_' | b'-' | b'.'))
}

/// Extracts `order_id` from the JWS payload of `pay_token` exclusively as an HTTP lookup key.
/// Amount, currency, merchant, and goods type are NEVER read from the unverified payload.
pub fn extract_order_id_from_pay_token(pay_token: &str) -> Option<String> {
    let trimmed = pay_token.trim();
    let mut parts = trimmed.split('.');
    let header_b64 = parts.next()?;
    let payload_b64 = parts.next()?;
    let sig_b64 = parts.next()?;
    if parts.next().is_some()
        || header_b64.is_empty()
        || payload_b64.is_empty()
        || sig_b64.is_empty()
    {
        return None;
    }
    let payload_bytes = URL_SAFE_NO_PAD.decode(payload_b64.as_bytes()).ok()?;
    let val: Value = serde_json::from_slice(&payload_bytes).ok()?;
    let oid = val
        .get("order_id")
        .or_else(|| val.get("orderId"))
        .and_then(Value::as_str)?
        .trim();
    is_valid_payment_order_id(oid).then(|| oid.to_string())
}

pub struct AndroidHostAuthPaymentDelegate {
    client: RwLock<Arc<TelegramClient>>,
    entitlement_store: Arc<FabushiEntitlementStore>,
}

impl AndroidHostAuthPaymentDelegate {
    pub fn new(
        client: Arc<TelegramClient>,
        entitlement_store: Arc<FabushiEntitlementStore>,
    ) -> Self {
        Self {
            client: RwLock::new(client),
            entitlement_store,
        }
    }

    pub fn set_client(&self, client: Arc<TelegramClient>) {
        *self.client.write() = client;
    }

    fn require_authenticated_client(&self) -> Result<Arc<TelegramClient>, HostDelegateError> {
        let client = self.client.read().clone();
        let has_tok = client
            .token()
            .is_some_and(|t| !t.trim().is_empty());
        if !has_tok {
            return Err(HostDelegateError::permission_denied(
                "User is not signed in to Fabushi; sign in before using MiniApp auth or payments",
            ));
        }
        Ok(client)
    }

    async fn execute_payment_impl(
        &self,
        app_id: &str,
        pay_token: &str,
        preferred_rail: Option<&str>,
        platform: AppPlatform,
        is_subscription: bool,
    ) -> Result<Value, HostDelegateError> {
        let client = self.require_authenticated_client()?;
        let order_id = extract_order_id_from_pay_token(pay_token).ok_or_else(|| {
            HostDelegateError::invalid_params(
                "invalid payToken: unable to resolve authoritative order_id",
            )
        })?;
        let proto_platform = harness_platform_to_miniapp_platform(platform);
        let order = client
            .get_miniapp_payment_order(&order_id, Some(proto_platform))
            .await
            .map_err(|e| map_http_error(e, true))?;

        if !order.app_id.eq_ignore_ascii_case(app_id) {
            return Err(HostDelegateError::permission_denied(format!(
                "payToken order `{order_id}` belongs to `{}` rather than `{app_id}`",
                order.app_id
            )));
        }
        if is_subscription && !order.is_subscription {
            return Err(HostDelegateError::invalid_params(format!(
                "order `{order_id}` is not a subscription order"
            )));
        }
        if order.status.is_terminal() {
            return Err(HostDelegateError::payment_failed(format!(
                "order `{order_id}` is already in terminal state `{}`",
                order.status.as_str()
            )));
        }

        let rail = resolve_checkout_rail(&order, proto_platform, preferred_rail)?;
        let req = PayMiniAppOrderRequest {
            pay_token: pay_token.trim().to_string(),
            rail,
            platform: proto_platform,
            idempotency_key: Some(format!("android:{order_id}:{}", rail.as_str())),
            return_url: None,
        };
        let paid = client
            .pay_miniapp_order(&order_id, &req)
            .await
            .map_err(|e| map_http_error(e, true))?;
        Ok(pay_response_to_bridge_json(&paid))
    }
}

fn resolve_checkout_rail(
    order: &MiniAppOrderDetailResponse,
    platform: MiniAppPlatform,
    preferred_rail: Option<&str>,
) -> Result<MiniAppPaymentRail, HostDelegateError> {
    if let Some(raw_rail) = preferred_rail.map(str::trim).filter(|s| !s.is_empty()) {
        let parsed = MiniAppPaymentRail::from_str(raw_rail).map_err(|_| {
            HostDelegateError::invalid_params(format!("unsupported preferredRail `{raw_rail}`"))
        })?;
        require_rail_allowed(platform, order.goods_type, &order.currency, parsed)
            .map_err(|err| HostDelegateError::compliance_blocked(err.to_string()))?;
        if !order.allowed_rails.contains(&parsed) {
            return Err(HostDelegateError::compliance_blocked(format!(
                "payment rail `{}` is not permitted for order `{}` on `{}`",
                parsed.as_str(),
                order.order_id,
                platform.as_str()
            )));
        }
        return Ok(parsed);
    }

    for &candidate in &order.allowed_rails {
        if require_rail_allowed(platform, order.goods_type, &order.currency, candidate).is_ok() {
            return Ok(candidate);
        }
    }
    Err(HostDelegateError::compliance_blocked(format!(
        "no compliant payment rail available for `{}` ({} {}) on `{}`",
        order.order_id,
        order.goods_type.as_str(),
        order.currency,
        platform.as_str()
    )))
}

fn map_http_error(err: HttpClientError, is_payment: bool) -> HostDelegateError {
    match err {
        HttpClientError::Unauthorized(msg) => HostDelegateError::permission_denied(msg),
        HttpClientError::Conflict(msg) => {
            if is_payment {
                HostDelegateError::payment_failed(msg)
            } else {
                HostDelegateError::internal(msg)
            }
        }
        HttpClientError::Api { status, message } => {
            let lower = message.to_ascii_lowercase();
            if status == 451
                || ((status == 403 || status == 422)
                    && (lower.contains("compliance")
                        || lower.contains("rail")
                        || lower.contains("digital")))
            {
                HostDelegateError::compliance_blocked(message)
            } else if status == 400 {
                HostDelegateError::invalid_params(message)
            } else if status == 403 {
                HostDelegateError::permission_denied(message)
            } else if is_payment {
                HostDelegateError::payment_failed(message)
            } else {
                HostDelegateError::internal(message)
            }
        }
        other => {
            if is_payment {
                HostDelegateError::payment_failed(other.to_string())
            } else {
                HostDelegateError::internal(other.to_string())
            }
        }
    }
}

pub fn pay_response_to_bridge_json(paid: &PayMiniAppOrderResponse) -> Value {
    let mut obj = serde_json::Map::new();
    obj.insert("orderId".to_string(), json!(paid.order_id));
    obj.insert("status".to_string(), json!(paid.status.as_str()));
    obj.insert("rail".to_string(), json!(paid.rail.as_str()));
    obj.insert("currency".to_string(), json!(paid.currency));
    obj.insert("amountMinor".to_string(), json!(paid.amount_minor));
    if let Some(ts) = paid.paid_at_ms {
        obj.insert("paidAtMs".to_string(), json!(ts));
    }
    if let Some(ref receipt) = paid.receipt_id {
        obj.insert("receiptId".to_string(), json!(receipt));
    }
    if let Some(ref url) = paid.checkout_url {
        if browser_policy::is_public_http_url(url) {
            obj.insert("checkoutUrl".to_string(), json!(url));
        }
    }
    if let Some(ref qr) = paid.qr_code_url {
        obj.insert("qrCodeUrl".to_string(), json!(qr));
    }
    if let Some(ref secret) = paid.client_secret {
        obj.insert("clientSecret".to_string(), json!(secret));
    }
    if let Some(ref order_str) = paid.order_string {
        obj.insert("orderString".to_string(), json!(order_str));
    }
    if let Some(bal) = paid.buyer_stars_balance_after {
        obj.insert("buyerStarsBalanceAfter".to_string(), json!(bal));
    }
    Value::Object(obj)
}

#[async_trait]
impl HostAuthPaymentDelegate for AndroidHostAuthPaymentDelegate {
    async fn get_init_data(
        &self,
        app_id: &str,
        _trust_tier: AppTrustTier,
    ) -> Result<Value, HostDelegateError> {
        let client = self.require_authenticated_client()?;
        let resp = client
            .mint_miniapp_init_data(
                app_id,
                &MiniAppInitDataMintRequest {
                    platform: Some(MiniAppPlatform::Android),
                    ..Default::default()
                },
            )
            .await
            .map_err(|e| map_http_error(e, false))?;
        let mut obj = serde_json::Map::new();
        obj.insert("initData".to_string(), json!(resp.init_data));
        obj.insert("idToken".to_string(), json!(resp.id_token));
        obj.insert("openId".to_string(), json!(resp.open_id));
        if let Some(uid) = resp.union_id {
            obj.insert("unionId".to_string(), json!(uid));
        }
        obj.insert("appId".to_string(), json!(resp.app_id));
        obj.insert("authDate".to_string(), json!(resp.auth_date));
        obj.insert("expiresAt".to_string(), json!(resp.expires_at));
        obj.insert("scopes".to_string(), json!(resp.scopes));
        Ok(Value::Object(obj))
    }

    async fn login(
        &self,
        app_id: &str,
        code_challenge: Option<&str>,
        code_challenge_method: Option<&str>,
        state: Option<&str>,
    ) -> Result<Value, HostDelegateError> {
        let client = self.require_authenticated_client()?;
        let resp = client
            .create_miniapp_auth_code(
                app_id,
                &MiniAppAuthCodeRequest {
                    scopes: Vec::new(),
                    state: state.map(str::to_string),
                    nonce: None,
                    code_challenge: code_challenge.map(str::to_string),
                    code_challenge_method: code_challenge_method.map(str::to_string),
                    redirect_uri: None,
                },
            )
            .await
            .map_err(|e| map_http_error(e, false))?;
        let mut obj = serde_json::Map::new();
        obj.insert("code".to_string(), json!(resp.code));
        obj.insert("expiresIn".to_string(), json!(resp.expires_in));
        if let Some(st) = resp.state {
            obj.insert("state".to_string(), json!(st));
        }
        obj.insert("appId".to_string(), json!(resp.app_id));
        Ok(Value::Object(obj))
    }

    async fn request_scope(
        &self,
        app_id: &str,
        scopes: &[String],
        reason: Option<&str>,
    ) -> Result<Value, HostDelegateError> {
        let client = self.require_authenticated_client()?;
        let resp = client
            .update_miniapp_scopes(
                app_id,
                &MiniAppScopeGrantRequest {
                    scopes: scopes.to_vec(),
                    revoke: false,
                    reason: reason.map(str::to_string),
                },
            )
            .await
            .map_err(|e| map_http_error(e, false))?;
        Ok(json!({
            "appId": resp.app_id,
            "grantedScopes": resp.granted_scopes,
            "updatedAtMs": resp.updated_at_ms,
        }))
    }

    async fn get_scopes(&self, app_id: &str) -> Result<Value, HostDelegateError> {
        let client = self.require_authenticated_client()?;
        let resp = client
            .get_miniapp_scopes(app_id)
            .await
            .map_err(|e| map_http_error(e, false))?;
        Ok(json!({
            "appId": resp.app_id,
            "grantedScopes": resp.granted_scopes,
            "updatedAtMs": resp.updated_at_ms,
        }))
    }

    async fn request_payment(
        &self,
        app_id: &str,
        pay_token: &str,
        preferred_rail: Option<&str>,
        platform: AppPlatform,
    ) -> Result<Value, HostDelegateError> {
        self.execute_payment_impl(app_id, pay_token, preferred_rail, platform, false)
            .await
    }

    async fn get_order_status(
        &self,
        app_id: &str,
        order_id: &str,
    ) -> Result<Value, HostDelegateError> {
        let client = self.require_authenticated_client()?;
        let detail = client
            .get_miniapp_payment_order(order_id, Some(MiniAppPlatform::Android))
            .await
            .map_err(|e| map_http_error(e, true))?;
        if !detail.app_id.eq_ignore_ascii_case(app_id) {
            return Err(HostDelegateError::permission_denied(format!(
                "order `{order_id}` belongs to `{}` rather than `{app_id}`",
                detail.app_id
            )));
        }
        Ok(json!({
            "orderId": detail.order_id,
            "appId": detail.app_id,
            "appName": detail.app_name,
            "merchantId": detail.merchant_id,
            "merchantName": detail.merchant_name,
            "outTradeNo": detail.out_trade_no,
            "title": detail.title,
            "description": detail.description,
            "status": detail.status.as_str(),
            "amountMinor": detail.amount_minor,
            "currency": detail.currency,
            "goodsType": detail.goods_type.as_str(),
            "allowedRails": detail.allowed_rails.iter().map(|r| r.as_str()).collect::<Vec<_>>(),
            "selectedRail": detail.selected_rail.map(|r| r.as_str()),
            "buyerStarsBalance": detail.buyer_stars_balance,
            "refundedMinor": detail.refunded_minor,
            "receiptId": detail.receipt_id,
            "isSubscription": detail.is_subscription,
            "expiresAtMs": detail.expires_at_ms,
            "paidAtMs": detail.paid_at_ms,
            "createdAtMs": detail.created_at_ms,
        }))
    }

    async fn request_subscription(
        &self,
        app_id: &str,
        pay_token: &str,
        preferred_rail: Option<&str>,
        platform: AppPlatform,
    ) -> Result<Value, HostDelegateError> {
        self.execute_payment_impl(app_id, pay_token, preferred_rail, platform, true)
            .await
    }

    async fn get_entitlement(
        &self,
        app_id: &str,
        device_id: Option<&str>,
    ) -> Result<Value, HostDelegateError> {
        let client = self.require_authenticated_client()?;
        let req = MiniAppEntitlementIssueRequest {
            device_id: device_id.map(str::to_string),
            app_version: None,
        };
        let resp = client
            .issue_miniapp_entitlement(app_id, &req)
            .await
            .map_err(|e| map_http_error(e, true))?;
        if resp.entitled {
            if let Ok(jwks_val) = client.fetch_miniapp_jwks().await {
                if let Ok(jwks) = serde_json::from_value(jwks_val) {
                    let _ = self.entitlement_store.upsert_jwks(jwks);
                }
            }
        } else {
            let _ = self.entitlement_store.revoke_local_lease(app_id);
        }
        Ok(json!({
            "appId": resp.app_id,
            "entitled": resp.entitled,
            "entitlementKind": resp.entitlement_kind.as_str(),
            "openId": resp.open_id,
            "planId": resp.plan_id,
            "orderId": resp.order_id,
            "deviceId": resp.device_id,
            "entitlementToken": resp.entitlement_token,
            "issuedAt": resp.issued_at,
            "expiresAt": resp.expires_at,
            "subscriptionExpiresAt": resp.subscription_expires_at,
            "pricingModel": resp.pricing_model,
            "offlineVerified": false,
        }))
    }
}
