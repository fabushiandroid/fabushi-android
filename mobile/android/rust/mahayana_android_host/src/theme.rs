//! Custom JSON Theme Engine — Strict 12-Slot `AppThemePalette` Validator,
//! CSS-Injection Guard (`F02`, `E01`), and SQLite Persistence (`custom_themes`).

use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Map, Value};

pub const MAX_PALETTE_FILE_BYTES: usize = 65_536;
pub const MAX_PALETTE_FILES: usize = 32;
pub const SAFE_FALLBACK_CANVAS: &str = "#1a1a1a";

/// Canonical 12 required color slots (canonical camelCase, accepted snake_case alias).
pub const REQUIRED_SLOTS: [(&str, &str); 12] = [
    ("canvas", "canvas"),
    ("frame", "frame"),
    ("sidebar", "sidebar"),
    ("surface", "surface"),
    ("text", "text"),
    ("textMuted", "text_muted"),
    ("border", "border"),
    ("accent", "accent"),
    ("accentForeground", "accent_foreground"),
    ("success", "success"),
    ("warning", "warning"),
    ("danger", "danger"),
];

const CSS_INJECTION_PATTERNS: [&str; 16] = [
    "url(",
    "var(",
    "expression(",
    "calc(",
    "<script",
    "</script",
    "javascript:",
    "vbscript:",
    "data:",
    "@import",
    "@charset",
    "behavior:",
    "-moz-binding",
    "background:",
    "/*",
    "*/",
];

#[derive(Debug, Clone)]
pub struct ValidatedTheme {
    pub id: String,
    pub name: String,
    pub appearance: String,
    pub palette: Map<String, Value>,
}

#[derive(Debug, Clone)]
pub struct ThemeValidationError {
    pub error_code: &'static str,
    pub message: String,
}

pub fn init_schema(conn: &Connection) -> Result<(), String> {
    conn.execute_batch(
        "CREATE TABLE IF NOT EXISTS custom_themes (
            theme_id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            appearance TEXT NOT NULL,
            palette_json TEXT NOT NULL,
            created_at_ms INTEGER NOT NULL,
            updated_at_ms INTEGER NOT NULL
        );",
    )
    .map_err(|e| format!("Failed to initialize custom_themes schema: {e}"))
}

fn contains_css_injection(val: &str, strict_color_chars: bool) -> bool {
    if val.chars().any(char::is_control) {
        return true;
    }
    if val
        .chars()
        .any(|c| matches!(c, ';' | '{' | '}' | '<' | '>' | '\\' | '(' | ')'))
    {
        return true;
    }
    if strict_color_chars && val.chars().any(|c| matches!(c, '"' | '\'')) {
        return true;
    }
    let lower = val.to_ascii_lowercase();
    CSS_INJECTION_PATTERNS.iter().any(|p| lower.contains(p))
}

fn scan_value_for_css_injection(val: &Value) -> bool {
    match val {
        Value::String(s) => contains_css_injection(s, false),
        Value::Array(arr) => arr.iter().any(scan_value_for_css_injection),
        Value::Object(map) => map
            .iter()
            .any(|(k, v)| contains_css_injection(k, false) || scan_value_for_css_injection(v)),
        _ => false,
    }
}

fn is_valid_hex_color(s: &str) -> bool {
    let bytes = s.as_bytes();
    if bytes.len() != 7 && bytes.len() != 9 {
        return false;
    }
    if bytes[0] != b'#' {
        return false;
    }
    bytes[1..].iter().all(u8::is_ascii_hexdigit)
}

fn is_valid_theme_id(id: &str) -> bool {
    let bytes = id.as_bytes();
    if bytes.is_empty() || bytes.len() > 64 {
        return false;
    }
    if !matches!(bytes[0], b'a'..=b'z' | b'0'..=b'9') {
        return false;
    }
    bytes
        .iter()
        .all(|b| matches!(b, b'a'..=b'z' | b'0'..=b'9' | b'-'))
}

fn validate_theme_name(name: &str) -> Result<String, ThemeValidationError> {
    if contains_css_injection(name, false) {
        return Err(ThemeValidationError {
            error_code: "CSS_INJECTION_ATTEMPT",
            message: "Theme name contains forbidden CSS/script characters".into(),
        });
    }
    let trimmed = name.trim();
    let utf16_len = trimmed.encode_utf16().count();
    if utf16_len == 0 || utf16_len > 64 {
        return Err(ThemeValidationError {
            error_code: "INVALID_NAME",
            message: "Theme name must be 1..=64 UTF-16 code units".into(),
        });
    }
    Ok(trimmed.to_string())
}

