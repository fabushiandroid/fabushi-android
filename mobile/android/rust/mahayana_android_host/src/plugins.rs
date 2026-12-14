//! Desktop-aligned Plugin System (`plugins.*`), MiniApps (`miniapps.*`),
//! Swipe Feed & Code Scenes (`scenes.*`), AI Moderation (`moderation.*`), and
//! legacy `platform.request` compatibility adapter.
//!
//! Directly reuses Desktop v2.64.0's canonical `fabushi_harness::apps` (`FabushiAppInstaller`,
//! `FabushiHostedAppInstaller`, `HostBridgeDispatcher`, `FabushiEntitlementStore`,
//! `archive_normalize`), `fabushi_harness::scenes::LocalSceneRuntimeServer` (loopback
//! multi-file `.fapp` + 32-file offline Three.js r180 + WebGL2 Governor + `hydrate_remote_fapp`
//! + `SceneDiskCache` + L2 `.fprep` cache + Auto-Tour takeover bridge),
//! `fabushi_harness::miniapp::FABUSHI_WEBMCP_BRIDGE_JS`, and `fabushi_miniapp`
//! (official signed `com.fabushi.global-dharma` v1.6.7 flagship builder).

use base64::Engine as _;
use base64::engine::general_purpose::STANDARD as B64;
use chrono::Utc;
use fabushi_harness::apps::hosted_installer::HostedInstalledAppRecord;
use fabushi_harness::apps::installer::{
    InstallOptions, InstalledAppRecord, InstalledAppStatus, InstallerError,
};
use fabushi_harness::apps::manifest::{
    AppPlatform, FABUSHI_HOST_API_VERSION, HostedWebBridgeMode,
};
use fabushi_harness::apps::runtime::{HostBridgeDispatcher, HostBridgeRequest, HostBridgeResponse};
use fabushi_harness::apps::wasm_headless::{HeadlessWasmOp, HeadlessWasmToolRequest};
use fabushi_harness::miniapp::FABUSHI_WEBMCP_BRIDGE_JS;
use fabushi_harness::scenes::{
    DEFAULT_SCENE_DISK_CACHE_MAX_BYTES, DEFAULT_SCENE_DISK_CACHE_MAX_ENTRIES,
    DynamicSceneRegistration, FappRpcHandler, LocalSceneRuntimeServer, RamFetchedFappArchive,
    RamStreamedAsset, RemoteFappArchiveFetcher, RemoteFappMountRequest, RemoteStreamAssetFetcher,
    SceneBridgeEvent, SceneBridgeEventKind, SceneDiskCache, SceneDprMode, SceneInteractionMode,
    SceneRuntimeUrlOptions,
};
use fabushi_miniapp::flagship_fapp::{
    FLAGSHIP_APP_ID, FLAGSHIP_APP_VERSION, build_flagship_fapp_bytes,
    flagship_runtime_asset_digests,
};
use fabushi_subscription::actor_jwt::JwksDocument;
use gpui_telegram_client::TelegramClient;
use gpui_telegram_client::net::api_fapp_apps::{ConditionalFetch, FappCatalogQuery};
use gpui_telegram_client::net::scenes_client::ScenesClient;
use gpui_telegram_proto::fabushi_scenes_contracts::ScenesListQuery;
use gpui_telegram_proto::miniapp_auth_payments_contracts::MiniAppEntitlementIssueRequest;
use gpui_telegram_proto::miniapp_contracts::{MiniAppActionRequest, MiniAppLaunchMode};
use gpui_telegram_proto::miniapp_package_contracts::{
    AppDistributionKind, AppSyncDeltaBatch, AppTrustTier, UpsertPersonalWebShortcutRequest,
};
use gpui_telegram_proto::moderation_contracts::{
    ModerationContentDomain, ReportReasonCategory, SubmitContentReportRequest,
};
use serde_json::{Value, json};
use std::collections::HashSet;
use std::fs;
use std::sync::Arc;

use crate::events::EventRingBuffer;
use crate::state::{AndroidHost, HostError, HostResult, opt_bool, opt_i64, opt_str, opt_u64};

fn map_installer_error(err: InstallerError) -> HostError {
    match err {
        InstallerError::PermissionDiffApprovalRequired { diff } => HostError::new(
            "permission_diff_required",
            "Plugin upgrade requests additional permissions; user approval required",
            false,
            None,
        )
        .with_details(serde_json::to_value(diff).unwrap_or_else(|_| json!({}))),
        InstallerError::AppNotFound { app_id } => {
            HostError::new("not_found", format!("Plugin not found: {app_id}"), false, Some(404))
        }
        InstallerError::AppQuarantined { app_id, reason, .. } => HostError::new(
            "app_quarantined",
            format!("Plugin `{app_id}` is quarantined: {reason}"),
            false,
            None,
        ),
        other => HostError::new("plugin_error", other.to_string(), false, None),
    }
}

/// Ensures Desktop's official flagship "全球法布施 / 禅房" (`com.fabushi.global-dharma` v1.6.7)
/// is installed and upgraded whenever bundled runtime asset digests change, respecting user
/// uninstall tombstone unless `force == true`.
pub fn ensure_flagship_installed(host: &AndroidHost, force: bool) -> Result<bool, HostError> {
    if !force && host.state.lock().flagship_uninstalled {
        return Ok(false);
    }

    let needs_install = match host.plugin_installer.get_installed(FLAGSHIP_APP_ID) {
        None => true,
        Some(rec) => {
            if rec.version != FLAGSHIP_APP_VERSION {
                true
            } else {
                flagship_runtime_asset_digests()
                    .iter()
                    .any(|(rel, expected)| rec.file_hashes.get(*rel).map(String::as_str) != Some(expected.as_str()))
            }
        }
    };

    if !needs_install && !force {
        return Ok(false);
    }

    let fapp_bytes = build_flagship_fapp_bytes()
        .map_err(|e| HostError::internal(format!("Failed building flagship .fapp bundle: {e}")))?;
    let policy = host.plugin_policy.read().clone();
    let options = InstallOptions {
        approved_permission_diff: true,
        granted_capabilities: None,
        platform: AppPlatform::Android,
        host_api_version: FABUSHI_HOST_API_VERSION.to_string(),
        pin_nav_rail: true,
    };
    host.plugin_installer
        .install_from_bytes(&fapp_bytes, &policy, &options)
        .map_err(map_installer_error)?;

    if force {
        let mut st = host.state.lock();
        if st.flagship_uninstalled {
            st.flagship_uninstalled = false;
            let _ = host.save_state(&st);
        }
    }
    Ok(true)
}

fn parse_host_bridge_request(app_id: &str, mut raw_req: Value) -> Result<HostBridgeRequest, serde_json::Error> {
    if let Some(obj) = raw_req.as_object_mut() {
        // Authoritatively bind camelCase `appId` expected by `HostBridgeRequest`
        obj.insert("appId".to_string(), json!(app_id));
        if !obj.contains_key("id") {
            obj.insert("id".to_string(), json!(format!("rpc_{}", Utc::now().timestamp_millis())));
        }
    }
    serde_json::from_value::<HostBridgeRequest>(raw_req)
}

/// Drains host-shell actions (`ui.toast`, `ui.setChrome`, `ui.haptics`, `ui.close`,
/// `ui.openExternal`, `chat.sendCard`, `chat.sendData`) queued by `HostBridgeDispatcher`
/// for `app_id` and publishes each onto `AndroidHost.events` as `plugin_shell_action`.
fn drain_and_publish_shell_actions(
    bridge: &HostBridgeDispatcher,
    events: &EventRingBuffer,
    app_id: &str,
) {
    for action in bridge.drain_shell_actions_for_app(app_id) {
        events.push(json!({
            "type": "plugin_shell_action",
            "app_id": action.app_id,
            "method": action.method,
            "params": action.payload,
        }));
    }
}

fn build_android_scene_disk_cache(host: &AndroidHost) -> SceneDiskCache {
    let cache_dir = host.app_data_dir.join("cache").join("scenes");
    let _ = fs::create_dir_all(&cache_dir);
    SceneDiskCache::new(
        cache_dir,
        DEFAULT_SCENE_DISK_CACHE_MAX_BYTES,
        DEFAULT_SCENE_DISK_CACHE_MAX_ENTRIES,
    )
}

fn build_remote_archive_fetcher(
    client: Arc<TelegramClient>,
    token: Option<String>,
) -> RemoteFappArchiveFetcher {
    Arc::new(move |app_id: String, version: String| {
        let client = Arc::clone(&client);
        let token = token.clone();
        Box::pin(async move {
            match client
                .http_client
                .download_fapp_package_for_single_rtt(token.as_deref(), &app_id, &version, None)
                .await
            {
                Ok(ConditionalFetch::Modified(pkg)) => Ok(Some(RamFetchedFappArchive {
                    bytes: pkg.bytes,
                    sha256: Some(pkg.sha256),
                    etag: pkg.etag,
                })),
                Ok(ConditionalFetch::NotModified { .. }) => Ok(None),
                Err(e) => Err(e.to_string()),
            }
        })
    })
}

fn build_remote_stream_fetcher(
    client: Arc<TelegramClient>,
    token: Option<String>,
) -> RemoteStreamAssetFetcher {
    Arc::new(move |app_id: String, version: String, rel_path: String| {
        let client = Arc::clone(&client);
        let token = token.clone();
        Box::pin(async move {
            let rel_opt = (!rel_path.trim().is_empty()).then_some(rel_path.as_str());
            match client
                .http_client
                .fetch_fapp_stream_asset(token.as_deref(), &app_id, &version, rel_opt)
                .await
            {
                Ok(Some(asset)) => Ok(Some(RamStreamedAsset {
                    bytes: asset.bytes,
                    content_type: Some(asset.content_type),
                    sha256: asset.sha256,
                })),
                Ok(None) => Ok(None),
                Err(e) => Err(e.to_string()),
            }
        })
    })
}

fn parse_interaction_mode(raw: Option<&str>, default_mode: SceneInteractionMode) -> SceneInteractionMode {
    match raw.map(|s| s.trim().to_ascii_lowercase()).as_deref() {
        Some("browse") => SceneInteractionMode::Browse,
        Some("explore" | "interactive") => SceneInteractionMode::Explore,
        _ => default_mode,
    }
}

fn parse_dpr_mode(raw: Option<&str>) -> SceneDprMode {
    raw.map(SceneDprMode::parse_str).unwrap_or(SceneDprMode::Auto)
}

