//! Bluesky / AT Protocol Fused Community (`v2.2.0`–`v2.2.3`, `F25`, `E16`).
//!
//! All 16 `community.*` RPCs are strictly Tier-1 lock-free HTTP handlers with
//! dual-compat fallback between canonical upstream `25fd2165` path-param routes
//! and Spec §8.2 routes. Every returned post/feed/thread/search/bookmark payload
//! passes through the deterministic pure-Rust normalizer enforcing:
//! - Ozone `ContentHider` (`!suspend`, `!takedown`, `!hide` → forced `noOverride: true`,
//!   cannot be bypassed by viewer prefs `"ignore"`/`"show"`)
//! - PWI `!no-unauthenticated` opt-out (redacts unauthenticated content & disables copy/embed/translate)
//! - `BSKY_MAX_EMBED_DEPTH = 2` quote recursion cap + `RecordWithMedia` structural guard

use crate::telegram_ext::{
    authed_http_status_no_wipe, insert_opt_bool, insert_opt_str, insert_opt_val,
    optional_auth_http_status_no_wipe, param_bool, param_str, param_u64, url_encode_path_segment,
    url_encode_query,
};
use rusqlite::Connection;
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::sync::Mutex;

pub const BSKY_MAX_EMBED_DEPTH: usize = 2;

#[derive(Debug, Clone)]
struct ParsedLabel {
    val: String,
    no_override: bool,
    is_self_label: bool,
    labeler_name: String,
}

fn extract_post_id(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.starts_with("at://") {
        if let Some(rkey) = trimmed.rsplit('/').next().filter(|s| !s.is_empty()) {
            return rkey.to_string();
        }
    }
    trimmed.to_string()
}

fn extract_viewer_prefs(params: &Value) -> HashMap<String, String> {
    let mut out = HashMap::new();
    if let Some(obj) = params
        .get("viewerLabelPrefs")
        .or_else(|| params.get("labelPrefs"))
        .or_else(|| params.get("viewerPrefs"))
        .and_then(Value::as_object)
    {
        for (k, v) in obj {
            if let Some(s) = v.as_str() {
                out.insert(k.trim().to_ascii_lowercase(), s.trim().to_ascii_lowercase());
            }
        }
    }
    out
}

fn parse_labels_from_array(arr: &[Value], force_self_label: bool, out: &mut Vec<ParsedLabel>) {
    for item in arr {
        if let Some(s) = item.as_str() {
            let trimmed = s.trim();
            if !trimmed.is_empty() {
                out.push(ParsedLabel {
                    val: trimmed.to_string(),
                    no_override: false,
                    is_self_label: force_self_label,
                    labeler_name: String::new(),
                });
            }
        } else if let Some(obj) = item.as_object() {
            let val = obj
                .get("val")
                .or_else(|| obj.get("label"))
                .or_else(|| obj.get("name"))
                .and_then(Value::as_str)
                .map(str::trim)
                .unwrap_or("");
            if val.is_empty() {
                continue;
            }
            let no_override = obj
                .get("no_override")
                .or_else(|| obj.get("noOverride"))
                .and_then(Value::as_bool)
                .unwrap_or(false);
            let is_self = force_self_label
                || obj
                    .get("is_self_label")
                    .or_else(|| obj.get("isSelfLabel"))
                    .and_then(Value::as_bool)
                    .unwrap_or(false);
            let labeler_name = obj
                .get("labeler_name")
                .or_else(|| obj.get("labelerName"))
                .or_else(|| obj.get("src"))
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            out.push(ParsedLabel {
                val: val.to_string(),
                no_override,
                is_self_label: is_self,
                labeler_name,
            });
        }
    }
}

fn parse_labels_from_value(val: &Value, force_self_label: bool, out: &mut Vec<ParsedLabel>) {
    match val {
        Value::Array(arr) => parse_labels_from_array(arr, force_self_label, out),
        Value::Object(map) => {
            if let Some(arr) = map.get("values").and_then(Value::as_array) {
                parse_labels_from_array(arr, true, out);
            }
        }
        _ => {}
    }
}

fn collect_object_labels(obj: &Map<String, Value>) -> Vec<ParsedLabel> {
    let mut labels = Vec::new();
    if let Some(v) = obj.get("labels") {
        parse_labels_from_value(v, false, &mut labels);
    }
    if let Some(v) = obj.get("author").and_then(|a| a.get("labels")) {
        parse_labels_from_value(v, false, &mut labels);
    }
    if let Some(v) = obj.get("record").and_then(|r| r.get("labels")) {
        parse_labels_from_value(v, true, &mut labels);
    }
    if let Some(v) = obj.get("value").and_then(|val| val.get("labels")) {
        parse_labels_from_value(v, true, &mut labels);
    }
    labels
}

fn is_force_no_override_label(val: &str, explicit_no_override: bool) -> bool {
    explicit_no_override
        || val.eq_ignore_ascii_case("!takedown")
        || val.eq_ignore_ascii_case("!suspend")
        || val.eq_ignore_ascii_case("!hide")
}

