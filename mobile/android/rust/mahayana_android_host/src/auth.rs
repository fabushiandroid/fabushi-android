//! Auth, Split-Key V2 Argon2id login/register, 2FA, Alipay, Multi-Account switcher,
//! Sessions, Profile, and Local Argon2id Passcode (`auth.*` — 20 RPCs).

use gpui_telegram_client::config::ClientConfig;
use gpui_telegram_client::net::http_client::{AuthStepOutcome, LoginRequest};
use gpui_telegram_proto::contracts::{TwoFactorVerifyRequest, UpdateProfileRequest};
use gpui_telegram_proto::user_vault::{
    Argon2KdfParamsDto, SplitKeyEmailRegisterRequest, SplitKeyLoginRequest, SplitKeyRegisterRequest,
    UpgradeSplitKeyRequest,
};
use serde_json::{Value, json};

use crate::state::{
    AndroidHost, HostError, HostResult, StoredAccount, account_record_json, derive_split_key_v2,
    generate_salt_16_b64, hash_passcode_argon2id, opt_bool, opt_str, verify_passcode_argon2id,
};

fn persist_authenticated_account(
    host: &AndroidHost,
    user_id: u64,
    username: String,
    display_name: String,
    session_id: String,
    token: String,
) -> Result<(), HostError> {
    let mut st = host.state.lock();
    let server_url = st.server_url.clone();
    let account_id = format!("{server_url}#{user_id}");
    let rec = StoredAccount {
        account_id: account_id.clone(),
        user_id,
        username,
        display_name,
        server_url,
        session_id,
        token: token.clone(),
    };
    if let Some(slot) = st.accounts.iter_mut().find(|a| a.account_id == account_id) {
        *slot = rec;
    } else {
        st.accounts.push(rec);
    }
    st.active_account_id = Some(account_id);
    host.save_state(&st)?;
    let device_id = st.device_id.clone();
    drop(st);

    let client = host.client();
    client.set_token(Some(token));
    client.ws_transport.set_device_id(Some(device_id));
    Ok(())
}

