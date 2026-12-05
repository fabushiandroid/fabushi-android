//! Apple Content Hub (`catalog.*`) & User Creations (`creations.*`) (`F26`).
//!
//! All 10 RPCs are strictly Tier-1 lock-free HTTP handlers with strict category
//! allowlist validation (blocking path injection) and dual-compat 404/405 fallback
//! between canonical upstream `25fd2165` routes and Spec §8.2 routes.

use crate::telegram_ext::{
    authed_http_status_no_wipe, insert_opt_bool, insert_opt_str, insert_opt_u64, insert_opt_val,
    optional_auth_http_status_no_wipe, param_bool, param_str, param_u64, url_encode_path_segment,
    url_encode_query,
};
use rusqlite::Connection;
use serde_json::{json, Map, Value};
use std::sync::Mutex;

const ALLOWED_CATALOG_CATEGORIES: [&str; 6] = [
    "books",
    "music",
    "games",
    "appstore",
    "all",
    "recommend",
];

fn validate_catalog_category(raw: &str) -> Result<&'static str, String> {
    let trimmed = raw.trim();
    if trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains("..") || trimmed.contains('\0') {
        return Err(format!(
            "INVALID_CATEGORY: Path traversal or illegal characters in category '{trimmed}'"
        ));
    }
    for &allowed in &ALLOWED_CATALOG_CATEGORIES {
        if allowed.eq_ignore_ascii_case(trimmed) {
            return Ok(allowed);
        }
    }
    Err(format!(
        "INVALID_CATEGORY: Unsupported catalog category '{trimmed}'; expected one of {}",
        ALLOWED_CATALOG_CATEGORIES.join("|")
    ))
}

fn call_optional_with_fallback(
    db: &Mutex<Connection>,
    params: &Value,
    primary_path: &str,
    fallback_path: Option<&str>,
    timeout_secs: u64,
) -> Result<Value, String> {
    let (primary, _) = optional_auth_http_status_no_wipe(
        db,
        params,
        "GET",
        primary_path,
        None,
        &[],
        timeout_secs,
    )?;
    if primary.is_not_found_or_not_allowed() {
        if let Some(fb_path) = fallback_path {
            let (fb, _) = optional_auth_http_status_no_wipe(
                db,
                params,
                "GET",
                fb_path,
                None,
                &[],
                timeout_secs,
            )?;
            return fb.into_result(fb_path);
        }
    }
    primary.into_result(primary_path)
}

fn call_authed_with_fallback(
    db: &Mutex<Connection>,
    params: &Value,
    primary_method: &str,
    primary_path: &str,
    fallback_method: Option<&str>,
    fallback_path: Option<&str>,
    body: Option<Value>,
    timeout_secs: u64,
) -> Result<Value, String> {
    let primary = authed_http_status_no_wipe(
        db,
        params,
        primary_method,
        primary_path,
        body.clone(),
        &[],
        timeout_secs,
    )?;
    if primary.is_not_found_or_not_allowed() {
        if let (Some(fb_m), Some(fb_p)) = (fallback_method, fallback_path) {
            let fb = authed_http_status_no_wipe(db, params, fb_m, fb_p, body, &[], timeout_secs)?;
            return fb.into_result(fb_p);
        }
    }
    primary.into_result(primary_path)
}

