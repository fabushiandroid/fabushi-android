//! Chats, Folders, Contacts (`chats.*` — 26 RPCs) and Messages, Media, Polls,
//! Scheduled & Side Chats (`messages.*` — 21 RPCs) backed directly by Desktop `HttpClient`
//! + `LocalStore` + `HermesClient`.

use gpui_telegram_client::cache::sqlite_cache::{PersistedSideChatMessage, PersistedSideChatThread};
use gpui_telegram_client::net::hermes_client::HermesTurnRequest;
use gpui_telegram_client::net::http_client::{AddContactHttpRequest, ChatSummary, HistoricalMessage};
use gpui_telegram_client::net::m2_dtos::{DeleteMessagesScopedRequest, ForwardMessagesRequest};
use gpui_telegram_proto::contracts::{
    ChatFolderDto, CreateChatRequest, CreatePollHttpRequest, DraftDto, EditMessageHttpRequest,
    ReactionHttpRequest, ReadChatHttpRequest,
    SendMessageHttpRequest as ProtoSendMessageHttpRequest,
};
use gpui_telegram_proto::message::{MessageContent, MessageEntity};
use reqwest::Method;
use serde_json::{Value, json};
use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;

use crate::plugins::resolve_installed_fapp_for_bot;
use crate::state::{AndroidHost, HostError, HostResult, opt_bool, opt_i64, opt_str, opt_u64};

fn parse_u64_vec(params: &Value, key: &str) -> Vec<u64> {
    params
        .get(key)
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(|v| v.as_u64().or_else(|| v.as_i64().filter(|n| *n >= 0).map(|n| n as u64)))
                .collect()
        })
        .unwrap_or_default()
}

fn parse_i64_vec(params: &Value, key: &str) -> Vec<i64> {
    params
        .get(key)
        .and_then(Value::as_array)
        .map(|arr| arr.iter().filter_map(Value::as_i64).collect())
        .unwrap_or_default()
}

fn parse_string_vec(params: &Value, key: &str) -> Vec<String> {
    params
        .get(key)
        .and_then(Value::as_array)
        .map(|arr| arr.iter().filter_map(Value::as_str).map(str::to_string).collect())
        .unwrap_or_default()
}

/// Accepts either canonical tagged `MessageContent` JSON or flat Kotlin media payloads
/// (`{"type": "image"|"photo"|"video"|"voice"|"audio"|"file"|"document", "file_id", "text"|"caption"}`).
fn parse_message_content(val: &Value) -> Option<MessageContent> {
    if let Ok(native) = serde_json::from_value::<MessageContent>(val.clone()) {
        return Some(native);
    }
    let kind = opt_str(val, &["type"])?.to_ascii_lowercase();
    let file_id = opt_str(val, &["file_id", "media_file_id", "media_id"])?.to_string();
    let caption = opt_str(val, &["caption", "text"]).map(str::to_string);
    match kind.as_str() {
        "image" | "photo" => Some(MessageContent::Photo {
            file_id,
            caption,
            width: opt_u64(val, &["width"]).unwrap_or(0) as u32,
            height: opt_u64(val, &["height"]).unwrap_or(0) as u32,
        }),
        "video" => Some(MessageContent::Video {
            file_id,
            duration: opt_u64(val, &["duration", "duration_secs"]).unwrap_or(0) as u32,
            width: opt_u64(val, &["width"]).unwrap_or(0) as u32,
            height: opt_u64(val, &["height"]).unwrap_or(0) as u32,
            caption,
        }),
        "voice" | "audio" => Some(MessageContent::Audio {
            file_id,
            duration: opt_u64(val, &["duration", "duration_secs"]).unwrap_or(0) as u32,
            title: opt_str(val, &["title"]).map(str::to_string),
            performer: opt_str(val, &["performer"]).map(str::to_string),
            caption,
        }),
        "file" | "document" => Some(MessageContent::Document {
            file_id,
            file_name: opt_str(val, &["file_name", "fileName"]).unwrap_or("file.bin").to_string(),
            mime_type: opt_str(val, &["mime_type", "mimeType"])
                .unwrap_or("application/octet-stream")
                .to_string(),
            size_bytes: opt_u64(val, &["size_bytes", "sizeBytes"]).unwrap_or(0),
            caption,
        }),
        _ => None,
    }
}