fn label_display_name(val: &str) -> String {
    match val.to_ascii_lowercase().as_str() {
        "porn" => "Adult Content".into(),
        "sexual" => "Sexually Suggestive".into(),
        "nudity" => "Non-sexual Nudity".into(),
        "graphic-media" | "gore" => "Graphic Media".into(),
        "!hide" => "Content Hidden".into(),
        "!warn" => "Content Warning".into(),
        "!takedown" => "Takedown".into(),
        "!suspend" => "Account Suspended".into(),
        other => other.to_string(),
    }
}

fn evaluate_ozone_content_hider(
    labels: &[ParsedLabel],
    viewer_prefs: &HashMap<String, String>,
) -> Option<Value> {
    let mut best_severity: u8 = 0;
    let mut best_no_override = false;
    let mut best_reason = String::new();
    let mut best_attribution = String::new();
    let mut matched_labels: Vec<String> = Vec::new();

    for lbl in labels {
        let lower = lbl.val.trim().to_ascii_lowercase();
        if lower.is_empty() || lower == "bot" || lower == "!no-unauthenticated" {
            continue;
        }
        let forced = is_force_no_override_label(&lower, lbl.no_override);
        let pref = viewer_prefs
            .get(&lower)
            .or_else(|| viewer_prefs.get("*"))
            .map(String::as_str);

        // CRITICAL SECURITY INVARIANT (E16): viewer preferences `"ignore"` or `"show"`
        // MUST NEVER bypass `!takedown`, `!suspend`, `!hide`, or explicit `no_override == true`!
        let (severity, no_override) = if lower == "!takedown" || lower == "!suspend" {
            (4u8, true)
        } else if lower == "!hide" || lbl.no_override {
            (3u8, true)
        } else if matches!(pref, Some("ignore") | Some("show")) {
            continue;
        } else if pref == Some("hide") || lower.starts_with('!') {
            (2u8, false)
        } else {
            (1u8, false)
        };

        matched_labels.push(lbl.val.clone());
        if severity > best_severity || (severity == best_severity && (forced || no_override) && !best_no_override) {
            best_severity = severity;
            best_no_override = forced || no_override;
            best_reason = label_display_name(&lower);
            best_attribution = if lbl.is_self_label {
                "the author".to_string()
            } else if lbl.labeler_name.trim().is_empty() {
                "Moderation Service".to_string()
            } else {
                lbl.labeler_name.clone()
            };
        }
    }

    if best_severity == 0 {
        return None;
    }

    Some(json!({
        "hidden": true,
        "noOverride": best_no_override,
        "revealed": false,
        "blur": true,
        "severity": best_severity,
        "reason": best_reason,
        "attribution": best_attribution,
        "labels": matched_labels,
    }))
}

fn is_record_with_media_embed(val: &Value) -> bool {
    let Some(obj) = val.as_object() else {
        return false;
    };
    if let Some(ty) = obj.get("$type").and_then(Value::as_str) {
        if ty.to_ascii_lowercase().contains("recordwithmedia") {
            return true;
        }
    }
    obj.contains_key("media") && obj.contains_key("record")
}

fn is_record_embed(val: &Value) -> bool {
    let Some(obj) = val.as_object() else {
        return false;
    };
    if let Some(ty) = obj.get("$type").and_then(Value::as_str) {
        let lower = ty.to_ascii_lowercase();
        if lower.contains("embed.record") && !lower.contains("recordwithmedia") {
            return true;
        }
    }
    obj.contains_key("record") && !obj.contains_key("media")
}

fn truncated_embed_placeholder(reason: &str) -> Value {
    json!({
        "$type": "app.bsky.embed.record#truncated",
        "depthCapped": true,
        "embedTruncated": true,
        "reason": reason,
    })
}

fn is_pure_record_view_wrapper(obj: &Map<String, Value>) -> bool {
    let is_view_type = obj
        .get("$type")
        .and_then(Value::as_str)
        .map(|t| {
            let l = t.to_ascii_lowercase();
            l == "app.bsky.embed.record#view" || l == "app.bsky.embed.record"
        })
        .unwrap_or(false);
    let has_post_fields = obj.contains_key("uri")
        || obj.contains_key("cid")
        || obj.contains_key("text")
        || obj.contains_key("body")
        || obj.contains_key("value")
        || obj.contains_key("author")
        || obj.contains_key("post_id")
        || obj.contains_key("labels");
    is_view_type && !has_post_fields && obj.get("record").is_some_and(Value::is_object)
}

