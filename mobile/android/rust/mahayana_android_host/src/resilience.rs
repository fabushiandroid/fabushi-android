#![forbid(unsafe_code)]

//! `opencode_core`-aligned pure-Rust resilience kernel (`v2.2.6` + `223c2a51`)
//! for `mahayana_android_host`:
//! - Monotonic `Attempt` / `AttemptCounter` / `Ticket<K>` + `session_epoch` fencing
//! - Deterministic 1000-char UTF-8-safe secret-redacting error diagnostic sanitizer
//! - Account-scoped crash-safe SQLite `draft_journal` with monotonic `draft_rev`
//! - `QueueMachine` with explicit `routine-run` steer refusal guard (`"Not steered"` / `"Routine run"`)
//! - `FollowMachine` (`JUMP_TO_LATEST_THRESHOLD_SCREENS = 1.0`)
//! - EMA `LineReveal` + UTF-8/Markdown-safe `snap_stream_slice`
//! - `TurnTpsCalculator` (excluding TTFT & inter-step tool wait)

use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Mutex;

pub const DEFAULT_MAX_ERROR_CHARS: usize = 1000;
pub const MAX_ALLOWED_ERROR_CHARS: usize = 4000;

pub const UNDO_DOUBT_SECS: u64 = 60;
pub const GONE_SECS: u64 = 30;
pub const MUTATION_TIMEOUT_SECS: u64 = 60;
pub const QUEUE_REORDER_LIMIT: usize = 100;
pub const QUEUE_EDIT_HOLD_MS: u64 = 600_000;
pub const ROUTINE_STEER_BADGE: &str = "Not steered";
pub const ROUTINE_STEER_TOOLTIP: &str = "Routine run";

pub const JUMP_TO_LATEST_THRESHOLD_SCREENS: f32 = 1.0;

pub const MIN_REFRESH_HZ: f64 = 60.0;
pub const MAX_REFRESH_HZ: f64 = 120.0;
pub const DEFAULT_END_DRAIN_MS: f64 = 80.0;
pub const DEFAULT_COALESCE_MS: u64 = 250;

// ============================================================================
// 1. Monotonic Attempt / AttemptCounter / Ticket<K> & Session Epoch Fencing
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
pub struct Attempt(pub u64);

impl Attempt {
    pub const ZERO: Self = Self(0);

    pub const fn raw(self) -> u64 {
        self.0
    }

    pub const fn is_valid(self) -> bool {
        self.0 > 0
    }
}

#[derive(Debug, Clone, Default)]
pub struct AttemptCounter {
    current: u64,
}

impl AttemptCounter {
    pub fn new() -> Self {
        Self { current: 0 }
    }

    pub fn next(&mut self) -> Attempt {
        self.current = self.current.saturating_add(1);
        Attempt(self.current)
    }

    pub fn current(&self) -> Attempt {
        Attempt(self.current)
    }

    pub fn is_current(&self, attempt: Attempt) -> bool {
        attempt.0 != 0 && attempt.0 == self.current
    }

    pub fn is_stale(&self, attempt: Attempt) -> bool {
        !self.is_current(attempt)
    }

