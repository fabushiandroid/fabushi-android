//! `mahayana_android_host` (`libmahayana_app_host.so`) — Fabushi Android v3.0.0
//!
//! Razor-thin Android JNI & C FFI bridge delegating directly to Desktop's canonical
//! single-kernel closure (`gpui_telegram_client` + `opencode_core` + `gpui_telegram_proto`).
//!
//! Preserves exact JNI symbols for `com.ombhrum.fabushi.core.MahayanaHost`:
//! - `Java_com_ombhrum_fabushi_core_MahayanaHost_nativeCreate`
//! - `Java_com_ombhrum_fabushi_core_MahayanaHost_nativeCreateTest`
//! - `Java_com_ombhrum_fabushi_core_MahayanaHost_nativeDispatch`
//! - `Java_com_ombhrum_fabushi_core_MahayanaHost_nativeDestroy`

pub mod auth;
pub mod auth_payments;
pub mod chats;
pub mod events;
pub mod ops;
pub mod plugins;
pub mod state;

use jni::JNIEnv;
use jni::objects::{JObject, JString};
use jni::sys::{jlong, jstring};
use parking_lot::Mutex;
use serde_json::{Value, json};
use std::collections::HashMap;
use std::ffi::{CStr, CString};
use std::os::raw::c_char;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::Path;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, LazyLock};

pub use state::{AndroidHost, HostError, HostResult};

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static HOST_REGISTRY: LazyLock<Mutex<HashMap<i64, Arc<AndroidHost>>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

impl AndroidHost {
    /// Dispatches a Section 18 JSON request (`{"method": "<ns>.<op>", "params": {...}}`)
    /// and returns `{"ok": true, "data": ...}` or `{"ok": false, "error": {...}}`.
    pub fn dispatch_json(&self, request_json: &str) -> String {
        let parsed: Value = match serde_json::from_str(request_json) {
            Ok(v) => v,
            Err(e) => {
                return error_envelope(HostError::invalid_params(format!(
                    "Invalid request JSON: {e}"
                )));
            }
        };
        let method = match parsed.get("method").and_then(Value::as_str) {
            Some(m) if !m.trim().is_empty() => m.trim(),
            _ => {
                return error_envelope(HostError::invalid_params(
                    "Request missing non-empty 'method'",
                ));
            }
        };
        let params = parsed.get("params").cloned().unwrap_or_else(|| json!({}));

        match self.dispatch(method, &params) {
            Ok(data) => json!({ "ok": true, "data": data }).to_string(),
            Err(err) => error_envelope(err),
        }
    }