fn apply_pwi_and_ozone(
    obj: &mut Map<String, Value>,
    is_authenticated: bool,
    viewer_prefs: &HashMap<String, String>,
) {
    let labels = collect_object_labels(obj);

    let has_pwi_opt_out = labels
        .iter()
        .any(|l| l.val.trim().eq_ignore_ascii_case("!no-unauthenticated"));

    if has_pwi_opt_out {
        obj.insert("pwiRestricted".into(), Value::Bool(true));
        obj.insert("noUnauthenticated".into(), Value::Bool(true));
        if !is_authenticated {
            obj.insert("allowCopy".into(), Value::Bool(false));
            obj.insert("allowEmbed".into(), Value::Bool(false));
            obj.insert("allowTranslate".into(), Value::Bool(false));
            obj.insert("pwiHidden".into(), Value::Bool(true));
            // Redact unauthenticated post body, facets, title, and embeds (including record/value)
            if obj.contains_key("text") {
                obj.insert("text".into(), Value::String(String::new()));
            }
            if obj.contains_key("body") {
                obj.insert("body".into(), Value::String(String::new()));
            }
            obj.remove("embed");
            obj.remove("embeds");
            obj.remove("facets");
            obj.remove("title");
            if let Some(rec) = obj.get_mut("record").and_then(Value::as_object_mut) {
                if rec.contains_key("text") {
                    rec.insert("text".into(), Value::String(String::new()));
                }
                rec.remove("embed");
                rec.remove("embeds");
                rec.remove("facets");
                rec.remove("title");
            }
            if let Some(val) = obj.get_mut("value").and_then(Value::as_object_mut) {
                if val.contains_key("text") {
                    val.insert("text".into(), Value::String(String::new()));
                }
                val.remove("embed");
                val.remove("embeds");
                val.remove("facets");
                val.remove("title");
            }
        } else {
            obj.insert("allowCopy".into(), Value::Bool(true));
            obj.insert("allowEmbed".into(), Value::Bool(true));
            obj.insert("allowTranslate".into(), Value::Bool(true));
        }
    }

    if let Some(hider) = evaluate_ozone_content_hider(&labels, viewer_prefs) {
        obj.insert("contentHider".into(), hider.clone());
        obj.insert("moderation".into(), hider);
    }
}

/// Sanitizes an ATProto embed tree enforcing `BSKY_MAX_EMBED_DEPTH = 2` and the
/// `RecordWithMedia` structural invariant. Returns `true` if any nested embed was truncated.
pub fn sanitize_embed_tree(embed: &mut Value, depth: usize) -> bool {
    sanitize_embed_tree_inner(embed, depth, None)
}

fn sanitize_embed_tree_inner(
    embed: &mut Value,
    depth: usize,
    mod_ctx: Option<(bool, &HashMap<String, String>)>,
) -> bool {
    if !embed.is_object() {
        return false;
    }
    if depth >= BSKY_MAX_EMBED_DEPTH {
        *embed = truncated_embed_placeholder("max_embed_depth_reached");
        return true;
    }

    let mut truncated = false;

    if is_record_with_media_embed(embed) {
        // RecordWithMedia is FORBIDDEN at depth >= 1
        if depth >= 1 {
            *embed = truncated_embed_placeholder("record_with_media_forbidden_at_nested_depth");
            return true;
        }
        if let Some(obj) = embed.as_object_mut() {
            // `media` MUST NOT be Record or RecordWithMedia; also recurse into non-record `media`
            // objects so smuggled nested `embed`/`embeds` enforce Ozone ContentHider & depth-2!
            if let Some(media) = obj.get_mut("media") {
                if is_record_embed(media) || is_record_with_media_embed(media) {
                    *media = truncated_embed_placeholder("invalid_nested_media_embed");
                    truncated = true;
                } else if sanitize_embed_tree_inner(media, depth + 1, mod_ctx) {
                    truncated = true;
                }
            }
            // `record` MUST NOT be RecordWithMedia
            if let Some(rec) = obj.get_mut("record") {
                if is_record_with_media_embed(rec) {
                    *rec = truncated_embed_placeholder("record_with_media_forbidden_in_record");
                    truncated = true;
                } else if sanitize_quoted_record_node(rec, depth + 1, true, mod_ctx) {
                    truncated = true;
                }
            }
        }
    } else if is_record_embed(embed) {
        if let Some(obj) = embed.as_object_mut() {
            if let Some(rec) = obj.get_mut("record") {
                if sanitize_quoted_record_node(rec, depth + 1, depth == 0, mod_ctx) {
                    truncated = true;
                }
            }
        }
    }

    // Sanitize any sibling `embed`/`embeds` carried on ANY embed object (including
    // `record#view` and `recordWithMedia#view`) so smuggled siblings cannot bypass
    // Ozone `ContentHider` or `BSKY_MAX_EMBED_DEPTH = 2`.
    if let Some(obj) = embed.as_object_mut() {
        if let Some(child) = obj.get_mut("embed") {
            if sanitize_embed_tree_inner(child, depth + 1, mod_ctx) {
                truncated = true;
            }
        }
        if let Some(arr) = obj.get_mut("embeds").and_then(Value::as_array_mut) {
            for child in arr.iter_mut() {
                if sanitize_embed_tree_inner(child, depth + 1, mod_ctx) {
                    truncated = true;
                }
            }
        }
    }

    truncated
}

