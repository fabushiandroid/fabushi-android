//! Installable Offline `.fapp` Mini-App Ecosystem RPCs
//! (`bhrumom/gpui-fabushi` v2.5.0 @ `dbc8c65722`, Spec `R7`).
//!
//! All `fapp.*` RPCs are strictly Tier-1 lock-free. Downloaded `.fapp` archives are
//! atomically cached under `<appDataDir>/fapp_cache/<appId>/<version>.fapp` with
//! strict reverse-DNS / semver path validation and SHA-256 verification.

use crate::telegram_ext::{
    authed_http_status_no_wipe, download_bytes_optional_auth, hex_encode,
    optional_auth_http_status_no_wipe, param_bool, param_str, param_u64, param_val,
    url_encode_path_segment, url_encode_query,
};
use rusqlite::Connection;
use serde_json::{json, Map, Value};
use sha2::{Digest, Sha256};
use std::fs;
use std::io::Write;
use std::path::Path;
use std::sync::Mutex;

const MAX_FAPP_PACKAGE_BYTES: u64 = 32 * 1024 * 1024;

fn validate_reverse_dns_app_id(raw: &str) -> Result<&str, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.len() > 128
        || trimmed.contains("..")
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains('\0')
        || !trimmed
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_'))
        || !trimmed.contains('.')
    {
        return Err(format!(
            "INVALID_APP_ID: Invalid reverse-DNS appId '{trimmed}'"
        ));
    }
    Ok(trimmed)
}

fn validate_safe_version(raw: &str) -> Result<&str, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.len() > 64
        || trimmed.contains("..")
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains('\0')
        || !trimmed
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '+' | '_'))
    {
        return Err(format!("INVALID_VERSION: Invalid version '{trimmed}'"));
    }
    Ok(trimmed)
}