    pub fn dispatch(&self, method: &str, params: &Value) -> HostResult {
        if let Some(sub) = method.strip_prefix("auth.") {
            return auth::handle_auth_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("sync.") {
            return events::handle_sync_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("chats.") {
            return chats::handle_chats_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("messages.") {
            return chats::handle_messages_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("bots.") {
            return ops::handle_bots_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("workflows.") {
            return ops::handle_workflows_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("computers.") {
            return ops::handle_computers_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("billing.") {
            return ops::handle_billing_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("marketplace.") {
            return ops::handle_marketplace_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("vault.") {
            return ops::handle_vault_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("resilience.") {
            return ops::handle_resilience_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("app.") {
            return ops::handle_app_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("plugins.") {
            return plugins::handle_plugins_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("miniapps.") {
            return plugins::handle_miniapps_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("scenes.") {
            return plugins::handle_scenes_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("moderation.") {
            return plugins::handle_moderation_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("hermes.") {
            return ops::handle_hermes_rpc(self, sub, params);
        }
        if let Some(sub) = method.strip_prefix("activity.") {
            return ops::handle_activity_rpc(self, sub, params);
        }

        // Minimal compatibility aliases preserved for MiniAppWebMcpSurface / diagnostics
        match method {
            "platform.request" => plugins::handle_platform_request_compat(self, params),
            "feature.info" => Ok(json!({
                "platform": "android",
                "protocol_version": "3",
                "runtime_version": if self.test_mode { "3.2.0-test" } else { "3.2.0" },
                "desktop_kernel_version": "2.64.0",
                "desktop_kernel_commit": "0f16b0e117",
                "engine": "gpui-fabushi-single-kernel",
            })),
            "feature.auth.status" => {
                let st = self.state.lock();
                let active = st.active_account();
                let logged_in = active.is_some_and(|a| !a.token.is_empty());
                Ok(json!({
                    "loggedIn": logged_in,
                    "authenticated": logged_in,
                    "deviceId": st.device_id,
                    "user": active.map(|a| json!({
                        "id": a.user_id.to_string(),
                        "username": a.username,
                        "nickname": a.display_name,
                    })),
                }))
            }
            "feature.receive" => Ok(json!({ "type": "" })),
            other => Err(HostError::new(
                "unsupported_method",
                format!("Unsupported MahayanaHost method: {other}"),
                false,
                None,
            )),
        }
    }
}

fn error_envelope(err: HostError) -> String {
    json!({
        "ok": false,
        "error": err,
    })
    .to_string()
}

// ============================================================================
// Handle Registry, JNI Entrypoints & C ABI Entrypoints
// ============================================================================

fn register_host(app_data_dir: &str, test_mode: bool) -> i64 {
    let dir = if app_data_dir.trim().is_empty() {
        std::env::temp_dir().join("fabushi_android_host_default")
    } else {
        Path::new(app_data_dir).to_path_buf()
    };

    match AndroidHost::new(&dir, test_mode) {
        Ok(host) => {
            let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
            HOST_REGISTRY.lock().insert(handle, Arc::new(host));
            handle
        }
        Err(_) => 0,
    }
}

fn dispatch_by_handle(handle: i64, request_json: &str) -> String {
    let host = HOST_REGISTRY.lock().get(&handle).cloned();
    match host {
        Some(h) => h.dispatch_json(request_json),
        None => error_envelope(HostError::new(
            "invalid_handle",
            format!("Invalid or closed MahayanaHost handle: {handle}"),
            false,
            None,
        )),
    }
}

fn destroy_by_handle(handle: i64) {
    if let Some(host) = HOST_REGISTRY.lock().remove(&handle) {
        host.shutdown();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ombhrum_fabushi_core_MahayanaHost_nativeCreate(
    mut env: JNIEnv,
    _obj: JObject,
    app_data_dir: JString,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        let dir: String = match env.get_string(&app_data_dir) {
            Ok(s) => s.into(),
            Err(_) => return 0,
        };
        register_host(&dir, false)
    }))
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ombhrum_fabushi_core_MahayanaHost_nativeCreateTest(
    mut env: JNIEnv,
    _obj: JObject,
    app_data_dir: JString,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        let dir: String = match env.get_string(&app_data_dir) {
            Ok(s) => s.into(),
            Err(_) => return 0,
        };
        register_host(&dir, true)
    }))
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ombhrum_fabushi_core_MahayanaHost_nativeDispatch(
    mut env: JNIEnv,
    _obj: JObject,
    handle: jlong,
    request_json: JString,
) -> jstring {
    let response = catch_unwind(AssertUnwindSafe(|| {
        let req: String = match env.get_string(&request_json) {
            Ok(s) => s.into(),
            Err(e) => {
                return error_envelope(HostError::invalid_params(format!(
                    "JNI invalid request_json string: {e}"
                )));
            }
        };
        dispatch_by_handle(handle, &req)
    }))
    .unwrap_or_else(|_| {
        error_envelope(HostError::internal(
            "Native host panic caught across JNI boundary",
        ))
    });

    match env.new_string(&response) {
        Ok(js) => js.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_ombhrum_fabushi_core_MahayanaHost_nativeDestroy(
    _env: JNIEnv,
    _obj: JObject,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        destroy_by_handle(handle);
    }));
}

// ============================================================================
// C ABI Entrypoints
// ============================================================================

#[unsafe(no_mangle)]
pub unsafe extern "C" fn mahayana_app_host_create(app_data_dir: *const c_char) -> i64 {
    catch_unwind(AssertUnwindSafe(|| {
        let dir = if app_data_dir.is_null() {
            ""
        } else {
            unsafe { CStr::from_ptr(app_data_dir).to_str().unwrap_or("") }
        };
        register_host(dir, false)
    }))
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub unsafe extern "C" fn mahayana_app_host_create_test(app_data_dir: *const c_char) -> i64 {
    catch_unwind(AssertUnwindSafe(|| {
        let dir = if app_data_dir.is_null() {
            ""
        } else {
            unsafe { CStr::from_ptr(app_data_dir).to_str().unwrap_or("") }
        };
        register_host(dir, true)
    }))
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub unsafe extern "C" fn mahayana_app_host_dispatch_with_handle(
    handle: i64,
    request_json: *const c_char,
) -> *mut c_char {
    let resp = catch_unwind(AssertUnwindSafe(|| {
        if request_json.is_null() {
            return error_envelope(HostError::invalid_params("Null request_json pointer"));
        }
        let req = match unsafe { CStr::from_ptr(request_json).to_str() } {
            Ok(s) => s,
            Err(e) => {
                return error_envelope(HostError::invalid_params(format!("Invalid UTF-8: {e}")));
            }
        };
        dispatch_by_handle(handle, req)
    }))
    .unwrap_or_else(|_| error_envelope(HostError::internal("C FFI panic caught")));

    CString::new(resp)
        .unwrap_or_else(|_| {
            CString::new(r#"{"ok":false,"error":{"code":"internal_error","message":"NUL byte","retryable":false}}"#).unwrap()
        })
        .into_raw()
}

#[unsafe(no_mangle)]
pub extern "C" fn mahayana_app_host_destroy(handle: i64) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        destroy_by_handle(handle);
    }));
}

#[unsafe(no_mangle)]
pub unsafe extern "C" fn mahayana_app_host_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        let _ = catch_unwind(AssertUnwindSafe(|| {
            drop(unsafe { CString::from_raw(ptr) });
        }));
    }
}