/// Lazily starts Desktop's `LocalSceneRuntimeServer` on `127.0.0.1:0` with a 128-bit
/// capability token, Android-writable `cache/scenes` & `cache/scenes_prepared` dirs,
/// dynamic host server CSP origins, `FabushiAppInstaller` + `HostBridgeDispatcher`
/// (`POST fapp-rpc`, draining shell actions into `AndroidHost::events`), and pumping
/// `SceneBridgeEvent`s into both `scene_events` and `AndroidHost::events`.
pub fn ensure_scene_server(host: &AndroidHost) -> Result<Arc<LocalSceneRuntimeServer>, HostError> {
    {
        let guard = host.scene_server.lock();
        if let Some(existing) = guard.as_ref() {
            return Ok(Arc::clone(existing));
        }
    }

    let server = host
        .runtime
        .block_on(LocalSceneRuntimeServer::start())
        .map_err(|e| HostError::internal(format!("Failed starting LocalSceneRuntimeServer: {e}")))?;

    // Explicitly bind Android-writable sandbox cache dirs (never rely on `$HOME/.fabushi`).
    let prepared_dir = host.app_data_dir.join("cache").join("scenes_prepared");
    let _ = fs::create_dir_all(&prepared_dir);
    server.set_prepared_cache_dir(Some(prepared_dir));
    server.set_scene_disk_cache(Some(build_android_scene_disk_cache(host)));
    server.set_ram_verification_policy(host.plugin_policy.read().clone());

    let current_server_url = host.state.lock().server_url.clone();
    if !current_server_url.trim().is_empty() {
        server.set_extra_connect_origins(vec![current_server_url]);
    }
    server.set_remote_fapp_archive_fetcher(Some(build_remote_archive_fetcher(
        host.client(),
        host.optional_token(),
    )));

    let bridge = Arc::clone(&host.plugin_bridge);
    let rpc_events = Arc::clone(&host.events);
    let rpc_handler: FappRpcHandler = Arc::new(move |app_id: String, raw_req: Value| {
        let bridge = Arc::clone(&bridge);
        let rpc_events = Arc::clone(&rpc_events);
        Box::pin(async move {
            let req = match parse_host_bridge_request(&app_id, raw_req) {
                Ok(r) => r,
                Err(e) => {
                    return serde_json::to_value(HostBridgeResponse::err(
                        "",
                        -32600,
                        "INVALID_REQUEST",
                        format!("invalid fabushi.host.v1 request: {e}"),
                        None,
                    ))
                    .unwrap_or_else(|_| json!({ "ok": false }));
                }
            };
            let resp = bridge.dispatch(&req).await;
            drain_and_publish_shell_actions(&bridge, &rpc_events, &app_id);
            serde_json::to_value(resp).unwrap_or_else(|_| json!({ "ok": false }))
        })
    });
    server.set_fapp_host(Arc::clone(&host.plugin_installer), Some(rpc_handler));

    let server_arc = Arc::new(server);
    let mut rx = server_arc.subscribe_events();
    let scene_events = Arc::clone(&host.scene_events);
    let host_events = Arc::clone(&host.events);
    let task = host.runtime.spawn(async move {
        while let Ok(ev) = rx.recv().await {
            let wire = scene_bridge_event_json(&ev);
            {
                let mut q = scene_events.lock();
                if q.len() >= 256 {
                    q.pop_front();
                }
                q.push_back(wire.clone());
            }
            host_events.push(wire);
        }
    });

    *host.scene_event_task.lock() = Some(task);
    let mut guard = host.scene_server.lock();
    *guard = Some(Arc::clone(&server_arc));
    Ok(server_arc)
}

fn scene_bridge_event_json(ev: &SceneBridgeEvent) -> Value {
    let kind_str = match ev.kind {
        SceneBridgeEventKind::SwipeNext => "swipe_next",
        SceneBridgeEventKind::SwipePrev => "swipe_prev",
        SceneBridgeEventKind::Ready => "ready",
        SceneBridgeEventKind::FirstFrameReady => "first_frame_ready",
        SceneBridgeEventKind::ModeChanged => "mode_changed",
        SceneBridgeEventKind::Error => "error",
        SceneBridgeEventKind::TourStateChanged => "tour_state_changed",
        SceneBridgeEventKind::InteractionAutoTakeover => "interaction_auto_takeover",
    };
    json!({
        "type": "scene_bridge_event",
        "slug": ev.slug,
        "scene_id": ev.slug,
        "kind": kind_str,
        "detail": ev.detail,
        "tour_supported": ev.tour_supported,
        "tour_state": ev.tour_state,
        "tour_elapsed_secs": ev.tour_elapsed_secs,
        "tour_duration_secs": ev.tour_duration_secs,
        "capability": ev.capability,
        "fps": ev.fps,
        "dpr_scale": ev.dpr_scale,
        "frame_ms": ev.frame_ms,
        "drs_scale": ev.drs_scale,
        "governor_active": ev.governor_active,
        "boot_ms": Value::Null,
    })
}

/// Resolves an installed `.fapp` app_id matching `(bot_username, short_name)` (including
/// canonical `@fabushi_bot` / `global-dharma` -> `com.fabushi.global-dharma`).
pub fn resolve_installed_fapp_for_bot(
    host: &AndroidHost,
    bot_username: Option<&str>,
    short_name: Option<&str>,
) -> Option<InstalledAppRecord> {
    let clean_bot = bot_username
        .map(|s| s.trim().trim_start_matches('@').to_ascii_lowercase())
        .filter(|s| !s.is_empty());
    let clean_short = short_name
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty());

    let installed = host.plugin_installer.list_installed();
    // 1. Exact app_id / slug / compat match
    for rec in &installed {
        if rec.status == InstalledAppStatus::Disabled {
            continue;
        }
        if let Some(ref sh) = clean_short {
            if rec.app_id.eq_ignore_ascii_case(sh) || rec.slug.eq_ignore_ascii_case(sh) {
                return Some(rec.clone());
            }
        }
        if let Some(ref compat) = rec.manifest.compat {
            let bot_match = clean_bot.as_deref().is_some_and(|b| {
                compat
                    .bot_username
                    .as_deref()
                    .map(|u| u.trim().trim_start_matches('@'))
                    .is_some_and(|u| u.eq_ignore_ascii_case(b))
            });
            let short_match = clean_short.as_deref().is_some_and(|s| {
                compat
                    .short_name
                    .as_deref()
                    .is_some_and(|cs| cs.eq_ignore_ascii_case(s))
            });
            if bot_match && (clean_short.is_none() || short_match) {
                return Some(rec.clone());
            }
        }
    }

    // 2. Canonical flagship alias (`@fabushi_bot` / `fabushi` / `global-dharma` -> `com.fabushi.global-dharma`)
    let is_flagship_alias = clean_bot.as_deref() == Some("fabushi_bot")
        || matches!(
            clean_short.as_deref(),
            Some("fabushi") | Some("global-dharma") | Some("com.fabushi.global-dharma")
        );
    if is_flagship_alias {
        if let Some(rec) = host.plugin_installer.get_installed(FLAGSHIP_APP_ID) {
            if rec.status != InstalledAppStatus::Disabled {
                return Some(rec);
            }
        }
    }
    None
}

fn installed_record_projection(rec: &InstalledAppRecord) -> Value {
    let m = &rec.manifest;
    let has_ui = m.has_ui();
    let swipe_eligible = m.is_swipe_feed_eligible();
    let enabled = rec.status == InstalledAppStatus::Active;
    let companion_bot = m
        .compat
        .as_ref()
        .and_then(|c| c.bot_username.clone())
        .filter(|s| !s.trim().is_empty());
    let compat_short = m
        .compat
        .as_ref()
        .and_then(|c| c.short_name.clone())
        .filter(|s| !s.trim().is_empty());
    let has_web_ui = m.entry.web_index.is_some();
    let has_ui_schema = m.entry.ui_schema.is_some();
    let has_wasm = m.entry.logic_wasm.is_some();
    let requires_desktop = !has_web_ui
        && !m.platforms.is_empty()
        && !m.platforms.contains(&AppPlatform::Android)
        && m.platforms.contains(&AppPlatform::Desktop);
    let slash_commands: Vec<Value> = m
        .contributions
        .slash_commands
        .iter()
        .map(|sc| {
            json!({
                "command": sc.command,
                "description": sc.description,
                "app_id": rec.app_id,
            })
        })
        .collect();
    let ai_tools: Vec<Value> = m
        .contributions
        .ai_tools
        .iter()
        .map(|t| {
            json!({
                "name": t.name,
                "description": t.description,
                "risk_level": t.risk_level,
                "requires_approval": t.requires_approval,
            })
        })
        .collect();
    json!({
        "app_id": rec.app_id,
        "slug": rec.slug,
        "name": rec.name,
        "version": rec.version,
        "previous_version": rec.previous_version,
        "description": m.description,
        "category": m.category,
        "trust_tier": m.trust_tier,
        "distribution_kind": m.distribution_kind,
        "status": format!("{:?}", rec.status).to_ascii_lowercase(),
        "enabled": enabled,
        "has_rollback": rec.previous_slot.is_some(),
        "has_ui": has_ui,
        "has_web_ui": has_web_ui,
        "has_ui_schema": has_ui_schema,
        "has_wasm": has_wasm,
        "swipe_feed_eligible": swipe_eligible,
        "requires_desktop_scripts": requires_desktop,
        "companion_bot_username": companion_bot,
        "compat_short_name": compat_short,
        "fallback_web_url": m.entry.fallback_web_url,
        "granted_capabilities": rec.granted_capabilities,
        "interactive": m.interactive,
        "source_policy": m.source_policy,
        "monetization": m.monetization,
        "slash_commands": slash_commands,
        "ai_tools": ai_tools,
        "installed_at_ms": rec.installed_at_ms,
        "updated_at_ms": rec.updated_at_ms,
    })
}

fn read_archive_bytes(params: &Value) -> Result<(Vec<u8>, Option<String>), HostError> {
    let file_name = opt_str(
        params,
        &["file_name", "fileName", "filename", "filename_hint", "filenameHint"],
    )
    .map(str::to_string);
    if let Some(b64) = opt_str(params, &["archive_base64", "archiveBase64", "bytes_base64", "data_base64"]) {
        let bytes = B64
            .decode(b64)
            .map_err(|e| HostError::invalid_params(format!("Invalid archive_base64: {e}")))?;
        return Ok((bytes, file_name));
    }
    if let Some(path) = opt_str(params, &["file_path", "filePath", "path"]) {
        let bytes = fs::read(path)
            .map_err(|e| HostError::invalid_params(format!("Failed reading archive '{path}': {e}")))?;
        let hint = file_name.or_else(|| {
            std::path::Path::new(path)
                .file_name()
                .and_then(|s| s.to_str())
                .map(str::to_string)
        });
        return Ok((bytes, hint));
    }
    Err(HostError::invalid_params(
        "Requires 'archive_base64' or 'file_path'",
    ))
}

fn hosted_launch_info_json(hosted: &HostedInstalledAppRecord) -> Value {
    let bridge_str = hosted.bridge_injection.as_str();
    let cover_url = hosted
        .manifest
        .hosted_web
        .as_ref()
        .and_then(|hw| hw.icon_url.clone());
    let allowed = if hosted.allowed_nav_origins.is_empty() {
        vec![hosted.canonical_origin.clone()]
    } else {
        hosted.allowed_nav_origins.clone()
    };
    json!({
        "app_id": hosted.app_id,
        "slug": hosted.slug,
        "name": hosted.name,
        "version": hosted.version,
        "distribution_kind": "hostedUrl",
        "launch_url": hosted.launch_url,
        "base_origin": hosted.canonical_origin,
        "canonical_origin": hosted.canonical_origin,
        "allowed_nav_origins": allowed,
        "bridge_mode": bridge_str,
        "bridge_injection": bridge_str,
        "attribution_text": hosted.attribution_text,
        "has_ui": true,
        "has_web_ui": true,
        "has_ui_schema": false,
        "l1_schema": Value::Null,
        "interactive": Value::Null,
        "asset_kind": "web_game",
        "render_engine": "dom",
        "tour_supported": false,
        "auto_play_tour": false,
        "controls_hint": Value::Null,
        "has_audio": false,
        "cover_url": cover_url,
        "source_protected": false,
        "granted_capabilities": [],
        "companion_bot_username": Value::Null,
        "compat_short_name": Value::Null,
        "webmcp_bridge_js": if hosted.bridge_injection == HostedWebBridgeMode::None { "" } else { FABUSHI_WEBMCP_BRIDGE_JS },
        "offline_mode": false,
    })
}