pub fn handle_rpc(
    db: &Mutex<Connection>,
    app_data_dir: &Path,
    submethod: &str,
    params: &Value,
) -> Result<Value, String> {
    match submethod {
        "catalogList" => {
            let mut qs: Vec<String> = Vec::new();
            if let Some(q) = param_str(params, &["q", "query"]) {
                qs.push(format!("q={}", url_encode_query(q)));
            }
            if let Some(cat) = param_str(params, &["category"]) {
                qs.push(format!("category={}", url_encode_query(cat)));
            }
            if let Some(limit) = param_u64(params, &["limit"]) {
                qs.push(format!("limit={}", limit.clamp(1, 200)));
            }
            let path = if qs.is_empty() {
                "/api/v1/fabushi/apps/catalog".to_string()
            } else {
                format!("/api/v1/fabushi/apps/catalog?{}", qs.join("&"))
            };
            let (outcome, _) =
                optional_auth_http_status_no_wipe(db, params, "GET", &path, None, &[], 20)?;
            outcome.into_result(&path)
        }

        "catalogGet" => {
            let app_id = param_str(params, &["appId", "app_id", "id"])
                .ok_or_else(|| "fapp.catalogGet requires 'appId'".to_string())?;
            let valid_id = validate_reverse_dns_app_id(app_id)?;
            let enc = url_encode_path_segment(valid_id);
            let path = format!("/api/v1/fabushi/apps/catalog/{enc}");
            let (outcome, _) =
                optional_auth_http_status_no_wipe(db, params, "GET", &path, None, &[], 20)?;
            outcome.into_result(&path)
        }

        "downloadPackage" => {
            let app_id = param_str(params, &["appId", "app_id", "id"])
                .ok_or_else(|| "fapp.downloadPackage requires 'appId'".to_string())?;
            let version = param_str(params, &["version"])
                .ok_or_else(|| "fapp.downloadPackage requires 'version'".to_string())?;
            let valid_id = validate_reverse_dns_app_id(app_id)?;
            let valid_ver = validate_safe_version(version)?;
            let expected_sha = param_str(params, &["expectedSha256", "expected_sha256", "sha256"])
                .map(|s| s.trim().to_ascii_lowercase());
            let force_refresh = param_bool(params, &["forceRefresh", "force_refresh"]).unwrap_or(false);

            let pkg_dir = app_data_dir.join("fapp_cache").join(valid_id);
            let final_path = pkg_dir.join(format!("{valid_ver}.fapp"));

            if !force_refresh {
                if let Ok(existing_bytes) = fs::read(&final_path) {
                    if !existing_bytes.is_empty() {
                        let digest = hex_encode(&Sha256::digest(&existing_bytes));
                        if expected_sha.as_deref().is_none_or(|exp| exp == digest) {
                            return Ok(json!({
                                "appId": valid_id,
                                "version": valid_ver,
                                "localPath": final_path.to_string_lossy(),
                                "sha256": digest,
                                "byteSize": existing_bytes.len(),
                                "cached": true,
                            }));
                        }
                    }
                }
            }

            let enc_id = url_encode_path_segment(valid_id);
            let enc_ver = url_encode_path_segment(&format!("{valid_ver}.fapp"));
            let path = format!("/api/v1/fabushi/apps/packages/{enc_id}/{enc_ver}");
            let (bytes, _mime) =
                download_bytes_optional_auth(db, params, &path, MAX_FAPP_PACKAGE_BYTES, 45)?;
            if bytes.is_empty() {
                return Err("FAPP_EMPTY_PACKAGE: Server returned empty .fapp archive".to_string());
            }

            let digest = hex_encode(&Sha256::digest(&bytes));
            if let Some(ref exp) = expected_sha {
                if exp != &digest {
                    return Err(format!(
                        "FAPP_SHA256_MISMATCH: expected '{exp}', got '{digest}'"
                    ));
                }
            }

            fs::create_dir_all(&pkg_dir)
                .map_err(|e| format!("Failed creating fapp_cache directory: {e}"))?;
            let tmp_path = pkg_dir.join(format!(
                ".tmp_{valid_ver}_{}.fapp",
                uuid::Uuid::new_v4().simple()
            ));
            let write_res = (|| -> Result<(), String> {
                let mut f = fs::File::create(&tmp_path)
                    .map_err(|e| format!("Failed creating temp .fapp file: {e}"))?;
                f.write_all(&bytes)
                    .map_err(|e| format!("Failed writing .fapp archive: {e}"))?;
                f.sync_all()
                    .map_err(|e| format!("Failed syncing .fapp archive: {e}"))?;
                drop(f);
                fs::rename(&tmp_path, &final_path)
                    .map_err(|e| format!("Failed atomically renaming .fapp archive: {e}"))?;
                Ok(())
            })();
            if let Err(e) = write_res {
                let _ = fs::remove_file(&tmp_path);
                return Err(e);
            }

            Ok(json!({
                "appId": valid_id,
                "version": valid_ver,
                "localPath": final_path.to_string_lossy(),
                "sha256": digest,
                "byteSize": bytes.len(),
                "cached": false,
            }))
        }

        "listInstalled" => {
            let outcome = authed_http_status_no_wipe(
                db,
                params,
                "GET",
                "/api/v1/fabushi/apps/installed",
                None,
                &[],
                20,
            )?;
            outcome.into_result("/api/v1/fabushi/apps/installed")
        }

        "upsertInstalled" => {
            let body = if let Some(apps) = param_val(params, &["apps"]) {
                json!({ "apps": apps })
            } else {
                let mut map = Map::new();
                if let Some(obj) = params.as_object() {
                    for (k, v) in obj {
                        if matches!(
                            k.as_str(),
                            "serverEndpoint" | "endpoint" | "authToken" | "token"
                        ) {
                            continue;
                        }
                        map.insert(k.clone(), v.clone());
                    }
                }
                Value::Object(map)
            };
            let outcome = authed_http_status_no_wipe(
                db,
                params,
                "PUT",
                "/api/v1/fabushi/apps/installed",
                Some(body),
                &[],
                20,
            )?;
            outcome.into_result("/api/v1/fabushi/apps/installed")
        }

        "uninstall" => {
            let app_id = param_str(params, &["appId", "app_id", "id"])
                .ok_or_else(|| "fapp.uninstall requires 'appId'".to_string())?;
            let valid_id = validate_reverse_dns_app_id(app_id)?;
            let enc = url_encode_path_segment(valid_id);
            let path = format!("/api/v1/fabushi/apps/installed/{enc}");
            let outcome = authed_http_status_no_wipe(db, params, "DELETE", &path, None, &[], 20)?;
            let val = outcome.into_result(&path)?;
            let _ = fs::remove_dir_all(app_data_dir.join("fapp_cache").join(valid_id));
            Ok(val)
        }

        "syncPull" => {
            let app_id = param_str(params, &["appId", "app_id", "id"])
                .ok_or_else(|| "fapp.syncPull requires 'appId'".to_string())?;
            let valid_id = validate_reverse_dns_app_id(app_id)?;
            let enc = url_encode_path_segment(valid_id);
            let mut qs: Vec<String> = Vec::new();
            if let Some(cursor) = param_str(params, &["cursor"]) {
                qs.push(format!("cursor={}", url_encode_query(cursor)));
            }
            if let Some(limit) = param_u64(params, &["limit"]) {
                qs.push(format!("limit={}", limit.clamp(1, 500)));
            }
            let path = if qs.is_empty() {
                format!("/api/v1/fabushi/apps/{enc}/sync")
            } else {
                format!("/api/v1/fabushi/apps/{enc}/sync?{}", qs.join("&"))
            };
            let outcome = authed_http_status_no_wipe(db, params, "GET", &path, None, &[], 20)?;
            outcome.into_result(&path)
        }

        "syncPush" => {
            let app_id = param_str(params, &["appId", "app_id", "id"])
                .ok_or_else(|| "fapp.syncPush requires 'appId'".to_string())?;
            let valid_id = validate_reverse_dns_app_id(app_id)?;
            let enc = url_encode_path_segment(valid_id);
            let path = format!("/api/v1/fabushi/apps/{enc}/sync");
            let mut body = Map::new();
            if let Some(deltas) = param_val(params, &["deltas"]) {
                body.insert("deltas".into(), deltas.clone());
            } else if let Some(obj) = params.as_object() {
                for (k, v) in obj {
                    if matches!(
                        k.as_str(),
                        "appId" | "app_id" | "id" | "serverEndpoint" | "endpoint" | "authToken" | "token"
                    ) {
                        continue;
                    }
                    body.insert(k.clone(), v.clone());
                }
            }
            let outcome = authed_http_status_no_wipe(
                db,
                params,
                "POST",
                &path,
                Some(Value::Object(body)),
                &[],
                20,
            )?;
            outcome.into_result(&path)
        }

        other => Err(format!("Unsupported fapp method: {other}")),
    }
}