pub fn handle_catalog_rpc(
    db: &Mutex<Connection>,
    submethod: &str,
    params: &Value,
) -> Result<Value, String> {
    match submethod {
        "list" => {
            let category = match params.get("category") {
                None | Some(Value::Null) => "all",
                Some(Value::String(s)) => validate_catalog_category(s)?,
                Some(_) => {
                    return Err("INVALID_CATEGORY: 'category' must be a string".to_string());
                }
            };

            let mut qs = Vec::new();
            if let Some(q) = param_str(params, &["q", "query"]) {
                qs.push(format!("q={}", url_encode_query(q)));
            }
            if let Some(sort) = param_str(params, &["sort"]) {
                qs.push(format!("sort={}", url_encode_query(sort)));
            }
            if let Some(cursor) = param_str(params, &["cursor"]) {
                qs.push(format!("cursor={}", url_encode_query(cursor)));
            }
            if let Some(limit) = param_u64(params, &["limit"]) {
                qs.push(format!("limit={}", limit.clamp(1, 100)));
            }
            if let Some(offset) = param_u64(params, &["offset"]) {
                qs.push(format!("offset={offset}"));
            }

            let base = if category == "all" {
                "/api/v1/catalog".to_string()
            } else {
                format!("/api/v1/catalog/{category}")
            };
            let path = if qs.is_empty() {
                base
            } else {
                format!("{base}?{}", qs.join("&"))
            };
            call_optional_with_fallback(db, params, &path, None, 20)
        }

        "getItem" => {
            let id = param_str(params, &["itemId", "item_id", "id"])
                .ok_or_else(|| "catalog.getItem requires 'itemId'".to_string())?;
            let enc = url_encode_path_segment(id);
            call_optional_with_fallback(
                db,
                params,
                &format!("/api/v1/creations/{enc}"),
                Some(&format!("/api/v1/catalog/{enc}")),
                20,
            )
        }

        "updateItemState" => {
            let id = param_str(params, &["itemId", "item_id", "id"])
                .ok_or_else(|| "catalog.updateItemState requires 'itemId'".to_string())?;
            let enc = url_encode_path_segment(id);
            let mut body = Map::new();
            insert_opt_bool(&mut body, "in_library", params, &["inLibrary", "in_library"]);
            if let Some(fav) = param_bool(params, &["favorite", "bookmarked"]) {
                body.insert("favorite".into(), Value::Bool(fav));
                body.insert("bookmarked".into(), Value::Bool(fav));
            }
            insert_opt_bool(&mut body, "played", params, &["played"]);
            if let Some(progress) = params
                .get("progressPercent")
                .or_else(|| params.get("progress_percent"))
                .or_else(|| params.get("progress"))
                .and_then(Value::as_f64)
            {
                body.insert("progress_percent".into(), json!(progress));
                body.insert("progress".into(), json!(progress));
            }
            insert_opt_u64(&mut body, "position_ms", params, &["positionMs", "position_ms"]);
            insert_opt_val(&mut body, "state_json", params, &["stateJson", "state_json", "state"]);

            let path = format!("/api/v1/catalog/{enc}/state");
            call_authed_with_fallback(
                db,
                params,
                "PUT",
                &path,
                Some("POST"),
                Some(&path),
                Some(Value::Object(body)),
                20,
            )
        }

        "submitReview" => {
            let id = param_str(params, &["itemId", "item_id", "id"])
                .ok_or_else(|| "catalog.submitReview requires 'itemId'".to_string())?;
            let rating = param_u64(params, &["rating"])
                .ok_or_else(|| "catalog.submitReview requires integer 'rating' (1..=5)".to_string())?;
            if !(1..=5).contains(&rating) {
                return Err(format!(
                    "INVALID_RATING: Review rating must be between 1 and 5 (got {rating})"
                ));
            }
            let enc = url_encode_path_segment(id);
            let mut body = Map::new();
            body.insert("rating".into(), json!(rating));
            insert_opt_str(&mut body, "title", params, &["title"]);
            let comment = param_str(params, &["body", "comment"]).unwrap_or("");
            body.insert("body".into(), Value::String(comment.to_string()));
            if !comment.is_empty() {
                body.insert("comment".into(), Value::String(comment.to_string()));
            }
            call_authed_with_fallback(
                db,
                params,
                "POST",
                &format!("/api/v1/catalog/{enc}/reviews"),
                None,
                None,
                Some(Value::Object(body)),
                20,
            )
        }

        "getLeaderboard" => {
            let id = param_str(params, &["itemId", "item_id", "id"])
                .ok_or_else(|| "catalog.getLeaderboard requires 'itemId'".to_string())?;
            let enc = url_encode_path_segment(id);
            let path = if let Some(limit) = param_u64(params, &["limit"]) {
                format!("/api/v1/catalog/{enc}/leaderboard?limit={}", limit.clamp(1, 200))
            } else {
                format!("/api/v1/catalog/{enc}/leaderboard")
            };
            call_optional_with_fallback(db, params, &path, None, 20)
        }

        other => Err(format!("Unsupported catalog method: {other}")),
    }
}