fn build_plugin_launch_info(
    host: &AndroidHost,
    app_id: &str,
    interaction_str: Option<&str>,
    autoplay_tour_opt: Option<bool>,
    muted: bool,
    dpr: SceneDprMode,
) -> HostResult {
    let trimmed = app_id.trim();
    if trimmed == FLAGSHIP_APP_ID && host.plugin_installer.get_installed(FLAGSHIP_APP_ID).is_none() {
        let _ = ensure_flagship_installed(host, true);
    }

    let Some(rec) = host.plugin_installer.get_installed(trimmed) else {
        if let Some(hosted) = host.hosted_installer.get_installed(trimmed) {
            if hosted.status == InstalledAppStatus::Disabled {
                return Err(HostError::new(
                    "plugin_disabled",
                    format!("Hosted Web App `{trimmed}` is disabled"),
                    false,
                    None,
                ));
            }
            if hosted.status == InstalledAppStatus::Quarantined {
                return Err(HostError::new(
                    "app_quarantined",
                    format!("Hosted Web App `{trimmed}` is quarantined"),
                    false,
                    None,
                ));
            }
            return Ok(hosted_launch_info_json(&hosted));
        }
        return Err(HostError::new(
            "not_found",
            format!("Plugin `{trimmed}` is not installed"),
            false,
            Some(404),
        ));
    };

    if rec.status == InstalledAppStatus::Disabled {
        return Err(HostError::new(
            "plugin_disabled",
            format!("Plugin `{trimmed}` is disabled"),
            false,
            None,
        ));
    }
    if rec.status == InstalledAppStatus::Quarantined {
        return Err(HostError::new(
            "app_quarantined",
            format!("Plugin `{trimmed}` is quarantined after repeated crashes; roll back to recover"),
            false,
            None,
        ));
    }

    // Fail-closed ES256 offline entitlement check for paid plugins (Desktop v2.49.0 parity)
    let now_secs = Utc::now().timestamp();
    let device_id = host.state.lock().device_id.clone();
    host.entitlement_store
        .check_launch_entitlement(&rec.manifest, None, None, Some(&device_id), now_secs)
        .map_err(|e| HostError::new("entitlement_required", e.to_string(), false, Some(402)))?;

    let interactive = rec.manifest.interactive.as_ref();
    let tour = interactive.and_then(|i| i.tour.as_ref());
    let tour_supported = tour.is_some_and(|t| t.supported);
    let default_auto_tour = tour.is_some_and(|t| t.supported && t.auto_play_on_feed);
    let default_mode = if default_auto_tour {
        SceneInteractionMode::Browse
    } else {
        SceneInteractionMode::Explore
    };
    let interaction = parse_interaction_mode(interaction_str, default_mode);
    let autoplay_tour = autoplay_tour_opt.unwrap_or(
        default_auto_tour && interaction == SceneInteractionMode::Browse,
    );

    let server = ensure_scene_server(host)?;
    let launch_url = if rec.manifest.entry.web_index.is_some() {
        Some(server.fapp_entry_url_with_options(
            &rec.app_id,
            SceneRuntimeUrlOptions {
                mode: interaction,
                autoplay_tour,
                muted,
                preload: false,
                dpr,
            },
        ))
    } else {
        rec.manifest.entry.fallback_web_url.clone()
    };

    let l1_schema = rec.manifest.entry.ui_schema.as_deref().and_then(|path| {
        host.plugin_installer
            .resolve_verified_asset(&rec.app_id, path)
            .ok()
            .and_then(|asset| serde_json::from_slice::<Value>(&asset.bytes).ok())
    });

    let server_base = host.state.lock().server_url.trim_end_matches('/').to_string();
    let cover_url = interactive
        .and_then(|i| i.cover_asset.as_deref())
        .filter(|s| !s.trim().is_empty())
        .map(|_| server.fapp_cover_url(&rec.app_id))
        .or_else(|| {
            (!server_base.is_empty())
                .then(|| format!("{server_base}/api/v1/fabushi/apps/packages/{}/cover", rec.app_id))
        });
    let source_protected = rec.manifest.source_policy.as_ref().is_some_and(|p| {
        p.visibility != fabushi_harness::apps::AppSourceVisibility::Open
    });

    Ok(json!({
        "app_id": rec.app_id,
        "slug": rec.slug,
        "name": rec.name,
        "version": rec.version,
        "distribution_kind": "fappBundle",
        "launch_url": launch_url,
        "base_origin": server.base_origin(),
        "canonical_origin": server.base_origin(),
        "allowed_nav_origins": [],
        "bridge_mode": "fabushi_host_v1",
        "bridge_injection": "fabushi_host_v1",
        "attribution_text": interactive.and_then(|i| i.source_attribution.clone()),
        "has_ui": rec.manifest.has_ui(),
        "has_web_ui": rec.manifest.entry.web_index.is_some(),
        "has_ui_schema": l1_schema.is_some(),
        "l1_schema": l1_schema,
        "interactive": rec.manifest.interactive,
        "asset_kind": interactive.map(|i| i.asset_kind.as_str()).unwrap_or("ui_plugin"),
        "render_engine": interactive.map(|i| i.render_engine.as_str()).unwrap_or("dom"),
        "tour_supported": tour_supported,
        "auto_play_tour": autoplay_tour,
        "controls_hint": interactive.and_then(|i| i.controls_hint.clone()),
        "has_audio": interactive.is_some_and(|i| i.has_audio),
        "cover_url": cover_url,
        "source_protected": source_protected,
        "granted_capabilities": rec.granted_capabilities,
        "companion_bot_username": rec.manifest.compat.as_ref().and_then(|c| c.bot_username.clone()),
        "compat_short_name": rec.manifest.compat.as_ref().and_then(|c| c.short_name.clone()),
        "webmcp_bridge_js": FABUSHI_WEBMCP_BRIDGE_JS,
        "offline_mode": true,
    }))
}