fn sanitize_quoted_record_node(
    rec: &mut Value,
    next_depth: usize,
    allow_wrapper_unwrap: bool,
    mod_ctx: Option<(bool, &HashMap<String, String>)>,
) -> bool {
    let Some(obj) = rec.as_object_mut() else {
        return false;
    };

    // Allow at most ONE non-incrementing unwrap ONLY when transitioning from a pure
    // `app.bsky.embed.record#view` wrapper (no uri/text/value/author/labels) into its `viewRecord`,
    // while still sanitizing any smuggled sibling `embed`/`embeds` attached to the wrapper.
    if allow_wrapper_unwrap && is_pure_record_view_wrapper(obj) {
        let mut truncated = false;
        if let Some(inner_rec) = obj.get_mut("record") {
            if is_record_with_media_embed(inner_rec) {
                *inner_rec = truncated_embed_placeholder("record_with_media_forbidden_at_nested_depth");
                truncated = true;
            } else if sanitize_quoted_record_node(inner_rec, next_depth, false, mod_ctx) {
                truncated = true;
            }
        }
        if let Some(inner_embed) = obj.get_mut("embed") {
            if sanitize_embed_tree_inner(inner_embed, next_depth, mod_ctx) {
                truncated = true;
            }
        }
        if let Some(inner_embeds) = obj.get_mut("embeds").and_then(Value::as_array_mut) {
            for e in inner_embeds.iter_mut() {
                if sanitize_embed_tree_inner(e, next_depth, mod_ctx) {
                    truncated = true;
                }
            }
        }
        return truncated;
    }

    // Apply Ozone `ContentHider` & PWI `!no-unauthenticated` normalization onto surviving quoted post!
    if let Some((is_authenticated, viewer_prefs)) = mod_ctx {
        apply_pwi_and_ozone(obj, is_authenticated, viewer_prefs);
    }

    let mut truncated = false;
    if let Some(inner_embed) = obj.get_mut("embed") {
        if sanitize_embed_tree_inner(inner_embed, next_depth, mod_ctx) {
            truncated = true;
        }
    }
    if let Some(inner_embeds) = obj.get_mut("embeds").and_then(Value::as_array_mut) {
        for e in inner_embeds.iter_mut() {
            if sanitize_embed_tree_inner(e, next_depth, mod_ctx) {
                truncated = true;
            }
        }
    }
    if let Some(val_embed) = obj.get_mut("value").and_then(|v| v.get_mut("embed")) {
        if sanitize_embed_tree_inner(val_embed, next_depth, mod_ctx) {
            truncated = true;
        }
    }
    if let Some(val_embeds) = obj
        .get_mut("value")
        .and_then(|v| v.get_mut("embeds"))
        .and_then(Value::as_array_mut)
    {
        for e in val_embeds.iter_mut() {
            if sanitize_embed_tree_inner(e, next_depth, mod_ctx) {
                truncated = true;
            }
        }
    }
    // Any subsequent nested `record` key MUST increment depth and cap at `BSKY_MAX_EMBED_DEPTH = 2`!
    if let Some(inner_rec) = obj.get_mut("record") {
        if inner_rec.is_object() {
            if is_record_with_media_embed(inner_rec) {
                *inner_rec = truncated_embed_placeholder("record_with_media_forbidden_at_nested_depth");
                truncated = true;
            } else if next_depth + 1 >= BSKY_MAX_EMBED_DEPTH {
                *inner_rec = truncated_embed_placeholder("embed_depth_capped");
                truncated = true;
            } else if sanitize_quoted_record_node(inner_rec, next_depth + 1, false, mod_ctx) {
                truncated = true;
            }
        }
    }
    truncated
}

fn normalize_post_object(
    obj: &mut Map<String, Value>,
    is_authenticated: bool,
    viewer_prefs: &HashMap<String, String>,
) {
    apply_pwi_and_ozone(obj, is_authenticated, viewer_prefs);

    let mod_ctx = Some((is_authenticated, viewer_prefs));
    // Enforce BSKY_MAX_EMBED_DEPTH = 2 on embeds (and normalize Ozone/PWI on quoted posts)
    let mut truncated = false;
    if let Some(embed) = obj.get_mut("embed") {
        if sanitize_embed_tree_inner(embed, 0, mod_ctx) {
            truncated = true;
        }
    }
    if let Some(embeds) = obj.get_mut("embeds").and_then(Value::as_array_mut) {
        for e in embeds.iter_mut() {
            if sanitize_embed_tree_inner(e, 0, mod_ctx) {
                truncated = true;
            }
        }
    }
    if let Some(rec_embed) = obj.get_mut("record").and_then(|r| r.get_mut("embed")) {
        if sanitize_embed_tree_inner(rec_embed, 0, mod_ctx) {
            truncated = true;
        }
    }
    if let Some(rec_embeds) = obj
        .get_mut("record")
        .and_then(|r| r.get_mut("embeds"))
        .and_then(Value::as_array_mut)
    {
        for e in rec_embeds.iter_mut() {
            if sanitize_embed_tree_inner(e, 0, mod_ctx) {
                truncated = true;
            }
        }
    }
    if let Some(val_embed) = obj.get_mut("value").and_then(|v| v.get_mut("embed")) {
        if sanitize_embed_tree_inner(val_embed, 0, mod_ctx) {
            truncated = true;
        }
    }
    if let Some(val_embeds) = obj
        .get_mut("value")
        .and_then(|v| v.get_mut("embeds"))
        .and_then(Value::as_array_mut)
    {
        for e in val_embeds.iter_mut() {
            if sanitize_embed_tree_inner(e, 0, mod_ctx) {
                truncated = true;
            }
        }
    }
    if truncated {
        obj.insert("embedTruncated".into(), Value::Bool(true));
        obj.insert("embedDepthCapped".into(), Value::Bool(true));
    }
}