pub fn validate_custom_theme_json(
    raw_json: &str,
    override_id: Option<&str>,
) -> Result<ValidatedTheme, ThemeValidationError> {
    if raw_json.len() > MAX_PALETTE_FILE_BYTES {
        return Err(ThemeValidationError {
            error_code: "PAYLOAD_TOO_LARGE",
            message: format!(
                "Custom theme JSON exceeds maximum size of {MAX_PALETTE_FILE_BYTES} bytes"
            ),
        });
    }

    let parsed: Value = serde_json::from_str(raw_json).map_err(|e| ThemeValidationError {
        error_code: "MALFORMED_JSON",
        message: format!("Malformed custom theme JSON: {e}"),
    })?;

    let root = parsed.as_object().ok_or_else(|| ThemeValidationError {
        error_code: "MALFORMED_JSON",
        message: "Custom theme JSON root must be an object".into(),
    })?;

    // Check EVERY string in the JSON tree for CSS/script injection before accepting
    if scan_value_for_css_injection(&parsed) {
        return Err(ThemeValidationError {
            error_code: "CSS_INJECTION_ATTEMPT",
            message: "CSS or script injection attempt detected in custom theme JSON".into(),
        });
    }

    // Validate ID (override or JSON field, or derive safe slug)
    let id = match override_id
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .or_else(|| root.get("id").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()))
    {
        Some(candidate) => {
            if contains_css_injection(candidate, true) {
                return Err(ThemeValidationError {
                    error_code: "CSS_INJECTION_ATTEMPT",
                    message: "CSS injection detected in theme id".into(),
                });
            }
            if !is_valid_theme_id(candidate) {
                return Err(ThemeValidationError {
                    error_code: "INVALID_ID",
                    message: format!(
                        "Invalid theme id '{candidate}': must match ^[a-z0-9][a-z0-9-]{{0,63}}$"
                    ),
                });
            }
            candidate.to_string()
        }
        None => format!("custom-{}", &uuid::Uuid::new_v4().simple().to_string()[..12]),
    };

    // Validate Name
    let name = match root.get("name").and_then(Value::as_str) {
        Some(n) => validate_theme_name(n)?,
        None => id.clone(),
    };

    // Validate Appearance / Scheme
    let appearance_raw = root
        .get("appearance")
        .or_else(|| root.get("scheme"))
        .and_then(Value::as_str)
        .unwrap_or("dark")
        .trim()
        .to_ascii_lowercase();
    let appearance = match appearance_raw.as_str() {
        "dark" => "dark".to_string(),
        "light" => "light".to_string(),
        _ => {
            return Err(ThemeValidationError {
                error_code: "INVALID_APPEARANCE",
                message: format!(
                    "Invalid theme appearance '{appearance_raw}': expected 'dark' or 'light'"
                ),
            });
        }
    };

    // Support both `{ colors: { ... } }`, `{ palette: { ... } }`, and flat `{ canvas: ..., ... }`
    let slot_source = root
        .get("colors")
        .and_then(Value::as_object)
        .or_else(|| root.get("palette").and_then(Value::as_object))
        .unwrap_or(root);

    let mut normalized_palette = Map::with_capacity(REQUIRED_SLOTS.len());
    for &(camel, snake) in &REQUIRED_SLOTS {
        let raw_val = slot_source
            .get(camel)
            .or_else(|| slot_source.get(snake))
            .ok_or_else(|| ThemeValidationError {
                error_code: "MISSING_SLOT",
                message: format!("Missing required color slot '{camel}'"),
            })?;
        let color_str = raw_val.as_str().ok_or_else(|| ThemeValidationError {
            error_code: "INVALID_HEX",
            message: format!("Color slot '{camel}' must be a hex string"),
        })?;
        if contains_css_injection(color_str, true) {
            return Err(ThemeValidationError {
                error_code: "CSS_INJECTION_ATTEMPT",
                message: format!("CSS injection detected in color slot '{camel}'"),
            });
        }
        if !is_valid_hex_color(color_str) {
            return Err(ThemeValidationError {
                error_code: "INVALID_HEX",
                message: format!(
                    "Invalid hex color '{color_str}' in slot '{camel}': expected #RRGGBB or #RRGGBBAA"
                ),
            });
        }
        normalized_palette.insert(
            camel.to_string(),
            Value::String(color_str.to_ascii_lowercase()),
        );
    }

    Ok(ValidatedTheme {
        id,
        name,
        appearance,
        palette: normalized_palette,
    })
}

fn extract_raw_theme_json(params: &Value) -> Result<String, ThemeValidationError> {
    if let Some(s) = params.get("json").and_then(Value::as_str) {
        return Ok(s.to_string());
    }
    if let Some(obj) = params.get("json").filter(|v| v.is_object()) {
        return serde_json::to_string(obj).map_err(|e| ThemeValidationError {
            error_code: "MALFORMED_JSON",
            message: format!("Failed serializing theme object: {e}"),
        });
    }
    if let Some(obj) = params.get("theme").filter(|v| v.is_object()) {
        return serde_json::to_string(obj).map_err(|e| ThemeValidationError {
            error_code: "MALFORMED_JSON",
            message: format!("Failed serializing theme object: {e}"),
        });
    }
    Err(ThemeValidationError {
        error_code: "MALFORMED_JSON",
        message: "theme RPC requires 'json' string or object".into(),
    })
}