    pub fn invalidate(&mut self) -> Attempt {
        self.next()
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Ticket<K> {
    pub kind: K,
    pub session_id: String,
    pub attempt: Attempt,
}

impl<K> Ticket<K> {
    pub fn new(kind: K, session_id: impl Into<String>, attempt: Attempt) -> Self {
        Self {
            kind,
            session_id: session_id.into(),
            attempt,
        }
    }

    pub fn is_current_for(&self, counter: &AttemptCounter, session_id: &str) -> bool {
        self.session_id == session_id && counter.is_current(self.attempt)
    }
}

#[derive(Debug, Clone)]
struct ScopedAttemptEntry {
    counter: AttemptCounter,
    epoch: u64,
}

// ============================================================================
// 2. Deterministic 1000-Char Sanitized Error Diagnostic Redactor
// ============================================================================

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SanitizedError {
    pub sanitized: String,
    pub truncated: bool,
    pub redaction_count: usize,
    pub max_chars: usize,
}

pub fn sanitize_error_default(input: &str) -> String {
    sanitize_error(input, DEFAULT_MAX_ERROR_CHARS).sanitized
}

pub fn sanitize_error(input: &str, max_chars: usize) -> SanitizedError {
    let effective_max = if max_chars == 0 {
        DEFAULT_MAX_ERROR_CHARS
    } else {
        max_chars.clamp(1, MAX_ALLOWED_ERROR_CHARS)
    };

    let mut redactions = 0usize;
    let step1 = redact_pem_blocks(input, &mut redactions);
    let step2 = redact_url_userinfo(&step1, &mut redactions);
    let step3 = redact_query_and_kv_secrets(&step2, &mut redactions);
    let step4 = redact_headers_and_bearer(&step3, &mut redactions);
    let step5 = redact_json_secret_fields(&step4, &mut redactions);
    let step6 = redact_known_token_prefixes(&step5, &mut redactions);

    let char_count = step6.chars().count();
    let (sanitized, truncated) = if char_count > effective_max {
        if effective_max >= 4 {
            let mut prefix: String = step6.chars().take(effective_max - 3).collect();
            prefix.push_str("...");
            (prefix, true)
        } else {
            let prefix: String = step6.chars().take(effective_max).collect();
            (prefix, true)
        }
    } else {
        (step6, false)
    };

    SanitizedError {
        sanitized,
        truncated,
        redaction_count: redactions,
        max_chars: effective_max,
    }
}

fn redact_pem_blocks(input: &str, count: &mut usize) -> String {
    let mut out = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(begin_pos) = rest.find("-----BEGIN ") {
        let after_begin = &rest[begin_pos..];
        let header_end_rel = after_begin.find("-----").and_then(|first_dash_end| {
            let tail = &after_begin[first_dash_end + 5..];
            tail.find("-----").map(|second| first_dash_end + 5 + second + 5)
        });
        let Some(header_end) = header_end_rel else {
            out.push_str(rest);
            return out;
        };
        let header = &after_begin[..header_end];
        if !header.to_ascii_uppercase().contains("PRIVATE KEY") {
            out.push_str(&rest[..begin_pos + header_end]);
            rest = &rest[begin_pos + header_end..];
            continue;
        }
        out.push_str(&rest[..begin_pos]);
        out.push_str("[REDACTED_PEM_KEY]");
        *count += 1;

        let after_header = &after_begin[header_end..];
        if let Some(end_marker) = after_header.find("-----END ") {
            let after_end_prefix = &after_header[end_marker + 9..];
            if let Some(end_dashes) = after_end_prefix.find("-----") {
                rest = &after_end_prefix[end_dashes + 5..];
                continue;
            }
        }
        return out;
    }
    out.push_str(rest);
    out
}

fn redact_url_userinfo(input: &str, count: &mut usize) -> String {
    let bytes = input.as_bytes();
    let mut out = String::with_capacity(input.len());
    let mut i = 0usize;

    while i < bytes.len() {
        if i + 3 <= bytes.len() && &bytes[i..i + 3] == b"://" {
            // Confirm there is a valid scheme identifier immediately preceding `://`
            let has_scheme = i > 0
                && (bytes[i - 1].is_ascii_alphanumeric()
                    || matches!(bytes[i - 1], b'+' | b'-' | b'.'));
            out.push_str("://");
            i += 3;
            if !has_scheme {
                continue;
            }
            // Scan authority up to delimiter (`/`, `?`, `#`, whitespace, quotes, brackets)
            let auth_start = i;
            let mut auth_end = auth_start;
            while auth_end < bytes.len() {
                if bytes[auth_end] == b'[' {
                    if let Some(ph_len) = redacted_placeholder_prefix_len(&input[auth_end..]) {
                        auth_end += ph_len;
                        continue;
                    }
                }
                let b = bytes[auth_end];
                if b.is_ascii_whitespace()
                    || matches!(b, b'/' | b'?' | b'#' | b'"' | b'\'' | b')' | b']' | b'>' | b',')
                {
                    break;
                }
                auth_end += 1;
            }
            let auth = &input[auth_start..auth_end];
            if let Some(at_pos) = auth.rfind('@') {
                let userinfo = &auth[..at_pos];
                let host = &auth[at_pos + 1..];
                if userinfo.contains(':') && !host.is_empty() && !is_redacted_placeholder(userinfo)
                {
                    out.push_str("[REDACTED]@");
                    out.push_str(host);
                    *count += 1;
                    i = auth_end;
                    continue;
                }
            }
            continue;
        }
        let ch = input[i..].chars().next().unwrap();
        out.push(ch);
        i += ch.len_utf8();
    }
    out
}

fn normalize_param_name(name: &str) -> String {
    name.chars()
        .filter(|c| *c != '_' && *c != '-')
        .map(|c| c.to_ascii_lowercase())
        .collect()
}

fn is_sensitive_query_param(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    let norm = normalize_param_name(name);
    matches!(
        norm.as_str(),
        "token"
            | "accesstoken"
            | "refreshtoken"
            | "idtoken"
            | "sessiontoken"
            | "authtoken"
            | "purchasetoken"
            | "apikey"
            | "secret"
            | "clientsecret"
            | "password"
            | "passwd"
            | "passphrase"
            | "auth"
            | "key"
            | "sig"
            | "signature"
            | "credential"
            | "privatekey"
            | "signingkey"
            | "secretkey"
            | "accesskey"
            | "apikeysecret"
    ) || lower.ends_with("_key")
        || lower.ends_with("-key")
        || norm.ends_with("apikey")
        || norm.ends_with("privatekey")
        || norm.ends_with("secretkey")
        || norm.ends_with("accesskey")
        || norm.ends_with("signingkey")
        || norm.ends_with("token")
        || norm.ends_with("secret")
        || norm.ends_with("password")
        || norm.ends_with("passwd")
        || norm.ends_with("passphrase")
}

fn is_standalone_sensitive_kv_param(name: &str) -> bool {
    let norm = normalize_param_name(name);
    matches!(
        norm.as_str(),
        "token"
            | "idtoken"
            | "accesstoken"
            | "refreshtoken"
            | "sessiontoken"
            | "authtoken"
            | "purchasetoken"
            | "apikey"
            | "clientsecret"
            | "password"
            | "passwd"
            | "passphrase"
            | "privatekey"
            | "secret"
            | "signingkey"
            | "secretkey"
            | "accesskey"
            | "apikeysecret"
    ) || norm.ends_with("apikey")
        || norm.ends_with("privatekey")
        || norm.ends_with("secretkey")
        || norm.ends_with("accesskey")
        || norm.ends_with("signingkey")
        || norm.ends_with("token")
        || norm.ends_with("secret")
        || norm.ends_with("password")
        || norm.ends_with("passwd")
        || norm.ends_with("passphrase")
}

fn step_escaped_byte(input: &str, backslash_idx: usize) -> usize {
    let next = backslash_idx + 1;
    if next >= input.len() {
        return input.len();
    }
    let ch_len = input[next..].chars().next().map(char::len_utf8).unwrap_or(1);
    next + ch_len
}

/// If `bytes[pos..]` starts with an odd run of backslashes immediately followed by `"`
/// (e.g. `\"` = 1 slash, `\\\"` = 3 slashes, `\\\\\\\"` = 7 slashes), returns the slash count.
fn match_odd_escaped_dquote(bytes: &[u8], pos: usize) -> Option<usize> {
    if pos >= bytes.len() || bytes[pos] != b'\\' {
        return None;
    }
    let mut p = pos;
    while p < bytes.len() && bytes[p] == b'\\' {
        p += 1;
    }
    let slashes = p - pos;
    if slashes % 2 == 1 && p < bytes.len() && bytes[p] == b'"' {
        Some(slashes)
    } else {
        None
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum EscapedQuoteScan {
    /// Found matching closing delimiter of exact `delim_slashes` backslashes + `"` starting at `pos`.
    Closed(usize),
    /// Reached EOL, EOF, or a shallower quote delimiter (`< delim_slashes` backslashes + `"`) at `end_pos`.
    Unclosed(usize),
}

fn scan_escaped_dquote_on_line(
    input: &str,
    open_pos: usize,
    delim_slashes: usize,
) -> EscapedQuoteScan {
    let bytes = input.as_bytes();
    let mut k = open_pos + delim_slashes + 1;
    while k < bytes.len() {
        let b = bytes[k];
        if b == b'\r' || b == b'\n' || b == b'"' {
            return EscapedQuoteScan::Unclosed(k);
        }
        if b == b'\\' {
            let run_start = k;
            while k < bytes.len() && bytes[k] == b'\\' {
                k += 1;
            }
            let slashes = k - run_start;
            if k < bytes.len() && bytes[k] == b'"' {
                if slashes == delim_slashes {
                    return EscapedQuoteScan::Closed(run_start);
                } else if slashes < delim_slashes {
                    if slashes % 2 == 1 {
                        return EscapedQuoteScan::Unclosed(run_start);
                    } else {
                        return EscapedQuoteScan::Unclosed(k);
                    }
                } else {
                    if slashes % 2 == 0 {
                        return EscapedQuoteScan::Unclosed(k);
                    }
                    // Deeper escaped quote inside this string (e.g., `\\\"` inside `\"`)
                    k += 1;
                    continue;
                }
            }
            if slashes % 2 == 1 && k < bytes.len() {
                let ch_len = input[k..].chars().next().map(char::len_utf8).unwrap_or(1);
                k += ch_len;
            }
            continue;
        }
        k += input[k..].chars().next().map(char::len_utf8).unwrap_or(1);
    }
    EscapedQuoteScan::Unclosed(k)
}

fn find_closing_quote_on_line(input: &str, open_pos: usize, quote: u8) -> Option<usize> {
    let bytes = input.as_bytes();
    let mut k = open_pos + 1;
    while k < bytes.len() {
        let b = bytes[k];
        if b == b'\r' || b == b'\n' {
            return None;
        }
        if b == b'\\' && k + 1 < bytes.len() {
            k = step_escaped_byte(input, k);
            continue;
        }
        if b == quote {
            return Some(k);
        }
        k += input[k..].chars().next().map(char::len_utf8).unwrap_or(1);
    }
    None
}

/// Returns true iff an unescaped outer quote of `quote` is currently open on the current line
/// before `key_start`, ignoring escaped quotes (`\"`/`\'`) and English contractions like `don't`.
fn has_open_outer_quote_on_line(input: &str, key_start: usize, quote: u8) -> bool {
    let prefix = &input[..key_start];
    let line_start = prefix
        .rfind(|c| c == '\n' || c == '\r')
        .map(|p| p + 1)
        .unwrap_or(0);
    let line = &input[line_start..key_start];
    let bytes = line.as_bytes();
    let mut count = 0usize;
    let mut k = 0usize;
    while k < bytes.len() {
        let b = bytes[k];
        if b == b'\\' && k + 1 < bytes.len() {
            k = step_escaped_byte(line, k);
            continue;
        }
        if b == quote {
            if quote == b'\'' {
                let prev_alpha = k > 0 && bytes[k - 1].is_ascii_alphabetic();
                let next_alpha = k + 1 < bytes.len() && bytes[k + 1].is_ascii_alphabetic();
                if prev_alpha && next_alpha {
                    k += 1;
                    continue;
                }
            }
            count += 1;
            k += 1;
            continue;
        }
        k += line[k..].chars().next().map(char::len_utf8).unwrap_or(1);
    }
    count % 2 == 1
}

/// Returns true iff an escaped double-quote of exact `slashes` backslashes + `"` is currently open
/// on the current line before `key_start` (used to avoid consuming an empty KV's closing `\"`).
fn has_open_outer_escaped_dquote_on_line(input: &str, key_start: usize, delim_slashes: usize) -> bool {
    let prefix = &input[..key_start];
    let line_start = prefix
        .rfind(|c| c == '\n' || c == '\r')
        .map(|p| p + 1)
        .unwrap_or(0);
    let line = &input[line_start..key_start];
    let bytes = line.as_bytes();
    let mut count = 0usize;
    let mut k = 0usize;
    while k < bytes.len() {
        if bytes[k] == b'\\' {
            let run_start = k;
            while k < bytes.len() && bytes[k] == b'\\' {
                k += 1;
            }
            let slashes = k - run_start;
            if k < bytes.len() && bytes[k] == b'"' {
                if slashes == delim_slashes {
                    count += 1;
                }
                k += 1;
                continue;
            }
            if slashes % 2 == 1 && k < bytes.len() {
                k += line[k..].chars().next().map(char::len_utf8).unwrap_or(1);
            }
            continue;
        }
        k += line[k..].chars().next().map(char::len_utf8).unwrap_or(1);
    }
    count % 2 == 1
}

fn is_redacted_placeholder(s: &str) -> bool {
    s == "[REDACTED]" || s == "[REDACTED_PEM_KEY]"
}

fn redacted_placeholder_prefix_len(s: &str) -> Option<usize> {
    if s.starts_with("[REDACTED]") {
        Some("[REDACTED]".len())
    } else if s.starts_with("[REDACTED_PEM_KEY]") {
        Some("[REDACTED_PEM_KEY]".len())
    } else {
        None
    }
}

fn is_cjk_closing_delimiter(ch: char) -> bool {
    matches!(
        ch,
        '）' | '】' | '」' | '』' | '》' | '〉' | '，' | '。' | '；' | '：' | '、'
    )
}

/// Checks whether `s` starts with an already-redacted placeholder (`"[REDACTED]"` or
/// `"[REDACTED_PEM_KEY]"`).
///
/// Returns `Some((placeholder_len, is_complete))`:
/// - `is_complete == true` when the placeholder is followed by EOF, a context-specific ASCII
///   delimiter (`is_ascii_delim`), an odd escaped double-quote (`\"`), or CJK closing punctuation.
///   Callers emit the placeholder verbatim without incrementing the redaction counter.
/// - `is_complete == false` when non-delimiter characters immediately follow the placeholder
///   (e.g., a hostile secret starting with `[REDACTED]REAL_SECRET`). Callers advance past `]`
///   starting at `placeholder_len` so the full secret is redacted cleanly without splitting on `]`.
fn match_redacted_placeholder(
    s: &str,
    is_ascii_delim: impl Fn(u8) -> bool,
) -> Option<(usize, bool)> {
    let ph_len = redacted_placeholder_prefix_len(s)?;
    let rest = &s[ph_len..];
    let is_complete = match rest.chars().next() {
        None => true,
        Some(ch) if ch.is_ascii() => {
            is_ascii_delim(ch as u8) || match_odd_escaped_dquote(rest.as_bytes(), 0).is_some()
        }
        Some(ch) => is_cjk_closing_delimiter(ch),
    };
    Some((ph_len, is_complete))
}

fn is_outer_close_boundary(input: &str, after_delim_pos: usize) -> bool {
    let Some(ch) = input[after_delim_pos..].chars().next() else {
        return true;
    };
    if ch.is_ascii() {
        let b = ch as u8;
        b.is_ascii_whitespace()
            || matches!(
                b,
                b',' | b';' | b')' | b']' | b'}' | b'\r' | b'\n' | b'&' | b':'
            )
    } else {
        is_cjk_closing_delimiter(ch)
    }
}

fn looks_like_outer_escaped_dquote_close(
    input: &str,
    key_start: usize,
    pos: usize,
    slashes: usize,
) -> bool {
    let delim_end = pos + slashes + 1;
    has_open_outer_escaped_dquote_on_line(input, key_start, slashes)
        && is_outer_close_boundary(input, delim_end)
}

fn looks_like_outer_quote_close(
    input: &str,
    key_start: usize,
    pos: usize,
    quote: u8,
) -> bool {
    has_open_outer_quote_on_line(input, key_start, quote)
        && is_outer_close_boundary(input, pos + 1)
}

fn is_param_val_delimiter(b: u8) -> bool {
    b.is_ascii_whitespace()
        || matches!(
            b,
            b'&' | b'#' | b'"' | b'\'' | b')' | b']' | b'}' | b'>' | b',' | b';'
        )
}

/// Terminators for an unclosed quoted/escaped-quoted secret value (after confirming it is NOT
/// an outer closing quote). Deliberately does not stop on `;`, `,`, or `&` so truncated quoted
/// passwords/tokens starting with those characters still redact cleanly.
fn is_unclosed_quoted_val_delimiter(b: u8) -> bool {
    b.is_ascii_whitespace() || matches!(b, b'"' | b'\'' | b'\r' | b'\n')
}

fn redact_kv_value(
    input: &str,
    key_start: usize,
    val_pos: usize,
    out: &mut String,
    count: &mut usize,
) -> usize {
    let bytes = input.as_bytes();

    // 1. Escaped-quote KV value (`password=\"secret\"`, `password=\\\"secret\\\"`, or unclosed `password=\"secret`)
    if let Some(slashes) = match_odd_escaped_dquote(bytes, val_pos) {
        let delim_end = val_pos + slashes + 1;
        if !looks_like_outer_escaped_dquote_close(input, key_start, val_pos, slashes) {
            let delim = &input[val_pos..delim_end];
            match scan_escaped_dquote_on_line(input, val_pos, slashes) {
                EscapedQuoteScan::Closed(close_pos) => {
                    let val = &input[delim_end..close_pos];
                    out.push_str(delim);
                    if !val.is_empty() && !is_redacted_placeholder(val) {
                        out.push_str("[REDACTED]");
                        *count += 1;
                    } else {
                        out.push_str(val);
                    }
                    out.push_str(delim);
                    return close_pos + slashes + 1;
                }
                EscapedQuoteScan::Unclosed(limit_end) => {
                    let mut tok_start = delim_end;
                    while tok_start < limit_end
                        && (bytes[tok_start] == b' ' || bytes[tok_start] == b'\t')
                    {
                        tok_start += 1;
                    }
                    let mut val_end = tok_start;
                    while val_end < limit_end
                        && !is_unclosed_quoted_val_delimiter(bytes[val_end])
                    {
                        if bytes[val_end] == b'\\' && val_end + 1 < limit_end {
                            val_end = step_escaped_byte(input, val_end).min(limit_end);
                            continue;
                        }
                        val_end += input[val_end..]
                            .chars()
                            .next()
                            .map(char::len_utf8)
                            .unwrap_or(1);
                    }
                    let val = &input[tok_start..val_end];
                    out.push_str(delim);
                    if !val.is_empty() && !is_redacted_placeholder(val) {
                        out.push_str("[REDACTED]");
                        *count += 1;
                        return val_end;
                    }
                    return delim_end;
                }
            }
        }
    }

    // 2. Quoted KV value (`password="quoted_hunter2"`, `api_key='quoted_key_999'`, including unclosed)
    if val_pos < bytes.len() && (bytes[val_pos] == b'"' || bytes[val_pos] == b'\'') {
        let quote = bytes[val_pos];
        if !looks_like_outer_quote_close(input, key_start, val_pos, quote) {
            if let Some(close_pos) = find_closing_quote_on_line(input, val_pos, quote) {
                let val = &input[val_pos + 1..close_pos];
                out.push(quote as char);
                if !val.is_empty() && !is_redacted_placeholder(val) {
                    out.push_str("[REDACTED]");
                    *count += 1;
                } else {
                    out.push_str(val);
                }
                out.push(quote as char);
                return close_pos + 1;
            } else {
                // Unclosed quote (e.g., truncated error message): redact trailing token cleanly
                let mut tok_start = val_pos + 1;
                while tok_start < bytes.len()
                    && (bytes[tok_start] == b' ' || bytes[tok_start] == b'\t')
                {
                    tok_start += 1;
                }
                let mut val_end = tok_start;
                while val_end < bytes.len()
                    && !is_unclosed_quoted_val_delimiter(bytes[val_end])
                    && match_odd_escaped_dquote(bytes, val_end).is_none()
                {
                    val_end += input[val_end..]
                        .chars()
                        .next()
                        .map(char::len_utf8)
                        .unwrap_or(1);
                }
                let val = &input[tok_start..val_end];
                if !val.is_empty() && !is_redacted_placeholder(val) {
                    out.push(quote as char);
                    out.push_str("[REDACTED]");
                    *count += 1;
                    return val_end;
                }
            }
        }
    }

    // 3. Unquoted KV value (stop cleanly before param delimiters, CJK closing punctuation, or escaped JSON quotes `\"`)
    let mut val_end = val_pos;
    if let Some((ph_len, is_complete)) =
        match_redacted_placeholder(&input[val_pos..], is_param_val_delimiter)
    {
        if is_complete {
            out.push_str(&input[val_pos..val_pos + ph_len]);
            return val_pos + ph_len;
        }
        val_end = val_pos + ph_len;
    }
    while val_end < bytes.len()
        && !is_param_val_delimiter(bytes[val_end])
        && match_odd_escaped_dquote(bytes, val_end).is_none()
    {
        if bytes[val_end] == b'[' {
            if let Some(ph_len) = redacted_placeholder_prefix_len(&input[val_end..]) {
                val_end += ph_len;
                continue;
            }
        }
        let ch = input[val_end..].chars().next().unwrap();
        if is_cjk_closing_delimiter(ch) {
            break;
        }
        val_end += ch.len_utf8();
    }
    let val = &input[val_pos..val_end];
    if !val.is_empty() && !is_redacted_placeholder(val) {
        out.push_str("[REDACTED]");
        *count += 1;
    } else {
        out.push_str(val);
    }
    val_end
}

fn redact_query_and_kv_secrets(input: &str, count: &mut usize) -> String {
    let bytes = input.as_bytes();
    let mut out = String::with_capacity(input.len());
    let mut i = 0usize;

    while i < bytes.len() {
        let b = bytes[i];
        // Case A: URL query parameter (`?name=val` or `&name=val`)
        if b == b'?' || b == b'&' {
            out.push(b as char);
            i += 1;
            let key_start = i;
            while i < bytes.len()
                && (bytes[i].is_ascii_alphanumeric() || matches!(bytes[i], b'_' | b'-' | b'.'))
            {
                i += 1;
            }
            let key = &input[key_start..i];
            out.push_str(key);
            if !key.is_empty() && i < bytes.len() && bytes[i] == b'=' {
                out.push('=');
                i += 1;
                if is_sensitive_query_param(key) {
                    i = redact_kv_value(input, key_start, i, &mut out, count);
                }
            }
            continue;
        }

        // Case B: Standalone unambiguous key=value (e.g., `password=secret123`, `api_key=xyz`, `err:token=abc`, `配置错误：password=abc`)
        let at_boundary = i == 0
            || bytes[i - 1] >= 0x80
            || bytes[i - 1].is_ascii_whitespace()
            || matches!(
                bytes[i - 1],
                b'(' | b'[' | b'{' | b',' | b';' | b'"' | b'\'' | b':'
            );
        if at_boundary && bytes[i].is_ascii_alphabetic() {
            let key_start = i;
            let mut j = i;
            while j < bytes.len()
                && (bytes[j].is_ascii_alphanumeric() || matches!(bytes[j], b'_' | b'-'))
            {
                j += 1;
            }
            if j < bytes.len() && bytes[j] == b'=' {
                let key = &input[key_start..j];
                if is_standalone_sensitive_kv_param(key) {
                    out.push_str(key);
                    out.push('=');
                    i = redact_kv_value(input, key_start, j + 1, &mut out, count);
                    continue;
                }
            }
        }

        let ch = input[i..].chars().next().unwrap();
        out.push(ch);
        i += ch.len_utf8();
    }
    out
}

fn is_sensitive_header_name(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    matches!(
        lower.as_str(),
        "authorization"
            | "proxy-authorization"
            | "x-api-key"
            | "x-goog-api-key"
            | "api-key"
            | "x-access-key"
            | "x-auth"
            | "x-authorization"
            | "x-auth-token"
            | "cookie"
            | "set-cookie"
    ) || lower.starts_with("x-auth-")
        || lower.contains("api-key")
        || lower.contains("api_key")
        || lower.contains("access-key")
        || lower.contains("access_key")
}

fn is_token_delimiter(b: u8) -> bool {
    b.is_ascii_whitespace()
        || matches!(
            b,
            b'"' | b'\'' | b',' | b';' | b')' | b']' | b'}' | b'>' | b'\r' | b'\n'
        )
}

/// Redacts a single auth scheme token (`Bearer <tok>` or `Basic <tok>`) starting at `tok_pos`,
/// handling escaped-quote (`\"...\"`, `\\\"...\\\"`, unclosed `\"...`), regular-quote (`"..."`,
/// `'...'`, unclosed `"...` / `'...`), and bare tokens cleanly without panicking on UTF-8.
///
/// Returns `Some(new_pos)` if a non-empty token was found and written to `out` (prefixed by
/// `scheme_raw` + `' '`); returns `None` if no token is present at `tok_pos`.
fn redact_auth_scheme_token(
    input: &str,
    key_start: usize,
    scheme_raw: &str,
    tok_pos: usize,
    limit_end: usize,
    out: &mut String,
    count: &mut usize,
) -> Option<usize> {
    let bytes = input.as_bytes();
    if tok_pos >= limit_end {
        return None;
    }

    // 1. Escaped-quote token (`Bearer \"tok\"`, `Authorization: Bearer \"tok\"`, or unclosed `\"tok`)
    if let Some(slashes) = match_odd_escaped_dquote(bytes, tok_pos) {
        if looks_like_outer_escaped_dquote_close(input, key_start, tok_pos, slashes) {
            return None;
        }
        let delim_end = tok_pos + slashes + 1;
        if delim_end <= limit_end {
            let delim = &input[tok_pos..delim_end];
            match scan_escaped_dquote_on_line(input, tok_pos, slashes) {
                EscapedQuoteScan::Closed(close_pos) if close_pos + slashes + 1 <= limit_end => {
                    let tok = &input[delim_end..close_pos];
                    if !tok.is_empty() && !is_redacted_placeholder(tok) {
                        out.push_str(scheme_raw);
                        out.push(' ');
                        out.push_str(delim);
                        out.push_str("[REDACTED]");
                        out.push_str(delim);
                        *count += 1;
                        return Some(close_pos + slashes + 1);
                    }
                    return None;
                }
                EscapedQuoteScan::Unclosed(scan_end) | EscapedQuoteScan::Closed(scan_end) => {
                    let bound = scan_end.min(limit_end);
                    let mut tok_start = delim_end;
                    while tok_start < bound
                        && (bytes[tok_start] == b' ' || bytes[tok_start] == b'\t')
                    {
                        tok_start += 1;
                    }
                    let mut tok_end = tok_start;
                    while tok_end < bound
                        && !is_unclosed_quoted_val_delimiter(bytes[tok_end])
                    {
                        if bytes[tok_end] == b'\\' && tok_end + 1 < bound {
                            tok_end = step_escaped_byte(input, tok_end).min(bound);
                            continue;
                        }
                        tok_end += input[tok_end..]
                            .chars()
                            .next()
                            .map(char::len_utf8)
                            .unwrap_or(1);
                    }
                    let tok = &input[tok_start..tok_end];
                    if !tok.is_empty() && !is_redacted_placeholder(tok) {
                        out.push_str(scheme_raw);
                        out.push(' ');
                        out.push_str(delim);
                        out.push_str("[REDACTED]");
                        *count += 1;
                        return Some(tok_end);
                    }
                    return None;
                }
            }
        }
    }

    // 2. Quoted token (`Bearer "tok"`, `Basic 'tok'`, or unclosed `Bearer "unclosed_tok`)
    if bytes[tok_pos] == b'"' || bytes[tok_pos] == b'\'' {
        let quote = bytes[tok_pos];
        if looks_like_outer_quote_close(input, key_start, tok_pos, quote) {
            return None;
        }
        if let Some(close_pos) = find_closing_quote_on_line(input, tok_pos, quote) {
            if close_pos < limit_end {
                let tok = &input[tok_pos + 1..close_pos];
                if !tok.is_empty() && !is_redacted_placeholder(tok) {
                    out.push_str(scheme_raw);
                    out.push(' ');
                    out.push(quote as char);
                    out.push_str("[REDACTED]");
                    out.push(quote as char);
                    *count += 1;
                    return Some(close_pos + 1);
                }
                return None;
            }
        }
        // Unclosed quote: skip leading spaces/tabs inside opening quote and redact trailing token
        let mut tok_start = tok_pos + 1;
        while tok_start < limit_end
            && (bytes[tok_start] == b' ' || bytes[tok_start] == b'\t')
        {
            tok_start += 1;
        }
        let mut tok_end = tok_start;
        while tok_end < limit_end
            && !is_unclosed_quoted_val_delimiter(bytes[tok_end])
            && match_odd_escaped_dquote(bytes, tok_end).is_none()
        {
            tok_end += input[tok_end..]
                .chars()
                .next()
                .map(char::len_utf8)
                .unwrap_or(1);
        }
        let tok = &input[tok_start..tok_end];
        if !tok.is_empty() && !is_redacted_placeholder(tok) {
            out.push_str(scheme_raw);
            out.push(' ');
            out.push(quote as char);
            out.push_str("[REDACTED]");
            *count += 1;
            return Some(tok_end);
        }
        return None;
    }

    // 3. Bare unquoted token (stop before delimiters, CJK closing punctuation, or escaped JSON quotes `\"`)
    let mut tok_end = tok_pos;
    if let Some((ph_len, is_complete)) =
        match_redacted_placeholder(&input[tok_pos..limit_end], is_token_delimiter)
    {
        if is_complete {
            return None;
        }
        tok_end = tok_pos + ph_len;
    }
    while tok_end < limit_end
        && !is_token_delimiter(bytes[tok_end])
        && match_odd_escaped_dquote(bytes, tok_end).is_none()
    {
        if bytes[tok_end] == b'[' {
            if let Some(ph_len) = redacted_placeholder_prefix_len(&input[tok_end..limit_end]) {
                tok_end += ph_len;
                continue;
            }
        }
        let ch = input[tok_end..limit_end].chars().next().unwrap();
        if is_cjk_closing_delimiter(ch) {
            break;
        }
        tok_end += ch.len_utf8();
    }
    let tok = &input[tok_pos..tok_end];
    if !tok.is_empty() && !is_redacted_placeholder(tok) {
        out.push_str(scheme_raw);
        out.push(' ');
        out.push_str("[REDACTED]");
        *count += 1;
        return Some(tok_end);
    }
    None
}

fn redact_headers_and_bearer(input: &str, count: &mut usize) -> String {
    let bytes = input.as_bytes();
    let mut out = String::with_capacity(input.len());
    let mut i = 0usize;

    while i < bytes.len() {
        let at_boundary = i == 0
            || bytes[i - 1] >= 0x80
            || bytes[i - 1].is_ascii_whitespace()
            || matches!(
                bytes[i - 1],
                b'(' | b'[' | b'{' | b',' | b';' | b'"' | b'\'' | b':'
            );

        if at_boundary && bytes[i].is_ascii_alphabetic() {
            // Check standalone `Bearer <token>` ONLY in prose (NEVER standalone `Basic <word>`,
            // which corrupts normal English prose like `"Basic plan does not include team seats"`).
            let tail = &input[i..];
            if let Some(scheme_len) = match_bearer_prefix(tail) {
                let scheme_raw = &tail[..scheme_len];
                let mut ws_end = i + scheme_len;
                while ws_end < bytes.len() && (bytes[ws_end] == b' ' || bytes[ws_end] == b'\t') {
                    ws_end += 1;
                }
                if ws_end > i + scheme_len && ws_end < bytes.len() {
                    if let Some(next_i) = redact_auth_scheme_token(
                        input,
                        i,
                        scheme_raw,
                        ws_end,
                        bytes.len(),
                        &mut out,
                        count,
                    ) {
                        i = next_i;
                        continue;
                    }
                }
            }

            // Check sensitive HTTP header: `Header-Name: <value>`
            // Note: `bytes[j] == b':'` already prevents matching JSON `"authorization": "..."`
            // (where `bytes[j] == b'"'`), so headers inside JSON strings like
            // `{"error":"Authorization: Basic ..."}` are redacted cleanly without breaking JSON!
            let mut j = i;
            while j < bytes.len()
                && (bytes[j].is_ascii_alphanumeric() || matches!(bytes[j], b'-' | b'_'))
            {
                j += 1;
            }
            if j < bytes.len() && bytes[j] == b':' {
                let hdr = &input[i..j];
                if is_sensitive_header_name(hdr) {
                    out.push_str(hdr);
                    out.push(':');
                    let mut k = j + 1;
                    while k < bytes.len() && (bytes[k] == b' ' || bytes[k] == b'\t') {
                        out.push(bytes[k] as char);
                        k += 1;
                    }

                    // 1. `Authorization: Bearer <tok>` / `Proxy-Authorization: Basic <tok>`
                    if let Some(sl) = match_auth_scheme_prefix(&input[k..]) {
                        let scheme_raw = &input[k..k + sl];
                        let mut ws = k + sl;
                        while ws < bytes.len() && (bytes[ws] == b' ' || bytes[ws] == b'\t') {
                            ws += 1;
                        }
                        if ws > k + sl {
                            if let Some(next_i) = redact_auth_scheme_token(
                                input,
                                i,
                                scheme_raw,
                                ws,
                                bytes.len(),
                                &mut out,
                                count,
                            ) {
                                i = next_i;
                                continue;
                            }
                            out.push_str(scheme_raw);
                            out.push_str(&input[k + sl..ws]);
                            i = ws;
                            continue;
                        }
                    }

                    // 2. Escaped-quote sensitive header value (`Authorization: \"secret\"` or `\"Bearer ...\"`, including unclosed)
                    if let Some(slashes) = match_odd_escaped_dquote(bytes, k) {
                        if !looks_like_outer_escaped_dquote_close(input, i, k, slashes) {
                            let delim_end = k + slashes + 1;
                            let delim = &input[k..delim_end];
                            match scan_escaped_dquote_on_line(input, k, slashes) {
                                EscapedQuoteScan::Closed(close_pos) => {
                                    let inner = &input[delim_end..close_pos];
                                    let inner_trimmed_start = inner.trim_start_matches([' ', '\t']);
                                    out.push_str(delim);
                                    if let Some(sl) = match_auth_scheme_prefix(inner_trimmed_start)
                                    {
                                        let scheme_raw = &inner_trimmed_start[..sl];
                                        let rest = inner_trimmed_start[sl..].trim();
                                        if !rest.is_empty() && !is_redacted_placeholder(rest) {
                                            out.push_str(scheme_raw);
                                            out.push(' ');
                                            out.push_str("[REDACTED]");
                                            *count += 1;
                                        } else {
                                            out.push_str(inner);
                                        }
                                    } else if !inner.trim().is_empty()
                                        && !is_redacted_placeholder(inner.trim())
                                    {
                                        out.push_str("[REDACTED]");
                                        *count += 1;
                                    } else {
                                        out.push_str(inner);
                                    }
                                    out.push_str(delim);
                                    i = close_pos + slashes + 1;
                                    continue;
                                }
                                EscapedQuoteScan::Unclosed(limit_end) => {
                                    let mut tok_start = delim_end;
                                    while tok_start < limit_end
                                        && (bytes[tok_start] == b' ' || bytes[tok_start] == b'\t')
                                    {
                                        tok_start += 1;
                                    }
                                    let inner_tail = &input[tok_start..limit_end];
                                    if let Some(sl) = match_auth_scheme_prefix(inner_tail) {
                                        let scheme_raw = &inner_tail[..sl];
                                        let mut ws = tok_start + sl;
                                        while ws < limit_end
                                            && (bytes[ws] == b' ' || bytes[ws] == b'\t')
                                        {
                                            ws += 1;
                                        }
                                        out.push_str(delim);
                                        if let Some(next_i) = redact_auth_scheme_token(
                                            input,
                                            i,
                                            scheme_raw,
                                            ws,
                                            limit_end,
                                            &mut out,
                                            count,
                                        ) {
                                            i = next_i;
                                            continue;
                                        }
                                        out.push_str(&input[delim_end..ws]);
                                        i = ws;
                                        continue;
                                    } else if tok_start < limit_end {
                                        let mut val_end = tok_start;
                                        while val_end < limit_end
                                            && !is_unclosed_quoted_val_delimiter(bytes[val_end])
                                        {
                                            if bytes[val_end] == b'\\' && val_end + 1 < limit_end {
                                                val_end = step_escaped_byte(input, val_end)
                                                    .min(limit_end);
                                                continue;
                                            }
                                            val_end += input[val_end..]
                                                .chars()
                                                .next()
                                                .map(char::len_utf8)
                                                .unwrap_or(1);
                                        }
                                        let inner = &input[tok_start..val_end];
                                        if !inner.is_empty() && !is_redacted_placeholder(inner) {
                                            out.push_str(delim);
                                            out.push_str("[REDACTED]");
                                            *count += 1;
                                            i = val_end;
                                            continue;
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 3. Regular quoted sensitive header value (`Authorization: "raw_secret"`, `"Bearer tok"`, including unclosed)
                    if k < bytes.len() && (bytes[k] == b'"' || bytes[k] == b'\'') {
                        let quote = bytes[k];
                        if !looks_like_outer_quote_close(input, i, k, quote) {
                            if let Some(close_pos) = find_closing_quote_on_line(input, k, quote) {
                                let inner = &input[k + 1..close_pos];
                                let inner_trimmed_start = inner.trim_start_matches([' ', '\t']);
                                out.push(quote as char);
                                if let Some(sl) = match_auth_scheme_prefix(inner_trimmed_start) {
                                    let scheme_raw = &inner_trimmed_start[..sl];
                                    let rest = inner_trimmed_start[sl..].trim();
                                    if !rest.is_empty() && !is_redacted_placeholder(rest) {
                                        out.push_str(scheme_raw);
                                        out.push(' ');
                                        out.push_str("[REDACTED]");
                                        *count += 1;
                                    } else {
                                        out.push_str(inner);
                                    }
                                } else if !inner.trim().is_empty()
                                    && !is_redacted_placeholder(inner.trim())
                                {
                                    out.push_str("[REDACTED]");
                                    *count += 1;
                                } else {
                                    out.push_str(inner);
                                }
                                out.push(quote as char);
                                i = close_pos + 1;
                                continue;
                            } else {
                                let mut tok_start = k + 1;
                                while tok_start < bytes.len()
                                    && (bytes[tok_start] == b' ' || bytes[tok_start] == b'\t')
                                {
                                    tok_start += 1;
                                }
                                if let Some(sl) = match_auth_scheme_prefix(&input[tok_start..]) {
                                    // Unclosed `Authorization: "Bearer tok` / `"Basic tok`: preserve scheme label!
                                    let scheme_raw = &input[tok_start..tok_start + sl];
                                    let mut ws = tok_start + sl;
                                    while ws < bytes.len()
                                        && (bytes[ws] == b' ' || bytes[ws] == b'\t')
                                    {
                                        ws += 1;
                                    }
                                    out.push(quote as char);
                                    if let Some(next_i) = redact_auth_scheme_token(
                                        input,
                                        i,
                                        scheme_raw,
                                        ws,
                                        bytes.len(),
                                        &mut out,
                                        count,
                                    ) {
                                        i = next_i;
                                        continue;
                                    }
                                    out.push_str(&input[k + 1..ws]);
                                    i = ws;
                                    continue;
                                } else if tok_start < bytes.len()
                                    && !matches!(bytes[tok_start], b'\r' | b'\n')
                                {
                                    let mut val_end = tok_start;
                                    while val_end < bytes.len()
                                        && !is_unclosed_quoted_val_delimiter(bytes[val_end])
                                        && match_odd_escaped_dquote(bytes, val_end).is_none()
                                    {
                                        val_end += input[val_end..]
                                            .chars()
                                            .next()
                                            .map(char::len_utf8)
                                            .unwrap_or(1);
                                    }
                                    let inner = &input[tok_start..val_end];
                                    if !inner.is_empty() && !is_redacted_placeholder(inner) {
                                        out.push(quote as char);
                                        out.push_str("[REDACTED]");
                                        *count += 1;
                                        i = val_end;
                                        continue;
                                    }
                                }
                            }
                        }
                    }

                    // 4. Unquoted raw header value: stop before EOL, closing delimiter, CJK closing punctuation, or escaped JSON quote `\"`
                    let is_single_token_hdr = hdr.eq_ignore_ascii_case("x-api-key")
                        || hdr.eq_ignore_ascii_case("api-key")
                        || hdr.eq_ignore_ascii_case("x-goog-api-key")
                        || hdr.eq_ignore_ascii_case("x-auth-token")
                        || hdr.eq_ignore_ascii_case("authorization")
                        || hdr.eq_ignore_ascii_case("proxy-authorization");
                    let is_hdr_delim = |b: u8| {
                        matches!(b, b'\r' | b'\n' | b'"' | b'\'' | b'}' | b']' | b')')
                            || (is_single_token_hdr
                                && (b.is_ascii_whitespace() || matches!(b, b',' | b';')))
                    };

                    let val_start = k;
                    let mut val_end = val_start;
                    if let Some((ph_len, is_complete)) =
                        match_redacted_placeholder(&input[val_start..], is_hdr_delim)
                    {
                        if is_complete {
                            out.push_str(&input[val_start..val_start + ph_len]);
                            i = val_start + ph_len;
                            continue;
                        }
                        val_end = val_start + ph_len;
                    }
                    while val_end < bytes.len()
                        && !is_hdr_delim(bytes[val_end])
                        && match_odd_escaped_dquote(bytes, val_end).is_none()
                    {
                        if bytes[val_end] == b'[' {
                            if let Some(ph_len) =
                                redacted_placeholder_prefix_len(&input[val_end..])
                            {
                                val_end += ph_len;
                                continue;
                            }
                        }
                        let ch = input[val_end..].chars().next().unwrap();
                        if is_cjk_closing_delimiter(ch) {
                            break;
                        }
                        val_end += ch.len_utf8();
                    }
                    let val = input[val_start..val_end].trim();
                    if !val.is_empty() && !is_redacted_placeholder(val) {
                        out.push_str("[REDACTED]");
                        *count += 1;
                    } else {
                        out.push_str(&input[val_start..val_end]);
                    }
                    i = val_end;
                    continue;
                }
            }
        }

        let ch = input[i..].chars().next().unwrap();
        out.push(ch);
        i += ch.len_utf8();
    }
    out
}

fn match_bearer_prefix(s: &str) -> Option<usize> {
    let b = s.as_bytes();
    if b.len() >= 7 && b[..6].eq_ignore_ascii_case(b"bearer") && matches!(b[6], b' ' | b'\t') {
        return Some(6);
    }
    None
}

fn match_auth_scheme_prefix(s: &str) -> Option<usize> {
    if let Some(n) = match_bearer_prefix(s) {
        return Some(n);
    }
    let b = s.as_bytes();
    if b.len() >= 6 && b[..5].eq_ignore_ascii_case(b"basic") && matches!(b[5], b' ' | b'\t') {
        return Some(5);
    }
    None
}

fn is_sensitive_json_key(key: &str) -> bool {
    let norm: String = key
        .chars()
        .filter(|c| *c != '_' && *c != '-')
        .map(|c| c.to_ascii_lowercase())
        .collect();
    matches!(
        norm.as_str(),
        "password"
            | "passwd"
            | "passphrase"
            | "secret"
            | "token"
            | "idtoken"
            | "apikey"
            | "accesstoken"
            | "refreshtoken"
            | "sessiontoken"
            | "clientsecret"
            | "privatekey"
            | "authorization"
            | "cookie"
            | "credential"
            | "signingkey"
            | "secretonce"
            | "apikeysecret"
            | "purchasetoken"
    ) || norm.ends_with("password")
        || norm.ends_with("passwd")
        || norm.ends_with("passphrase")
        || norm.ends_with("secret")
        || norm.ends_with("apikey")
        || norm.ends_with("token")
        || norm.ends_with("privatekey")
}

fn redact_json_secret_fields(input: &str, count: &mut usize) -> String {
    let bytes = input.as_bytes();
    let mut out = String::with_capacity(input.len());
    let mut i = 0usize;

    while i < bytes.len() {
        // Branch A: Single- or multi-escaped JSON inside error strings
        // (`\"apiKey\":\"raw_escaped_secret\"`, `\\\"apiKey\\\":\\\"double_escaped\\\"`,
        // including truncated / unclosed values up to EOL/EOF or outer delimiter)
        if let Some(key_slashes) = match_odd_escaped_dquote(bytes, i) {
            if let EscapedQuoteScan::Closed(key_end) =
                scan_escaped_dquote_on_line(input, i, key_slashes)
            {
                let key = &input[i + key_slashes + 1..key_end];
                let mut m = key_end + key_slashes + 1;
                while m < bytes.len() && bytes[m].is_ascii_whitespace() {
                    m += 1;
                }
                if m < bytes.len() && bytes[m] == b':' && is_sensitive_json_key(key) {
                    let mut v = m + 1;
                    while v < bytes.len() && bytes[v].is_ascii_whitespace() {
                        v += 1;
                    }
                    if let Some(val_slashes) = match_odd_escaped_dquote(bytes, v) {
                        if val_slashes == key_slashes {
                            let val_open_end = v + val_slashes + 1;
                            let val_delim = &input[v..val_open_end];
                            match scan_escaped_dquote_on_line(input, v, val_slashes) {
                                EscapedQuoteScan::Closed(val_end) => {
                                    let val = &input[val_open_end..val_end];
                                    out.push_str(&input[i..val_open_end]);
                                    if !val.is_empty() && !is_redacted_placeholder(val) {
                                        out.push_str("[REDACTED]");
                                        *count += 1;
                                    } else {
                                        out.push_str(val);
                                    }
                                    out.push_str(val_delim);
                                    i = val_end + val_slashes + 1;
                                    continue;
                                }
                                EscapedQuoteScan::Unclosed(val_end) => {
                                    let val = &input[val_open_end..val_end];
                                    out.push_str(&input[i..val_open_end]);
                                    if !val.is_empty() && !is_redacted_placeholder(val) {
                                        out.push_str("[REDACTED]");
                                        *count += 1;
                                    } else {
                                        out.push_str(val);
                                    }
                                    i = val_end;
                                    continue;
                                }
                            }
                        }
                    }
                }
            }
        }

        // Branch B: Standard JSON (`"apiKey": "secret"`, including truncated unclosed values)
        if bytes[i] == b'"' {
            let key_quote_start = i;
            let mut k = i + 1;
            while k < bytes.len() && bytes[k] != b'"' && !matches!(bytes[k], b'\r' | b'\n') {
                if bytes[k] == b'\\' && k + 1 < bytes.len() {
                    k = step_escaped_byte(input, k);
                } else {
                    k += input[k..].chars().next().map(char::len_utf8).unwrap_or(1);
                }
            }
            if k < bytes.len() && bytes[k] == b'"' {
                let key = &input[key_quote_start + 1..k];
                let mut m = k + 1;
                while m < bytes.len() && bytes[m].is_ascii_whitespace() {
                    m += 1;
                }
                if m < bytes.len() && bytes[m] == b':' && is_sensitive_json_key(key) {
                    let mut v = m + 1;
                    while v < bytes.len() && bytes[v].is_ascii_whitespace() {
                        v += 1;
                    }
                    if v < bytes.len() && bytes[v] == b'"' {
                        let val_start = v + 1;
                        let mut val_end = val_start;
                        while val_end < bytes.len()
                            && bytes[val_end] != b'"'
                            && !matches!(bytes[val_end], b'\r' | b'\n')
                        {
                            if bytes[val_end] == b'\\' && val_end + 1 < bytes.len() {
                                val_end = step_escaped_byte(input, val_end);
                            } else {
                                val_end += input[val_end..]
                                    .chars()
                                    .next()
                                    .map(char::len_utf8)
                                    .unwrap_or(1);
                            }
                        }
                        let val = &input[val_start..val_end];
                        out.push_str(&input[key_quote_start..=v]);
                        if !val.is_empty() && !is_redacted_placeholder(val) {
                            out.push_str("[REDACTED]");
                            *count += 1;
                        } else {
                            out.push_str(val);
                        }
                        if val_end < bytes.len() && bytes[val_end] == b'"' {
                            out.push('"');
                            i = val_end + 1;
                        } else {
                            // Truncated/unclosed JSON string value up to EOL/EOF
                            i = val_end;
                        }
                        continue;
                    }
                }
            }
        }
        let ch = input[i..].chars().next().unwrap();
        out.push(ch);
        i += ch.len_utf8();
    }
    out
}

fn match_known_secret_prefix(tail: &str) -> Option<usize> {
    const PREFIXES: &[(&str, usize, bool)] = &[
        ("fb_sk_", 4, false),
        ("sk-ant-", 6, false),
        ("sk-proj-", 8, false),
        ("sk-live-", 8, false),
        ("sk-test-", 8, false),
        ("sk-", 12, false),
        ("sk_", 12, false),
        ("rk_live_", 8, false),
        ("rk_test_", 8, false),
        ("github_pat_", 8, false),
        ("ghp_", 8, false),
        ("gho_", 8, false),
        ("ghu_", 8, false),
        ("ghr_", 8, false),
        ("ghs_", 8, false),
        ("whsec_", 8, true),
        ("AIza", 20, false),
        ("AKIA", 12, false),
        ("glpat-", 8, false),
        ("xapp-", 8, false),
        ("xai-", 12, false),
        ("hf_", 12, false),
        ("npm_", 12, false),
        ("gsk_", 12, false),
    ];

    let bytes = tail.as_bytes();
    // Slack `xox[abeoprs]-`
    if bytes.len() >= 5
        && &bytes[0..3] == b"xox"
        && matches!(bytes[3], b'a' | b'b' | b'e' | b'o' | b'p' | b'r' | b's')
        && bytes[4] == b'-'
    {
        let mut end = 5;
        while end < bytes.len()
            && (bytes[end].is_ascii_alphanumeric() || matches!(bytes[end], b'-' | b'_' | b'.'))
        {
            end += 1;
        }
        if end - 5 >= 8 {
            return Some(end);
        }
    }

    for &(prefix, min_tail, allow_b64) in PREFIXES {
        if tail.starts_with(prefix) {
            let mut end = prefix.len();
            while end < bytes.len() {
                let b = bytes[end];
                let ok = b.is_ascii_alphanumeric()
                    || matches!(b, b'_' | b'-' | b'.')
                    || (allow_b64 && matches!(b, b'+' | b'/' | b'='));
                if !ok {
                    break;
                }
                end += 1;
            }
            if end - prefix.len() >= min_tail {
                return Some(end);
            }
        }
    }
    None
}

fn redact_known_token_prefixes(input: &str, count: &mut usize) -> String {
    let bytes = input.as_bytes();
    let mut out = String::with_capacity(input.len());
    let mut i = 0usize;

    while i < bytes.len() {
        let at_boundary = i == 0
            || !(bytes[i - 1].is_ascii_alphanumeric() || bytes[i - 1] == b'_');
        if at_boundary {
            if let Some(len) = match_known_secret_prefix(&input[i..]) {
                out.push_str("[REDACTED]");
                *count += 1;
                i += len;
                continue;
            }
        }
        let ch = input[i..].chars().next().unwrap();
        out.push(ch);
        i += ch.len_utf8();
    }
    out
}

// ============================================================================
// 3. QueueMachine (`opencode_core` + `routine-run` Steer Refusal Guard)
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Delivery {
    Queue,
    QueueFirst,
    Steer,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct QueuedPrompt {
    pub id: String,
    pub text: String,
    pub delivery: Delivery,
    pub agent: Option<String>,
    pub model: Option<String>,
    pub enqueued_at_ms: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum QueueMutationOp {
    Enqueue { prompt: QueuedPrompt },
    Reorder { ordered_ids: Vec<String> },
    Edit { prompt_id: String, new_text: String },
    Undo { prompt_id: String, original_text: String },
    Promote { prompt_id: String, delivery: Delivery },
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum QueueState {
    Idle,
    Editing {
        prompt_id: String,
        draft_stash: String,
        edited_text: String,
    },
    Mutating {
        attempt: Attempt,
        op: QueueMutationOp,
        started_at_ms: u64,
        doubt_until_ms: Option<u64>,
    },
    EditingWhileMutating {
        prompt_id: String,
        draft_stash: String,
        edited_text: String,
        attempt: Attempt,
        op: QueueMutationOp,
        started_at_ms: u64,
        doubt_until_ms: Option<u64>,
    },
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SteerEvaluation {
    pub can_steer: bool,
    pub steered: bool,
    pub steer_refused: bool,
    pub kept_queued: bool,
    pub fallback_reason: Option<String>,
    pub badge_label: Option<String>,
    pub tooltip: Option<String>,
    pub item_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum QueueEffect {
    BlockedByRevert { action: String },
    StaleAttemptIgnored { attempt: Attempt },
    MutationStarted { attempt: Attempt, op: QueueMutationOp },
    RestoreComposerDraft { text: String },
    UndoDeliveredNotice { prompt_id: String },
    UndoConfirmedRestored { prompt_id: String, text: String },
    MutationTimedOut { attempt: Attempt, op: QueueMutationOp },
    MutationError { message: String },
    SteerEvaluated { evaluation: SteerEvaluation },
}

#[derive(Debug, Clone)]
pub struct QueueMachine {
    pub items: Vec<QueuedPrompt>,
    pub state: QueueState,
    pub attempts: AttemptCounter,
    pub reverted: bool,
    pub paused: bool,
    pub missing_since_ms: HashMap<String, u64>,
    pub pending_edit_commit: Option<(String, String, u64)>,
}

impl Default for QueueMachine {
    fn default() -> Self {
        Self::new()
    }
}

impl QueueMachine {
    pub fn new() -> Self {
        Self {
            items: Vec::new(),
            state: QueueState::Idle,
            attempts: AttemptCounter::new(),
            reverted: false,
            paused: false,
            missing_since_ms: HashMap::new(),
            pending_edit_commit: None,
        }
    }

    pub fn evaluate_steer(
        &mut self,
        item_id: Option<&str>,
        active_turn_routine: bool,
        provider_supports_steer: bool,
        transport_ok: bool,
    ) -> SteerEvaluation {
        let idx = match item_id {
            Some(target) => self.items.iter().position(|it| it.id == target),
            None => (!self.items.is_empty()).then_some(0),
        };
        let Some(pos) = idx else {
            return SteerEvaluation {
                can_steer: false,
                steered: false,
                steer_refused: false,
                kept_queued: false,
                fallback_reason: None,
                badge_label: None,
                tooltip: None,
                item_id: None,
            };
        };

        let target_id = self.items[pos].id.clone();

        // CRITICAL E08 invariant: active routine runs MUST return `"routine-run"` with
        // badge `"Not steered"` / tooltip `"Routine run"`, strictly distinct from
        // `"provider-unsupported"` and `"steer-failed"`, while keeping item in FIFO queue!
        if active_turn_routine {
            return SteerEvaluation {
                can_steer: false,
                steered: false,
                steer_refused: true,
                kept_queued: true,
                fallback_reason: Some("routine-run".to_string()),
                badge_label: Some(ROUTINE_STEER_BADGE.to_string()),
                tooltip: Some(ROUTINE_STEER_TOOLTIP.to_string()),
                item_id: Some(target_id),
            };
        }

        if !provider_supports_steer {
            return SteerEvaluation {
                can_steer: false,
                steered: false,
                steer_refused: true,
                kept_queued: true,
                fallback_reason: Some("provider-unsupported".to_string()),
                badge_label: Some("Not steered".to_string()),
                tooltip: Some("Provider does not support mid-turn steering".to_string()),
                item_id: Some(target_id),
            };
        }

        if !transport_ok {
            return SteerEvaluation {
                can_steer: true,
                steered: false,
                steer_refused: true,
                kept_queued: true,
                fallback_reason: Some("steer-failed".to_string()),
                badge_label: Some("Steer failed".to_string()),
                tooltip: Some("Steering request failed; kept queued".to_string()),
                item_id: Some(target_id),
            };
        }

        // Promote item to front as `Delivery::Steer`
        let mut item = self.items.remove(pos);
        item.delivery = Delivery::Steer;
        self.items.insert(0, item);

        SteerEvaluation {
            can_steer: true,
            steered: true,
            steer_refused: false,
            kept_queued: false,
            fallback_reason: None,
            badge_label: None,
            tooltip: None,
            item_id: Some(target_id),
        }
    }

    pub fn enqueue(&mut self, prompt: QueuedPrompt, now_ms: u64) -> Vec<QueueEffect> {
        if self.reverted {
            return vec![QueueEffect::BlockedByRevert {
                action: "enqueue".into(),
            }];
        }
        match prompt.delivery {
            Delivery::Queue => self.items.push(prompt.clone()),
            Delivery::QueueFirst | Delivery::Steer => self.items.insert(0, prompt.clone()),
        }
        let attempt = self.attempts.next();
        let op = QueueMutationOp::Enqueue { prompt };
        self.enter_mutating(attempt, op.clone(), now_ms);
        vec![QueueEffect::MutationStarted { attempt, op }]
    }

    pub fn reorder(&mut self, ordered_ids: Vec<String>, now_ms: u64) -> Vec<QueueEffect> {
        if self.reverted {
            return vec![QueueEffect::BlockedByRevert {
                action: "reorder".into(),
            }];
        }
        if ordered_ids.len() > QUEUE_REORDER_LIMIT {
            return vec![QueueEffect::MutationError {
                message: format!("Reorder limit exceeded (max {QUEUE_REORDER_LIMIT})"),
            }];
        }
        let mut by_id: HashMap<String, QueuedPrompt> = self
            .items
            .drain(..)
            .map(|it| (it.id.clone(), it))
            .collect();
        let mut next_items = Vec::with_capacity(by_id.len());
        for id in &ordered_ids {
            if let Some(it) = by_id.remove(id) {
                next_items.push(it);
            }
        }
        for (_, it) in by_id {
            next_items.push(it);
        }
        self.items = next_items;
        let attempt = self.attempts.next();
        let op = QueueMutationOp::Reorder { ordered_ids };
        self.enter_mutating(attempt, op.clone(), now_ms);
        vec![QueueEffect::MutationStarted { attempt, op }]
    }

    pub fn promote(
        &mut self,
        prompt_id: String,
        delivery: Delivery,
        active_turn_routine: bool,
        now_ms: u64,
    ) -> Vec<QueueEffect> {
        if self.reverted {
            return vec![QueueEffect::BlockedByRevert {
                action: "promote".into(),
            }];
        }
        if delivery == Delivery::Steer && active_turn_routine {
            let eval = self.evaluate_steer(Some(&prompt_id), true, true, true);
            return vec![QueueEffect::SteerEvaluated { evaluation: eval }];
        }
        if let Some(pos) = self.items.iter().position(|it| it.id == prompt_id) {
            let mut item = self.items.remove(pos);
            item.delivery = delivery;
            match delivery {
                Delivery::Queue => self.items.push(item),
                Delivery::QueueFirst | Delivery::Steer => self.items.insert(0, item),
            }
        }
        let attempt = self.attempts.next();
        let op = QueueMutationOp::Promote {
            prompt_id,
            delivery,
        };
        self.enter_mutating(attempt, op.clone(), now_ms);
        vec![QueueEffect::MutationStarted { attempt, op }]
    }

    pub fn begin_edit(&mut self, prompt_id: String, draft_stash: String) -> Vec<QueueEffect> {
        if self.reverted {
            return vec![QueueEffect::BlockedByRevert {
                action: "begin_edit".into(),
            }];
        }
        let Some(existing_text) = self
            .items
            .iter()
            .find(|it| it.id == prompt_id)
            .map(|it| it.text.clone())
        else {
            return Vec::new();
        };
        self.state = match std::mem::replace(&mut self.state, QueueState::Idle) {
            QueueState::Mutating {
                attempt,
                op,
                started_at_ms,
                doubt_until_ms,
            }
            | QueueState::EditingWhileMutating {
                attempt,
                op,
                started_at_ms,
                doubt_until_ms,
                ..
            } => QueueState::EditingWhileMutating {
                prompt_id,
                draft_stash,
                edited_text: existing_text,
                attempt,
                op,
                started_at_ms,
                doubt_until_ms,
            },
            _ => QueueState::Editing {
                prompt_id,
                draft_stash,
                edited_text: existing_text,
            },
        };
        Vec::new()
    }

    pub fn commit_edit(&mut self, new_text: String, now_ms: u64) -> Vec<QueueEffect> {
        if self.reverted {
            return vec![QueueEffect::BlockedByRevert {
                action: "commit_edit".into(),
            }];
        }
        match std::mem::replace(&mut self.state, QueueState::Idle) {
            QueueState::Editing {
                prompt_id,
                draft_stash,
                ..
            } => {
                if let Some(it) = self.items.iter_mut().find(|it| it.id == prompt_id) {
                    it.text = new_text.clone();
                }
                let attempt = self.attempts.next();
                let op = QueueMutationOp::Edit {
                    prompt_id,
                    new_text,
                };
                self.state = QueueState::Mutating {
                    attempt,
                    op: op.clone(),
                    started_at_ms: now_ms,
                    doubt_until_ms: None,
                };
                vec![
                    QueueEffect::RestoreComposerDraft { text: draft_stash },
                    QueueEffect::MutationStarted { attempt, op },
                ]
            }
            QueueState::EditingWhileMutating {
                prompt_id,
                draft_stash,
                attempt,
                op,
                started_at_ms,
                doubt_until_ms,
                ..
            } => {
                if let Some(it) = self.items.iter_mut().find(|it| it.id == prompt_id) {
                    it.text = new_text.clone();
                }
                self.pending_edit_commit = Some((prompt_id, new_text, now_ms));
                self.state = QueueState::Mutating {
                    attempt,
                    op,
                    started_at_ms,
                    doubt_until_ms,
                };
                vec![QueueEffect::RestoreComposerDraft { text: draft_stash }]
            }
            other => {
                self.state = other;
                Vec::new()
            }
        }
    }

    pub fn undo(&mut self, prompt_id: String, now_ms: u64) -> Vec<QueueEffect> {
        if self.reverted {
            return vec![QueueEffect::BlockedByRevert {
                action: "undo".into(),
            }];
        }
        let original_text = self
            .items
            .iter()
            .find(|it| it.id == prompt_id)
            .map(|it| it.text.clone())
            .unwrap_or_default();
        let attempt = self.attempts.next();
        let op = QueueMutationOp::Undo {
            prompt_id,
            original_text,
        };
        self.enter_mutating(attempt, op.clone(), now_ms);
        vec![QueueEffect::MutationStarted { attempt, op }]
    }

    pub fn on_mutation_succeeded(&mut self, attempt: Attempt) -> Vec<QueueEffect> {
        let Some((cur_attempt, op)) = self.current_mutation() else {
            return vec![QueueEffect::StaleAttemptIgnored { attempt }];
        };
        if self.attempts.is_stale(attempt) || cur_attempt != attempt {
            return vec![QueueEffect::StaleAttemptIgnored { attempt }];
        }
        let mut effects = Vec::new();
        if let QueueMutationOp::Undo {
            prompt_id,
            original_text,
        } = op
        {
            self.items.retain(|it| it.id != prompt_id);
            effects.push(QueueEffect::UndoConfirmedRestored {
                prompt_id,
                text: original_text.clone(),
            });
            effects.push(QueueEffect::RestoreComposerDraft {
                text: original_text,
            });
        }
        self.clear_mutation_preserving_edit();
        self.flush_pending_edit(&mut effects);
        effects
    }

    pub fn on_mutation_failed(
        &mut self,
        attempt: Attempt,
        network_ambiguous: bool,
        reason: String,
        now_ms: u64,
    ) -> Vec<QueueEffect> {
        let Some((cur_attempt, op)) = self.current_mutation() else {
            return vec![QueueEffect::StaleAttemptIgnored { attempt }];
        };
        if self.attempts.is_stale(attempt) || cur_attempt != attempt {
            return vec![QueueEffect::StaleAttemptIgnored { attempt }];
        }
        if network_ambiguous && matches!(op, QueueMutationOp::Undo { .. }) {
            // Arm UNDO_DOUBT_SECS = 60 window; do NOT restore draft or emit error yet!
            let doubt_until = now_ms.saturating_add(UNDO_DOUBT_SECS * 1000);
            match &mut self.state {
                QueueState::Mutating { doubt_until_ms, .. }
                | QueueState::EditingWhileMutating { doubt_until_ms, .. } => {
                    *doubt_until_ms = Some(doubt_until);
                }
                _ => {}
            }
            return Vec::new();
        }

        let mut effects = vec![QueueEffect::MutationError { message: reason }];
        self.clear_mutation_preserving_edit();
        self.flush_pending_edit(&mut effects);
        effects
    }

    pub fn on_synced(
        &mut self,
        server_ids: &[String],
        delivered_ids: &[String],
        now_ms: u64,
    ) -> Vec<QueueEffect> {
        let server_set: HashSet<&str> = server_ids.iter().map(String::as_str).collect();
        let delivered_set: HashSet<&str> = delivered_ids.iter().map(String::as_str).collect();
        let mut effects = Vec::new();

        // Check doubtful undo resolution first
        let mut doubtful_undo_id: Option<String> = None;
        let mut protected_enqueue_id: Option<String> = None;
        match &self.state {
            QueueState::Mutating {
                op, doubt_until_ms, ..
            }
            | QueueState::EditingWhileMutating {
                op, doubt_until_ms, ..
            } => match op {
                QueueMutationOp::Undo {
                    prompt_id,
                    original_text,
                } if doubt_until_ms.is_some() => {
                    let pid = prompt_id.clone();
                    let orig = original_text.clone();
                    let until = doubt_until_ms.unwrap_or(0);
                    if delivered_set.contains(pid.as_str()) {
                        self.items.retain(|it| it.id != pid);
                        self.clear_mutation_preserving_edit();
                        effects.push(QueueEffect::UndoDeliveredNotice { prompt_id: pid });
                        self.flush_pending_edit(&mut effects);
                    } else if !server_set.contains(pid.as_str()) {
                        self.items.retain(|it| it.id != pid);
                        self.clear_mutation_preserving_edit();
                        effects.push(QueueEffect::UndoConfirmedRestored {
                            prompt_id: pid,
                            text: orig.clone(),
                        });
                        effects.push(QueueEffect::RestoreComposerDraft { text: orig });
                        self.flush_pending_edit(&mut effects);
                    } else if now_ms >= until {
                        self.clear_mutation_preserving_edit();
                        effects.push(QueueEffect::MutationError {
                            message: "undo doubt expired while prompt remained queued".into(),
                        });
                        self.flush_pending_edit(&mut effects);
                    } else {
                        doubtful_undo_id = Some(pid);
                    }
                }
                QueueMutationOp::Enqueue { prompt } => {
                    protected_enqueue_id = Some(prompt.id.clone());
                }
                _ => {}
            },
            _ => {}
        }

        // Remove delivered items immediately; apply GONE_SECS = 30 grace for absent items
        let mut keep = Vec::with_capacity(self.items.len());
        for item in self.items.drain(..) {
            if delivered_set.contains(item.id.as_str()) {
                self.missing_since_ms.remove(&item.id);
                continue;
            }
            if server_set.contains(item.id.as_str())
                || doubtful_undo_id.as_deref() == Some(item.id.as_str())
                || protected_enqueue_id.as_deref() == Some(item.id.as_str())
            {
                self.missing_since_ms.remove(&item.id);
                keep.push(item);
            } else {
                let since = *self
                    .missing_since_ms
                    .entry(item.id.clone())
                    .or_insert(now_ms);
                if now_ms.saturating_sub(since) >= GONE_SECS * 1000 {
                    self.missing_since_ms.remove(&item.id);
                } else {
                    keep.push(item);
                }
            }
        }
        self.items = keep;
        effects
    }

    pub fn on_tick(&mut self, now_ms: u64) -> Vec<QueueEffect> {
        let expired = match &self.state {
            QueueState::Mutating {
                attempt,
                op,
                started_at_ms,
                doubt_until_ms,
            }
            | QueueState::EditingWhileMutating {
                attempt,
                op,
                started_at_ms,
                doubt_until_ms,
                ..
            } => {
                let doubt_expired = doubt_until_ms.map(|u| now_ms >= u).unwrap_or(false);
                let mut_expired = now_ms.saturating_sub(*started_at_ms) >= MUTATION_TIMEOUT_SECS * 1000;
                if doubt_expired || mut_expired {
                    Some((*attempt, op.clone()))
                } else {
                    None
                }
            }
            _ => None,
        };

        let Some((attempt, op)) = expired else {
            return Vec::new();
        };
        self.attempts.invalidate();
        self.clear_mutation_preserving_edit();
        let mut effects = vec![QueueEffect::MutationTimedOut { attempt, op }];
        self.flush_pending_edit(&mut effects);
        effects
    }

    pub fn drain_next(&mut self) -> Option<QueuedPrompt> {
        if self.paused || self.reverted || self.items.is_empty() {
            return None;
        }
        Some(self.items.remove(0))
    }

    fn enter_mutating(&mut self, attempt: Attempt, op: QueueMutationOp, started_at_ms: u64) {
        self.state = match std::mem::replace(&mut self.state, QueueState::Idle) {
            QueueState::Editing {
                prompt_id,
                draft_stash,
                edited_text,
            }
            | QueueState::EditingWhileMutating {
                prompt_id,
                draft_stash,
                edited_text,
                ..
            } => QueueState::EditingWhileMutating {
                prompt_id,
                draft_stash,
                edited_text,
                attempt,
                op,
                started_at_ms,
                doubt_until_ms: None,
            },
            _ => QueueState::Mutating {
                attempt,
                op,
                started_at_ms,
                doubt_until_ms: None,
            },
        };
    }

    fn current_mutation(&self) -> Option<(Attempt, QueueMutationOp)> {
        match &self.state {
            QueueState::Mutating { attempt, op, .. }
            | QueueState::EditingWhileMutating { attempt, op, .. } => Some((*attempt, op.clone())),
            _ => None,
        }
    }

    fn clear_mutation_preserving_edit(&mut self) {
        self.state = match std::mem::replace(&mut self.state, QueueState::Idle) {
            QueueState::EditingWhileMutating {
                prompt_id,
                draft_stash,
                edited_text,
                ..
            } => QueueState::Editing {
                prompt_id,
                draft_stash,
                edited_text,
            },
            QueueState::Editing {
                prompt_id,
                draft_stash,
                edited_text,
            } => QueueState::Editing {
                prompt_id,
                draft_stash,
                edited_text,
            },
            _ => QueueState::Idle,
        };
    }

    fn flush_pending_edit(&mut self, effects: &mut Vec<QueueEffect>) {
        if self.reverted {
            self.pending_edit_commit = None;
            return;
        }
        if let Some((prompt_id, new_text, now_ms)) = self.pending_edit_commit.take() {
            if self.items.iter().any(|it| it.id == prompt_id) {
                let attempt = self.attempts.next();
                let op = QueueMutationOp::Edit {
                    prompt_id,
                    new_text,
                };
                self.enter_mutating(attempt, op.clone(), now_ms);
                effects.push(QueueEffect::MutationStarted { attempt, op });
            }
        }
    }
}

// ============================================================================
// 4. FollowMachine (`opencode_core` Scroll-Follow State Machine)
// ============================================================================

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum FollowState {
    Following,
    Detached { far: bool },
    Anchored { key: String, far: bool },
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum FollowEffect {
    None,
    ScrollToBottom,
    KeepAnchorOnScreen { key: String },
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum FollowEvent {
    UserScrolled {
        at_bottom: bool,
        screens_from_bottom: f32,
    },
    DisclosureToggled {
        key: String,
        at_bottom: bool,
        screens_from_bottom: f32,
    },
    ContentAppended {
        screens_from_bottom: f32,
    },
    ViewportResized {
        preserve_key: Option<String>,
    },
    JumpToLatest,
}

#[derive(Debug, Clone)]
pub struct FollowMachine {
    state: FollowState,
}

impl Default for FollowMachine {
    fn default() -> Self {
        Self::new()
    }
}

impl FollowMachine {
    pub fn new() -> Self {
        Self {
            state: FollowState::Following,
        }
    }

    pub fn is_far(screens_from_bottom: f32) -> bool {
        screens_from_bottom.is_finite() && screens_from_bottom > JUMP_TO_LATEST_THRESHOLD_SCREENS
    }

    pub fn state(&self) -> &FollowState {
        &self.state
    }

    pub fn is_following(&self) -> bool {
        matches!(self.state, FollowState::Following)
    }

    pub fn show_jump_to_latest(&self) -> bool {
        matches!(
            self.state,
            FollowState::Detached { far: true } | FollowState::Anchored { far: true, .. }
        )
    }

    pub fn step(&mut self, event: FollowEvent) -> FollowEffect {
        match event {
            FollowEvent::UserScrolled {
                at_bottom,
                screens_from_bottom,
            } => {
                if at_bottom {
                    self.state = FollowState::Following;
                } else {
                    self.state = FollowState::Detached {
                        far: Self::is_far(screens_from_bottom),
                    };
                }
                FollowEffect::None
            }
            FollowEvent::DisclosureToggled {
                key,
                at_bottom,
                screens_from_bottom,
            } => {
                if at_bottom {
                    self.state = FollowState::Following;
                    FollowEffect::ScrollToBottom
                } else {
                    self.state = FollowState::Anchored {
                        key: key.clone(),
                        far: Self::is_far(screens_from_bottom),
                    };
                    FollowEffect::KeepAnchorOnScreen { key }
                }
            }
            FollowEvent::ContentAppended {
                screens_from_bottom,
            } => match &mut self.state {
                FollowState::Following => FollowEffect::ScrollToBottom,
                FollowState::Detached { far } => {
                    *far = Self::is_far(screens_from_bottom);
                    FollowEffect::None
                }
                FollowState::Anchored { key, far } => {
                    *far = Self::is_far(screens_from_bottom);
                    FollowEffect::KeepAnchorOnScreen { key: key.clone() }
                }
            },
            FollowEvent::ViewportResized { preserve_key } => match std::mem::replace(
                &mut self.state,
                FollowState::Following,
            ) {
                FollowState::Following => {
                    self.state = FollowState::Following;
                    FollowEffect::ScrollToBottom
                }
                FollowState::Anchored { key, far } => {
                    let chosen = preserve_key.unwrap_or(key);
                    self.state = FollowState::Anchored {
                        key: chosen.clone(),
                        far,
                    };
                    FollowEffect::KeepAnchorOnScreen { key: chosen }
                }
                FollowState::Detached { far } => {
                    if let Some(key) = preserve_key {
                        self.state = FollowState::Anchored {
                            key: key.clone(),
                            far,
                        };
                        FollowEffect::KeepAnchorOnScreen { key }
                    } else {
                        self.state = FollowState::Detached { far };
                        FollowEffect::None
                    }
                }
            },
            FollowEvent::JumpToLatest => {
                self.state = FollowState::Following;
                FollowEffect::ScrollToBottom
            }
        }
    }
}

// ============================================================================
// 5. EMA LineReveal + UTF-8 & Markdown-Safe `snap_stream_slice`
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LineRevealConfig {
    pub refresh_hz: f64,
    pub end_drain_ms: f64,
    pub reduced_motion: bool,
}

impl Default for LineRevealConfig {
    fn default() -> Self {
        Self {
            refresh_hz: MIN_REFRESH_HZ,
            end_drain_ms: DEFAULT_END_DRAIN_MS,
            reduced_motion: false,
        }
    }
}

impl LineRevealConfig {
    pub fn clamped_refresh_hz(self) -> f64 {
        if self.refresh_hz.is_finite() {
            self.refresh_hz.clamp(MIN_REFRESH_HZ, MAX_REFRESH_HZ)
        } else {
            MIN_REFRESH_HZ
        }
    }

    pub fn clamped_end_drain_ms(self) -> f64 {
        if self.end_drain_ms.is_finite() && self.end_drain_ms >= 0.0 {
            self.end_drain_ms
        } else {
            DEFAULT_END_DRAIN_MS
        }
    }
}

#[derive(Debug, Clone)]
pub struct LineReveal {
    config: LineRevealConfig,
    active_message_id: Option<String>,
    seen_message_ids: HashSet<String>,
    full_text: String,
    revealed_bytes: f64,
    finished: bool,
    ema_batch_dt_ms: f64,
    drain_remaining_ms: f64,
}

impl Default for LineReveal {
    fn default() -> Self {
        Self::new(LineRevealConfig::default())
    }
}

impl LineReveal {
    pub fn new(config: LineRevealConfig) -> Self {
        Self {
            config,
            active_message_id: None,
            seen_message_ids: HashSet::new(),
            full_text: String::new(),
            revealed_bytes: 0.0,
            finished: false,
            ema_batch_dt_ms: 40.0,
            drain_remaining_ms: 0.0,
        }
    }

    pub fn set_config(&mut self, config: LineRevealConfig) {
        self.config = config;
        if self.config.reduced_motion {
            self.revealed_bytes = self.full_text.len() as f64;
            self.drain_remaining_ms = 0.0;
        }
    }

    pub fn start_message(&mut self, message_id: impl Into<String>, text: &str, already_complete: bool) {
        let id = message_id.into();
        let was_seen = self.seen_message_ids.contains(&id);
        self.active_message_id = Some(id.clone());
        self.full_text = text.to_string();
        self.finished = already_complete;
        if already_complete {
            self.seen_message_ids.insert(id);
        }
        if already_complete || was_seen || self.config.reduced_motion {
            self.revealed_bytes = self.full_text.len() as f64;
            self.drain_remaining_ms = 0.0;
        } else {
            self.revealed_bytes = 0.0;
            self.drain_remaining_ms = 0.0;
        }
    }

    pub fn push_delta(&mut self, delta: &str, observed_batch_dt_ms: Option<f64>) {
        self.full_text.push_str(delta);
        if let Some(raw_dt) = observed_batch_dt_ms {
            if raw_dt.is_finite() && raw_dt > 0.0 {
                let clamped = raw_dt.clamp(8.0, 500.0);
                self.ema_batch_dt_ms = 0.75 * self.ema_batch_dt_ms + 0.25 * clamped;
            }
        }
        if self.config.reduced_motion {
            self.revealed_bytes = self.full_text.len() as f64;
            self.drain_remaining_ms = 0.0;
        }
    }

    pub fn finish(&mut self) {
        self.finished = true;
        if let Some(ref id) = self.active_message_id {
            self.seen_message_ids.insert(id.clone());
        }
        if self.config.reduced_motion {
            self.revealed_bytes = self.full_text.len() as f64;
            self.drain_remaining_ms = 0.0;
        } else if (self.revealed_bytes as usize) < self.full_text.len() {
            self.drain_remaining_ms = self.config.clamped_end_drain_ms();
        } else {
            self.drain_remaining_ms = 0.0;
        }
    }

    pub fn tick(&mut self, dt_ms: f64) -> bool {
        let total = self.full_text.len() as f64;
        if self.config.reduced_motion {
            self.revealed_bytes = total;
            self.drain_remaining_ms = 0.0;
            return false;
        }
        let dt = if dt_ms.is_finite() && dt_ms > 0.0 {
            dt_ms
        } else {
            0.0
        };
        if !self.finished {
            let backlog = (total - self.revealed_bytes).max(0.0);
            if backlog <= 0.0 {
                return false;
            }
            let frame_ms = 1000.0 / self.config.clamped_refresh_hz();
            let horizon_ms = self.ema_batch_dt_ms.max(frame_ms);
            let bytes_per_ms = (backlog / horizon_ms).max(0.04);
            self.revealed_bytes = (self.revealed_bytes + bytes_per_ms * dt).min(total);
            self.revealed_bytes < total
        } else {
            let remaining_bytes = (total - self.revealed_bytes).max(0.0);
            if remaining_bytes <= 0.0 || self.drain_remaining_ms <= 1e-4 {
                self.revealed_bytes = total;
                self.drain_remaining_ms = 0.0;
                return false;
            }
            if dt >= self.drain_remaining_ms {
                self.revealed_bytes = total;
                self.drain_remaining_ms = 0.0;
                false
            } else {
                let frac = dt / self.drain_remaining_ms;
                self.revealed_bytes = (self.revealed_bytes + remaining_bytes * frac).min(total);
                self.drain_remaining_ms = (self.drain_remaining_ms - dt).max(0.0);
                if self.drain_remaining_ms <= 1e-4 {
                    self.revealed_bytes = total;
                    self.drain_remaining_ms = 0.0;
                    false
                } else {
                    self.revealed_bytes < total
                }
            }
        }
    }

    pub fn visible_text(&self) -> &str {
        if self.finished && self.drain_remaining_ms <= 1e-4 {
            return &self.full_text;
        }
        let target = (self.revealed_bytes.floor() as usize).min(self.full_text.len());
        let snapped = snap_stream_slice(&self.full_text, target);
        &self.full_text[..snapped]
    }

    pub fn ema_batch_dt_ms(&self) -> f64 {
        self.ema_batch_dt_ms
    }

    pub fn needs_animation_frame(&self) -> bool {
        if self.config.reduced_motion {
            return false;
        }
        (self.revealed_bytes as usize) < self.full_text.len()
    }
}

/// Floors `target_bytes` to a valid UTF-8 boundary and snaps back from incomplete Markdown
/// constructs (half fences, half links/images, unclosed inline backticks, unclosed `*` emphasis).
pub fn snap_stream_slice(text: &str, target_bytes: usize) -> usize {
    let mut end = floor_char_boundary(text, target_bytes.min(text.len()));
    if end == text.len() || end == 0 {
        return end;
    }
    for _ in 0..8 {
        let next = snap_once(text, end);
        let bounded = floor_char_boundary(text, next.min(end));
        if bounded == end {
            break;
        }
        end = bounded;
        if end == 0 {
            break;
        }
    }
    end
}

fn floor_char_boundary(s: &str, mut idx: usize) -> usize {
    if idx >= s.len() {
        return s.len();
    }
    while idx > 0 && !s.is_char_boundary(idx) {
        idx -= 1;
    }
    idx
}

fn is_fence_line(line: &str) -> bool {
    let trimmed = line.strip_prefix("   ")
        .or_else(|| line.strip_prefix("  "))
        .or_else(|| line.strip_prefix(' '))
        .unwrap_or(line);
    trimmed.starts_with("```")
}

fn is_partial_backtick_fence(line: &str) -> bool {
    let trimmed = line.strip_prefix("   ")
        .or_else(|| line.strip_prefix("  "))
        .or_else(|| line.strip_prefix(' '))
        .unwrap_or(line);
    trimmed == "`" || trimmed == "``"
}

fn snap_once(text: &str, end: usize) -> usize {
    let slice = &text[..end];
    let line_start = slice.rfind('\n').map(|p| p + 1).unwrap_or(0);
    let prior = &slice[..line_start];
    let current_line = &slice[line_start..];

    let prior_fence_count = prior.lines().filter(|l| is_fence_line(l)).count();
    let inside_fenced_code = prior_fence_count % 2 == 1;

    if inside_fenced_code {
        if is_partial_backtick_fence(current_line) {
            return line_start;
        }
        return end;
    }

    // Outside fenced code:
    // 1. Incomplete fence opener on current line (```... without trailing newline or 1-2 backticks)
    if is_fence_line(current_line) || is_partial_backtick_fence(current_line) {
        return line_start;
    }

    // 2. Unclosed inline backtick run on current line
    if let Some(open_pos) = find_unclosed_backtick_run(current_line) {
        return line_start + open_pos;
    }

    // 3. Partial Markdown link/image `[label](url` or `![alt](url` without closing `)`
    if let Some(link_start) = find_partial_markdown_link(current_line) {
        return line_start + link_start;
    }

    // 4. Trailing unclosed `*` / `**` / `***` emphasis delimiters (respecting `\` escapes)
    if let Some(emph_pos) = find_unclosed_asterisk_emphasis(current_line) {
        return line_start + emph_pos;
    }

    end
}

fn find_unclosed_backtick_run(line: &str) -> Option<usize> {
    let bytes = line.as_bytes();
    let mut i = 0usize;
    let mut open: Option<(usize, usize)> = None; // (start_pos, run_len)
    while i < bytes.len() {
        if bytes[i] == b'\\' && i + 1 < bytes.len() && open.is_none() {
            i += 2;
            continue;
        }
        if bytes[i] == b'`' {
            let start = i;
            while i < bytes.len() && bytes[i] == b'`' {
                i += 1;
            }
            let run = i - start;
            match open {
                None => open = Some((start, run)),
                Some((_, open_run)) if open_run == run => open = None,
                Some(_) => {}
            }
        } else {
            i += 1;
        }
    }
    open.map(|(pos, _)| pos)
}

fn find_partial_markdown_link(line: &str) -> Option<usize> {
    // Detect `[...](...` lacking closing `)` or trailing `[...` lacking `]`
    let bytes = line.as_bytes();
    let mut i = 0usize;
    while i < bytes.len() {
        if bytes[i] == b'\\' && i + 1 < bytes.len() {
            i += 2;
            continue;
        }
        let is_img = bytes[i] == b'!' && i + 1 < bytes.len() && bytes[i + 1] == b'[';
        let is_link = bytes[i] == b'[';
        if is_img || is_link {
            let start = i;
            let bracket_start = if is_img { i + 1 } else { i };
            let mut j = bracket_start + 1;
            let mut close_bracket = None;
            while j < bytes.len() {
                if bytes[j] == b'\\' && j + 1 < bytes.len() {
                    j += 2;
                    continue;
                }
                if bytes[j] == b']' {
                    close_bracket = Some(j);
                    break;
                }
                j += 1;
            }
            if let Some(cb) = close_bracket {
                if cb + 1 < bytes.len() && bytes[cb + 1] == b'(' {
                    let mut k = cb + 2;
                    let mut closed_paren = false;
                    while k < bytes.len() {
                        if bytes[k] == b'\\' && k + 1 < bytes.len() {
                            k += 2;
                            continue;
                        }
                        if bytes[k] == b')' {
                            closed_paren = true;
                            i = k + 1;
                            break;
                        }
                        k += 1;
                    }
                    if !closed_paren {
                        return Some(start);
                    }
                    continue;
                }
                i = cb + 1;
                continue;
            } else {
                // Incomplete `[label` at end of line if preceded by `![`
                if is_img {
                    return Some(start);
                }
            }
        }
        i += 1;
    }
    None
}

fn find_unclosed_asterisk_emphasis(line: &str) -> Option<usize> {
    let bytes = line.as_bytes();
    let mut stack: Vec<(usize, usize)> = Vec::new();
    let mut i = 0usize;
    while i < bytes.len() {
        if bytes[i] == b'\\' && i + 1 < bytes.len() {
            i += 2;
            continue;
        }
        if bytes[i] == b'*' {
            let start = i;
            while i < bytes.len() && bytes[i] == b'*' {
                i += 1;
            }
            let run = i - start;
            if run > 3 {
                continue;
            }
            // Ignore markdown bullet `* ` at start of line
            if start == 0 && run == 1 && i < bytes.len() && bytes[i] == b' ' {
                continue;
            }
            if let Some(pos) = stack.iter().rposition(|&(_, r)| r == run) {
                stack.truncate(pos);
            } else {
                stack.push((start, run));
            }
        } else {
            i += 1;
        }
    }
    stack.last().map(|&(pos, _)| pos)
}

// ============================================================================
// 6. TurnTpsCalculator (Excludes TTFT & Inter-Step Tool Waits)
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StepTiming {
    pub output_tokens: u64,
    pub first_token_ms: Option<u64>,
    pub streamed_ms: Option<u64>,
    pub finished: bool,
}

pub struct TurnTpsCalculator;

impl TurnTpsCalculator {
    pub fn compute(steps: &[StepTiming]) -> Option<f64> {
        if steps.is_empty() || steps.iter().any(|s| !s.finished) {
            return None;
        }
        let mut total_tokens: u64 = 0;
        let mut total_streamed_ms: u64 = 0;
        for step in steps {
            if let (Some(first), Some(end)) = (step.first_token_ms, step.streamed_ms) {
                if end > first {
                    total_streamed_ms = total_streamed_ms.saturating_add(end - first);
                    total_tokens = total_tokens.saturating_add(step.output_tokens);
                }
            }
        }
        if total_streamed_ms == 0 {
            return None;
        }
        Some((total_tokens as f64) * 1000.0 / (total_streamed_ms as f64))
    }
}

// ============================================================================
// 7. Lock-Free / Independent ResilienceState (Tier 0, Zero SQLite Contention)
// ============================================================================

pub struct ResilienceState {
    epoch: AtomicU64,
    scopes: Mutex<HashMap<String, ScopedAttemptEntry>>,
    queues: Mutex<HashMap<String, QueueMachine>>,
    follows: Mutex<HashMap<String, FollowMachine>>,
    reveals: Mutex<HashMap<String, LineReveal>>,
}

impl Default for ResilienceState {
    fn default() -> Self {
        Self::new()
    }
}

impl ResilienceState {
    pub fn new() -> Self {
        Self {
            epoch: AtomicU64::new(1),
            scopes: Mutex::new(HashMap::new()),
            queues: Mutex::new(HashMap::new()),
            follows: Mutex::new(HashMap::new()),
            reveals: Mutex::new(HashMap::new()),
        }
    }

    pub fn current_epoch(&self) -> u64 {
        self.epoch.load(Ordering::SeqCst)
    }

    pub fn next_attempt(&self, scope_key: &str) -> Result<(Attempt, u64), String> {
        let mut guard = self
            .scopes
            .lock()
            .map_err(|_| "Resilience scope mutex poisoned".to_string())?;
        let epoch = self.epoch.load(Ordering::SeqCst);
        let entry = guard
            .entry(scope_key.to_string())
            .or_insert_with(|| ScopedAttemptEntry {
                counter: AttemptCounter::new(),
                epoch,
            });
        entry.epoch = epoch;
        let attempt = entry.counter.next();
        Ok((attempt, epoch))
    }

    pub fn check_attempt(
        &self,
        scope_key: &str,
        attempt: Attempt,
        expected_epoch: Option<u64>,
    ) -> Result<(bool, Attempt, u64), String> {
        let guard = self
            .scopes
            .lock()
            .map_err(|_| "Resilience scope mutex poisoned".to_string())?;
        let current_epoch = self.epoch.load(Ordering::SeqCst);
        if let Some(ep) = expected_epoch {
            if ep != current_epoch {
                let cur_att = guard
                    .get(scope_key)
                    .map(|e| e.counter.current())
                    .unwrap_or(Attempt::ZERO);
                return Ok((false, cur_att, current_epoch));
            }
        }
        let Some(entry) = guard.get(scope_key) else {
            return Ok((false, Attempt::ZERO, current_epoch));
        };
        let valid = entry.epoch == current_epoch && entry.counter.is_current(attempt);
        Ok((valid, entry.counter.current(), current_epoch))
    }

    pub fn bump_epoch(&self, scope_key: Option<&str>) -> Result<u64, String> {
        let mut guard = self
            .scopes
            .lock()
            .map_err(|_| "Resilience scope mutex poisoned".to_string())?;
        let new_epoch = self.epoch.fetch_add(1, Ordering::SeqCst).saturating_add(1);
        if let Some(key) = scope_key.filter(|s| !s.trim().is_empty()) {
            if let Some(entry) = guard.get_mut(key) {
                entry.counter.invalidate();
                entry.epoch = new_epoch;
            }
        }
        // Invalidate ALL active scope counters so stale in-flight callbacks can never commit
        for entry in guard.values_mut() {
            entry.counter.invalidate();
            entry.epoch = new_epoch;
        }
        Ok(new_epoch)
    }

    /// Handles Tier-0 pure in-memory `resilience.*` RPCs (NEVER touches SQLite!).
    pub fn handle_tier0_rpc(&self, submethod: &str, params: &Value) -> Result<Value, String> {
        match submethod {
            "sanitizeError" => {
                let message = params
                    .get("message")
                    .or_else(|| params.get("error"))
                    .or_else(|| params.get("input"))
                    .and_then(Value::as_str)
                    .unwrap_or("");
                let max_chars = params
                    .get("maxChars")
                    .or_else(|| params.get("max_chars"))
                    .and_then(Value::as_u64)
                    .map(|n| n as usize)
                    .unwrap_or(DEFAULT_MAX_ERROR_CHARS);
                let res = sanitize_error(message, max_chars);
                Ok(json!({
                    "sanitized": res.sanitized,
                    "truncated": res.truncated,
                    "redactionCount": res.redaction_count,
                    "maxChars": res.max_chars,
                }))
            }

            "nextAttempt" => {
                let scope_key = req_scope_key(params)?;
                let (attempt, epoch) = self.next_attempt(scope_key)?;
                Ok(json!({
                    "scopeKey": scope_key,
                    "attemptId": attempt.raw(),
                    "epoch": epoch,
                }))
            }

            "checkAttempt" => {
                let scope_key = req_scope_key(params)?;
                let attempt_id = params
                    .get("attemptId")
                    .or_else(|| params.get("attempt_id"))
                    .or_else(|| params.get("attempt"))
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                let expected_epoch = params
                    .get("epoch")
                    .or_else(|| params.get("sessionEpoch"))
                    .and_then(Value::as_u64);
                let (valid, current_attempt, epoch) =
                    self.check_attempt(scope_key, Attempt(attempt_id), expected_epoch)?;
                Ok(json!({
                    "scopeKey": scope_key,
                    "valid": valid,
                    "attemptId": attempt_id,
                    "currentAttemptId": current_attempt.raw(),
                    "epoch": epoch,
                    "currentEpoch": epoch,
                }))
            }

            "bumpEpoch" => {
                let scope_key = params
                    .get("scopeKey")
                    .or_else(|| params.get("scope_key"))
                    .and_then(Value::as_str);
                let epoch = self.bump_epoch(scope_key)?;
                Ok(json!({
                    "epoch": epoch,
                    "currentEpoch": epoch,
                }))
            }

            "queueStep" => self.handle_queue_step(params),
            "queueEnqueue" => self.handle_queue_alias("enqueue", params),
            "queueSteer" => self.handle_queue_alias("steer", params),
            "queueState" => self.handle_queue_alias("state", params),
            "queueDrainNext" => self.handle_queue_alias("drain_next", params),
            "queueSetPaused" => self.handle_queue_alias("set_paused", params),
            "queueReorder" => self.handle_queue_alias("reorder", params),

            "followStep" | "followUpdate" => self.handle_follow_step(params),

            "lineReveal" | "lineRevealStep" => self.handle_line_reveal(params),

            "computeTps" | "turnTpsUpdate" => {
                let steps_val = params
                    .get("steps")
                    .and_then(Value::as_array)
                    .cloned()
                    .unwrap_or_default();
                let mut steps = Vec::with_capacity(steps_val.len());
                for item in &steps_val {
                    let output_tokens = item
                        .get("outputTokens")
                        .or_else(|| item.get("output_tokens"))
                        .and_then(Value::as_u64)
                        .unwrap_or(0);
                    let first_token_ms = item
                        .get("firstTokenMs")
                        .or_else(|| item.get("first_token_ms"))
                        .and_then(Value::as_u64);
                    let streamed_ms = item
                        .get("streamedMs")
                        .or_else(|| item.get("streamed_ms"))
                        .and_then(Value::as_u64);
                    let finished = item
                        .get("finished")
                        .and_then(Value::as_bool)
                        .unwrap_or(false);
                    steps.push(StepTiming {
                        output_tokens,
                        first_token_ms,
                        streamed_ms,
                        finished,
                    });
                }
                let tps = TurnTpsCalculator::compute(&steps);
                Ok(json!({
                    "tps": tps,
                    "stepCount": steps.len(),
                    "allFinished": !steps.is_empty() && steps.iter().all(|s| s.finished),
                }))
            }

            other => Err(format!("Unsupported resilience Tier-0 method: {other}")),
        }
    }

    fn handle_queue_alias(&self, op: &str, params: &Value) -> Result<Value, String> {
        let mut synthetic = params.clone();
        if let Some(obj) = synthetic.as_object_mut() {
            obj.entry("event".to_string())
                .or_insert_with(|| Value::String(op.to_string()));
        }
        self.handle_queue_step(&synthetic)
    }

    fn handle_queue_step(&self, params: &Value) -> Result<Value, String> {
        let scope_key = params
            .get("scopeKey")
            .or_else(|| params.get("scope_key"))
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .unwrap_or("default");
        let now_ms = params
            .get("nowMs")
            .or_else(|| params.get("now_ms"))
            .and_then(Value::as_u64)
            .unwrap_or_else(|| chrono::Utc::now().timestamp_millis().max(0) as u64);
        let active_turn_routine = params
            .get("activeTurnRoutine")
            .or_else(|| params.get("active_turn_routine"))
            .and_then(Value::as_bool)
            .unwrap_or(false);

        let ev_obj = params.get("event").filter(|v| v.is_object());
        let event_name = params
            .get("event")
            .and_then(Value::as_str)
            .or_else(|| {
                ev_obj.and_then(|o| {
                    o.get("kind")
                        .or_else(|| o.get("type"))
                        .or_else(|| o.get("op"))
                        .and_then(Value::as_str)
                })
            })
            .or_else(|| params.get("op").and_then(Value::as_str))
            .unwrap_or("state");
        let src = ev_obj.unwrap_or(params);

        let mut guard = self
            .queues
            .lock()
            .map_err(|_| "Resilience queue mutex poisoned".to_string())?;
        let machine = guard.entry(scope_key.to_string()).or_default();

        let mut steer_eval: Option<SteerEvaluation> = None;
        let mut drained: Option<QueuedPrompt> = None;
        let effects = match event_name {
            "state" => Vec::new(),
            "enqueue" => {
                let id = src
                    .get("id")
                    .or_else(|| src.get("promptId"))
                    .or_else(|| src.get("prompt_id"))
                    .and_then(Value::as_str)
                    .filter(|s| !s.trim().is_empty())
                    .map(ToString::to_string)
                    .unwrap_or_else(|| format!("q_{}", uuid::Uuid::new_v4().simple()));
                let text = src
                    .get("text")
                    .and_then(Value::as_str)
                    .ok_or_else(|| "queue enqueue requires 'text'".to_string())?
                    .to_string();
                let delivery = match src
                    .get("delivery")
                    .and_then(Value::as_str)
                    .unwrap_or("queue")
                {
                    "queue_first" | "queueFirst" => Delivery::QueueFirst,
                    "steer" => Delivery::Steer,
                    _ => Delivery::Queue,
                };
                let prompt = QueuedPrompt {
                    id,
                    text,
                    delivery,
                    agent: src.get("agent").and_then(Value::as_str).map(ToString::to_string),
                    model: src.get("model").and_then(Value::as_str).map(ToString::to_string),
                    enqueued_at_ms: now_ms,
                };
                machine.enqueue(prompt, now_ms)
            }
            "steer" => {
                let item_id = src
                    .get("itemId")
                    .or_else(|| src.get("item_id"))
                    .or_else(|| src.get("promptId"))
                    .or_else(|| src.get("prompt_id"))
                    .or_else(|| src.get("id"))
                    .or_else(|| params.get("itemId"))
                    .or_else(|| params.get("item_id"))
                    .or_else(|| params.get("promptId"))
                    .or_else(|| params.get("prompt_id"))
                    .and_then(Value::as_str);
                let provider_supports = src
                    .get("providerSupportsSteer")
                    .or_else(|| src.get("provider_supports_steer"))
                    .or_else(|| params.get("providerSupportsSteer"))
                    .or_else(|| params.get("provider_supports_steer"))
                    .and_then(Value::as_bool)
                    .unwrap_or(true);
                let transport_ok = src
                    .get("transportOk")
                    .or_else(|| src.get("transport_ok"))
                    .or_else(|| params.get("transportOk"))
                    .or_else(|| params.get("transport_ok"))
                    .and_then(Value::as_bool)
                    .unwrap_or(true);
                let routine = src
                    .get("activeTurnRoutine")
                    .or_else(|| src.get("active_turn_routine"))
                    .and_then(Value::as_bool)
                    .unwrap_or(active_turn_routine);
                let eval = machine.evaluate_steer(item_id, routine, provider_supports, transport_ok);
                steer_eval = Some(eval.clone());
                vec![QueueEffect::SteerEvaluated { evaluation: eval }]
            }
            "promote" => {
                let pid = src
                    .get("promptId")
                    .or_else(|| src.get("prompt_id"))
                    .or_else(|| src.get("id"))
                    .and_then(Value::as_str)
                    .ok_or_else(|| "queue promote requires 'promptId'".to_string())?
                    .to_string();
                let delivery = match src
                    .get("delivery")
                    .and_then(Value::as_str)
                    .unwrap_or("steer")
                {
                    "queue" => Delivery::Queue,
                    "queue_first" | "queueFirst" => Delivery::QueueFirst,
                    _ => Delivery::Steer,
                };
                let routine = src
                    .get("activeTurnRoutine")
                    .or_else(|| src.get("active_turn_routine"))
                    .and_then(Value::as_bool)
                    .unwrap_or(active_turn_routine);
                let effs = machine.promote(pid, delivery, routine, now_ms);
                for ef in &effs {
                    if let QueueEffect::SteerEvaluated { evaluation } = ef {
                        steer_eval = Some(evaluation.clone());
                    }
                }
                effs
            }
            "reorder" => {
                let ids: Vec<String> = src
                    .get("orderedIds")
                    .or_else(|| src.get("ordered_ids"))
                    .and_then(Value::as_array)
                    .map(|arr| {
                        arr.iter()
                            .filter_map(Value::as_str)
                            .map(ToString::to_string)
                            .collect()
                    })
                    .unwrap_or_default();
                machine.reorder(ids, now_ms)
            }
            "begin_edit" | "beginEdit" => {
                let pid = src
                    .get("promptId")
                    .or_else(|| src.get("prompt_id"))
                    .and_then(Value::as_str)
                    .ok_or_else(|| "queue beginEdit requires 'promptId'".to_string())?
                    .to_string();
                let draft_stash = src
                    .get("draftStash")
                    .or_else(|| src.get("draft_stash"))
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string();
                machine.begin_edit(pid, draft_stash)
            }
            "commit_edit" | "commitEdit" => {
                let new_text = src
                    .get("newText")
                    .or_else(|| src.get("new_text"))
                    .or_else(|| src.get("text"))
                    .and_then(Value::as_str)
                    .unwrap_or("")
                    .to_string();
                machine.commit_edit(new_text, now_ms)
            }
            "undo" => {
                let pid = src
                    .get("promptId")
                    .or_else(|| src.get("prompt_id"))
                    .and_then(Value::as_str)
                    .ok_or_else(|| "queue undo requires 'promptId'".to_string())?
                    .to_string();
                machine.undo(pid, now_ms)
            }
            "mutation_succeeded" | "mutationSucceeded" => {
                let att = src
                    .get("attempt")
                    .or_else(|| src.get("attemptId"))
                    .or_else(|| src.get("attempt_id"))
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                machine.on_mutation_succeeded(Attempt(att))
            }
            "mutation_failed" | "mutationFailed" => {
                let att = src
                    .get("attempt")
                    .or_else(|| src.get("attemptId"))
                    .or_else(|| src.get("attempt_id"))
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                let ambig = src
                    .get("networkAmbiguous")
                    .or_else(|| src.get("network_ambiguous"))
                    .and_then(Value::as_bool)
                    .unwrap_or(false);
                let reason = src
                    .get("reason")
                    .or_else(|| src.get("error"))
                    .and_then(Value::as_str)
                    .unwrap_or("mutation failed")
                    .to_string();
                machine.on_mutation_failed(Attempt(att), ambig, reason, now_ms)
            }
            "synced" => {
                let server_ids: Vec<String> = src
                    .get("serverIds")
                    .or_else(|| src.get("server_ids"))
                    .and_then(Value::as_array)
                    .map(|a| a.iter().filter_map(Value::as_str).map(ToString::to_string).collect())
                    .unwrap_or_default();
                let delivered_ids: Vec<String> = src
                    .get("deliveredIds")
                    .or_else(|| src.get("delivered_ids"))
                    .and_then(Value::as_array)
                    .map(|a| a.iter().filter_map(Value::as_str).map(ToString::to_string).collect())
                    .unwrap_or_default();
                machine.on_synced(&server_ids, &delivered_ids, now_ms)
            }
            "tick" => machine.on_tick(now_ms),
            "set_reverted" | "setReverted" => {
                machine.reverted = src.get("reverted").and_then(Value::as_bool).unwrap_or(false);
                Vec::new()
            }
            "set_paused" | "setPaused" => {
                machine.paused = src.get("paused").and_then(Value::as_bool).unwrap_or(false);
                Vec::new()
            }
            "drain_next" | "drainNext" => {
                drained = machine.drain_next();
                Vec::new()
            }
            other => return Err(format!("Unsupported queueStep event: {other}")),
        };

        Ok(json!({
            "scopeKey": scope_key,
            "state": machine.state,
            "items": machine.items,
            "reverted": machine.reverted,
            "paused": machine.paused,
            "effects": effects,
            "steerEvaluation": steer_eval,
            "drained": drained,
        }))
    }

    fn handle_follow_step(&self, params: &Value) -> Result<Value, String> {
        let scope_key = params
            .get("scopeKey")
            .or_else(|| params.get("scope_key"))
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .unwrap_or("default");
        let ev_obj = params.get("event").filter(|v| v.is_object());
        let event_name = params
            .get("event")
            .and_then(Value::as_str)
            .or_else(|| {
                ev_obj.and_then(|o| {
                    o.get("kind")
                        .or_else(|| o.get("type"))
                        .and_then(Value::as_str)
                })
            })
            .or_else(|| params.get("op").and_then(Value::as_str))
            .unwrap_or("state");
        let src = ev_obj.unwrap_or(params);

        let mut guard = self
            .follows
            .lock()
            .map_err(|_| "Resilience follow mutex poisoned".to_string())?;
        let machine = guard.entry(scope_key.to_string()).or_default();

        let screens = src
            .get("screensFromBottom")
            .or_else(|| src.get("screens_from_bottom"))
            .and_then(Value::as_f64)
            .unwrap_or(0.0) as f32;
        let at_bottom = src
            .get("atBottom")
            .or_else(|| src.get("at_bottom"))
            .and_then(Value::as_bool)
            .unwrap_or(false);

        let effect = match event_name {
            "state" => FollowEffect::None,
            "user_scrolled" | "userScrolled" => machine.step(FollowEvent::UserScrolled {
                at_bottom,
                screens_from_bottom: screens,
            }),
            "disclosure_toggled" | "disclosureToggled" => {
                let key = src
                    .get("key")
                    .and_then(Value::as_str)
                    .unwrap_or("disclosure")
                    .to_string();
                machine.step(FollowEvent::DisclosureToggled {
                    key,
                    at_bottom,
                    screens_from_bottom: screens,
                })
            }
            "content_appended" | "contentAppended" => machine.step(FollowEvent::ContentAppended {
                screens_from_bottom: screens,
            }),
            "viewport_resized" | "viewportResized" => {
                let preserve_key = src
                    .get("preserveKey")
                    .or_else(|| src.get("preserve_key"))
                    .and_then(Value::as_str)
                    .map(ToString::to_string);
                machine.step(FollowEvent::ViewportResized { preserve_key })
            }
            "jump_to_latest" | "jumpToLatest" => machine.step(FollowEvent::JumpToLatest),
            other => return Err(format!("Unsupported followStep event: {other}")),
        };

        Ok(json!({
            "scopeKey": scope_key,
            "state": machine.state(),
            "effect": effect,
            "isFollowing": machine.is_following(),
            "showJumpToLatest": machine.show_jump_to_latest(),
        }))
    }

    fn handle_line_reveal(&self, params: &Value) -> Result<Value, String> {
        let op = params
            .get("op")
            .or_else(|| params.get("action"))
            .and_then(Value::as_str)
            .unwrap_or("state");

        if op == "snap" {
            let text = params.get("text").and_then(Value::as_str).unwrap_or("");
            let target_bytes = params
                .get("targetBytes")
                .or_else(|| params.get("target_bytes"))
                .and_then(Value::as_u64)
                .map(|n| n as usize)
                .unwrap_or(text.len());
            let snapped = snap_stream_slice(text, target_bytes);
            return Ok(json!({
                "visibleText": &text[..snapped],
                "snappedBytes": snapped,
                "totalBytes": text.len(),
                "needsAnimationFrame": snapped < text.len(),
            }));
        }

        let scope_key = params
            .get("scopeKey")
            .or_else(|| params.get("scope_key"))
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .unwrap_or("default");

        let mut guard = self
            .reveals
            .lock()
            .map_err(|_| "Resilience lineReveal mutex poisoned".to_string())?;
        let reveal = guard.entry(scope_key.to_string()).or_default();

        if params.get("refreshHz").is_some()
            || params.get("refresh_hz").is_some()
            || params.get("endDrainMs").is_some()
            || params.get("end_drain_ms").is_some()
            || params.get("reducedMotion").is_some()
            || params.get("reduced_motion").is_some()
        {
            let cfg = LineRevealConfig {
                refresh_hz: params
                    .get("refreshHz")
                    .or_else(|| params.get("refresh_hz"))
                    .and_then(Value::as_f64)
                    .unwrap_or(reveal.config.refresh_hz),
                end_drain_ms: params
                    .get("endDrainMs")
                    .or_else(|| params.get("end_drain_ms"))
                    .and_then(Value::as_f64)
                    .unwrap_or(reveal.config.end_drain_ms),
                reduced_motion: params
                    .get("reducedMotion")
                    .or_else(|| params.get("reduced_motion"))
                    .and_then(Value::as_bool)
                    .unwrap_or(reveal.config.reduced_motion),
            };
            reveal.set_config(cfg);
        }

        match op {
            "start" => {
                let message_id = params
                    .get("messageId")
                    .or_else(|| params.get("message_id"))
                    .and_then(Value::as_str)
                    .unwrap_or("msg_default");
                let text = params.get("text").and_then(Value::as_str).unwrap_or("");
                let already_complete = params
                    .get("alreadyComplete")
                    .or_else(|| params.get("already_complete"))
                    .and_then(Value::as_bool)
                    .unwrap_or(false);
                reveal.start_message(message_id, text, already_complete);
            }
            "delta" => {
                let delta = params
                    .get("delta")
                    .or_else(|| params.get("text"))
                    .and_then(Value::as_str)
                    .unwrap_or("");
                let batch_dt = params
                    .get("observedBatchDtMs")
                    .or_else(|| params.get("observed_batch_dt_ms"))
                    .and_then(Value::as_f64);
                reveal.push_delta(delta, batch_dt);
            }
            "tick" => {
                let dt_ms = params
                    .get("dtMs")
                    .or_else(|| params.get("dt_ms"))
                    .and_then(Value::as_f64)
                    .unwrap_or(16.67);
                let _ = reveal.tick(dt_ms);
            }
            "finish" => {
                reveal.finish();
            }
            "state" => {}
            other => return Err(format!("Unsupported lineReveal op: {other}")),
        }

        let visible = reveal.visible_text().to_string();
        Ok(json!({
            "scopeKey": scope_key,
            "visibleText": visible,
            "revealedBytes": visible.len(),
            "totalBytes": reveal.full_text.len(),
            "needsAnimationFrame": reveal.needs_animation_frame(),
            "emaBatchDtMs": reveal.ema_batch_dt_ms(),
        }))
    }
}

fn req_scope_key(params: &Value) -> Result<&str, String> {
    params
        .get("scopeKey")
        .or_else(|| params.get("scope_key"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "resilience attempt RPC requires non-empty 'scopeKey'".to_string())
}

// ============================================================================
// 8. Account-Scoped Crash-Safe SQLite DraftJournal (Tier 2 SQLite WAL)
// ============================================================================

pub fn init_schema(conn: &Connection) -> Result<(), String> {
    crate::ensure_schema_bit(conn, crate::SCHEMA_BIT_RESILIENCE, init_schema_inner)
}

fn init_schema_inner(conn: &Connection) -> Result<(), String> {
    conn.execute_batch(
        "CREATE TABLE IF NOT EXISTS draft_journal (
            account_id TEXT NOT NULL,
            chat_id TEXT NOT NULL,
            text TEXT NOT NULL,
            reply_to_id TEXT,
            attachments_json TEXT,
            draft_rev INTEGER NOT NULL DEFAULT 1,
            deleted INTEGER NOT NULL DEFAULT 0,
            updated_at_ms INTEGER NOT NULL,
            PRIMARY KEY (account_id, chat_id)
        );
        CREATE INDEX IF NOT EXISTS idx_draft_journal_account
            ON draft_journal(account_id, updated_at_ms DESC);",
    )
    .map_err(|e| format!("Failed to initialize draft_journal schema: {e}"))?;

    // Additive column safety if an older schema existed without `deleted`
    let _ = conn.execute(
        "ALTER TABLE draft_journal ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0",
        [],
    );
    Ok(())
}

pub fn handle_draft_rpc(conn: &Connection, submethod: &str, params: &Value) -> Result<Value, String> {
    init_schema(conn)?;
    match submethod {
        "draftSave" => {
            let account_id = req_account_id(params)?;
            let chat_id = req_chat_id(params)?;
            let text = params
                .get("text")
                .and_then(Value::as_str)
                .unwrap_or("");
            let reply_to_id = params
                .get("replyToId")
                .or_else(|| params.get("reply_to_id"))
                .and_then(|v| {
                    v.as_str()
                        .map(ToString::to_string)
                        .or_else(|| v.as_i64().map(|n| n.to_string()))
                })
                .filter(|s| !s.trim().is_empty());
            let attachments_json = params
                .get("attachmentsJson")
                .or_else(|| params.get("attachments_json"))
                .and_then(|v| {
                    if v.is_null() {
                        None
                    } else if let Some(s) = v.as_str() {
                        Some(s.to_string())
                    } else {
                        Some(v.to_string())
                    }
                });
            let now = chrono::Utc::now().timestamp_millis();

            let next_rev: i64 = conn
                .query_row(
                    "SELECT draft_rev FROM draft_journal WHERE account_id = ?1 AND chat_id = ?2",
                    params![account_id, chat_id],
                    |r| r.get::<_, i64>(0),
                )
                .optional()
                .map_err(|e| e.to_string())?
                .map(|r| r.saturating_add(1))
                .unwrap_or(1);

            conn.execute(
                "INSERT INTO draft_journal
                    (account_id, chat_id, text, reply_to_id, attachments_json, draft_rev, deleted, updated_at_ms)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, 0, ?7)
                 ON CONFLICT(account_id, chat_id) DO UPDATE SET
                    text = excluded.text,
                    reply_to_id = excluded.reply_to_id,
                    attachments_json = excluded.attachments_json,
                    draft_rev = excluded.draft_rev,
                    deleted = 0,
                    updated_at_ms = excluded.updated_at_ms",
                params![
                    account_id,
                    chat_id,
                    text,
                    reply_to_id,
                    attachments_json,
                    next_rev,
                    now
                ],
            )
            .map_err(|e| e.to_string())?;

            Ok(json!({
                "saved": true,
                "accountId": account_id,
                "chatId": chat_id,
                "draftRev": next_rev,
                "revision": next_rev,
                "updatedAtMs": now,
            }))
        }

        "draftLoad" => {
            let account_id = req_account_id(params)?;
            let chat_id = req_chat_id(params)?;
            let row: Option<(String, Option<String>, Option<String>, i64, i64, i64)> = conn
                .query_row(
                    "SELECT text, reply_to_id, attachments_json, draft_rev, deleted, updated_at_ms
                     FROM draft_journal
                     WHERE account_id = ?1 AND chat_id = ?2",
                    params![account_id, chat_id],
                    |r| {
                        Ok((
                            r.get(0)?,
                            r.get(1)?,
                            r.get(2)?,
                            r.get(3)?,
                            r.get(4)?,
                            r.get(5)?,
                        ))
                    },
                )
                .optional()
                .map_err(|e| e.to_string())?;

            match row {
                Some((text, reply_to_id, attachments_json, draft_rev, deleted, updated_at_ms))
                    if deleted == 0 =>
                {
                    let draft_obj = json!({
                        "accountId": account_id,
                        "chatId": chat_id,
                        "text": text,
                        "replyToId": reply_to_id,
                        "attachmentsJson": attachments_json,
                        "draftRev": draft_rev,
                        "revision": draft_rev,
                        "updatedAtMs": updated_at_ms,
                    });
                    Ok(json!({
                        "found": true,
                        "accountId": account_id,
                        "chatId": chat_id,
                        "text": draft_obj["text"],
                        "replyToId": draft_obj["replyToId"],
                        "attachmentsJson": draft_obj["attachmentsJson"],
                        "draftRev": draft_rev,
                        "revision": draft_rev,
                        "updatedAtMs": updated_at_ms,
                        "draft": draft_obj,
                    }))
                }
                _ => Ok(json!({
                    "found": false,
                    "accountId": account_id,
                    "chatId": chat_id,
                    "draft": Value::Null,
                })),
            }
        }

        "draftDelete" => {
            let account_id = req_account_id(params)?;
            let chat_id = req_chat_id(params)?;
            let now = chrono::Utc::now().timestamp_millis();

            let existing: Option<(i64, i64)> = conn
                .query_row(
                    "SELECT draft_rev, deleted FROM draft_journal WHERE account_id = ?1 AND chat_id = ?2",
                    params![account_id, chat_id],
                    |r| Ok((r.get(0)?, r.get(1)?)),
                )
                .optional()
                .map_err(|e| e.to_string())?;

            let (deleted, next_rev) = match existing {
                Some((rev, was_deleted)) => {
                    let nr = rev.saturating_add(1);
                    conn.execute(
                        "UPDATE draft_journal
                         SET text = '', reply_to_id = NULL, attachments_json = NULL,
                             draft_rev = ?1, deleted = 1, updated_at_ms = ?2
                         WHERE account_id = ?3 AND chat_id = ?4",
                        params![nr, now, account_id, chat_id],
                    )
                    .map_err(|e| e.to_string())?;
                    (was_deleted == 0, nr)
                }
                None => (false, 0),
            };

            Ok(json!({
                "deleted": deleted,
                "accountId": account_id,
                "chatId": chat_id,
                "draftRev": next_rev,
            }))
        }

        "draftClearAccount" => {
            let account_id = req_account_id(params)?;
            let deleted_count = conn
                .execute(
                    "DELETE FROM draft_journal WHERE account_id = ?1",
                    params![account_id],
                )
                .map_err(|e| e.to_string())?;
            Ok(json!({
                "accountId": account_id,
                "cleared": true,
                "deletedCount": deleted_count,
            }))
        }

        other => Err(format!("Unsupported resilience draft method: {other}")),
    }
}

fn req_account_id(params: &Value) -> Result<&str, String> {
    params
        .get("accountId")
        .or_else(|| params.get("account_id"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "DraftJournal RPC requires non-empty 'accountId'".to_string())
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
        .ok_or_else(|| "DraftJournal RPC requires non-empty 'chatId'".to_string())
}