/// Recursively normalizes all community posts/feeds/threads/search payloads with Ozone
/// `ContentHider`, PWI `!no-unauthenticated` enforcement, and `BSKY_MAX_EMBED_DEPTH = 2`.
pub fn normalize_community_payload(
    val: &mut Value,
    is_authenticated: bool,
    viewer_prefs: &HashMap<String, String>,
) {
    match val {
        Value::Array(arr) => {
            for item in arr.iter_mut() {
                normalize_community_payload(item, is_authenticated, viewer_prefs);
            }
        }
        Value::Object(map) => {
            let looks_like_post = map.contains_key("labels")
                || map.contains_key("embed")
                || map.contains_key("embeds")
                || map.contains_key("uri")
                || map.contains_key("post_id")
                || map.contains_key("body")
                || map.contains_key("text")
                || map.get("record").is_some_and(Value::is_object)
                || map.get("value").is_some_and(Value::is_object);

            if looks_like_post {
                normalize_post_object(map, is_authenticated, viewer_prefs);
            }

            // Recurse into known container fields (do NOT re-walk `embed`/`embeds` already depth-capped)
            for key in [
                "items",
                "feed",
                "posts",
                "comments",
                "replies",
                "reply",
                "root",
                "thread",
                "post",
                "parent",
                "results",
                "bookmarks",
                "data",
            ] {
                if let Some(child) = map.get_mut(key) {
                    normalize_community_payload(child, is_authenticated, viewer_prefs);
                }
            }
        }
        _ => {}
    }
}

fn call_optional_with_fallback(
    db: &Mutex<Connection>,
    params: &Value,
    primary_path: &str,
    fallback_path: Option<&str>,
    timeout_secs: u64,
) -> Result<(Value, bool), String> {
    let (primary, is_auth) =
        optional_auth_http_status_no_wipe(db, params, "GET", primary_path, None, &[], timeout_secs)?;
    if primary.is_not_found_or_not_allowed() {
        if let Some(fb_path) = fallback_path {
            let (fb, fb_auth) = optional_auth_http_status_no_wipe(
                db,
                params,
                "GET",
                fb_path,
                None,
                &[],
                timeout_secs,
            )?;
            return Ok((fb.into_result(fb_path)?, fb_auth));
        }
    }
    Ok((primary.into_result(primary_path)?, is_auth))
}

fn call_authed_with_fallback(
    db: &Mutex<Connection>,
    params: &Value,
    primary_method: &str,
    primary_path: &str,
    primary_body: Option<Value>,
    fallback: Option<(&str, &str, Option<Value>)>,
    timeout_secs: u64,
) -> Result<Value, String> {
    let primary = authed_http_status_no_wipe(
        db,
        params,
        primary_method,
        primary_path,
        primary_body,
        &[],
        timeout_secs,
    )?;
    if primary.is_not_found_or_not_allowed() {
        if let Some((fb_method, fb_path, fb_body)) = fallback {
            let fb = authed_http_status_no_wipe(
                db,
                params,
                fb_method,
                fb_path,
                fb_body,
                &[],
                timeout_secs,
            )?;
            return fb.into_result(fb_path);
        }
    }
    primary.into_result(primary_path)
}