/// Tier-0 pure validation (ZERO SQLite lock).
pub fn handle_validate_rpc(params: &Value) -> Result<Value, String> {
    let override_id = params
        .get("id")
        .or_else(|| params.get("themeId"))
        .and_then(Value::as_str);
    let raw = match extract_raw_theme_json(params) {
        Ok(s) => s,
        Err(err) => {
            return Ok(json!({
                "valid": false,
                "errorCode": err.error_code,
                "error": err.message,
                "fallbackCanvas": SAFE_FALLBACK_CANVAS,
            }));
        }
    };
    match validate_custom_theme_json(&raw, override_id) {
        Ok(valid) => Ok(json!({
            "valid": true,
            "id": valid.id,
            "name": valid.name,
            "appearance": valid.appearance,
            "palette": Value::Object(valid.palette),
        })),
        Err(err) => Ok(json!({
            "valid": false,
            "errorCode": err.error_code,
            "error": err.message,
            "fallbackCanvas": SAFE_FALLBACK_CANVAS,
        })),
    }
}

/// Tier-2 SQLite persistence for custom themes.
pub fn handle_storage_rpc(conn: &Connection, submethod: &str, params: &Value) -> Result<Value, String> {
    init_schema(conn)?;
    match submethod {
        "saveCustomJson" => {
            let override_id = params
                .get("id")
                .or_else(|| params.get("themeId"))
                .and_then(Value::as_str);
            let raw = extract_raw_theme_json(params)
                .map_err(|e| format!("{}: {}", e.error_code, e.message))?;
            let valid = validate_custom_theme_json(&raw, override_id)
                .map_err(|e| format!("{}: {}", e.error_code, e.message))?;

            let existing_created: Option<i64> = conn
                .query_row(
                    "SELECT created_at_ms FROM custom_themes WHERE theme_id = ?1",
                    params![valid.id],
                    |r| r.get(0),
                )
                .optional()
                .map_err(|e| e.to_string())?;

            if existing_created.is_none() {
                let count: i64 = conn
                    .query_row("SELECT COUNT(*) FROM custom_themes", [], |r| r.get(0))
                    .map_err(|e| e.to_string())?;
                if count as usize >= MAX_PALETTE_FILES {
                    return Err(format!(
                        "THEME_LIMIT_EXCEEDED: Maximum {MAX_PALETTE_FILES} custom themes allowed"
                    ));
                }
            }

            let now = chrono::Utc::now().timestamp_millis();
            let created_at_ms = existing_created.unwrap_or(now);
            let palette_json = serde_json::to_string(&valid.palette).map_err(|e| e.to_string())?;

            conn.execute(
                "INSERT INTO custom_themes
                    (theme_id, name, appearance, palette_json, created_at_ms, updated_at_ms)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6)
                 ON CONFLICT(theme_id) DO UPDATE SET
                    name = excluded.name,
                    appearance = excluded.appearance,
                    palette_json = excluded.palette_json,
                    updated_at_ms = excluded.updated_at_ms",
                params![
                    valid.id,
                    valid.name,
                    valid.appearance,
                    palette_json,
                    created_at_ms,
                    now
                ],
            )
            .map_err(|e| e.to_string())?;

            Ok(json!({
                "saved": true,
                "valid": true,
                "id": valid.id,
                "themeId": valid.id,
                "name": valid.name,
                "appearance": valid.appearance,
                "palette": Value::Object(valid.palette),
                "createdAtMs": created_at_ms,
                "updatedAtMs": now,
            }))
        }

        "listCustomThemes" => {
            let mut stmt = conn
                .prepare(
                    "SELECT theme_id, name, appearance, palette_json, created_at_ms, updated_at_ms
                     FROM custom_themes
                     ORDER BY updated_at_ms DESC, theme_id ASC",
                )
                .map_err(|e| e.to_string())?;
            let themes = stmt
                .query_map([], |r| {
                    let id = r.get::<_, String>(0)?;
                    let name = r.get::<_, String>(1)?;
                    let appearance = r.get::<_, String>(2)?;
                    let pal_str = r.get::<_, String>(3)?;
                    let created = r.get::<_, i64>(4)?;
                    let updated = r.get::<_, i64>(5)?;
                    let palette: Value =
                        serde_json::from_str(&pal_str).unwrap_or_else(|_| json!({}));
                    Ok(json!({
                        "id": id,
                        "themeId": id,
                        "name": name,
                        "appearance": appearance,
                        "palette": palette,
                        "createdAtMs": created,
                        "updatedAtMs": updated,
                    }))
                })
                .map_err(|e| e.to_string())?
                .collect::<Result<Vec<_>, _>>()
                .map_err(|e| e.to_string())?;

            Ok(json!({
                "count": themes.len(),
                "themes": themes,
            }))
        }

        "deleteCustomTheme" => {
            let id = params
                .get("id")
                .or_else(|| params.get("themeId"))
                .or_else(|| params.get("theme_id"))
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "theme.deleteCustomTheme requires 'id'".to_string())?;
            let deleted = conn
                .execute("DELETE FROM custom_themes WHERE theme_id = ?1", params![id])
                .map_err(|e| e.to_string())?;
            Ok(json!({
                "deleted": deleted > 0,
                "id": id,
            }))
        }

        other => Err(format!("Unsupported theme method: {other}")),
    }
}