pub fn handle_creations_rpc(
    db: &Mutex<Connection>,
    submethod: &str,
    params: &Value,
) -> Result<Value, String> {
    match submethod {
        "list" => {
            let mut qs = Vec::new();
            if let Some(k) = param_str(params, &["kind"]) {
                qs.push(format!("kind={}", url_encode_query(k)));
            }
            if let Some(s) = param_str(params, &["status"]) {
                qs.push(format!("status={}", url_encode_query(s)));
            }
            if let Some(l) = param_u64(params, &["limit"]) {
                qs.push(format!("limit={}", l.clamp(1, 100)));
            }
            let suffix = if qs.is_empty() {
                String::new()
            } else {
                format!("?{}", qs.join("&"))
            };
            call_authed_with_fallback(
                db,
                params,
                "GET",
                &format!("/api/v1/creations/my{suffix}"),
                Some("GET"),
                Some(&format!("/api/v1/creations{suffix}")),
                None,
                20,
            )
        }

        "create" => {
            let kind = param_str(params, &["kind"])
                .ok_or_else(|| "creations.create requires 'kind'".to_string())?;
            let title = param_str(params, &["title"])
                .ok_or_else(|| "creations.create requires 'title'".to_string())?;
            let mut body = Map::new();
            body.insert("kind".into(), Value::String(kind.to_string()));
            body.insert("title".into(), Value::String(title.to_string()));
            insert_opt_str(&mut body, "subtitle", params, &["subtitle"]);
            let summary = param_str(params, &["summary", "description"]).unwrap_or("");
            body.insert("summary".into(), Value::String(summary.to_string()));
            if !summary.is_empty() {
                body.insert("description".into(), Value::String(summary.to_string()));
            }
            insert_opt_str(
                &mut body,
                "author_display_name",
                params,
                &["authorDisplayName", "author_display_name"],
            );
            insert_opt_str(&mut body, "language", params, &["language"]);
            insert_opt_val(&mut body, "genres", params, &["genres"]);
            insert_opt_val(&mut body, "tags", params, &["tags"]);
            insert_opt_val(&mut body, "cover", params, &["cover"]);
            insert_opt_str(&mut body, "age_rating", params, &["ageRating", "age_rating"]);
            insert_opt_str(&mut body, "visibility", params, &["visibility"]);
            body.insert(
                "payload".into(),
                params.get("payload").cloned().unwrap_or_else(|| json!({})),
            );
            call_authed_with_fallback(
                db,
                params,
                "POST",
                "/api/v1/creations",
                None,
                None,
                Some(Value::Object(body)),
                25,
            )
        }

        "update" => {
            let id = param_str(params, &["creationId", "creation_id", "id"])
                .ok_or_else(|| "creations.update requires 'creationId'".to_string())?;
            let enc = url_encode_path_segment(id);
            let mut body = Map::new();
            insert_opt_u64(
                &mut body,
                "expected_revision",
                params,
                &["expectedRevision", "expected_revision"],
            );
            insert_opt_str(&mut body, "title", params, &["title"]);
            insert_opt_str(&mut body, "subtitle", params, &["subtitle"]);
            insert_opt_str(&mut body, "summary", params, &["summary", "description"]);
            insert_opt_str(
                &mut body,
                "author_display_name",
                params,
                &["authorDisplayName", "author_display_name"],
            );
            insert_opt_str(&mut body, "language", params, &["language"]);
            insert_opt_val(&mut body, "genres", params, &["genres"]);
            insert_opt_val(&mut body, "tags", params, &["tags"]);
            insert_opt_val(&mut body, "cover", params, &["cover"]);
            insert_opt_str(&mut body, "age_rating", params, &["ageRating", "age_rating"]);
            insert_opt_str(&mut body, "visibility", params, &["visibility"]);
            insert_opt_val(&mut body, "payload", params, &["payload"]);

            let path = format!("/api/v1/creations/{enc}");
            call_authed_with_fallback(
                db,
                params,
                "PUT",
                &path,
                Some("PATCH"),
                Some(&path),
                Some(Value::Object(body)),
                25,
            )
        }

        "submitReview" => {
            let id = param_str(params, &["creationId", "creation_id", "id"])
                .ok_or_else(|| "creations.submitReview requires 'creationId'".to_string())?;
            let enc = url_encode_path_segment(id);
            let mut body = Map::new();
            insert_opt_str(&mut body, "visibility", params, &["visibility"]);
            insert_opt_str(&mut body, "notes", params, &["notes"]);
            call_authed_with_fallback(
                db,
                params,
                "POST",
                &format!("/api/v1/creations/{enc}/submit-review"),
                None,
                None,
                Some(Value::Object(body)),
                20,
            )
        }

        "unpublish" => {
            let id = param_str(params, &["creationId", "creation_id", "id"])
                .ok_or_else(|| "creations.unpublish requires 'creationId'".to_string())?;
            let enc = url_encode_path_segment(id);
            call_authed_with_fallback(
                db,
                params,
                "POST",
                &format!("/api/v1/creations/{enc}/unpublish"),
                None,
                None,
                Some(json!({})),
                20,
            )
        }

        other => Err(format!("Unsupported creations method: {other}")),
    }
}