pub fn handle_rpc(
    db: &Mutex<Connection>,
    submethod: &str,
    params: &Value,
) -> Result<Value, String> {
    let viewer_prefs = extract_viewer_prefs(params);

    match submethod {
        "getFeed" => {
            let mut qs: Vec<String> = Vec::new();
            if let Some(v) = param_str(params, &["tab", "feedTab", "feed_tab"]) {
                qs.push(format!("tab={}", url_encode_query(v)));
            }
            if let Some(v) = param_str(params, &["sort"]) {
                qs.push(format!("sort={}", url_encode_query(v)));
            }
            if let Some(v) = param_str(params, &["feedUri", "feed_uri", "feed"]) {
                qs.push(format!("feed={}", url_encode_query(v)));
            }
            if let Some(v) = param_str(params, &["community", "communitySlug", "community_slug"]) {
                qs.push(format!("community={}", url_encode_query(v)));
            }
            if let Some(v) = param_str(params, &["listId", "list_id"]) {
                qs.push(format!("list_id={}", url_encode_query(v)));
            }
            if let Some(v) = param_str(params, &["actor"]) {
                qs.push(format!("actor={}", url_encode_query(v)));
            }
            if let Some(v) = param_str(params, &["cursor"]) {
                qs.push(format!("cursor={}", url_encode_query(v)));
            }
            if let Some(limit) = param_u64(params, &["limit"]) {
                qs.push(format!("limit={}", limit.clamp(1, 100)));
            }
            let path = if qs.is_empty() {
                "/api/v1/community/feed".to_string()
            } else {
                format!("/api/v1/community/feed?{}", qs.join("&"))
            };
            let (mut val, is_auth) = call_optional_with_fallback(db, params, &path, None, 20)?;
            normalize_community_payload(&mut val, is_auth, &viewer_prefs);
            Ok(val)
        }

        "getSavedFeeds" => {
            let mut qs: Vec<String> = Vec::new();
            if let Some(q) = param_str(params, &["query", "q"]) {
                qs.push(format!("query={}", url_encode_query(q)));
            }
            if let Some(limit) = param_u64(params, &["limit"]) {
                qs.push(format!("limit={}", limit.clamp(1, 100)));
            }
            let suffix = if qs.is_empty() {
                String::new()
            } else {
                format!("?{}", qs.join("&"))
            };
            let primary = format!("/api/v1/community/communities{suffix}");
            let fallback = format!("/api/v1/community/feeds{suffix}");
            let (val, _) = call_optional_with_fallback(db, params, &primary, Some(&fallback), 20)?;
            Ok(val)
        }

        "getPostThread" => {
            let raw_id = param_str(params, &["postId", "post_id", "uri", "id"])
                .ok_or_else(|| "community.getPostThread requires 'uri' or 'postId'".to_string())?;
            let post_id = extract_post_id(raw_id);
            let enc_id = url_encode_path_segment(&post_id);
            let mut primary = format!("/api/v1/community/posts/{enc_id}");
            let mut pqs = Vec::new();
            if let Some(sort) = param_str(params, &["sort", "commentSort", "comment_sort"]) {
                pqs.push(format!("sort={}", url_encode_query(sort)));
            }
            if let Some(depth) = param_u64(params, &["depth"]) {
                pqs.push(format!("depth={}", depth.clamp(1, 10)));
            }
            if !pqs.is_empty() {
                primary.push('?');
                primary.push_str(&pqs.join("&"));
            }

            let mut fb = format!(
                "/api/v1/community/posts/thread?uri={}",
                url_encode_query(raw_id)
            );
            if let Some(depth) = param_u64(params, &["depth"]) {
                fb.push_str(&format!("&depth={}", depth.clamp(1, 10)));
            }

            let (mut val, is_auth) =
                call_optional_with_fallback(db, params, &primary, Some(&fb), 20)?;
            normalize_community_payload(&mut val, is_auth, &viewer_prefs);
            Ok(val)
        }

        "createPost" => {
            let text = param_str(params, &["body", "text"])
                .ok_or_else(|| "community.createPost requires non-empty 'text' or 'body'".to_string())?;
            let mut body = Map::new();
            body.insert("body".into(), Value::String(text.to_string()));
            body.insert("text".into(), Value::String(text.to_string()));
            insert_opt_str(&mut body, "title", params, &["title"]);
            insert_opt_str(
                &mut body,
                "community_slug",
                params,
                &["communitySlug", "community_slug", "community"],
            );
            insert_opt_str(&mut body, "format", params, &["format"]);
            insert_opt_str(&mut body, "flair", params, &["flair"]);
            insert_opt_val(&mut body, "tags", params, &["tags"]);
            insert_opt_val(&mut body, "media", params, &["media", "mediaIds", "media_ids"]);
            insert_opt_val(&mut body, "media_ids", params, &["mediaIds", "media_ids"]);
            insert_opt_str(&mut body, "reply_to_uri", params, &["replyToUri", "reply_to_uri"]);
            if let Some(q) = param_str(params, &["quotePostId", "quote_post_id", "quoteUri", "quote_uri"]) {
                body.insert("quote_post_id".into(), Value::String(extract_post_id(q)));
                body.insert("quote_uri".into(), Value::String(q.to_string()));
            }
            insert_opt_val(&mut body, "threadgate", params, &["threadgate"]);
            insert_opt_val(&mut body, "postgate", params, &["postgate"]);
            insert_opt_val(&mut body, "poll", params, &["poll"]);
            insert_opt_val(&mut body, "link_preview", params, &["linkPreview", "link_preview"]);

            let mut val = call_authed_with_fallback(
                db,
                params,
                "POST",
                "/api/v1/community/posts",
                Some(Value::Object(body)),
                None,
                25,
            )?;
            normalize_community_payload(&mut val, true, &viewer_prefs);
            Ok(val)
        }

        "deletePost" => {
            let raw_id = param_str(params, &["postId", "post_id", "uri", "id"])
                .ok_or_else(|| "community.deletePost requires 'postId' or 'uri'".to_string())?;
            let post_id = extract_post_id(raw_id);
            let enc_id = url_encode_path_segment(&post_id);
            let primary = format!("/api/v1/community/posts/{enc_id}");
            let fb = format!("/api/v1/community/posts?uri={}", url_encode_query(raw_id));
            call_authed_with_fallback(
                db,
                params,
                "DELETE",
                &primary,
                None,
                Some(("DELETE", &fb, None)),
                20,
            )
        }

        "toggleLike" => {
            let raw_id = param_str(params, &["postId", "post_id", "uri", "id"])
                .ok_or_else(|| "community.toggleLike requires 'uri' or 'postId'".to_string())?;
            let post_id = extract_post_id(raw_id);
            let enc_id = url_encode_path_segment(&post_id);
            call_authed_with_fallback(
                db,
                params,
                "POST",
                &format!("/api/v1/community/posts/{enc_id}/like"),
                Some(json!({})),
                Some(("POST", "/api/v1/community/posts/like", Some(json!({ "uri": raw_id, "post_id": post_id })))),
                20,
            )
        }

        "toggleRepost" => {
            let raw_id = param_str(params, &["postId", "post_id", "uri", "id"])
                .ok_or_else(|| "community.toggleRepost requires 'uri' or 'postId'".to_string())?;
            let post_id = extract_post_id(raw_id);
            let enc_id = url_encode_path_segment(&post_id);
            let mut body = Map::new();
            insert_opt_str(&mut body, "comment", params, &["comment"]);
            let mut fb_body = body.clone();
            fb_body.insert("uri".into(), Value::String(raw_id.to_string()));
            fb_body.insert("post_id".into(), Value::String(post_id));

            call_authed_with_fallback(
                db,
                params,
                "POST",
                &format!("/api/v1/community/posts/{enc_id}/repost"),
                Some(Value::Object(body)),
                Some(("POST", "/api/v1/community/posts/repost", Some(Value::Object(fb_body)))),
                20,
            )
        }

        "toggleBookmark" => {
            let raw_id = param_str(params, &["postId", "post_id", "uri", "id"])
                .ok_or_else(|| "community.toggleBookmark requires 'uri' or 'postId'".to_string())?;
            let post_id = extract_post_id(raw_id);
            let enc_id = url_encode_path_segment(&post_id);
            let mut body = Map::new();
            insert_opt_str(&mut body, "folder", params, &["folder"]);
            insert_opt_bool(&mut body, "remove", params, &["remove"]);
            let mut fb_body = body.clone();
            fb_body.insert("uri".into(), Value::String(raw_id.to_string()));
            fb_body.insert("post_id".into(), Value::String(post_id));

            call_authed_with_fallback(
                db,
                params,
                "POST",
                &format!("/api/v1/community/posts/{enc_id}/bookmark"),
                Some(Value::Object(body)),
                Some(("POST", "/api/v1/community/posts/bookmark", Some(Value::Object(fb_body)))),
                20,
            )
        }

        "getNotifications" => {
            let mut qs = Vec::new();
            if let Some(k) = param_str(params, &["kind"]) {
                qs.push(format!("kind={}", url_encode_query(k)));
            }
            if let Some(c) = param_str(params, &["cursor"]) {
                qs.push(format!("cursor={}", url_encode_query(c)));
            }
            if let Some(l) = param_u64(params, &["limit"]) {
                qs.push(format!("limit={}", l.clamp(1, 200)));
            }
            let path = if qs.is_empty() {
                "/api/v1/community/notifications".to_string()
            } else {
                format!("/api/v1/community/notifications?{}", qs.join("&"))
            };
            call_authed_with_fallback(db, params, "GET", &path, None, None, 20)
        }

        "search" => {
            let query = param_str(params, &["query", "q"]).unwrap_or("");
            let mut qs = vec![
                format!("q={}", url_encode_query(query)),
                format!("query={}", url_encode_query(query)),
            ];
            if let Some(tab) = param_str(params, &["tab", "kind"]) {
                qs.push(format!("tab={}", url_encode_query(tab)));
            }
            if let Some(sort) = param_str(params, &["sort"]) {
                qs.push(format!("sort={}", url_encode_query(sort)));
            }
            if let Some(cs) = param_str(params, &["community", "communitySlug", "community_slug"]) {
                qs.push(format!("community_slug={}", url_encode_query(cs)));
            }
            if let Some(a) = param_str(params, &["author", "authorHandle", "author_handle"]) {
                qs.push(format!("author_handle={}", url_encode_query(a)));
            }
            if let Some(ak) = param_str(params, &["actorKind", "actor_kind"]) {
                qs.push(format!("actor_kind={}", url_encode_query(ak)));
            }
            if let Some(c) = param_str(params, &["cursor"]) {
                qs.push(format!("cursor={}", url_encode_query(c)));
            }
            if let Some(l) = param_u64(params, &["limit"]) {
                qs.push(format!("limit={}", l.clamp(1, 50)));
            }
            if let Some(off) = param_u64(params, &["offset"]) {
                qs.push(format!("offset={off}"));
            }
            let path = format!("/api/v1/community/search?{}", qs.join("&"));
            let (mut val, is_auth) = call_optional_with_fallback(db, params, &path, None, 20)?;
            normalize_community_payload(&mut val, is_auth, &viewer_prefs);
            Ok(val)
        }

        "getProfile" => {
            let actor = param_str(params, &["actor", "handle", "actorId", "actor_id"])
                .ok_or_else(|| "community.getProfile requires 'actor' or 'handle'".to_string())?;
            let enc_seg = url_encode_path_segment(actor);
            let primary = format!("/api/v1/community/actors/{enc_seg}");
            let fb = format!("/api/v1/community/profile?actor={}", url_encode_query(actor));
            let (mut val, is_auth) =
                call_optional_with_fallback(db, params, &primary, Some(&fb), 20)?;
            normalize_community_payload(&mut val, is_auth, &viewer_prefs);
            Ok(val)
        }

        "toggleFollow" => {
            let actor = param_str(params, &["actorId", "actor_id", "actor", "handle"])
                .ok_or_else(|| "community.toggleFollow requires 'actor' or 'actorId'".to_string())?;
            let follow = param_bool(params, &["follow"]).unwrap_or(true);
            let enc_seg = url_encode_path_segment(actor);
            let method = if follow { "POST" } else { "DELETE" };
            let primary_path = format!("/api/v1/community/actors/{enc_seg}/follow");
            let primary_body = if follow { Some(json!({})) } else { None };
            call_authed_with_fallback(
                db,
                params,
                method,
                &primary_path,
                primary_body,
                Some((
                    "POST",
                    "/api/v1/community/follow",
                    Some(json!({ "actor": actor, "actor_id": actor, "follow": follow })),
                )),
                20,
            )
        }

        "getBookmarks" => {
            let mut qs = Vec::new();
            if let Some(c) = param_str(params, &["cursor"]) {
                qs.push(format!("cursor={}", url_encode_query(c)));
            }
            if let Some(l) = param_u64(params, &["limit"]) {
                qs.push(format!("limit={}", l.clamp(1, 100)));
            }
            let primary = if qs.is_empty() {
                "/api/v1/community/bookmarks".to_string()
            } else {
                format!("/api/v1/community/bookmarks?{}", qs.join("&"))
            };
            let mut fb_qs = vec!["tab=saved".to_string()];
            fb_qs.extend(qs);
            let fallback = format!("/api/v1/community/feed?{}", fb_qs.join("&"));
            let mut val = call_authed_with_fallback(
                db,
                params,
                "GET",
                &primary,
                None,
                Some(("GET", &fallback, None)),
                20,
            )?;
            normalize_community_payload(&mut val, true, &viewer_prefs);
            Ok(val)
        }

        "listLists" => {
            let mut qs = Vec::new();
            if let Some(a) = param_str(params, &["actor"]) {
                qs.push(format!("actor={}", url_encode_query(a)));
            }
            if let Some(c) = param_str(params, &["cursor"]) {
                qs.push(format!("cursor={}", url_encode_query(c)));
            }
            let path = if qs.is_empty() {
                "/api/v1/community/lists".to_string()
            } else {
                format!("/api/v1/community/lists?{}", qs.join("&"))
            };
            let (val, _) = call_optional_with_fallback(db, params, &path, None, 20)?;
            Ok(val)
        }

        "listBots" => {
            let (val, _) = call_optional_with_fallback(
                db,
                params,
                "/api/v1/community/identities",
                Some("/api/v1/community/bots"),
                20,
            )?;
            Ok(val)
        }

        "modReport" => {
            let subject_raw = param_str(
                params,
                &["postId", "post_id", "subjectUri", "subject_uri", "uri"],
            )
            .ok_or_else(|| "community.modReport requires 'postId' or 'subjectUri'".to_string())?;
            let post_id = extract_post_id(subject_raw);
            let reason_type = param_str(params, &["reasonType", "reason_type"]).unwrap_or("other");
            let mut signal_body = Map::new();
            signal_body.insert("kind".into(), Value::String("report".to_string()));
            signal_body.insert("post_id".into(), Value::String(post_id.clone()));
            signal_body.insert("subject_uri".into(), Value::String(subject_raw.to_string()));
            signal_body.insert("reason_type".into(), Value::String(reason_type.to_string()));
            insert_opt_str(&mut signal_body, "reason", params, &["reason"]);
            insert_opt_str(
                &mut signal_body,
                "target_actor_id",
                params,
                &["targetActorId", "target_actor_id"],
            );
            insert_opt_str(
                &mut signal_body,
                "community_slug",
                params,
                &["communitySlug", "community_slug"],
            );

            let primary = authed_http_status_no_wipe(
                db,
                params,
                "POST",
                "/api/v1/community/signals",
                Some(Value::Object(signal_body.clone())),
                &[],
                20,
            )?;
            if !primary.is_not_found_or_not_allowed() {
                return primary.into_result("/api/v1/community/signals");
            }
            let fb1 = authed_http_status_no_wipe(
                db,
                params,
                "POST",
                "/api/v1/community/moderation/report",
                Some(Value::Object(signal_body.clone())),
                &[],
                20,
            )?;
            if !fb1.is_not_found_or_not_allowed() {
                return fb1.into_result("/api/v1/community/moderation/report");
            }
            let fb2 = authed_http_status_no_wipe(
                db,
                params,
                "POST",
                "/api/v1/community/mod/report",
                Some(Value::Object(signal_body)),
                &[],
                20,
            )?;
            fb2.into_result("/api/v1/community/mod/report")
        }

        "getAlgoPrefs" => {
            let outcome = authed_http_status_no_wipe(
                db,
                params,
                "GET",
                "/api/v1/community/algo-prefs",
                None,
                &[],
                15,
            )?;
            outcome.into_result("/api/v1/community/algo-prefs")
        }

        "putAlgoPrefs" | "updateAlgoPrefs" => {
            let body = if let Some(prefs) = params.get("prefs").filter(|v| v.is_object()) {
                prefs.clone()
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
                "/api/v1/community/algo-prefs",
                Some(body),
                &[],
                15,
            )?;
            outcome.into_result("/api/v1/community/algo-prefs")
        }

        "getTrending" => {
            let mut qs: Vec<String> = Vec::new();
            if let Some(limit) = param_u64(params, &["limit"]) {
                qs.push(format!("limit={}", limit.clamp(1, 100)));
            }
            if let Some(window) = param_str(params, &["window", "period"]) {
                qs.push(format!("window={}", url_encode_query(window)));
            }
            let path = if qs.is_empty() {
                "/api/v1/community/trending".to_string()
            } else {
                format!("/api/v1/community/trending?{}", qs.join("&"))
            };
            let (mut val, is_auth) = call_optional_with_fallback(db, params, &path, None, 20)?;
            normalize_community_payload(&mut val, is_auth, &viewer_prefs);
            Ok(val)
        }

        other => Err(format!("Unsupported community method: {other}")),
    }
}