pub fn handle_plugins_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let client = host.client();

    match sub {
        "ensureFlagship" => {
            let force = opt_bool(params, &["force"]).unwrap_or(false);
            let installed_or_updated = ensure_flagship_installed(host, force)?;
            let record = host
                .plugin_installer
                .get_installed(FLAGSHIP_APP_ID)
                .map(|r| installed_record_projection(&r));
            Ok(json!({
                "app_id": FLAGSHIP_APP_ID,
                "version": FLAGSHIP_APP_VERSION,
                "installed_or_updated": installed_or_updated,
                "plugin": record,
            }))
        }

        "listInstalled" => {
            let plugins: Vec<Value> = host
                .plugin_installer
                .list_installed()
                .iter()
                .map(installed_record_projection)
                .collect();
            let hosted_apps: Vec<Value> = host
                .hosted_installer
                .list_installed()
                .into_iter()
                .map(|h| serde_json::to_value(h).unwrap_or_else(|_| json!({})))
                .collect();
            Ok(json!({
                "plugins": plugins,
                "hosted_apps": hosted_apps,
            }))
        }

        "listCatalog" => {
            let token = host.optional_token();
            let trust_tier = opt_str(params, &["trust_tier", "trustTier"]).and_then(|raw| {
                serde_json::from_value::<AppTrustTier>(Value::String(raw.to_string())).ok()
            });
            let query = FappCatalogQuery {
                q: opt_str(params, &["q", "query"]).map(str::to_string),
                category: opt_str(params, &["category"]).map(str::to_string),
                platform: None,
                trust_tier,
            };
            let dist_kind = opt_str(params, &["distribution_kind", "distributionKind"]);
            let only_has_ui = opt_bool(params, &["has_ui", "hasUi"]).unwrap_or(false);
            let only_swipe = opt_bool(params, &["swipe_feed", "swipeFeed"]).unwrap_or(false);

            let resp = host
                .runtime
                .block_on(
                    client
                        .http_client
                        .list_fapp_catalog_filtered(token.as_deref(), &query, dist_kind),
                )
                .map_err(HostError::from_http)?;

            let installed_map: std::collections::HashMap<String, String> = host
                .plugin_installer
                .list_installed()
                .into_iter()
                .map(|r| (r.app_id, r.version))
                .collect();
            let hosted_ids: HashSet<String> = host
                .hosted_installer
                .list_installed()
                .into_iter()
                .map(|h| h.app_id)
                .collect();

            let server_base = client.http_client.base_url.trim_end_matches('/').to_string();
            let items: Vec<Value> = resp
                .items
                .into_iter()
                .filter(|item| {
                    if only_swipe && !item.is_swipe_feed_eligible() {
                        return false;
                    }
                    if only_has_ui && !item.has_ui && item.distribution_kind != AppDistributionKind::HostedUrl {
                        return false;
                    }
                    true
                })
                .map(|item| {
                    let installed_ver = installed_map.get(&item.id).cloned();
                    let is_installed = installed_ver.is_some() || hosted_ids.contains(&item.id);
                    let swipe_eligible = item.is_swipe_feed_eligible();
                    let cover_url = if item.distribution_kind == AppDistributionKind::HostedUrl {
                        item.hosted_web.as_ref().and_then(|h| h.icon_url.clone())
                    } else if !server_base.is_empty() {
                        Some(format!(
                            "{server_base}/api/v1/fabushi/apps/packages/{}/cover",
                            item.id
                        ))
                    } else {
                        None
                    };
                    let mut val = serde_json::to_value(&item).unwrap_or_else(|_| json!({}));
                    if let Some(obj) = val.as_object_mut() {
                        obj.insert("app_id".to_string(), json!(item.id));
                        obj.insert("is_installed".to_string(), json!(is_installed));
                        obj.insert("installed_version".to_string(), json!(installed_ver));
                        obj.insert("swipe_feed_eligible".to_string(), json!(swipe_eligible));
                        if let Some(cu) = cover_url {
                            obj.insert("cover_url".to_string(), json!(cu));
                        }
                    }
                    val
                })
                .collect();

            Ok(json!({
                "items": items,
                "total": items.len(),
            }))
        }

        "inspectArchive" => {
            let (bytes, hint) = read_archive_bytes(params)?;
            let policy = host.plugin_policy.read().clone();
            let (_normalized, preview) = host
                .plugin_installer
                .inspect_standard_archive(&bytes, hint.as_deref(), &policy)
                .map_err(map_installer_error)?;
            serde_json::to_value(preview).map_err(|e| HostError::internal(e.to_string()))
        }

        "installArchive" => {
            let (bytes, hint) = read_archive_bytes(params)?;
            let approved_diff = opt_bool(params, &["approved_diff", "approvedDiff"]).unwrap_or(false);
            let policy = host.plugin_policy.read().clone();
            let options = InstallOptions {
                approved_permission_diff: approved_diff,
                granted_capabilities: None,
                platform: AppPlatform::Android,
                host_api_version: FABUSHI_HOST_API_VERSION.to_string(),
                pin_nav_rail: false,
            };
            let (outcome, normalized) = host
                .plugin_installer
                .install_standard_archive(&bytes, hint.as_deref(), &policy, &options)
                .map_err(map_installer_error)?;
            if outcome.record.app_id == FLAGSHIP_APP_ID {
                let mut st = host.state.lock();
                st.flagship_uninstalled = false;
                let _ = host.save_state(&st);
            }
            Ok(json!({
                "outcome": outcome,
                "plugin": installed_record_projection(&outcome.record),
                "package_kind": normalized.package_kind.as_str(),
                "source_format": normalized.source_format.as_str(),
                "skills_count": normalized.discovered_skills.len(),
                "mcp_servers_count": normalized.discovered_mcp_servers.len(),
                "automations_count": normalized.discovered_automations.len(),
                "warnings": normalized.warnings,
            }))
        }

        "installFromCatalog" => {
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.installFromCatalog requires 'app_id'"))?;
            let version = opt_str(params, &["version"]);
            let approved_diff = opt_bool(params, &["approved_diff", "approvedDiff"]).unwrap_or(false);
            let token = host.optional_token();

            // First fetch catalog item metadata to resolve version & distribution kind
            let item = host
                .runtime
                .block_on(client.http_client.get_fapp_catalog_item(token.as_deref(), app_id))
                .map_err(HostError::from_http)?;

            if item.distribution_kind == AppDistributionKind::HostedUrl {
                let manifest_val = item
                    .manifest
                    .as_ref()
                    .and_then(|m| serde_json::to_value(m).ok())
                    .and_then(|v| serde_json::from_value::<fabushi_harness::apps::FabushiAppManifestV1>(v).ok())
                    .ok_or_else(|| {
                        HostError::new(
                            "invalid_manifest",
                            format!("HostedUrl catalog item `{app_id}` missing valid manifest"),
                            false,
                            None,
                        )
                    })?;
                let rec = host
                    .hosted_installer
                    .install_or_update(&manifest_val, false)
                    .map_err(|e| HostError::new("hosted_install_error", e.to_string(), false, None))?;
                return Ok(json!({
                    "hosted_app": rec,
                    "distribution_kind": "hostedUrl",
                }));
            }

            let target_ver = version.unwrap_or(&item.version);
            let downloaded = host
                .runtime
                .block_on(client.http_client.download_fapp_package(
                    token.as_deref(),
                    app_id,
                    target_ver,
                ))
                .map_err(HostError::from_http)?;

            let policy = host.plugin_policy.read().clone();
            let options = InstallOptions {
                approved_permission_diff: approved_diff,
                granted_capabilities: None,
                platform: AppPlatform::Android,
                host_api_version: FABUSHI_HOST_API_VERSION.to_string(),
                pin_nav_rail: false,
            };
            let filename_hint = format!("{}-{}.zip", item.slug, target_ver);
            let (outcome, normalized) = host
                .plugin_installer
                .install_standard_archive(&downloaded.bytes, Some(&filename_hint), &policy, &options)
                .map_err(map_installer_error)?;

            // If authenticated and plugin requires entitlement, proactively fetch & pin ES256 lease
            if let Some(ref tok) = token {
                if fabushi_harness::apps::source_policy::requires_entitlement_for_launch(&outcome.record.manifest) {
                    let _ = refresh_offline_entitlement(host, tok, app_id);
                }
            }

            Ok(json!({
                "outcome": outcome,
                "plugin": installed_record_projection(&outcome.record),
                "package_kind": normalized.package_kind.as_str(),
                "warnings": normalized.warnings,
            }))
        }

        "setEnabled" => {
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.setEnabled requires 'app_id'"))?;
            let enabled = opt_bool(params, &["enabled"])
                .ok_or_else(|| HostError::invalid_params("plugins.setEnabled requires 'enabled'"))?;
            if host.plugin_installer.get_installed(app_id).is_some() {
                let rec = if enabled {
                    host.plugin_installer.reenable_app(app_id)
                } else {
                    host.plugin_installer.disable_app(app_id)
                }
                .map_err(map_installer_error)?;
                return Ok(json!({ "plugin": installed_record_projection(&rec) }));
            }
            if host.hosted_installer.get_installed(app_id).is_some() {
                let rec = host
                    .hosted_installer
                    .set_enabled(app_id, enabled)
                    .map_err(|e| HostError::new("hosted_install_error", e.to_string(), false, None))?;
                let hosted_val = serde_json::to_value(&rec).unwrap_or_else(|_| json!({}));
                return Ok(json!({
                    "plugin": {
                        "app_id": rec.app_id,
                        "slug": rec.slug,
                        "name": rec.name,
                        "version": rec.version,
                        "distribution_kind": "hostedUrl",
                        "status": format!("{:?}", rec.status).to_ascii_lowercase(),
                        "enabled": rec.status == InstalledAppStatus::Active,
                    },
                    "hosted_app": hosted_val,
                }));
            }
            Err(HostError::new(
                "not_found",
                format!("Plugin not found: {app_id}"),
                false,
                Some(404),
            ))
        }

        "rollback" => {
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.rollback requires 'app_id'"))?;
            let rec = host
                .plugin_installer
                .rollback(app_id)
                .map_err(map_installer_error)?;
            Ok(json!({ "plugin": installed_record_projection(&rec) }))
        }

        "uninstall" => {
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.uninstall requires 'app_id'"))?;
            let purge_data = opt_bool(params, &["purge_data", "purgeData"]).unwrap_or(false);
            if purge_data {
                let _ = host.plugin_storage.purge_app_data(app_id);
            }
            let removed = host
                .plugin_installer
                .uninstall(app_id, purge_data)
                .map_err(map_installer_error)?;
            let hosted_removed = host.hosted_installer.uninstall(app_id).unwrap_or(false);
            if app_id == FLAGSHIP_APP_ID && removed {
                let mut st = host.state.lock();
                st.flagship_uninstalled = true;
                let _ = host.save_state(&st);
            }
            Ok(json!({
                "removed": removed || hosted_removed,
                "app_id": app_id,
            }))
        }

        "launchInfo" => {
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.launchInfo requires 'app_id'"))?;
            let interaction = opt_str(
                params,
                &["interaction", "interaction_mode", "interactive_mode", "mode"],
            );
            let autoplay_tour = opt_bool(params, &["autoplay_tour", "autoplayTour", "auto_tour"]);
            let muted = opt_bool(params, &["muted"]).unwrap_or(false);
            let dpr = parse_dpr_mode(opt_str(params, &["dpr", "perf_tier", "perfTier"]));
            build_plugin_launch_info(host, app_id, interaction, autoplay_tour, muted, dpr)
        }

        "dispatchHostRpc" => {
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.dispatchHostRpc requires 'app_id'"))?;
            let req_val = if let Some(raw_str) = params.get("request_json").and_then(Value::as_str) {
                serde_json::from_str::<Value>(raw_str)
                    .map_err(|e| HostError::invalid_params(format!("Invalid request_json: {e}")))?
            } else if let Some(obj) = params.get("request") {
                obj.clone()
            } else {
                params.clone()
            };
            let req = parse_host_bridge_request(app_id, req_val)
                .map_err(|e| HostError::invalid_params(format!("Invalid fabushi.host.v1 RPC: {e}")))?;
            let resp = host.runtime.block_on(host.plugin_bridge.dispatch(&req));
            drain_and_publish_shell_actions(&host.plugin_bridge, &host.events, app_id);
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "approveOnceRpc" => {
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.approveOnceRpc requires 'app_id'"))?;
            let method = opt_str(params, &["method"])
                .ok_or_else(|| HostError::invalid_params("plugins.approveOnceRpc requires 'method'"))?;
            let rpc_params = params.get("params").cloned().unwrap_or_else(|| json!({}));
            let digest = host
                .plugin_bridge
                .approve_once_rpc(app_id, method, &rpc_params);
            Ok(json!({
                "approved": true,
                "digest": digest,
            }))
        }

        "invokeWasmTool" => {
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.invokeWasmTool requires 'app_id'"))?;
            let tool_name = opt_str(params, &["tool_name", "toolName", "name"])
                .ok_or_else(|| HostError::invalid_params("plugins.invokeWasmTool requires 'tool_name'"))?;
            let args = params.get("arguments").cloned().unwrap_or_else(|| json!({}));
            let req = HeadlessWasmToolRequest {
                app_id: app_id.to_string(),
                op: HeadlessWasmOp::AiTool,
                tool_name: tool_name.to_string(),
                args,
                staged_files: Vec::new(),
                limits: None,
            };
            let outcome = host.plugin_bridge.invoke_headless_request(req);
            serde_json::to_value(outcome).map_err(|e| HostError::internal(e.to_string()))
        }

        "resolveAsset" => {
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.resolveAsset requires 'app_id'"))?;
            let rel_path = opt_str(params, &["rel_path", "relPath", "path"])
                .unwrap_or("ui/web/index.html");
            let asset = host
                .plugin_installer
                .resolve_verified_asset(app_id, rel_path)
                .map_err(map_installer_error)?;
            Ok(json!({
                "bytes_base64": B64.encode(&asset.bytes),
                "mime_type": asset.mime_type,
                "csp_header": asset.csp_header,
                "sha256": asset.sha256,
            }))
        }

        "recordCrash" => {
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.recordCrash requires 'app_id'"))?;
            let reason = opt_str(params, &["reason"]).unwrap_or("WebView render process gone");
            let decision = host
                .plugin_installer
                .record_crash(app_id, reason, Utc::now().timestamp_millis())
                .map_err(map_installer_error)?;
            serde_json::to_value(decision).map_err(|e| HostError::internal(e.to_string()))
        }

        "syncPull" => {
            let token = host.require_token()?;
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.syncPull requires 'app_id'"))?;
            let since_rev = opt_u64(params, &["since_rev", "sinceRev"]).unwrap_or(0);
            let batch = host
                .runtime
                .block_on(client.http_client.pull_fapp_sync_deltas(&token, app_id, since_rev))
                .map_err(HostError::from_http)?;
            let local_batch: fabushi_harness::apps::AppSyncDeltaBatch =
                serde_json::from_value(serde_json::to_value(&batch).unwrap_or_else(|_| json!({})))
                    .map_err(|e| HostError::internal(e.to_string()))?;
            let report = host
                .plugin_storage
                .merge_sync_deltas(app_id, &local_batch)
                .map_err(|e| HostError::internal(e.to_string()))?;
            serde_json::to_value(report).map_err(|e| HostError::internal(e.to_string()))
        }

        "syncPush" => {
            let token = host.require_token()?;
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.syncPush requires 'app_id'"))?;
            let since_rev = opt_u64(params, &["since_rev", "sinceRev"]).unwrap_or(0);
            let local_batch = host
                .plugin_storage
                .export_sync_deltas(app_id, since_rev)
                .map_err(|e| HostError::internal(e.to_string()))?;
            let proto_batch: AppSyncDeltaBatch =
                serde_json::from_value(serde_json::to_value(&local_batch).unwrap_or_else(|_| json!({})))
                    .map_err(|e| HostError::internal(e.to_string()))?;
            let res = host
                .runtime
                .block_on(client.http_client.push_fapp_sync_deltas(&token, app_id, &proto_batch))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }

        "issueEntitlement" => {
            let token = host.require_token()?;
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("plugins.issueEntitlement requires 'app_id'"))?;
            refresh_offline_entitlement(host, &token, app_id)
        }

        "shortcutsList" => {
            let token = host.require_token()?;
            let res = host
                .runtime
                .block_on(client.http_client.list_personal_web_shortcuts(&token))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }

        "shortcutUpsert" => {
            let token = host.require_token()?;
            let shortcut_id = opt_str(params, &["shortcut_id", "shortcutId", "id"])
                .ok_or_else(|| HostError::invalid_params("plugins.shortcutUpsert requires 'shortcut_id'"))?;
            let title = opt_str(params, &["title", "name"])
                .ok_or_else(|| HostError::invalid_params("plugins.shortcutUpsert requires 'title' or 'name'"))?
                .to_string();
            let url = opt_str(params, &["url"])
                .ok_or_else(|| HostError::invalid_params("plugins.shortcutUpsert requires 'url'"))?
                .to_string();
            let req = UpsertPersonalWebShortcutRequest {
                shortcut_id: Some(shortcut_id.to_string()),
                title,
                url,
                icon_url: opt_str(params, &["icon_url", "iconUrl"]).map(str::to_string),
                icon_emoji: opt_str(params, &["icon_emoji", "iconEmoji"]).map(str::to_string),
                category: opt_str(params, &["category"]).map(str::to_string),
                description: opt_str(params, &["description"]).map(str::to_string),
                pinned: opt_bool(params, &["pinned"]),
            };
            let res = host
                .runtime
                .block_on(client.http_client.upsert_personal_web_shortcut(&token, shortcut_id, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(res).map_err(|e| HostError::internal(e.to_string()))
        }

        "shortcutDelete" => {
            let token = host.require_token()?;
            let shortcut_id = opt_str(params, &["shortcut_id", "shortcutId", "id"])
                .ok_or_else(|| HostError::invalid_params("plugins.shortcutDelete requires 'shortcut_id'"))?;
            host.runtime
                .block_on(client.http_client.delete_personal_web_shortcut(&token, shortcut_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "deleted": true }))
        }

        other => Err(HostError::invalid_params(format!(
            "Unsupported plugins method: plugins.{other}"
        ))),
    }
}