pub fn handle_chats_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let token = host.require_token()?;
    let client = host.client();

    match sub {
        "list" => {
            // Fetch rich chat DTOs (preserving peer_user_id, peer_username, menu_button_*,
            // has_mini_app, bot_short_name, is_pinned/muted/archived) alongside bot registries
            // and installed miniapps so every bot (especially 全球法布施 @fabushi_bot) gets its
            // exact Desktop-aligned "打开应用" entry point!
            let (rich_res, bots_res, my_bots_res, miniapps_res) = host.runtime.block_on(async {
                tokio::join!(
                    client.hermes.list_chats_rich(&token),
                    client.http_client.list_fabushi_bots(&token),
                    client.http_client.list_my_bots(&token),
                    client.http_client.list_installed_mini_apps(&token),
                )
            });

            let rich_chats = match rich_res {
                Ok(list) => list,
                Err(_) => {
                    let basic = host
                        .runtime
                        .block_on(client.http_client.get_chats(&token))
                        .map_err(HostError::from_http)?;
                    client.local_store.replace_cached_dialog_summaries(&basic);
                    return Ok(json!({ "chats": basic }));
                }
            };

            let fabushi_bots = bots_res.unwrap_or_default();
            let my_bots = my_bots_res.unwrap_or_default();
            let installed_miniapps = miniapps_res.unwrap_or_default();

            let mut bot_by_username: HashMap<String, &gpui_telegram_proto::miniapp_contracts::BotRegistryEntry> =
                HashMap::new();
            let mut bot_by_id: HashMap<u64, &gpui_telegram_proto::miniapp_contracts::BotRegistryEntry> =
                HashMap::new();
            for b in &my_bots {
                let u = b.username.trim().trim_start_matches('@').to_ascii_lowercase();
                if !u.is_empty() {
                    bot_by_username.insert(u, b);
                }
                if b.bot_user_id > 0 {
                    bot_by_id.insert(b.bot_user_id as u64, b);
                }
            }
            let mut fab_by_chat: HashMap<i64, &gpui_telegram_proto::miniapp_contracts::FabushiBotSummaryDto> =
                HashMap::new();
            for fb in &fabushi_bots {
                if let Some(cid) = fb.companion_chat_id {
                    fab_by_chat.insert(cid, fb);
                }
            }

            // Persist basic dialog summary cache for instant cold-start hydration
            let cache_summaries: Vec<ChatSummary> = rich_chats
                .iter()
                .map(|rc| ChatSummary {
                    chat_id: rc.chat_id.max(0) as u64,
                    title: rc.title.clone(),
                    chat_type: rc.chat_type as u8,
                    unread_count: rc.unread_count,
                    last_message: rc.last_message.clone(),
                    is_group: Some(rc.is_group),
                    is_bot: Some(rc.is_bot || rc.chat_type == 4),
                    avatar_color: None,
                    updated_at: None,
                })
                .collect();
            client.local_store.replace_cached_dialog_summaries(&cache_summaries);

            let enriched: Vec<Value> = rich_chats
                .into_iter()
                .map(|rc| {
                    let mut val = serde_json::to_value(&rc).unwrap_or_else(|_| json!({}));
                    let fab_match = fab_by_chat.get(&rc.chat_id).copied();
                    let raw_username = rc
                        .peer_username
                        .as_deref()
                        .or(rc.username.as_deref())
                        .or_else(|| fab_match.map(|f| f.username.as_str()))
                        .map(|s| s.trim().trim_start_matches('@').to_string())
                        .filter(|s| !s.is_empty());
                    let peer_uid = rc
                        .peer_user_id
                        .or_else(|| fab_match.map(|f| f.bot_user_id.max(0) as u64));
                    let reg_match = raw_username
                        .as_deref()
                        .and_then(|u| bot_by_username.get(&u.to_ascii_lowercase()).copied())
                        .or_else(|| peer_uid.and_then(|id| bot_by_id.get(&id).copied()));

                    let is_bot = rc.is_bot
                        || rc.chat_type == 4
                        || fab_match.is_some()
                        || reg_match.is_some()
                        || raw_username
                            .as_deref()
                            .is_some_and(|u| u.to_ascii_lowercase().ends_with("bot"));

                    let title_lower = rc.title.to_ascii_lowercase();
                    let is_global_dharma_title = rc.title.contains("全球法布施")
                        || title_lower.contains("global dharma")
                        || raw_username
                            .as_deref()
                            .is_some_and(|u| u.eq_ignore_ascii_case("fabushi_bot"));

                    let effective_username = raw_username.clone().or_else(|| {
                        if is_global_dharma_title {
                            Some("fabushi_bot".to_string())
                        } else {
                            None
                        }
                    });

                    let matched_miniapp = effective_username.as_deref().and_then(|u| {
                        installed_miniapps
                            .iter()
                            .find(|a| a.bot_username.trim().trim_start_matches('@').eq_ignore_ascii_case(u))
                    });

                    let menu_button_type = reg_match
                        .map(|b| b.menu_button_type.clone())
                        .filter(|s| !s.trim().is_empty())
                        .or_else(|| {
                            if rc.menu_button_url.as_deref().is_some_and(|u| !u.trim().is_empty())
                                || rc.has_mini_app
                                || is_global_dharma_title
                            {
                                Some("web_app".to_string())
                            } else {
                                None
                            }
                        });
                    let menu_button_text = rc
                        .menu_button_text
                        .clone()
                        .filter(|s| !s.trim().is_empty())
                        .or_else(|| reg_match.map(|b| b.menu_button_text.clone()).filter(|s| !s.trim().is_empty()))
                        .or_else(|| matched_miniapp.map(|a| a.title.clone()).filter(|s| !s.trim().is_empty()));
                    let menu_button_url = rc
                        .menu_button_url
                        .clone()
                        .filter(|s| !s.trim().is_empty())
                        .or_else(|| reg_match.map(|b| b.menu_button_url.clone()).filter(|s| !s.trim().is_empty()))
                        .or_else(|| matched_miniapp.map(|a| a.web_url.clone()).filter(|s| !s.trim().is_empty()));
                    let short_name = rc
                        .bot_short_name
                        .clone()
                        .filter(|s| !s.trim().is_empty())
                        .or_else(|| reg_match.map(|b| b.main_app_short_name.clone()).filter(|s| !s.trim().is_empty()))
                        .or_else(|| matched_miniapp.map(|a| a.short_name.clone()).filter(|s| !s.trim().is_empty()))
                        .or_else(|| if is_global_dharma_title { Some("fabushi".to_string()) } else { None });

                    let linked_fapp = resolve_installed_fapp_for_bot(
                        host,
                        effective_username.as_deref(),
                        short_name.as_deref(),
                    );
                    let linked_fapp_app_id = linked_fapp.as_ref().map(|r| r.app_id.clone());

                    let has_mini_app = rc.has_mini_app
                        || reg_match.is_some_and(|b| b.has_main_app)
                        || menu_button_type.as_deref().is_some_and(|t| t.eq_ignore_ascii_case("web_app"))
                        || menu_button_url.is_some()
                        || matched_miniapp.is_some()
                        || linked_fapp_app_id.is_some();

                    let main_app_uri = if let (Some(u), Some(s)) = (&effective_username, &short_name) {
                        Some(format!("gpui-miniapp://{u}/{s}"))
                    } else if let Some(ref fapp_id) = linked_fapp_app_id {
                        Some(format!("fabushi-app://{fapp_id}/ui/web/index.html"))
                    } else {
                        menu_button_url.clone()
                    };

                    if let Some(obj) = val.as_object_mut() {
                        obj.insert("is_bot".to_string(), json!(is_bot));
                        if let Some(uid) = peer_uid {
                            obj.insert("peer_user_id".to_string(), json!(uid));
                        }
                        if let Some(ref u) = effective_username {
                            obj.insert("username".to_string(), json!(u));
                            obj.insert("peer_username".to_string(), json!(u));
                        }
                        if let Some(ref fb) = fab_match {
                            obj.insert("peer_agent_id".to_string(), json!(fb.agent_id));
                            obj.insert("peer_avatar_shape".to_string(), json!(fb.avatar_shape));
                            obj.insert("peer_avatar_color".to_string(), json!(fb.avatar_color));
                        }
                        obj.insert("has_mini_app".to_string(), json!(has_mini_app));
                        obj.insert("menu_button_type".to_string(), json!(menu_button_type));
                        obj.insert("menu_button_text".to_string(), json!(menu_button_text));
                        obj.insert("menu_button_url".to_string(), json!(menu_button_url));
                        obj.insert("bot_short_name".to_string(), json!(short_name));
                        obj.insert("main_app_uri".to_string(), json!(main_app_uri));
                        obj.insert("linked_fapp_app_id".to_string(), json!(linked_fapp_app_id));
                    }
                    val
                })
                .collect();

            Ok(json!({ "chats": enriched }))
        }
        "get" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.get requires 'chat_id'"))?;
            let detail = host
                .runtime
                .block_on(client.http_client.get_chat(&token, chat_id))
                .map_err(HostError::from_http)?;
            serde_json::to_value(detail).map_err(|e| HostError::internal(e.to_string()))
        }
        "createDirect" => {
            let mut peer_user_id = opt_u64(params, &["peer_user_id", "peerUserId"]);
            let username = opt_str(params, &["username"]).map(str::to_string);
            if peer_user_id.is_none() {
                if let Some(ref uname) = username {
                    if let Ok(resolved) = host
                        .runtime
                        .block_on(client.http_client.resolve_peer_typed(&token, uname))
                    {
                        if let Ok(val) = serde_json::to_value(&resolved) {
                            peer_user_id = val
                                .get("user_id")
                                .or_else(|| val.get("id"))
                                .and_then(Value::as_u64);
                        }
                    }
                }
            }
            let title = username
                .clone()
                .or_else(|| peer_user_id.map(|id| format!("User {id}")))
                .unwrap_or_else(|| "Direct Chat".to_string());
            let req = CreateChatRequest {
                title,
                chat_type: Some(json!("direct")),
                peer_user_id,
                username,
                about: None,
                is_forum: false,
                member_ids: peer_user_id.into_iter().collect(),
                member_usernames: Vec::new(),
                client_nonce: Some(host.next_positive_nonce(None).to_string()),
            };
            let created = host
                .runtime
                .block_on(client.http_client.create_chat(&token, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(created).map_err(|e| HostError::internal(e.to_string()))
        }
        "createGroup" => {
            let title = opt_str(params, &["title"])
                .ok_or_else(|| HostError::invalid_params("chats.createGroup requires 'title'"))?;
            let member_ids = parse_u64_vec(params, "member_ids");
            let is_channel = opt_bool(params, &["is_channel", "isChannel"]).unwrap_or(false);
            let description = opt_str(params, &["description", "about"]).map(str::to_string);
            if is_channel {
                let req = CreateChatRequest {
                    title: title.to_string(),
                    chat_type: Some(json!("channel")),
                    peer_user_id: None,
                    username: None,
                    about: description,
                    is_forum: false,
                    member_ids,
                    member_usernames: Vec::new(),
                    client_nonce: Some(host.next_positive_nonce(None).to_string()),
                };
                let created = host
                    .runtime
                    .block_on(client.http_client.create_chat(&token, &req))
                    .map_err(HostError::from_http)?;
                serde_json::to_value(created).map_err(|e| HostError::internal(e.to_string()))
            } else {
                let created = host
                    .runtime
                    .block_on(client.http_client.create_group_with_options_token(
                        &token,
                        title,
                        member_ids,
                        Vec::new(),
                        description,
                        None,
                    ))
                    .map_err(HostError::from_http)?;
                serde_json::to_value(created).map_err(|e| HostError::internal(e.to_string()))
            }
        }
        "updateInfo" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.updateInfo requires 'chat_id'"))?;
            let title = opt_str(params, &["title"]);
            let about = opt_str(params, &["description", "about"]);
            host.runtime
                .block_on(client.http_client.update_chat_info(&token, chat_id, title, about))
                .map_err(HostError::from_http)?;
            let detail = host
                .runtime
                .block_on(client.http_client.get_chat(&token, chat_id))
                .map_err(HostError::from_http)?;
            serde_json::to_value(detail).map_err(|e| HostError::internal(e.to_string()))
        }
        "delete" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.delete requires 'chat_id'"))?;
            host.runtime
                .block_on(client.http_client.delete_chat(&token, chat_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "deleted": true }))
        }
        "clearHistory" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.clearHistory requires 'chat_id'"))?;
            host.runtime
                .block_on(client.http_client.clear_chat_history(&token, chat_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "cleared": true }))
        }
        "leave" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.leave requires 'chat_id'"))?;
            host.runtime
                .block_on(client.http_client.leave_or_delete_chat(&token, chat_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "left": true }))
        }
        "setPinned" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.setPinned requires 'chat_id'"))?;
            let pinned = opt_bool(params, &["pinned"]).unwrap_or(false);
            host.runtime
                .block_on(client.http_client.set_chat_pinned(&token, chat_id, pinned))
                .map_err(HostError::from_http)?;
            Ok(json!({ "chat_id": chat_id, "pinned": pinned }))
        }
        "setMuted" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.setMuted requires 'chat_id'"))?;
            let muted = opt_bool(params, &["muted"]).unwrap_or(false);
            let until = opt_i64(params, &["mute_until_ms", "muteUntilMs"]);
            host.runtime
                .block_on(client.http_client.set_chat_muted(&token, chat_id, muted, until))
                .map_err(HostError::from_http)?;
            Ok(json!({ "chat_id": chat_id, "muted": muted }))
        }
        "setArchived" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.setArchived requires 'chat_id'"))?;
            let archived = opt_bool(params, &["archived"]).unwrap_or(false);
            host.runtime
                .block_on(client.http_client.set_chat_archived(&token, chat_id, archived))
                .map_err(HostError::from_http)?;
            Ok(json!({ "chat_id": chat_id, "archived": archived }))
        }
        "setTtl" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.setTtl requires 'chat_id'"))?;
            let ttl_seconds = opt_u64(params, &["ttl_seconds", "ttlSeconds"]).unwrap_or(0) as u32;
            let applied = host
                .runtime
                .block_on(client.http_client.set_chat_ttl(&token, chat_id, ttl_seconds))
                .map_err(HostError::from_http)?;
            Ok(json!({ "chat_id": chat_id, "ttl_seconds": applied }))
        }
        "listFolders" => {
            let folders = host
                .runtime
                .block_on(client.http_client.list_folders(&token))
                .map_err(HostError::from_http)?;
            for f in &folders {
                client.local_store.upsert_folder(f.clone());
            }
            Ok(json!({ "folders": folders }))
        }
        "saveFolder" => {
            let folder_id = opt_i64(params, &["folder_id", "id"]).unwrap_or(0);
            let title = opt_str(params, &["title"])
                .ok_or_else(|| HostError::invalid_params("chats.saveFolder requires 'title'"))?
                .to_string();
            let folder = ChatFolderDto {
                id: folder_id,
                title,
                emoticon: opt_str(params, &["icon", "emoticon"]).map(str::to_string),
                include_chats: parse_i64_vec(params, "included_chat_ids"),
                exclude_chats: parse_i64_vec(params, "excluded_chat_ids"),
                pinned_chats: Vec::new(),
                include_contacts: false,
                include_non_contacts: false,
                include_groups: false,
                include_channels: false,
                include_bots: false,
                exclude_muted: false,
                exclude_read: false,
                exclude_archived: false,
                sort_order: 0,
            };
            let saved = if folder_id > 0 {
                host.runtime
                    .block_on(client.http_client.update_folder(&token, folder_id, &folder))
                    .map_err(HostError::from_http)?
            } else {
                host.runtime
                    .block_on(client.http_client.save_folder(&token, &folder))
                    .map_err(HostError::from_http)?
            };
            client.local_store.upsert_folder(saved.clone());
            serde_json::to_value(saved).map_err(|e| HostError::internal(e.to_string()))
        }
        "deleteFolder" => {
            let folder_id = opt_i64(params, &["folder_id", "id"])
                .ok_or_else(|| HostError::invalid_params("chats.deleteFolder requires 'folder_id'"))?;
            host.runtime
                .block_on(client.http_client.delete_folder(&token, folder_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "deleted": true }))
        }
        "listMembers" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.listMembers requires 'chat_id'"))?;
            let members = host
                .runtime
                .block_on(client.http_client.get_chat_members(&token, chat_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "members": members }))
        }
        "addMember" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.addMember requires 'chat_id'"))?;
            let user_ids = parse_u64_vec(params, "user_ids");
            host.runtime
                .block_on(client.http_client.add_chat_members(&token, chat_id, &user_ids))
                .map_err(HostError::from_http)?;
            Ok(json!({ "added": true }))
        }
        "removeMember" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.removeMember requires 'chat_id'"))?;
            let user_id = opt_u64(params, &["user_id", "userId"])
                .ok_or_else(|| HostError::invalid_params("chats.removeMember requires 'user_id'"))?;
            host.runtime
                .block_on(client.http_client.remove_chat_member(&token, chat_id, user_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "removed": true }))
        }
        "saveDraft" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.saveDraft requires 'chat_id'"))?;
            let text = params
                .get("text")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let draft = DraftDto {
                chat_id,
                text,
                entities: Vec::new(),
                reply_to_msg_id: opt_i64(params, &["reply_to", "replyTo"]),
                topic_id: opt_i64(params, &["topic_id", "topicId"]),
                date_ms: chrono::Utc::now().timestamp_millis(),
            };
            host.runtime
                .block_on(client.http_client.save_draft(&token, chat_id, &draft))
                .map_err(HostError::from_http)?;
            Ok(json!({ "saved": true }))
        }
        "clearDraft" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.clearDraft requires 'chat_id'"))?;
            host.runtime
                .block_on(client.http_client.clear_draft(&token, chat_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "cleared": true }))
        }
        "listContacts" => {
            let contacts = host
                .runtime
                .block_on(client.http_client.list_contacts(&token))
                .map_err(HostError::from_http)?;
            client.local_store.replace_cached_contacts(&contacts);
            Ok(json!({ "contacts": contacts }))
        }
        "addContact" => {
            let username = opt_str(params, &["username"]).map(str::to_string);
            let first_name = opt_str(params, &["first_name", "firstName"])
                .or(username.as_deref())
                .unwrap_or("Contact")
                .to_string();
            let payload = AddContactHttpRequest {
                first_name,
                last_name: opt_str(params, &["last_name", "lastName"]).map(str::to_string),
                username,
                phone: opt_str(params, &["phone"]).map(str::to_string),
                is_bot: false,
                bot_system_prompt: None,
            };
            let resp = host
                .runtime
                .block_on(client.http_client.add_contact(&token, payload))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }
        "deleteContact" => {
            let user_id = opt_u64(params, &["user_id", "userId"])
                .ok_or_else(|| HostError::invalid_params("chats.deleteContact requires 'user_id'"))?;
            host.runtime
                .block_on(client.http_client.delete_contact(&token, user_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "deleted": true }))
        }
        "resolvePeer" => {
            let query = opt_str(params, &["query", "username"])
                .ok_or_else(|| HostError::invalid_params("chats.resolvePeer requires 'query'"))?;
            let resolved = host
                .runtime
                .block_on(client.http_client.resolve_peer_typed(&token, query))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resolved).map_err(|e| HostError::internal(e.to_string()))
        }
        "listBlocked" => {
            let blocked = host
                .runtime
                .block_on(client.http_client.list_blocked_users(&token))
                .map_err(HostError::from_http)?;
            Ok(json!({ "blocked": blocked }))
        }
        "setBlocked" => {
            let user_id = opt_u64(params, &["user_id", "userId"])
                .ok_or_else(|| HostError::invalid_params("chats.setBlocked requires 'user_id'"))?;
            let blocked = opt_bool(params, &["blocked"]).unwrap_or(true);
            if blocked {
                host.runtime
                    .block_on(client.http_client.block_user(&token, user_id))
                    .map_err(HostError::from_http)?;
            } else {
                host.runtime
                    .block_on(client.http_client.unblock_user(&token, user_id))
                    .map_err(HostError::from_http)?;
            }
            Ok(json!({ "user_id": user_id, "blocked": blocked }))
        }
        "markRead" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("chats.markRead requires 'chat_id'"))?;
            let max_id = opt_i64(params, &["max_id", "maxId"]).unwrap_or(0);
            let topic_id = opt_i64(params, &["topic_id", "topicId"]);
            let req = ReadChatHttpRequest { max_id, topic_id };
            let resp = host
                .runtime
                .block_on(client.http_client.mark_chat_read(&token, chat_id, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }
        other => Err(HostError::invalid_params(format!(
            "Unsupported chats method: chats.{other}"
        ))),
    }
}