pub fn handle_auth_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    match sub {
        "status" => {
            let st = host.state.lock();
            let active = st.active_account();
            Ok(json!({
                "authenticated": active.is_some_and(|a| !a.token.is_empty()),
                "server_url": st.server_url,
                "user_id": active.map(|a| a.user_id),
                "username": active.map(|a| a.username.clone()),
                "device_id": st.device_id,
                "passcode_enabled": st.passcode_enabled(),
                "ws_status": host.ws_status_wire(),
            }))
        }

        "setEndpoint" => {
            let raw = opt_str(params, &["server_url", "serverUrl", "endpoint"])
                .ok_or_else(|| HostError::invalid_params("auth.setEndpoint requires 'server_url'"))?;
            let normalized = ClientConfig::normalize_url(raw);
            let snapshot = {
                let mut st = host.state.lock();
                st.server_url = normalized.clone();
                host.save_state(&st)?;
                st.clone()
            };
            let client = host.rebuild_client_for_state(&snapshot)?;
            let probe = host.runtime.block_on(client.http_client.fetch_server_status());
            let (reachable, server_version) = match probe {
                Ok(status) => (true, Some(status.version)),
                Err(_) => (false, None),
            };
            Ok(json!({
                "server_url": normalized,
                "reachable": reachable,
                "server_version": server_version,
            }))
        }

        "kdfParams" => {
            let id = opt_str(params, &["username_or_email", "username", "email"])
                .ok_or_else(|| HostError::invalid_params("auth.kdfParams requires 'username_or_email'"))?;
            let client = host.client();
            let resp = host
                .runtime
                .block_on(client.http_client.get_auth_kdf_params(id))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "login" => {
            let username = opt_str(params, &["username", "email"])
                .ok_or_else(|| HostError::invalid_params("auth.login requires 'username'"))?
                .to_string();
            let password = params
                .get("password")
                .and_then(Value::as_str)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| HostError::invalid_params("auth.login requires 'password'"))?
                .to_string();
            let device_name = opt_str(params, &["device_name", "deviceName"])
                .unwrap_or("Fabushi Android")
                .to_string();
            let two_fa_code = opt_str(params, &["two_fa_code", "twoFaCode"]).map(str::to_string);
            let client = host.client();

            let kdf = host
                .runtime
                .block_on(client.http_client.get_auth_kdf_params(&username))
                .ok();

            let (outcome, upgrade_v1) = match kdf {
                Some(ref kp) if kp.auth_version == 2 && !kp.auth_salt_b64.trim().is_empty() => {
                    let (verifier, _kek) =
                        derive_split_key_v2(&password, &kp.auth_salt_b64, &kp.kdf_params)?;
                    let req = SplitKeyLoginRequest {
                        username: username.clone(),
                        password: String::new(),
                        device_name: device_name.clone(),
                        auth_verifier_b64: Some(verifier),
                    };
                    let res = host
                        .runtime
                        .block_on(client.http_client.login_split_key_with_2fa(&req))
                        .map_err(HostError::from_http)?;
                    (res, false)
                }
                _ => {
                    let req = LoginRequest {
                        username: username.clone(),
                        password: password.clone(),
                        device_name: device_name.clone(),
                    };
                    let res = host
                        .runtime
                        .block_on(client.http_client.login_with_2fa(&req))
                        .map_err(HostError::from_http)?;
                    (res, true)
                }
            };

            match outcome {
                AuthStepOutcome::TwoFactorRequired(challenge) => {
                    if let Some(code) = two_fa_code {
                        let req = TwoFactorVerifyRequest {
                            challenge_token: challenge.challenge_token.clone(),
                            cloud_password: code,
                            device_name: Some(device_name.clone()),
                        };
                        let verified = host
                            .runtime
                            .block_on(client.http_client.verify_2fa(&req))
                            .map_err(HostError::from_http)?;
                        let disp = verified
                            .first_name
                            .clone()
                            .unwrap_or_else(|| verified.username.clone());
                        persist_authenticated_account(
                            host,
                            verified.user_id,
                            verified.username.clone(),
                            disp,
                            verified.session_id.clone(),
                            verified.token.clone(),
                        )?;
                        return Ok(json!({
                            "status": "authenticated",
                            "session": verified,
                        }));
                    }
                    Ok(json!({
                        "status": "2fa_required",
                        "challenge": challenge,
                    }))
                }
                AuthStepOutcome::Authenticated(session) => {
                    let disp = session
                        .first_name
                        .clone()
                        .unwrap_or_else(|| session.username.clone());
                    persist_authenticated_account(
                        host,
                        session.user_id,
                        session.username.clone(),
                        disp,
                        session.session_id.clone(),
                        session.token.clone(),
                    )?;
                    if upgrade_v1 {
                        if let Ok(salt) = generate_salt_16_b64() {
                            let kdf_params = Argon2KdfParamsDto::default();
                            if let Ok((verifier, _)) = derive_split_key_v2(&password, &salt, &kdf_params) {
                                let up = UpgradeSplitKeyRequest {
                                    old_password: password,
                                    auth_salt_b64: salt,
                                    auth_verifier_b64: verifier,
                                    kdf_params,
                                };
                                let _ = host
                                    .runtime
                                    .block_on(client.http_client.upgrade_split_key(&session.token, &up));
                            }
                        }
                    }
                    Ok(json!({
                        "status": "authenticated",
                        "session": session,
                    }))
                }
            }
        }

        "register" => {
            let username = opt_str(params, &["username"])
                .ok_or_else(|| HostError::invalid_params("auth.register requires 'username'"))?
                .to_string();
            let password = params
                .get("password")
                .and_then(Value::as_str)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| HostError::invalid_params("auth.register requires 'password'"))?;
            let first_name = opt_str(params, &["first_name", "firstName"])
                .unwrap_or(&username)
                .to_string();
            let last_name = opt_str(params, &["last_name", "lastName"]).map(str::to_string);
            let device_name = opt_str(params, &["device_name", "deviceName"])
                .unwrap_or("Fabushi Android")
                .to_string();
            let auto_welcome = opt_bool(params, &["auto_welcome", "autoWelcome"]).unwrap_or(true);

            let salt = generate_salt_16_b64()?;
            let kdf_params = Argon2KdfParamsDto::default();
            let (verifier, _kek) = derive_split_key_v2(password, &salt, &kdf_params)?;
            let req = SplitKeyRegisterRequest {
                username,
                password: None,
                first_name,
                last_name,
                device_name,
                auto_welcome,
                auth_version: Some(2),
                auth_salt_b64: Some(salt),
                auth_verifier_b64: Some(verifier),
                kdf_params: Some(kdf_params),
            };
            let client = host.client();
            let session = host
                .runtime
                .block_on(client.http_client.register_split_key(&req))
                .map_err(HostError::from_http)?;
            let disp = session
                .first_name
                .clone()
                .unwrap_or_else(|| session.username.clone());
            persist_authenticated_account(
                host,
                session.user_id,
                session.username.clone(),
                disp,
                session.session_id.clone(),
                session.token.clone(),
            )?;
            serde_json::to_value(session).map_err(|e| HostError::internal(e.to_string()))
        }

        "emailSendCode" => {
            let email = opt_str(params, &["email"])
                .ok_or_else(|| HostError::invalid_params("auth.emailSendCode requires 'email'"))?;
            let client = host.client();
            let resp = host
                .runtime
                .block_on(client.http_client.email_send_code(email))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "emailRegister" => {
            let email = opt_str(params, &["email"])
                .ok_or_else(|| HostError::invalid_params("auth.emailRegister requires 'email'"))?
                .to_string();
            let code = opt_str(params, &["code"])
                .ok_or_else(|| HostError::invalid_params("auth.emailRegister requires 'code'"))?
                .to_string();
            let username = opt_str(params, &["username"])
                .ok_or_else(|| HostError::invalid_params("auth.emailRegister requires 'username'"))?
                .to_string();
            let password = params
                .get("password")
                .and_then(Value::as_str)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| HostError::invalid_params("auth.emailRegister requires 'password'"))?;
            let first_name = opt_str(params, &["first_name", "firstName"])
                .unwrap_or(&username)
                .to_string();
            let last_name = opt_str(params, &["last_name", "lastName"]).map(str::to_string);
            let device_name = opt_str(params, &["device_name", "deviceName"])
                .unwrap_or("Fabushi Android")
                .to_string();

            let salt = generate_salt_16_b64()?;
            let kdf_params = Argon2KdfParamsDto::default();
            let (verifier, _kek) = derive_split_key_v2(password, &salt, &kdf_params)?;
            let req = SplitKeyEmailRegisterRequest {
                email,
                code,
                username,
                password: None,
                first_name,
                last_name,
                device_name,
                auth_version: Some(2),
                auth_salt_b64: Some(salt),
                auth_verifier_b64: Some(verifier),
                kdf_params: Some(kdf_params),
            };
            let client = host.client();
            let session = host
                .runtime
                .block_on(client.http_client.email_register_split_key(&req))
                .map_err(HostError::from_http)?;
            let disp = session
                .first_name
                .clone()
                .unwrap_or_else(|| session.username.clone());
            persist_authenticated_account(
                host,
                session.user_id,
                session.username.clone(),
                disp,
                session.session_id.clone(),
                session.token.clone(),
            )?;
            serde_json::to_value(session).map_err(|e| HostError::internal(e.to_string()))
        }

        "alipayStart" => {
            let client = host.client();
            let resp = host
                .runtime
                .block_on(client.http_client.alipay_start())
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "alipayPoll" => {
            let attempt_id = opt_str(params, &["attempt_id", "attemptId"])
                .ok_or_else(|| HostError::invalid_params("auth.alipayPoll requires 'attempt_id'"))?;
            let client = host.client();
            let resp = host
                .runtime
                .block_on(client.http_client.alipay_poll(attempt_id))
                .map_err(HostError::from_http)?;
            if resp.is_completed() {
                if let Some(ref sess) = resp.session {
                    let disp = sess
                        .first_name
                        .clone()
                        .unwrap_or_else(|| sess.username.clone());
                    persist_authenticated_account(
                        host,
                        sess.user_id,
                        sess.username.clone(),
                        disp,
                        sess.session_id.clone(),
                        sess.token.clone(),
                    )?;
                } else if let (Some(tok), Some(uid)) = (resp.token.clone(), resp.user_id) {
                    let uname = resp.username.clone().unwrap_or_else(|| format!("user_{uid}"));
                    persist_authenticated_account(
                        host,
                        uid,
                        uname.clone(),
                        uname,
                        format!("alipay-{attempt_id}"),
                        tok,
                    )?;
                }
            }
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "logout" => {
            let client = host.client();
            client.ws_transport.stop();
            let tok_opt = host.state.lock().active_token().map(str::to_string);
            if let Some(tok) = tok_opt {
                let _ = host.runtime.block_on(client.http_client.logout(&tok));
            }
            client.set_token(None);
            let mut st = host.state.lock();
            if let Some(active_id) = st.active_account_id.clone() {
                if let Some(acc) = st.accounts.iter_mut().find(|a| a.account_id == active_id) {
                    acc.token.clear();
                }
            }
            st.active_account_id = None;
            host.save_state(&st)?;
            Ok(json!({ "logged_out": true }))
        }

        "me" => {
            let token = host.require_token()?;
            let client = host.client();
            let resp = host
                .runtime
                .block_on(client.http_client.get_my_profile(&token))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "updateProfile" => {
            let token = host.require_token()?;
            let req = UpdateProfileRequest {
                first_name: opt_str(params, &["first_name", "firstName"]).map(str::to_string),
                last_name: opt_str(params, &["last_name", "lastName"]).map(str::to_string),
                username: opt_str(params, &["username"]).map(str::to_string),
                phone: opt_str(params, &["phone"]).map(str::to_string),
                bio: params
                    .get("bio")
                    .and_then(Value::as_str)
                    .map(str::to_string),
                avatar_media_id: opt_str(params, &["avatar_media_id", "photo_file_id"])
                    .map(str::to_string),
                emoji_status: opt_str(params, &["emoji_status"]).map(str::to_string),
            };
            let client = host.client();
            let resp = host
                .runtime
                .block_on(client.http_client.update_user_profile(&token, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "accountsList" => {
            let st = host.state.lock();
            let active_id = st.active_account_id.as_deref();
            let accounts: Vec<Value> = st
                .accounts
                .iter()
                .map(|a| account_record_json(a, active_id))
                .collect();
            Ok(json!({
                "active_account_id": st.active_account_id,
                "accounts": accounts,
            }))
        }

        "accountSwitch" => {
            let account_id = opt_str(params, &["account_id", "accountId"])
                .ok_or_else(|| HostError::invalid_params("auth.accountSwitch requires 'account_id'"))?;
            let (snapshot, active_json, endpoint_changed) = {
                let mut st = host.state.lock();
                let found = st
                    .accounts
                    .iter()
                    .find(|a| a.account_id == account_id)
                    .cloned()
                    .ok_or_else(|| {
                        HostError::invalid_params(format!("Unknown account_id: {account_id}"))
                    })?;
                let ep_changed = st.server_url != found.server_url;
                st.server_url = found.server_url.clone();
                st.active_account_id = Some(found.account_id.clone());
                host.save_state(&st)?;
                let aj = account_record_json(&found, Some(&found.account_id));
                (st.clone(), aj, ep_changed)
            };
            let client = if endpoint_changed {
                host.rebuild_client_for_state(&snapshot)?
            } else {
                let c = host.client();
                c.ws_transport.stop();
                c
            };
            let tok = snapshot.active_token().map(str::to_string);
            client.set_token(tok.clone());
            if tok.is_some() {
                client.ws_transport.start();
            }
            Ok(json!({
                "switched": true,
                "active_account": active_json,
            }))
        }

        "accountRemove" => {
            let account_id = opt_str(params, &["account_id", "accountId"])
                .ok_or_else(|| HostError::invalid_params("auth.accountRemove requires 'account_id'"))?;
            let mut st = host.state.lock();
            st.accounts.retain(|a| a.account_id != account_id);
            let was_active = st.active_account_id.as_deref() == Some(account_id);
            if was_active {
                st.active_account_id = st.accounts.first().map(|a| a.account_id.clone());
            }
            host.save_state(&st)?;
            let next_token = st.active_token().map(str::to_string);
            let active_id = st.active_account_id.as_deref();
            let accounts: Vec<Value> = st
                .accounts
                .iter()
                .map(|a| account_record_json(a, active_id))
                .collect();
            drop(st);
            if was_active {
                let c = host.client();
                c.ws_transport.stop();
                c.set_token(next_token);
            }
            Ok(json!({
                "removed": true,
                "accounts": accounts,
            }))
        }

        "passcodeSet" => {
            let new_code = params
                .get("passcode")
                .and_then(Value::as_str)
                .map(str::trim)
                .unwrap_or("");
            let current = opt_str(params, &["current_passcode", "currentPasscode"]);
            let mut st = host.state.lock();
            if st.passcode_enabled() {
                let cur = current.ok_or_else(|| {
                    HostError::invalid_params("current_passcode required when passcode is already set")
                })?;
                let ok = verify_passcode_argon2id(
                    cur,
                    st.passcode_salt_b64.as_deref().unwrap_or(""),
                    st.passcode_hash_b64.as_deref().unwrap_or(""),
                );
                if !ok {
                    return Err(HostError::new("invalid_passcode", "Current passcode is incorrect", false, None));
                }
            }
            if new_code.is_empty() {
                st.passcode_salt_b64 = None;
                st.passcode_hash_b64 = None;
            } else {
                let (salt, hash) = hash_passcode_argon2id(new_code)?;
                st.passcode_salt_b64 = Some(salt);
                st.passcode_hash_b64 = Some(hash);
            }
            host.save_state(&st)?;
            Ok(json!({ "passcode_enabled": st.passcode_enabled() }))
        }

        "passcodeVerify" => {
            let code = params
                .get("passcode")
                .and_then(Value::as_str)
                .map(str::trim)
                .unwrap_or("");
            let st = host.state.lock();
            let valid = if !st.passcode_enabled() {
                true
            } else {
                verify_passcode_argon2id(
                    code,
                    st.passcode_salt_b64.as_deref().unwrap_or(""),
                    st.passcode_hash_b64.as_deref().unwrap_or(""),
                )
            };
            Ok(json!({ "valid": valid }))
        }

        "sessionsList" => {
            let token = host.require_token()?;
            let client = host.client();
            let sessions = host
                .runtime
                .block_on(client.http_client.list_sessions(&token))
                .map_err(HostError::from_http)?;
            Ok(json!({ "sessions": sessions }))
        }

        "sessionRevoke" => {
            let token = host.require_token()?;
            let sid = opt_str(params, &["session_id", "sessionId"])
                .ok_or_else(|| HostError::invalid_params("auth.sessionRevoke requires 'session_id'"))?;
            let client = host.client();
            host.runtime
                .block_on(client.http_client.revoke_session(&token, sid))
                .map_err(HostError::from_http)?;
            Ok(json!({ "revoked": true }))
        }

        "sessionsRevokeOthers" => {
            let token = host.require_token()?;
            let client = host.client();
            host.runtime
                .block_on(client.http_client.revoke_other_sessions(&token))
                .map_err(HostError::from_http)?;
            Ok(json!({ "revoked": true }))
        }

        other => Err(HostError::invalid_params(format!(
            "Unsupported auth method: auth.{other}"
        ))),
    }
}