fn refresh_offline_entitlement(host: &AndroidHost, token: &str, app_id: &str) -> HostResult {
    let client = host.client();
    let device_id = host.state.lock().device_id.clone();

    if let Ok(jwks_val) = host.runtime.block_on(client.http_client.fetch_miniapp_jwks()) {
        if let Ok(jwks) = serde_json::from_value::<JwksDocument>(jwks_val) {
            let _ = host.entitlement_store.upsert_jwks(jwks);
        }
    }

    let app_version = host
        .plugin_installer
        .get_installed(app_id)
        .map(|r| r.version);
    let req = MiniAppEntitlementIssueRequest {
        device_id: Some(device_id.clone()),
        app_version,
    };
    let resp = host
        .runtime
        .block_on(client.http_client.issue_miniapp_entitlement(token, app_id, &req))
        .map_err(HostError::from_http)?;

    if let Some(ent_token) = resp.entitlement_token.as_deref() {
        let now_secs = Utc::now().timestamp();
        let _ = host.entitlement_store.store_verified_lease(
            ent_token,
            None,
            app_id,
            None,
            Some(&device_id),
            now_secs,
        );
    }
    serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
}

pub fn handle_miniapps_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let client = host.client();

    match sub {
        "list" => {
            let token = host.optional_token();
            let query = opt_str(params, &["query", "q"]);
            let category = opt_str(params, &["category"]);
            let apps = if let Some(ref tok) = token {
                host.runtime
                    .block_on(client.http_client.list_mini_apps(tok, query, category))
                    .unwrap_or_default()
            } else {
                Vec::new()
            };
            Ok(json!({ "apps": apps }))
        }

        "listInstalled" => {
            let token = host.optional_token();
            let apps = if let Some(ref tok) = token {
                host.runtime
                    .block_on(client.http_client.list_installed_mini_apps(tok))
                    .unwrap_or_default()
            } else {
                Vec::new()
            };
            Ok(json!({ "apps": apps }))
        }

        "launch" => {
            let bot_username = opt_str(params, &["bot_username", "botUsername"])
                .unwrap_or("")
                .trim_start_matches('@')
                .to_string();
            let short_name = opt_str(params, &["short_name", "shortName"])
                .unwrap_or("app")
                .to_string();
            let custom_url = opt_str(params, &["custom_url", "customUrl", "url"]);
            let start_param = opt_str(params, &["start_param", "startParam"]);
            let chat_id = opt_i64(params, &["chat_id", "chatId"]);
            let online_only = opt_bool(params, &["online_only", "onlineOnly"]).unwrap_or(false);
            let prefer_offline = opt_bool(params, &["prefer_offline", "preferOffline"]).unwrap_or(false);
            let mode = match opt_str(params, &["launch_mode", "launchMode"])
                .unwrap_or("menu_button")
                .to_ascii_lowercase()
                .as_str()
            {
                "inline_keyboard" | "inline" => MiniAppLaunchMode::InlineKeyboard,
                "main" | "main_mini_app" => MiniAppLaunchMode::MainMiniApp,
                "attach_menu" => MiniAppLaunchMode::AttachMenu,
                "direct_link" => MiniAppLaunchMode::DirectLink,
                _ => MiniAppLaunchMode::MenuButton,
            };

            let build_offline_resp = |rec: &InstalledAppRecord, info: Value, reason: Option<&str>| -> Value {
                json!({
                    "launch_mode": "fapp_loopback",
                    "offline_fallback": true,
                    "fallback_offline": true,
                    "fallback_reason": reason,
                    "app_id": rec.app_id,
                    "app_title": rec.name,
                    "bot_username": if !bot_username.is_empty() { bot_username.clone() } else { rec.manifest.compat.as_ref().and_then(|c| c.bot_username.clone()).unwrap_or_default() },
                    "short_name": short_name,
                    "chat_id": chat_id,
                    "web_app_url": info.get("launch_url").cloned().unwrap_or(Value::Null),
                    "launch_url": info.get("launch_url").cloned().unwrap_or(Value::Null),
                    "ui_schema": info.get("l1_schema").cloned().unwrap_or(Value::Null),
                    "init_data": "",
                    "webmcp_bridge_js": FABUSHI_WEBMCP_BRIDGE_JS,
                    "launch_info": info,
                })
            };

            if prefer_offline {
                if let Some(rec) = resolve_installed_fapp_for_bot(
                    host,
                    (!bot_username.is_empty()).then_some(bot_username.as_str()),
                    Some(short_name.as_str()),
                ) {
                    let info = build_plugin_launch_info(host, &rec.app_id, Some("explore"), Some(false), false, SceneDprMode::Auto)?;
                    return Ok(build_offline_resp(&rec, info, Some("prefer_offline")));
                }
            }

            if let Some(token) = host.optional_token() {
                if !bot_username.is_empty() {
                    match host.runtime.block_on(client.http_client.launch_mini_app_with_url(
                        &token,
                        &bot_username,
                        &short_name,
                        chat_id,
                        mode,
                        start_param,
                        custom_url,
                    )) {
                        Ok(ctx) => {
                            let mut val = serde_json::to_value(&ctx)
                                .map_err(|e| HostError::internal(e.to_string()))?;
                            if let Some(obj) = val.as_object_mut() {
                                let web_url = obj
                                    .get("launch_url")
                                    .or_else(|| obj.get("web_app_url"))
                                    .or_else(|| obj.get("app").and_then(|a| a.get("web_url")))
                                    .cloned()
                                    .unwrap_or(Value::Null);
                                let app_title = obj
                                    .get("app")
                                    .and_then(|a| a.get("title"))
                                    .cloned()
                                    .unwrap_or_else(|| json!(bot_username));
                                obj.insert("offline_fallback".to_string(), json!(false));
                                obj.insert("fallback_offline".to_string(), json!(false));
                                obj.insert("web_app_url".to_string(), web_url);
                                obj.insert("app_title".to_string(), app_title);
                                obj.insert("bot_username".to_string(), json!(bot_username));
                                obj.insert("short_name".to_string(), json!(short_name));
                                obj.insert("chat_id".to_string(), json!(chat_id));
                                obj.insert("webmcp_bridge_js".to_string(), json!(FABUSHI_WEBMCP_BRIDGE_JS));
                                let offline_id = resolve_installed_fapp_for_bot(
                                    host,
                                    Some(&bot_username),
                                    Some(&short_name),
                                )
                                .map(|r| r.app_id);
                                obj.insert("linked_fapp_app_id".to_string(), json!(offline_id));
                            }
                            return Ok(val);
                        }
                        Err(err) => {
                            if online_only {
                                return Err(HostError::from_http(err));
                            }
                            // Transparent offline `.fapp` fallback (Desktop `shell_miniapp_catalog.rs:4653` parity)
                            if let Some(rec) = resolve_installed_fapp_for_bot(
                                host,
                                Some(&bot_username),
                                Some(&short_name),
                            ) {
                                let info = build_plugin_launch_info(host, &rec.app_id, Some("explore"), Some(false), false, SceneDprMode::Auto)?;
                                return Ok(build_offline_resp(&rec, info, Some(&err.to_string())));
                            }
                            return Err(HostError::from_http(err));
                        }
                    }
                }
            }

            // Guest or offline direct fallback
            if !online_only {
                if let Some(rec) = resolve_installed_fapp_for_bot(
                    host,
                    (!bot_username.is_empty()).then_some(bot_username.as_str()),
                    Some(short_name.as_str()),
                ) {
                    let info = build_plugin_launch_info(host, &rec.app_id, Some("explore"), Some(false), false, SceneDprMode::Auto)?;
                    return Ok(build_offline_resp(&rec, info, Some("offline_local_bundle")));
                }
            }

            if let Some(url) = custom_url {
                if browser_policy::is_public_http_url(url) {
                    let title = opt_str(params, &["title"]).unwrap_or(&short_name);
                    return Ok(json!({
                        "launch_mode": "web_view",
                        "offline_fallback": false,
                        "fallback_offline": false,
                        "web_app_url": url,
                        "launch_url": url,
                        "app_title": title,
                        "bot_username": bot_username,
                        "short_name": short_name,
                        "chat_id": chat_id,
                        "app": {
                            "bot_username": bot_username,
                            "short_name": short_name,
                            "title": title,
                            "web_url": url,
                        },
                        "init_data": "",
                        "webmcp_bridge_js": FABUSHI_WEBMCP_BRIDGE_JS,
                    }));
                }
            }

            Err(HostError::unauthenticated(
                "Sign in to launch online Mini Apps or install an offline plugin",
            ))
        }

        "sendAction" => {
            let token = host.require_token()?;
            let bot_username = opt_str(params, &["bot_username", "botUsername"])
                .ok_or_else(|| HostError::invalid_params("miniapps.sendAction requires 'bot_username'"))?;
            let short_name = opt_str(params, &["short_name", "shortName"]).unwrap_or("app");
            let req: MiniAppActionRequest = serde_json::from_value(params.clone())
                .map_err(|e| HostError::invalid_params(format!("Invalid miniapps.sendAction params: {e}")))?;
            let resp = host
                .runtime
                .block_on(
                    client
                        .http_client
                        .send_mini_app_action(&token, bot_username, short_name, &req),
                )
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "cloudStorageGet" => {
            let token = host.require_token()?;
            let bot_username = opt_str(params, &["bot_username", "botUsername"])
                .ok_or_else(|| HostError::invalid_params("requires 'bot_username'"))?;
            let short_name = opt_str(params, &["short_name", "shortName"]).unwrap_or("app");
            let map = host
                .runtime
                .block_on(client.http_client.get_cloud_storage(&token, bot_username, short_name))
                .map_err(HostError::from_http)?;
            Ok(json!({ "items": map }))
        }

        "cloudStorageSet" => {
            let token = host.require_token()?;
            let bot_username = opt_str(params, &["bot_username", "botUsername"])
                .ok_or_else(|| HostError::invalid_params("requires 'bot_username'"))?;
            let short_name = opt_str(params, &["short_name", "shortName"]).unwrap_or("app");
            let key = opt_str(params, &["key"])
                .ok_or_else(|| HostError::invalid_params("requires 'key'"))?;
            let value = params.get("value").and_then(Value::as_str).unwrap_or("");
            host.runtime
                .block_on(
                    client
                        .http_client
                        .set_cloud_storage_item(&token, bot_username, short_name, key, value),
                )
                .map_err(HostError::from_http)?;
            Ok(json!({ "saved": true }))
        }

        "cloudStorageDelete" => {
            let token = host.require_token()?;
            let bot_username = opt_str(params, &["bot_username", "botUsername"])
                .ok_or_else(|| HostError::invalid_params("requires 'bot_username'"))?;
            let short_name = opt_str(params, &["short_name", "shortName"]).unwrap_or("app");
            let key = opt_str(params, &["key"])
                .ok_or_else(|| HostError::invalid_params("requires 'key'"))?;
            host.runtime
                .block_on(
                    client
                        .http_client
                        .delete_cloud_storage_item(&token, bot_username, short_name, key),
                )
                .map_err(HostError::from_http)?;
            Ok(json!({ "deleted": true }))
        }

        "listRecent" => {
            let token = host.require_token()?;
            let recent = host
                .runtime
                .block_on(client.http_client.list_recent_mini_apps(&token))
                .map_err(HostError::from_http)?;
            Ok(json!({ "apps": recent }))
        }

        "getWebMcpBridgeJs" => Ok(json!({
            "version": fabushi_harness::miniapp::FABUSHI_WEBMCP_BRIDGE_VERSION,
            "script": FABUSHI_WEBMCP_BRIDGE_JS,
        })),

        other => Err(HostError::invalid_params(format!(
            "Unsupported miniapps method: miniapps.{other}"
        ))),
    }
}