pub fn handle_messages_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    let client = host.client();

    match sub {
        "list" => {
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.list requires 'chat_id'"))?;
            let limit = opt_u64(params, &["limit"]).unwrap_or(50).clamp(1, 200) as usize;
            let topic_id = opt_i64(params, &["topic_id", "topicId"]);
            let cache_only = opt_bool(params, &["cache_only", "cacheOnly"]).unwrap_or(false);
            let before_id = opt_u64(params, &["before_id", "beforeId"]);

            if cache_only {
                let mut msgs = if chat_id > 0 {
                    client
                        .local_store
                        .get_cached_chat_history(chat_id as u64)
                        .map(|snap| snap.messages)
                        .unwrap_or_default()
                } else {
                    Vec::new()
                };
                if let Some(bid) = before_id {
                    msgs.retain(|m| m.message_id < bid);
                }
                return Ok(json!({
                    "chat_id": chat_id,
                    "messages": msgs,
                    "has_more": false,
                    "from_cache": true,
                }));
            }

            let token = host.require_token()?;
            let mut msgs: Vec<HistoricalMessage> = if let Some(bid) = before_id {
                // True server-side pagination with `?limit=...&before_id=...`
                let mut path = format!("/api/v1/chats/{chat_id}/messages?limit={limit}&before_id={bid}");
                if let Some(tid) = topic_id.filter(|&t| t > 0) {
                    path.push_str(&format!("&topic_id={tid}"));
                }
                let fc = gpui_telegram_client::net::fabushi_client::FabushiClient::new(
                    client.http_client.clone(),
                )
                .with_token(token.clone());
                match host
                    .runtime
                    .block_on(fc.send_json::<Value, Value>(Method::GET, &path, None))
                {
                    Ok(v) => {
                        let arr = v
                            .as_array()
                            .or_else(|| v.get("messages").and_then(Value::as_array))
                            .cloned()
                            .unwrap_or_default();
                        arr.into_iter()
                            .filter_map(|item| serde_json::from_value::<HistoricalMessage>(item).ok())
                            .collect()
                    }
                    Err(_) => {
                        let fallback = host
                            .runtime
                            .block_on(client.http_client.get_chat_messages(
                                &token,
                                chat_id.max(0) as u64,
                                Some(limit),
                            ))
                            .map_err(HostError::from_http)?;
                        fallback.into_iter().filter(|m| m.message_id < bid).collect()
                    }
                }
            } else if let Some(tid) = topic_id {
                host.runtime
                    .block_on(client.http_client.get_chat_messages_in_topic(
                        &token,
                        chat_id.max(0) as u64,
                        Some(limit),
                        Some(tid),
                    ))
                    .map_err(HostError::from_http)?
            } else {
                host.runtime
                    .block_on(client.http_client.get_chat_messages(
                        &token,
                        chat_id.max(0) as u64,
                        Some(limit),
                    ))
                    .map_err(HostError::from_http)?
            };
            if chat_id > 0 && before_id.is_none() && topic_id.is_none() {
                client
                    .local_store
                    .replace_cached_chat_history(chat_id as u64, &msgs, &[]);
            }
            if let Some(bid) = before_id {
                msgs.retain(|m| m.message_id < bid);
            }
            let has_more = msgs.len() >= limit;
            Ok(json!({
                "chat_id": chat_id,
                "messages": msgs,
                "has_more": has_more,
                "from_cache": false,
            }))
        }

        "forward" => {
            let token = host.require_token()?;
            let from_chat_id = opt_i64(params, &["from_chat_id", "fromChatId"])
                .ok_or_else(|| HostError::invalid_params("messages.forward requires 'from_chat_id'"))?;
            let to_chat_id = opt_i64(params, &["to_chat_id", "toChatId"])
                .ok_or_else(|| HostError::invalid_params("messages.forward requires 'to_chat_id'"))?;
            let message_ids = parse_i64_vec(params, "message_ids");
            if message_ids.is_empty() {
                return Err(HostError::invalid_params("messages.forward requires non-empty 'message_ids'"));
            }
            let req = ForwardMessagesRequest {
                from_chat_id,
                to_chat_id,
                message_ids,
                drop_author: opt_bool(params, &["drop_author"]).unwrap_or(false),
                drop_captions: opt_bool(params, &["drop_captions"]).unwrap_or(false),
                silent: opt_bool(params, &["silent"]).unwrap_or(false),
                topic_id: opt_i64(params, &["topic_id", "topicId"]),
                scheduled_at_ms: opt_i64(params, &["scheduled_at_ms"]),
            };
            let forwarded = host
                .runtime
                .block_on(client.http_client.forward_messages(&token, &req))
                .map_err(HostError::from_http)?;
            Ok(json!({ "messages": forwarded }))
        }

        "send" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.send requires 'chat_id'"))?;
            // Section 18 invariant: Rust MUST generate a strict positive i64 client_nonce in 1..=i64::MAX
            let client_nonce = host.next_positive_nonce(opt_i64(params, &["client_nonce", "clientNonce"]));
            let text = params.get("text").and_then(Value::as_str).map(str::to_string);
            let content = params.get("content").and_then(parse_message_content);
            if text.as_deref().unwrap_or("").trim().is_empty()
                && content.is_none()
                && opt_i64(params, &["forward_from_msg_id"]).is_none()
            {
                return Err(HostError::invalid_params(
                    "messages.send requires non-empty 'text', 'content', or 'forward_from_msg_id'",
                ));
            }
            let entities: Vec<MessageEntity> = params
                .get("entities")
                .and_then(|v| serde_json::from_value(v.clone()).ok())
                .unwrap_or_default();

            let req = ProtoSendMessageHttpRequest {
                chat_id,
                text: text.clone(),
                content,
                entities,
                reply_to: opt_i64(params, &["reply_to", "replyTo"]),
                quote_text: opt_str(params, &["quote_text"]).map(str::to_string),
                topic_id: opt_i64(params, &["topic_id", "topicId"]),
                client_nonce: Some(client_nonce as u64),
                forward_from_chat_id: opt_i64(params, &["forward_from_chat_id"]),
                forward_from_msg_id: opt_i64(params, &["forward_from_msg_id"]),
                silent: opt_bool(params, &["silent"]).unwrap_or(false),
                scheduled_at_ms: opt_i64(params, &["scheduled_at_ms"]),
                grouped_id: opt_i64(params, &["grouped_id"]),
                media_spoiler: opt_bool(params, &["media_spoiler"]).unwrap_or(false),
                invert_caption: opt_bool(params, &["invert_caption"]).unwrap_or(false),
                ttl_seconds: opt_u64(params, &["ttl_seconds"]).map(|v| v as u32),
                ..Default::default()
            };
            let resp = host
                .runtime
                .block_on(client.http_client.send_message_rich(&token, &req))
                .map_err(HostError::from_http)?;
            let mut val = serde_json::to_value(&resp)
                .map_err(|e| HostError::internal(e.to_string()))?;
            if let Some(obj) = val.as_object_mut() {
                obj.entry("client_nonce".to_string())
                    .or_insert_with(|| json!(client_nonce));
                obj.entry("chat_id".to_string())
                    .or_insert_with(|| json!(chat_id));
                if let Some(ref t) = text {
                    obj.entry("text".to_string()).or_insert_with(|| json!(t));
                }
            }
            Ok(val)
        }

        "edit" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.edit requires 'chat_id'"))?;
            let message_id = opt_i64(params, &["message_id", "messageId"])
                .ok_or_else(|| HostError::invalid_params("messages.edit requires 'message_id'"))?;
            let text = params
                .get("text")
                .and_then(Value::as_str)
                .ok_or_else(|| HostError::invalid_params("messages.edit requires 'text'"))?
                .to_string();
            let entities: Vec<MessageEntity> = params
                .get("entities")
                .and_then(|v| serde_json::from_value(v.clone()).ok())
                .unwrap_or_default();
            let req = EditMessageHttpRequest {
                chat_id: Some(chat_id),
                message_id: Some(message_id),
                text: text.clone(),
                entities,
            };
            host.runtime
                .block_on(client.http_client.edit_message(&token, chat_id, message_id, &req))
                .map_err(HostError::from_http)?;
            Ok(json!({ "message_id": message_id, "text": text }))
        }

        "delete" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.delete requires 'chat_id'"))?;
            let message_ids = parse_i64_vec(params, "message_ids");
            let for_everyone = opt_bool(params, &["for_everyone", "forEveryone", "revoke"]).unwrap_or(true);
            let req = DeleteMessagesScopedRequest {
                chat_id,
                message_ids: message_ids.clone(),
                for_everyone,
                revoke: for_everyone,
            };
            let resp = host
                .runtime
                .block_on(client.http_client.delete_messages_scoped(&token, &req))
                .map_err(HostError::from_http)?;
            if chat_id > 0 {
                let u64_ids: Vec<u64> = message_ids.iter().filter_map(|&v| (v > 0).then_some(v as u64)).collect();
                client
                    .local_store
                    .delete_cached_historical_messages(chat_id as u64, &u64_ids);
            }
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "react" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.react requires 'chat_id'"))?;
            let message_id = opt_i64(params, &["message_id", "messageId"])
                .ok_or_else(|| HostError::invalid_params("messages.react requires 'message_id'"))?;
            let emoji = opt_str(params, &["emoji"])
                .ok_or_else(|| HostError::invalid_params("messages.react requires 'emoji'"))?
                .to_string();
            let action = opt_str(params, &["action"]).map(str::to_string);
            let req = ReactionHttpRequest { emoji, action };
            let resp = host
                .runtime
                .block_on(client.http_client.react_to_message(&token, chat_id, message_id, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "pin" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.pin requires 'chat_id'"))?;
            let message_id = opt_i64(params, &["message_id", "messageId"])
                .ok_or_else(|| HostError::invalid_params("messages.pin requires 'message_id'"))?;
            host.runtime
                .block_on(client.http_client.pin_message(&token, chat_id, message_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "pinned": true }))
        }

        "unpin" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.unpin requires 'chat_id'"))?;
            let message_id = opt_i64(params, &["message_id", "messageId"])
                .ok_or_else(|| HostError::invalid_params("messages.unpin requires 'message_id'"))?;
            host.runtime
                .block_on(client.http_client.unpin_message(&token, chat_id, message_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "unpinned": true }))
        }

        "listPinned" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.listPinned requires 'chat_id'"))?;
            let pinned = host
                .runtime
                .block_on(client.http_client.list_pinned_messages(&token, chat_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "pinned": pinned }))
        }

        "search" => {
            let token = host.require_token()?;
            let query = opt_str(params, &["query", "q"])
                .ok_or_else(|| HostError::invalid_params("messages.search requires 'query'"))?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"]);
            let limit = opt_u64(params, &["limit"]).unwrap_or(50).clamp(1, 100) as usize;
            let resp = host
                .runtime
                .block_on(client.http_client.search_messages(&token, query, None, chat_id, limit))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "uploadMedia" => {
            let token = host.require_token()?;
            let file_path = opt_str(params, &["file_path", "filePath"])
                .ok_or_else(|| HostError::invalid_params("messages.uploadMedia requires 'file_path'"))?;
            let bytes = fs::read(file_path)
                .map_err(|e| HostError::invalid_params(format!("Failed reading media file: {e}")))?;
            let file_name = opt_str(params, &["file_name", "fileName"])
                .map(str::to_string)
                .or_else(|| {
                    PathBuf::from(file_path)
                        .file_name()
                        .and_then(|n| n.to_str())
                        .map(str::to_string)
                })
                .unwrap_or_else(|| "upload.bin".to_string());
            let mime_type = opt_str(params, &["mime_type", "mimeType"])
                .unwrap_or("application/octet-stream")
                .to_string();
            let size_bytes = bytes.len() as u64;
            let file_id = host
                .runtime
                .block_on(client.http_client.upload_media(&token, &file_name, &bytes))
                .map_err(HostError::from_http)?;
            let url = client.http_client.media_stream_url(&file_id);
            Ok(json!({
                "file_id": file_id,
                "url": url,
                "mime_type": mime_type,
                "size_bytes": size_bytes,
            }))
        }

        "downloadMedia" => {
            let file_id = opt_str(params, &["file_id", "fileId"])
                .ok_or_else(|| HostError::invalid_params("messages.downloadMedia requires 'file_id'"))?;
            let bytes = if let Some(cached) = client.local_store.get_media_cas(file_id) {
                cached
            } else {
                let token = host.require_token()?;
                let fetched = host
                    .runtime
                    .block_on(client.http_client.download_media(&token, file_id))
                    .map_err(HostError::from_http)?;
                let _ = client
                    .local_store
                    .put_media_cas(file_id, &fetched, Some("application/octet-stream"));
                fetched
            };
            let dest = opt_str(params, &["dest_path", "destPath"])
                .map(PathBuf::from)
                .unwrap_or_else(|| {
                    let safe_name: String = file_id
                        .chars()
                        .map(|c| if c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_') { c } else { '_' })
                        .collect();
                    host.app_data_dir.join("media_cache").join(safe_name)
                });
            if let Some(parent) = dest.parent() {
                let _ = fs::create_dir_all(parent);
            }
            fs::write(&dest, &bytes)
                .map_err(|e| HostError::internal(format!("Failed writing media file: {e}")))?;
            Ok(json!({
                "file_id": file_id,
                "local_path": dest.to_string_lossy(),
                "size_bytes": bytes.len() as u64,
            }))
        }

        "createPoll" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.createPoll requires 'chat_id'"))?;
            let question = opt_str(params, &["question"])
                .ok_or_else(|| HostError::invalid_params("messages.createPoll requires 'question'"))?
                .to_string();
            let options = parse_string_vec(params, "options");
            if options.len() < 2 {
                return Err(HostError::invalid_params("messages.createPoll requires at least 2 options"));
            }
            let nonce = host.next_positive_nonce(None) as u64;
            let req = CreatePollHttpRequest {
                question,
                options,
                is_anonymous: opt_bool(params, &["is_anonymous"]).unwrap_or(true),
                multiple_choice: opt_bool(params, &["multiple_choice"]).unwrap_or(false),
                is_quiz: opt_bool(params, &["is_quiz"]).unwrap_or(false),
                correct_option_id: opt_u64(params, &["correct_option_id"]).map(|v| v as u8),
                solution: opt_str(params, &["solution"]).map(str::to_string),
                topic_id: opt_i64(params, &["topic_id"]),
                client_nonce: Some(nonce),
            };
            let resp = host
                .runtime
                .block_on(client.http_client.create_poll(&token, chat_id, &req))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "votePoll" => {
            let token = host.require_token()?;
            let poll_id = opt_u64(params, &["poll_id", "message_id", "messageId"])
                .ok_or_else(|| HostError::invalid_params("messages.votePoll requires 'poll_id' or 'message_id'"))?;
            let option_ids: Vec<u8> = parse_u64_vec(params, "option_ids")
                .into_iter()
                .map(|v| v as u8)
                .collect();
            let resp = host
                .runtime
                .block_on(client.http_client.vote_poll(&token, poll_id, option_ids))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "sendCallback" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.sendCallback requires 'chat_id'"))?;
            let message_id = opt_i64(params, &["message_id", "messageId"])
                .ok_or_else(|| HostError::invalid_params("messages.sendCallback requires 'message_id'"))?;
            let data = params
                .get("data")
                .and_then(Value::as_str)
                .ok_or_else(|| HostError::invalid_params("messages.sendCallback requires 'data'"))?;
            let resp = host
                .runtime
                .block_on(client.http_client.send_chat_callback(&token, chat_id, message_id, data))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "inlineQuery" => {
            let token = host.require_token()?;
            let bot_username = opt_str(params, &["bot_username", "botUsername"])
                .ok_or_else(|| HostError::invalid_params("messages.inlineQuery requires 'bot_username'"))?;
            let query = params.get("query").and_then(Value::as_str).unwrap_or("");
            let resp = host
                .runtime
                .block_on(client.http_client.query_bot_inline(&token, bot_username, query, None, Some(25)))
                .map_err(HostError::from_http)?;
            serde_json::to_value(resp).map_err(|e| HostError::internal(e.to_string()))
        }

        "listScheduled" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.listScheduled requires 'chat_id'"))?;
            let scheduled = host
                .runtime
                .block_on(client.http_client.list_scheduled_messages(&token, chat_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "scheduled": scheduled }))
        }

        "sendScheduled" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.sendScheduled requires 'chat_id'"))?;
            let scheduled_id = opt_i64(params, &["scheduled_id", "scheduledId"])
                .ok_or_else(|| HostError::invalid_params("messages.sendScheduled requires 'scheduled_id'"))?;
            host.runtime
                .block_on(client.http_client.send_scheduled_now(&token, chat_id, scheduled_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "sent": true }))
        }

        "deleteScheduled" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.deleteScheduled requires 'chat_id'"))?;
            let scheduled_id = opt_i64(params, &["scheduled_id", "scheduledId"])
                .ok_or_else(|| HostError::invalid_params("messages.deleteScheduled requires 'scheduled_id'"))?;
            host.runtime
                .block_on(client.http_client.delete_scheduled_message(&token, chat_id, scheduled_id))
                .map_err(HostError::from_http)?;
            Ok(json!({ "deleted": true }))
        }

        "listSideChats" => {
            let chat_id = opt_u64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.listSideChats requires 'chat_id'"))?;
            let threads = client.local_store.get_side_chat_threads(chat_id);
            Ok(json!({ "threads": threads }))
        }

        "listSideChatMessages" => {
            let chat_id = opt_u64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.listSideChatMessages requires 'chat_id'"))?;
            let thread_id = opt_str(params, &["thread_id", "threadId"])
                .ok_or_else(|| HostError::invalid_params("messages.listSideChatMessages requires 'thread_id'"))?;
            let persisted = client.local_store.get_side_chat_messages(chat_id, thread_id);
            let messages: Vec<Value> = persisted
                .into_iter()
                .map(|m| {
                    serde_json::from_str::<Value>(&m.payload_json).unwrap_or_else(|_| {
                        json!({
                            "message_id": m.msg_id,
                            "chat_id": m.chat_id,
                            "text": "",
                            "date_ms": m.created_at_ms,
                            "is_outgoing": false,
                        })
                    })
                })
                .collect();
            Ok(json!({
                "chat_id": chat_id,
                "thread_id": thread_id,
                "messages": messages,
            }))
        }

        "deleteSideChat" => {
            let chat_id = opt_u64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.deleteSideChat requires 'chat_id'"))?;
            let thread_id = opt_str(params, &["thread_id", "threadId"])
                .ok_or_else(|| HostError::invalid_params("messages.deleteSideChat requires 'thread_id'"))?;
            let mut threads = client.local_store.get_side_chat_threads(chat_id);
            threads.retain(|t| t.thread_id != thread_id);
            client.local_store.replace_side_chat_threads(chat_id, threads);
            client.local_store.replace_side_chat_messages(chat_id, thread_id, Vec::new());
            Ok(json!({ "deleted": true, "thread_id": thread_id }))
        }

        "createSideChat" => {
            let chat_id = opt_u64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.createSideChat requires 'chat_id'"))?;
            let title = opt_str(params, &["title"]).unwrap_or("Side Chat").to_string();
            let now = chrono::Utc::now().timestamp_millis();
            let mut threads = client.local_store.get_side_chat_threads(chat_id);
            for t in &mut threads {
                t.is_active = false;
            }
            let thread = PersistedSideChatThread {
                chat_id,
                thread_id: format!("side_{}", uuid::Uuid::new_v4().simple()),
                title,
                sort_order: threads.len() as i64,
                is_active: true,
                created_at_ms: now,
                updated_at_ms: now,
            };
            threads.push(thread.clone());
            client.local_store.replace_side_chat_threads(chat_id, threads);
            serde_json::to_value(thread).map_err(|e| HostError::internal(e.to_string()))
        }

        "sendSideChatMessage" => {
            let chat_id = opt_u64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("messages.sendSideChatMessage requires 'chat_id'"))?;
            let thread_id = opt_str(params, &["thread_id", "threadId"])
                .ok_or_else(|| HostError::invalid_params("messages.sendSideChatMessage requires 'thread_id'"))?
                .to_string();
            let text = opt_str(params, &["text"])
                .ok_or_else(|| HostError::invalid_params("messages.sendSideChatMessage requires 'text'"))?
                .to_string();
            let sender_id = opt_u64(params, &["sender_id"]).unwrap_or_else(|| {
                host.state
                    .lock()
                    .active_account()
                    .map(|a| a.user_id)
                    .unwrap_or(0)
            });
            let now = chrono::Utc::now().timestamp_millis();
            let mut existing = client
                .local_store
                .get_side_chat_messages(chat_id, &thread_id);
            let msg_id = host.next_positive_nonce(None) as u64;
            let user_msg = PersistedSideChatMessage {
                chat_id,
                thread_id: thread_id.clone(),
                msg_id,
                sort_seq: existing.len() as i64,
                created_at_ms: now,
                updated_at_ms: now,
                payload_json: json!({
                    "message_id": msg_id,
                    "chat_id": chat_id,
                    "sender_id": sender_id,
                    "text": text,
                    "date_ms": now,
                    "is_outgoing": true,
                })
                .to_string(),
            };
            existing.push(user_msg.clone());
            client
                .local_store
                .replace_side_chat_messages(chat_id, &thread_id, existing.clone());

            let reply = if let Ok(token) = host.require_token() {
                let turn_req: Result<HermesTurnRequest, _> = serde_json::from_value(json!({
                    "session_id": format!("side:{thread_id}"),
                    "prompt": text,
                    "chat_id": chat_id as i64,
                }));
                match turn_req {
                    Ok(req) => host
                        .runtime
                        .block_on(client.hermes.run_turn(&token, &req))
                        .ok()
                        .and_then(|r| serde_json::to_value(r).ok()),
                    Err(_) => None,
                }
            } else {
                None
            };

            let mut reply_msg_json: Option<Value> = None;
            if let Some(ref rep_val) = reply {
                let reply_text = rep_val
                    .get("reply")
                    .or_else(|| rep_val.get("response"))
                    .or_else(|| rep_val.get("output"))
                    .or_else(|| rep_val.get("text"))
                    .or_else(|| rep_val.get("content"))
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty());
                if let Some(rt) = reply_text {
                    let reply_now = chrono::Utc::now().timestamp_millis();
                    let reply_id = host.next_positive_nonce(None) as u64;
                    let payload = json!({
                        "message_id": reply_id,
                        "chat_id": chat_id,
                        "sender_id": 0,
                        "text": rt,
                        "date_ms": reply_now,
                        "is_outgoing": false,
                    });
                    let persisted_reply = PersistedSideChatMessage {
                        chat_id,
                        thread_id: thread_id.clone(),
                        msg_id: reply_id,
                        sort_seq: existing.len() as i64,
                        created_at_ms: reply_now,
                        updated_at_ms: reply_now,
                        payload_json: payload.to_string(),
                    };
                    existing.push(persisted_reply);
                    client
                        .local_store
                        .replace_side_chat_messages(chat_id, &thread_id, existing);
                    reply_msg_json = Some(payload);
                }
            }

            Ok(json!({
                "user_message": user_msg,
                "reply": reply,
                "reply_message": reply_msg_json,
            }))
        }

        other => Err(HostError::invalid_params(format!(
            "Unsupported messages method: messages.{other}"
        ))),
    }
}