pub fn handle_scenes_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let client = host.client();
    let scenes = ScenesClient::new(client.http_client.clone());

    match sub {
        "list" => {
            let token = host.optional_token();
            let query = ScenesListQuery {
                tab: opt_str(params, &["tab"]).map(str::to_string),
                q: opt_str(params, &["q", "query"]).map(str::to_string),
                tag: opt_str(params, &["tag"]).map(str::to_string),
                author_bot_id: opt_i64(params, &["author_bot_id", "authorBotId"]),
                author_actor_id: opt_str(params, &["author_actor_id", "authorActorId"]).map(str::to_string),
                limit: opt_u64(params, &["limit"]).map(|v| v as u32),
                offset: opt_u64(params, &["offset"]).map(|v| v as u32),
            };
            let resp = host
                .runtime
                .block_on(scenes.list_scenes(token.as_deref(), &query))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "getBundle" => {
            let token = host.optional_token();
            let scene_id = opt_str(params, &["scene_id", "sceneId", "id"])
                .ok_or_else(|| HostError::invalid_params("scenes.getBundle requires 'scene_id'"))?;
            let slug = opt_str(params, &["slug"]).unwrap_or(scene_id).to_string();
            let title = opt_str(params, &["title"]).unwrap_or(&slug).to_string();
            let html = host
                .runtime
                .block_on(scenes.get_scene_html_bundle(token.as_deref(), scene_id))
                .map_err(HostError::from_http)?;
            let server = ensure_scene_server(host)?;
            server.register_dynamic_scene(DynamicSceneRegistration {
                slug: slug.clone(),
                title,
                html_bundle: html,
                video_url: opt_str(params, &["video_url", "videoUrl"]).map(str::to_string),
                cover_image_url: opt_str(params, &["cover_image_url", "coverImageUrl"]).map(str::to_string),
            });
            let interaction = parse_interaction_mode(
                opt_str(params, &["interaction", "interaction_mode", "interactive_mode", "mode"]),
                SceneInteractionMode::Browse,
            );
            let autoplay_tour = opt_bool(params, &["autoplay_tour", "autoplayTour", "auto_tour"])
                .unwrap_or(interaction == SceneInteractionMode::Browse);
            let muted = opt_bool(params, &["muted"]).unwrap_or(false);
            let dpr = parse_dpr_mode(opt_str(params, &["dpr", "perf_tier", "perfTier"]));
            let url = server.scene_url_with_options(
                &slug,
                false,
                SceneRuntimeUrlOptions {
                    mode: interaction,
                    autoplay_tour,
                    muted,
                    preload: false,
                    dpr,
                },
            );
            Ok(json!({
                "scene_id": scene_id,
                "slug": slug,
                "scene_url": url,
                "launch_url": url,
                "base_origin": server.base_origin(),
            }))
        }

        "prepareSwipeItem" => {
            let app_id = opt_str(params, &["app_id", "appId"])
                .ok_or_else(|| HostError::invalid_params("scenes.prepareSwipeItem requires 'app_id'"))?
                .trim();
            if app_id.is_empty() {
                return Err(HostError::invalid_params("scenes.prepareSwipeItem requires non-empty 'app_id'"));
            }
            let req_version = opt_str(params, &["version"]).map(str::trim).filter(|s| !s.is_empty());
            let req_sha256 = opt_str(params, &["sha256", "package_sha256", "packageSha256"])
                .map(str::trim)
                .filter(|s| !s.is_empty());
            let req_interaction = opt_str(
                params,
                &["interaction", "interaction_mode", "interactive_mode", "mode"],
            );
            let req_autoplay = opt_bool(params, &["autoplay_tour", "autoplayTour", "auto_tour"]);
            let muted = opt_bool(params, &["muted"]).unwrap_or(false);
            let dpr = parse_dpr_mode(opt_str(params, &["dpr", "perf_tier", "perfTier"]));

            let server = ensure_scene_server(host)?;
            let server_base = host.state.lock().server_url.trim_end_matches('/').to_string();
            let default_cover_url = (!server_base.is_empty())
                .then(|| format!("{server_base}/api/v1/fabushi/apps/packages/{app_id}/cover"));

            // 1. Installed `.fapp` bundle in plugin_installer (active)
            if app_id == FLAGSHIP_APP_ID && host.plugin_installer.get_installed(FLAGSHIP_APP_ID).is_none() {
                let _ = ensure_flagship_installed(host, true);
            }
            if let Some(rec) = host.plugin_installer.get_installed(app_id) {
                if rec.status == InstalledAppStatus::Active {
                    let interactive = rec.manifest.interactive.as_ref();
                    let tour = interactive.and_then(|i| i.tour.as_ref());
                    let tour_supported = tour.is_some_and(|t| t.supported);
                    let default_auto_tour = tour.is_some_and(|t| t.supported && t.auto_play_on_feed);
                    let default_mode = if default_auto_tour {
                        SceneInteractionMode::Browse
                    } else {
                        SceneInteractionMode::Explore
                    };
                    let mode = parse_interaction_mode(req_interaction, default_mode);
                    let autoplay_tour = req_autoplay.unwrap_or(
                        default_auto_tour && mode == SceneInteractionMode::Browse,
                    );
                    let url = if rec.manifest.entry.web_index.is_some() {
                        server.fapp_entry_url_with_options(
                            &rec.app_id,
                            SceneRuntimeUrlOptions {
                                mode,
                                autoplay_tour,
                                muted,
                                preload: false,
                                dpr,
                            },
                        )
                    } else {
                        rec.manifest
                            .entry
                            .fallback_web_url
                            .clone()
                            .unwrap_or_default()
                    };
                    let cover_url = interactive
                        .and_then(|i| i.cover_asset.as_deref())
                        .filter(|s| !s.trim().is_empty())
                        .map(|_| server.fapp_cover_url(&rec.app_id))
                        .or(default_cover_url);
                    return Ok(json!({
                        "app_id": rec.app_id,
                        "version": rec.version,
                        "distribution_kind": "fappBundle",
                        "launch_url": url,
                        "scene_url": url,
                        "base_origin": server.base_origin(),
                        "bridge_mode": "fabushi_host_v1",
                        "allowed_nav_origins": [],
                        "hydrated_ephemeral": false,
                        "tour_supported": tour_supported,
                        "auto_play_tour": autoplay_tour,
                        "controls_hint": interactive.and_then(|i| i.controls_hint.clone()),
                        "asset_kind": interactive.map(|i| i.asset_kind.as_str()).unwrap_or("ui_plugin"),
                        "render_engine": interactive.map(|i| i.render_engine.as_str()).unwrap_or("dom"),
                        "has_audio": interactive.is_some_and(|i| i.has_audio),
                        "cover_url": cover_url,
                    }));
                }
            }

            // 2. Locally installed HostedUrl Web App
            if let Some(hosted) = host.hosted_installer.get_installed(app_id) {
                let bridge_str = hosted.bridge_injection.as_str();
                let allowed = if hosted.allowed_nav_origins.is_empty() {
                    vec![hosted.canonical_origin.clone()]
                } else {
                    hosted.allowed_nav_origins.clone()
                };
                let cover_url = hosted
                    .manifest
                    .hosted_web
                    .as_ref()
                    .and_then(|hw| hw.icon_url.clone());
                return Ok(json!({
                    "app_id": hosted.app_id,
                    "version": hosted.version,
                    "distribution_kind": "hostedUrl",
                    "launch_url": hosted.launch_url,
                    "scene_url": hosted.launch_url,
                    "base_origin": hosted.canonical_origin,
                    "canonical_origin": hosted.canonical_origin,
                    "attribution_text": hosted.attribution_text,
                    "bridge_mode": bridge_str,
                    "allowed_nav_origins": allowed,
                    "hydrated_ephemeral": false,
                    "tour_supported": false,
                    "auto_play_tour": false,
                    "controls_hint": Value::Null,
                    "asset_kind": "web_game",
                    "render_engine": "dom",
                    "has_audio": false,
                    "cover_url": cover_url,
                }));
            }

            // 3. Remote catalog item: fetch metadata if needed, then hydrate ephemerally in RAM + SceneDiskCache
            let token = host.optional_token();
            let catalog_item = host
                .runtime
                .block_on(client.http_client.get_fapp_catalog_item(token.as_deref(), app_id))
                .ok();

            if let Some(ref item) = catalog_item {
                if item.distribution_kind == AppDistributionKind::HostedUrl {
                    let hw = item.hosted_web.as_ref().ok_or_else(|| {
                        HostError::new(
                            "invalid_manifest",
                            format!("HostedUrl catalog item `{app_id}` missing hostedWeb metadata"),
                            false,
                            None,
                        )
                    })?;
                    let bridge_str = match hw.bridge_injection {
                        gpui_telegram_proto::miniapp_package_contracts::HostedWebBridgeMode::None => "none",
                        gpui_telegram_proto::miniapp_package_contracts::HostedWebBridgeMode::CompatReadOnly => "compatReadOnly",
                    };
                    let allowed = if hw.allowed_nav_origins.is_empty() {
                        vec![hw.canonical_origin.clone()]
                    } else {
                        hw.allowed_nav_origins.clone()
                    };
                    return Ok(json!({
                        "app_id": item.id,
                        "version": item.version,
                        "distribution_kind": "hostedUrl",
                        "launch_url": hw.launch_url,
                        "scene_url": hw.launch_url,
                        "base_origin": hw.canonical_origin,
                        "canonical_origin": hw.canonical_origin,
                        "attribution_text": hw.attribution_text,
                        "bridge_mode": bridge_str,
                        "allowed_nav_origins": allowed,
                        "hydrated_ephemeral": false,
                        "tour_supported": false,
                        "auto_play_tour": false,
                        "controls_hint": Value::Null,
                        "asset_kind": "web_game",
                        "render_engine": "dom",
                        "has_audio": false,
                        "cover_url": hw.icon_url,
                    }));
                }
            }

            let target_version = req_version
                .map(str::to_string)
                .or_else(|| catalog_item.as_ref().map(|i| i.version.clone()))
                .ok_or_else(|| {
                    HostError::new(
                        "not_found",
                        format!("Unable to resolve version for swipe item `{app_id}`"),
                        true,
                        Some(404),
                    )
                })?;
            let target_sha256 = req_sha256
                .map(str::to_string)
                .or_else(|| catalog_item.as_ref().map(|i| i.sha256.clone()))
                .unwrap_or_default();
            let slug = catalog_item
                .as_ref()
                .map(|i| i.slug.clone())
                .unwrap_or_else(|| app_id.to_string());
            let parsed_manifest: Option<fabushi_harness::apps::FabushiAppManifestV1> = catalog_item
                .as_ref()
                .and_then(|i| i.manifest.as_ref())
                .and_then(|m| serde_json::to_value(m).ok())
                .and_then(|v| serde_json::from_value(v).ok());
            let parsed_interactive: Option<fabushi_harness::apps::interactive_spec::InteractivePluginSpec> =
                catalog_item
                    .as_ref()
                    .and_then(|i| i.interactive.as_ref())
                    .and_then(|spec| serde_json::to_value(spec).ok())
                    .and_then(|v| serde_json::from_value(v).ok())
                    .or_else(|| parsed_manifest.as_ref().and_then(|m| m.interactive.clone()));
            let category = catalog_item
                .as_ref()
                .map(|i| i.category.clone())
                .or_else(|| parsed_manifest.as_ref().map(|m| m.category.clone()));

            let already_mounted = server.has_ram_mounted_app(app_id)
                && server
                    .ram_mounted_app_version(app_id)
                    .as_deref()
                    .is_some_and(|v| v == target_version);

            if !already_mounted {
                let policy = host.plugin_policy.read().clone();
                let disk_cache = build_android_scene_disk_cache(host);
                let archive_fetcher = build_remote_archive_fetcher(Arc::clone(&client), token.clone());
                let stream_fetcher = build_remote_stream_fetcher(Arc::clone(&client), token);
                let mount_req = RemoteFappMountRequest {
                    app_id: app_id.to_string(),
                    version: target_version.clone(),
                    slug: slug.clone(),
                    package_sha256: target_sha256,
                    file_count: Some(2),
                    archive_size_bytes: None,
                    manifest: parsed_manifest.clone(),
                    interactive: parsed_interactive.clone(),
                    category: category.clone(),
                    verification_policy: policy,
                    archive_fetcher: Some(archive_fetcher),
                    stream_fetcher: Some(stream_fetcher),
                    disk_cache: Some(disk_cache),
                };
                host.runtime
                    .block_on(server.hydrate_remote_fapp(mount_req))
                    .map_err(|e| {
                        HostError::new(
                            "swipe_hydrate_failed",
                            format!("Failed hydrating swipe item `{app_id}@{target_version}`: {e}"),
                            true,
                            None,
                        )
                    })?;
            }

            server.set_ram_pinned_apps(&[app_id]);

            let tour = parsed_interactive.as_ref().and_then(|i| i.tour.as_ref());
            let tour_supported = tour.is_some_and(|t| t.supported);
            let default_auto_tour = tour.is_some_and(|t| t.supported && t.auto_play_on_feed);
            let default_mode = if default_auto_tour {
                SceneInteractionMode::Browse
            } else {
                SceneInteractionMode::Explore
            };
            let mode = parse_interaction_mode(req_interaction, default_mode);
            let autoplay_tour = req_autoplay.unwrap_or(
                default_auto_tour && mode == SceneInteractionMode::Browse,
            );
            let url = server.fapp_entry_url_with_options(
                app_id,
                SceneRuntimeUrlOptions {
                    mode,
                    autoplay_tour,
                    muted,
                    preload: false,
                    dpr,
                },
            );
            let cover_url = parsed_interactive
                .as_ref()
                .and_then(|i| i.cover_asset.as_deref())
                .filter(|s| !s.trim().is_empty())
                .map(|_| server.fapp_cover_url(app_id))
                .or(default_cover_url);

            Ok(json!({
                "app_id": app_id,
                "version": target_version,
                "distribution_kind": "fappBundle",
                "launch_url": url,
                "scene_url": url,
                "base_origin": server.base_origin(),
                "bridge_mode": "fabushi_host_v1",
                "allowed_nav_origins": [],
                "hydrated_ephemeral": true,
                "tour_supported": tour_supported,
                "auto_play_tour": autoplay_tour,
                "controls_hint": parsed_interactive.as_ref().and_then(|i| i.controls_hint.clone()),
                "asset_kind": parsed_interactive.as_ref().map(|i| i.asset_kind.as_str()).unwrap_or("scene3d"),
                "render_engine": parsed_interactive.as_ref().map(|i| i.render_engine.as_str()).unwrap_or("three_js"),
                "has_audio": parsed_interactive.as_ref().is_some_and(|i| i.has_audio),
                "cover_url": cover_url,
            }))
        }

        "swipeFeed" => {
            let token = host.optional_token();
            let server = ensure_scene_server(host)?;
            let server_base = client.http_client.base_url.trim_end_matches('/').to_string();
            let mut feed_items: Vec<Value> = Vec::new();
            let mut seen_app_ids: HashSet<String> = HashSet::new();

            // 1. Locally installed UI-capable `.fapp` plugins (flagship Global Dharma first!)
            let mut installed = host.plugin_installer.list_installed();
            installed.sort_by(|a, b| {
                let a_flag = a.app_id == FLAGSHIP_APP_ID;
                let b_flag = b.app_id == FLAGSHIP_APP_ID;
                b_flag
                    .cmp(&a_flag)
                    .then_with(|| b.updated_at_ms.cmp(&a.updated_at_ms))
            });
            for rec in installed {
                if rec.status != InstalledAppStatus::Active || !rec.manifest.is_swipe_feed_eligible() {
                    continue;
                }
                seen_app_ids.insert(rec.app_id.clone());
                let interactive = rec.manifest.interactive.as_ref();
                let tour = interactive.and_then(|i| i.tour.as_ref());
                let auto_tour = tour.is_some_and(|t| t.supported && t.auto_play_on_feed);
                let mode = if auto_tour {
                    SceneInteractionMode::Browse
                } else {
                    SceneInteractionMode::Explore
                };
                let launch_url = if rec.manifest.entry.web_index.is_some() {
                    Some(server.fapp_entry_url(&rec.app_id, mode, auto_tour))
                } else {
                    rec.manifest.entry.fallback_web_url.clone()
                };
                let cover_url = interactive
                    .and_then(|i| i.cover_asset.as_deref())
                    .filter(|s| !s.trim().is_empty())
                    .map(|_| server.fapp_cover_url(&rec.app_id))
                    .or_else(|| {
                        (!server_base.is_empty()).then(|| {
                            format!("{server_base}/api/v1/fabushi/apps/packages/{}/cover", rec.app_id)
                        })
                    });
                feed_items.push(json!({
                    "id": format!("plugin:{}", rec.app_id),
                    "source_kind": "installed_plugin",
                    "app_id": rec.app_id,
                    "slug": rec.slug,
                    "title": rec.name,
                    "description": rec.manifest.description,
                    "version": rec.version,
                    "sha256": rec.package_sha256,
                    "category": rec.manifest.category,
                    "distribution_kind": "fappBundle",
                    "bridge_mode": "fabushi_host_v1",
                    "allowed_nav_origins": [],
                    "hosted_launch_url": Value::Null,
                    "installed": true,
                    "launch_url": launch_url,
                    "interactive": rec.manifest.interactive,
                    "asset_kind": interactive.map(|i| i.asset_kind.as_str()).unwrap_or("ui_plugin"),
                    "render_engine": interactive.map(|i| i.render_engine.as_str()).unwrap_or("dom"),
                    "has_audio": interactive.is_some_and(|i| i.has_audio),
                    "tour_supported": tour.is_some_and(|t| t.supported),
                    "auto_play_tour": auto_tour,
                    "controls_hint": interactive.and_then(|i| i.controls_hint.clone()),
                    "companion_bot_username": rec.manifest.compat.as_ref().and_then(|c| c.bot_username.clone()),
                    "cover_url": cover_url,
                }));
            }

            // 1b. Locally installed HostedUrl Web Apps
            for hosted in host.hosted_installer.list_installed() {
                if hosted.status != InstalledAppStatus::Active || seen_app_ids.contains(&hosted.app_id) {
                    continue;
                }
                seen_app_ids.insert(hosted.app_id.clone());
                let allowed = if hosted.allowed_nav_origins.is_empty() {
                    vec![hosted.canonical_origin.clone()]
                } else {
                    hosted.allowed_nav_origins.clone()
                };
                let cover_url = hosted
                    .manifest
                    .hosted_web
                    .as_ref()
                    .and_then(|hw| hw.icon_url.clone());
                feed_items.push(json!({
                    "id": format!("hosted:{}", hosted.app_id),
                    "source_kind": "hosted_web_game",
                    "app_id": hosted.app_id,
                    "slug": hosted.slug,
                    "title": hosted.name,
                    "description": hosted.manifest.description,
                    "version": hosted.version,
                    "category": hosted.manifest.category,
                    "distribution_kind": "hostedUrl",
                    "bridge_mode": hosted.bridge_injection.as_str(),
                    "allowed_nav_origins": allowed,
                    "hosted_launch_url": hosted.launch_url,
                    "installed": true,
                    "launch_url": hosted.launch_url,
                    "interactive": Value::Null,
                    "asset_kind": "web_game",
                    "render_engine": "dom",
                    "has_audio": false,
                    "tour_supported": false,
                    "auto_play_tour": false,
                    "controls_hint": Value::Null,
                    "cover_url": cover_url,
                }));
            }

            // 2. Public catalog interactive `.fapp` & `hostedUrl` items (NO platform=android filter!)
            let catalog_query = FappCatalogQuery::default();
            if let Ok(cat) = host.runtime.block_on(
                client
                    .http_client
                    .list_fapp_catalog_filtered(token.as_deref(), &catalog_query, None),
            ) {
                for item in cat.items {
                    if seen_app_ids.contains(&item.id) || !item.is_swipe_feed_eligible() {
                        continue;
                    }
                    seen_app_ids.insert(item.id.clone());
                    let interactive = item.interactive.as_ref();
                    let tour = interactive.and_then(|i| i.tour.as_ref());
                    let auto_tour = tour.is_some_and(|t| t.supported && t.auto_play_on_feed);
                    let is_hosted = item.distribution_kind == AppDistributionKind::HostedUrl;
                    let hosted_launch_url = is_hosted
                        .then(|| item.hosted_web.as_ref().map(|h| h.launch_url.clone()))
                        .flatten();
                    let allowed_nav_origins: Vec<String> = if is_hosted {
                        item.hosted_web
                            .as_ref()
                            .map(|h| {
                                if h.allowed_nav_origins.is_empty() {
                                    vec![h.canonical_origin.clone()]
                                } else {
                                    h.allowed_nav_origins.clone()
                                }
                            })
                            .unwrap_or_default()
                    } else {
                        Vec::new()
                    };
                    let bridge_mode = if is_hosted {
                        match item.hosted_web.as_ref().map(|h| h.bridge_injection) {
                            Some(gpui_telegram_proto::miniapp_package_contracts::HostedWebBridgeMode::CompatReadOnly) => "compatReadOnly",
                            _ => "none",
                        }
                    } else {
                        "fabushi_host_v1"
                    };
                    let cover_url = if is_hosted {
                        item.hosted_web.as_ref().and_then(|h| h.icon_url.clone())
                    } else {
                        Some(format!(
                            "{server_base}/api/v1/fabushi/apps/packages/{}/cover",
                            item.id
                        ))
                    };
                    feed_items.push(json!({
                        "id": format!("catalog:{}", item.id),
                        "source_kind": if is_hosted { "hosted_web_game" } else { "catalog_plugin" },
                        "app_id": item.id,
                        "slug": item.slug,
                        "title": item.name,
                        "description": item.description,
                        "version": item.version,
                        "sha256": item.sha256,
                        "category": item.category,
                        "distribution_kind": if is_hosted { "hostedUrl" } else { "fappBundle" },
                        "bridge_mode": bridge_mode,
                        "allowed_nav_origins": allowed_nav_origins,
                        "hosted_launch_url": hosted_launch_url,
                        "installed": false,
                        "launch_url": hosted_launch_url,
                        "interactive": item.interactive,
                        "asset_kind": if is_hosted {
                            "web_game"
                        } else {
                            interactive.map(|i| i.asset_kind.as_str()).unwrap_or("scene3d")
                        },
                        "render_engine": if is_hosted {
                            "dom"
                        } else {
                            interactive.map(|i| i.render_engine.as_str()).unwrap_or("three_js")
                        },
                        "has_audio": interactive.is_some_and(|i| i.has_audio),
                        "tour_supported": tour.is_some_and(|t| t.supported),
                        "auto_play_tour": auto_tour,
                        "controls_hint": interactive.and_then(|i| i.controls_hint.clone()),
                        "cover_url": cover_url,
                    }));
                }
            }

            // 3. Published Code Scenes from `/api/v1/fabushi/scenes` (graceful offline fallback)
            let scene_q = ScenesListQuery {
                limit: Some(30),
                ..ScenesListQuery::default()
            };
            if let Ok(sc_resp) = host.runtime.block_on(scenes.list_scenes(token.as_deref(), &scene_q)) {
                for sc in sc_resp.scenes {
                    feed_items.push(json!({
                        "id": format!("scene:{}", sc.id),
                        "source_kind": "code_scene",
                        "scene_id": sc.id,
                        "slug": sc.slug,
                        "title": sc.title,
                        "description": sc.description,
                        "category": "scene3d",
                        "distribution_kind": "codeScene",
                        "bridge_mode": "scene_host",
                        "allowed_nav_origins": [],
                        "hosted_launch_url": Value::Null,
                        "installed": false,
                        "asset_kind": "scene3d",
                        "render_engine": sc.runtime_kind,
                        "has_audio": false,
                        "tour_supported": true,
                        "auto_play_tour": true,
                        "controls_hint": sc.controls_hint,
                        "like_count": sc.likes_count,
                        "bookmark_count": sc.bookmarks_count,
                        "viewer_liked": sc.liked_by_me,
                        "viewer_bookmarked": sc.bookmarked_by_me,
                        "author_name": sc.author_name,
                        "author_bot_id": sc.author_bot_id,
                        "cover_url": sc.cover_image_url,
                    }));
                }
            }

            Ok(json!({
                "items": feed_items,
                "base_origin": server.base_origin(),
            }))
        }

        "like" => {
            let token = host.require_token()?;
            let scene_id = opt_str(params, &["scene_id", "sceneId", "id"])
                .ok_or_else(|| HostError::invalid_params("scenes.like requires 'scene_id'"))?;
            let resp = host
                .runtime
                .block_on(scenes.toggle_like(&token, scene_id))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "bookmark" => {
            let token = host.require_token()?;
            let scene_id = opt_str(params, &["scene_id", "sceneId", "id"])
                .ok_or_else(|| HostError::invalid_params("scenes.bookmark requires 'scene_id'"))?;
            let resp = host
                .runtime
                .block_on(scenes.toggle_bookmark(&token, scene_id))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "view" => {
            let token = host.optional_token();
            let scene_id = opt_str(params, &["scene_id", "sceneId", "id"])
                .ok_or_else(|| HostError::invalid_params("scenes.view requires 'scene_id'"))?;
            let resp = host
                .runtime
                .block_on(scenes.record_view(token.as_deref(), scene_id))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "commentsList" => {
            let token = host.optional_token();
            let scene_id = opt_str(params, &["scene_id", "sceneId", "id"])
                .ok_or_else(|| HostError::invalid_params("scenes.commentsList requires 'scene_id'"))?;
            let resp = host
                .runtime
                .block_on(scenes.list_comments(token.as_deref(), scene_id))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "commentAdd" => {
            let token = host.require_token()?;
            let scene_id = opt_str(params, &["scene_id", "sceneId", "id"])
                .ok_or_else(|| HostError::invalid_params("scenes.commentAdd requires 'scene_id'"))?;
            let body = opt_str(params, &["body", "text"])
                .ok_or_else(|| HostError::invalid_params("scenes.commentAdd requires 'body'"))?;
            let resp = host
                .runtime
                .block_on(scenes.create_comment(&token, scene_id, body))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "pollBridgeEvents" => {
            let mut q = host.scene_events.lock();
            let drained: Vec<Value> = q.drain(..).collect();
            Ok(json!({ "events": drained }))
        }

        other => Err(HostError::invalid_params(format!(
            "Unsupported scenes method: scenes.{other}"
        ))),
    }
}

/// Parses `moderation.report` params accepting both canonical `ModerationContentDomain` /
/// `ReportReasonCategory` wire values and legacy/shorthand aliases (`fapp_app`, `spam`, `nsfw`,
/// `harassment`, `scam`, `copyright`, `malware`, `illegal`, `misinformation`, etc.).
pub fn parse_moderation_report_request(
    params: &Value,
) -> Result<SubmitContentReportRequest, HostError> {
    let raw_domain = opt_str(params, &["domain", "target_kind", "targetKind"])
        .ok_or_else(|| HostError::invalid_params("moderation.report requires 'domain'"))?;
    let domain = ModerationContentDomain::parse(raw_domain)
        .or_else(|| {
            match raw_domain
                .trim()
                .to_ascii_lowercase()
                .replace('-', "_")
                .as_str()
            {
                "fapp_app" | "plugin" | "hosted_app" | "hosted_web" | "hosted_web_game"
                | "catalog_plugin" | "installed_plugin" => Some(ModerationContentDomain::MiniApp),
                "bot" | "agent" | "skill" => Some(ModerationContentDomain::MarketplaceApp),
                _ => None,
            }
        })
        .ok_or_else(|| {
            HostError::invalid_params(format!("Unsupported moderation.report domain `{raw_domain}`"))
        })?;

    let target_id = opt_str(params, &["target_id", "targetId", "id"])
        .ok_or_else(|| HostError::invalid_params("moderation.report requires 'target_id'"))?
        .to_string();

    let reason_category = match opt_str(params, &["reason_category", "reasonCategory", "reason"]) {
        Some(raw) => ReportReasonCategory::parse(raw)
            .or_else(|| {
                match raw
                    .trim()
                    .to_ascii_lowercase()
                    .replace('-', "_")
                    .as_str()
                {
                    "misinformation" | "disinformation" => Some(ReportReasonCategory::ScamOrFraud),
                    "spam" => Some(ReportReasonCategory::SpamOrLowQuality),
                    "nsfw" | "violence" => Some(ReportReasonCategory::NsfwOrViolence),
                    "harassment" | "hate" => Some(ReportReasonCategory::HarassmentOrHate),
                    "scam" | "fraud" => Some(ReportReasonCategory::ScamOrFraud),
                    "copyright" => Some(ReportReasonCategory::CopyrightOrImpersonation),
                    "malware" | "privacy" => Some(ReportReasonCategory::MalwareOrPrivacy),
                    "illegal" => Some(ReportReasonCategory::IllegalOrHarmful),
                    _ => None,
                }
            })
            .unwrap_or(ReportReasonCategory::Other),
        None => ReportReasonCategory::Other,
    };

    let reason_detail = opt_str(params, &["reason_detail", "reasonDetail", "detail"])
        .unwrap_or("")
        .to_string();

    let evidence_urls: Vec<String> = params
        .get("evidence_urls")
        .or_else(|| params.get("evidenceUrls"))
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string)
                .collect()
        })
        .unwrap_or_default();

    Ok(SubmitContentReportRequest {
        domain,
        target_id,
        reason_category,
        reason_detail,
        evidence_urls,
    })
}

pub fn handle_moderation_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let client = host.client();

    match sub {
        "report" => {
            let token = host.require_token()?;
            let req = parse_moderation_report_request(params)?;
            let resp = host
                .runtime
                .block_on(client.http_client.submit_content_report(&token, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }
        "listModels" => {
            let token = host.optional_token();
            let resp = host
                .runtime
                .block_on(client.http_client.list_official_moderation_models(token.as_deref()))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }
        "myReports" => {
            let token = host.require_token()?;
            let limit = opt_u64(params, &["limit"]).map(|v| v as u32);
            let resp = host
                .runtime
                .block_on(client.http_client.list_my_content_reports(&token, limit))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }
        other => Err(HostError::invalid_params(format!(
            "Unsupported moderation method: moderation.{other}"
        ))),
    }
}

/// Legacy compatibility bridge for `MiniAppPlatformBridge.kt` (`platform.request`), mapping
/// `/v1/marketplace/added` and `/v1/auth/plugin-token` onto local plugin installer & server APIs.
pub fn handle_platform_request_compat(host: &AndroidHost, params: &Value) -> HostResult {
    let path = opt_str(params, &["path"]).unwrap_or("");
    if path == "/v1/marketplace/added" {
        let items: Vec<Value> = host
            .plugin_installer
            .list_installed()
            .into_iter()
            .map(|r| {
                json!({
                    "pluginId": r.app_id,
                    "displayName": r.name,
                    "version": r.version,
                    "status": format!("{:?}", r.status).to_ascii_lowercase(),
                })
            })
            .collect();
        return Ok(json!({ "items": items }));
    }
    if path == "/v1/auth/plugin-token" {
        return Err(HostError::new(
            "not_configured",
            "Delegated legacy plugin tokens are superseded by signed fabushi.host.v1 + ES256 entitlements",
            false,
            Some(501),
        ));
    }
    Err(HostError::new(
        "not_configured",
        format!("Unsupported legacy platform.request path: {path}"),
        false,
        Some(501),
    ))
}
