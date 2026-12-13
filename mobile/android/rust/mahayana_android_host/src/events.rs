//! Realtime WebSocket event bridge (`WsChannel` + `WsTransport` + `ClientSyncCoordinator` +
//! `LocalStore`), bounded 512-event ring buffer, and `sync.*` Section 18 RPC handlers.

use fabushi_harness::activity::{
    BotActivityKind, BotActivityStatus, BotActivityStore, RecordBotActivityInput,
};
use gpui_telegram_client::net::fabushi_client::FabushiClient;
use gpui_telegram_client::net::http_client::HistoricalMessage;
use gpui_telegram_client::net::ws_transport::ConnectionStatus;
use gpui_telegram_client::sync::SyncOutcome;
use gpui_telegram_core::types::ChatId;
use gpui_telegram_proto::message::{MessageContent, MessageItem};
use gpui_telegram_proto::sync::{PtsUpdate, UpdateEvent};
use gpui_telegram_proto::ws::WsServerFrame;
use parking_lot::Mutex;
use reqwest::Method;
use serde_json::{Value, json};
use std::collections::VecDeque;
use std::time::Duration;
use tokio::sync::Notify;

use crate::state::{AndroidHost, HostError, HostResult, opt_i64, opt_u64, ws_status_to_str};

pub struct EventRingBuffer {
    capacity: usize,
    inner: Mutex<RingInner>,
    notify: Notify,
}

struct RingInner {
    queue: VecDeque<Value>,
    dropped_count: u64,
}

impl EventRingBuffer {
    pub fn new(capacity: usize) -> Self {
        Self {
            capacity: capacity.max(16),
            inner: Mutex::new(RingInner {
                queue: VecDeque::with_capacity(capacity.min(512)),
                dropped_count: 0,
            }),
            notify: Notify::new(),
        }
    }

    pub fn push(&self, event: Value) {
        let mut g = self.inner.lock();
        if g.queue.len() >= self.capacity {
            g.queue.pop_front();
            g.dropped_count = g.dropped_count.saturating_add(1);
        }
        g.queue.push_back(event);
        drop(g);
        self.notify.notify_waiters();
    }

    pub fn drain(&self, max_events: usize) -> (Vec<Value>, u64) {
        let mut g = self.inner.lock();
        let take = max_events.min(g.queue.len());
        let mut out = Vec::with_capacity(take);
        for _ in 0..take {
            if let Some(ev) = g.queue.pop_front() {
                out.push(ev);
            }
        }
        let dropped = g.dropped_count;
        g.dropped_count = 0;
        (out, dropped)
    }

    pub async fn wait_and_drain(&self, max_events: usize, timeout_ms: u64) -> (Vec<Value>, u64) {
        let (events, dropped) = self.drain(max_events);
        if !events.is_empty() || timeout_ms == 0 {
            return (events, dropped);
        }
        let clamped = timeout_ms.min(10_000);
        let _ = tokio::time::timeout(Duration::from_millis(clamped), self.notify.notified()).await;
        self.drain(max_events)
    }
}

impl AndroidHost {
    pub fn spawn_ws_bridge(&self) {
        let client = self.client();
        let events = self.events.clone();
        let activity_store = self.activity_store.clone();
        let mut frame_rx = client.ws_channel.subscribe();
        let mut status_rx = client.ws_transport.subscribe_status();

        let task = self.runtime.spawn(async move {
            loop {
                tokio::select! {
                    changed = status_rx.changed() => {
                        if changed.is_err() {
                            break;
                        }
                        let st = status_rx.borrow().clone();
                        let detail = match &st {
                            ConnectionStatus::Reconnecting { attempt, next_retry_in_secs } => {
                                Some(format!("attempt={attempt}, retry_in={next_retry_in_secs}s"))
                            }
                            ConnectionStatus::Offline { reason } if !reason.is_empty() => {
                                Some(reason.clone())
                            }
                            _ => None,
                        };
                        let mut ev = json!({
                            "type": "ws_status",
                            "status": ws_status_to_str(&st),
                        });
                        if let Some(d) = detail {
                            ev["detail"] = Value::String(d);
                        }
                        events.push(ev);
                    }
                    recv = frame_rx.recv() => {
                        match recv {
                            Ok(frame) => {
                                process_ws_frame_with_activity(
                                    &client,
                                    &events,
                                    Some(&activity_store),
                                    frame,
                                );
                            }
                            Err(tokio::sync::broadcast::error::RecvError::Lagged(skipped)) => {
                                events.push(json!({
                                    "type": "ws_error",
                                    "code": 499,
                                    "message": format!("WS event channel lagged by {skipped} frames; sync recommended"),
                                }));
                            }
                            Err(tokio::sync::broadcast::error::RecvError::Closed) => break,
                        }
                    }
                }
            }
        });

        let mut slot = self.ws_bridge_task.lock();
        if let Some(prev) = slot.replace(task) {
            prev.abort();
        }
    }
}

pub fn process_ws_frame(
    client: &gpui_telegram_client::TelegramClient,
    events: &EventRingBuffer,
    frame: WsServerFrame,
) {
    process_ws_frame_with_activity(client, events, None, frame);
}

pub fn process_ws_frame_with_activity(
    client: &gpui_telegram_client::TelegramClient,
    events: &EventRingBuffer,
    activity_store: Option<&BotActivityStore>,
    frame: WsServerFrame,
) {
    match frame {
        WsServerFrame::Pong { .. } => {}
        WsServerFrame::Ack {
            client_nonce,
            message_id,
            pts,
            ..
        } => {
            events.push(json!({
                "type": "ws_ack",
                "client_nonce": client_nonce,
                "message_id": message_id,
                "pts": pts,
            }));
        }
        WsServerFrame::Error { code, message, .. } => {
            events.push(json!({
                "type": "ws_error",
                "code": code,
                "message": crate::state::redact_secrets(&message),
            }));
        }
        WsServerFrame::PtsPush(update) => {
            handle_pts_update(client, events, activity_store, update);
        }
        WsServerFrame::Update(update_event) => {
            emit_update_event_with_activity(client, events, activity_store, None, 0, update_event);
        }
        WsServerFrame::SyncDiff(diff) => {
            let chat_id = diff.chat_id.0;
            client
                .sync_coordinator
                .set_pts(diff.chat_id, diff.pts.max(diff.current_pts));
            for upd in diff.updates {
                emit_update_event_with_activity(
                    client,
                    events,
                    activity_store,
                    Some(chat_id),
                    upd.pts,
                    upd.event,
                );
            }
        }
    }
}

fn handle_pts_update(
    client: &gpui_telegram_client::TelegramClient,
    events: &EventRingBuffer,
    activity_store: Option<&BotActivityStore>,
    update: PtsUpdate,
) {
    let chat_id = update.chat_id;
    match client.sync_coordinator.evaluate_update(&update) {
        SyncOutcome::Duplicate => {}
        SyncOutcome::Contiguous => {
            let pts = update.pts;
            client.sync_coordinator.set_pts(chat_id, pts);
            emit_update_event_with_activity(
                client,
                events,
                activity_store,
                Some(chat_id.0),
                pts,
                update.event,
            );
            for buffered in client.sync_coordinator.drain_contiguous_buffer(chat_id) {
                let b_pts = buffered.pts;
                client.sync_coordinator.set_pts(chat_id, b_pts);
                emit_update_event_with_activity(
                    client,
                    events,
                    activity_store,
                    Some(chat_id.0),
                    b_pts,
                    buffered.event,
                );
            }
        }
        SyncOutcome::GapDetected {
            last_seen,
            incoming,
            ..
        } => {
            client.sync_coordinator.buffer_gap_update(update);
            events.push(json!({
                "type": "pts_gap",
                "chat_id": chat_id.0,
                "local_pts": last_seen,
                "remote_pts": incoming,
            }));
        }
    }
}

fn peer_id_to_i64(peer: gpui_telegram_core::types::PeerId) -> i64 {
    match peer {
        gpui_telegram_core::types::PeerId::User(u) => u.0 as i64,
        gpui_telegram_core::types::PeerId::Chat(c) => c.0,
        gpui_telegram_core::types::PeerId::Channel(c) => c.0 as i64,
        gpui_telegram_core::types::PeerId::Fake(v) => v as i64,
    }
}

pub fn emit_update_event(
    client: &gpui_telegram_client::TelegramClient,
    events: &EventRingBuffer,
    chat_id_hint: Option<i64>,
    pts: u64,
    event: UpdateEvent,
) {
    emit_update_event_with_activity(client, events, None, chat_id_hint, pts, event);
}

pub fn emit_update_event_with_activity(
    client: &gpui_telegram_client::TelegramClient,
    events: &EventRingBuffer,
    activity_store: Option<&BotActivityStore>,
    chat_id_hint: Option<i64>,
    pts: u64,
    event: UpdateEvent,
) {
    match event {
        UpdateEvent::NewMessage(item) => {
            let cid = item.chat_id.0;
            let hist = message_item_to_historical(&item);
            if cid > 0 {
                client
                    .local_store
                    .upsert_cached_historical_message(cid as u64, hist.clone());
            }
            events.push(json!({
                "type": "message_new",
                "chat_id": cid,
                "pts": pts,
                "message": hist,
            }));
        }
        UpdateEvent::EditMessage(item) => {
            let cid = item.chat_id.0;
            let hist = message_item_to_historical(&item);
            if cid > 0 {
                client
                    .local_store
                    .upsert_cached_historical_message(cid as u64, hist.clone());
            }
            events.push(json!({
                "type": "message_edit",
                "chat_id": cid,
                "pts": pts,
                "message": hist,
            }));
        }
        UpdateEvent::DeleteMessages(tomb) => {
            let cid = peer_id_to_i64(tomb.chat_id);
            let ids: Vec<i64> = tomb.message_ids.iter().map(|m| m.0).collect();
            if cid > 0 {
                let u64_ids: Vec<u64> = ids
                    .iter()
                    .filter_map(|&v| (v > 0).then_some(v as u64))
                    .collect();
                client
                    .local_store
                    .delete_cached_historical_messages(cid as u64, &u64_ids);
            }
            events.push(json!({
                "type": "message_delete",
                "chat_id": cid,
                "pts": pts,
                "message_ids": ids,
            }));
        }
        UpdateEvent::UserTyping(t) => {
            events.push(json!({
                "type": "typing",
                "chat_id": t.chat_id.0,
                "user_id": t.user_id.0,
                "action": serde_json::to_value(t.action).unwrap_or_else(|_| json!("typing")),
            }));
        }
        UpdateEvent::ReadHistory(r) => {
            events.push(json!({
                "type": "read_history",
                "chat_id": r.chat_id.0,
                "max_id": r.max_id.0,
                "outbox": r.is_outbox,
            }));
        }
        UpdateEvent::ReadHistoryOut { max_id } => {
            if let Some(cid) = chat_id_hint {
                events.push(json!({
                    "type": "read_history",
                    "chat_id": cid,
                    "max_id": max_id.0,
                    "outbox": true,
                }));
            }
        }
        UpdateEvent::ReadHistoryIn { max_id } => {
            if let Some(cid) = chat_id_hint {
                events.push(json!({
                    "type": "read_history",
                    "chat_id": cid,
                    "max_id": max_id.0,
                    "outbox": false,
                }));
            }
        }
        UpdateEvent::MessageReactions(r) | UpdateEvent::ReactionUpdated(r) => {
            events.push(json!({
                "type": "reaction_updated",
                "chat_id": r.chat_id.0,
                "message_id": r.message_id.0,
                "reactions": r.reactions,
            }));
        }
        UpdateEvent::PinnedMessagesChanged {
            chat_id,
            pinned_ids,
        } => {
            events.push(json!({
                "type": "pinned_changed",
                "chat_id": chat_id.0,
                "pinned_ids": pinned_ids.into_iter().map(|m| m.0).collect::<Vec<_>>(),
            }));
        }
        UpdateEvent::PinnedMessageChanged { message_id } => {
            if let Some(cid) = chat_id_hint {
                let ids: Vec<i64> = message_id.into_iter().map(|m| m.0).collect();
                events.push(json!({
                    "type": "pinned_changed",
                    "chat_id": cid,
                    "pinned_ids": ids,
                }));
            }
        }
        UpdateEvent::PollUpdated {
            chat_id,
            message_id,
            poll,
        } => {
            events.push(json!({
                "type": "poll_updated",
                "chat_id": chat_id.0,
                "message_id": message_id.0,
                "poll": poll,
            }));
        }
        UpdateEvent::DraftUpdated {
            chat_id,
            topic_id,
            draft,
        } => {
            events.push(json!({
                "type": "draft_updated",
                "chat_id": chat_id.0,
                "topic_id": topic_id,
                "draft": draft,
            }));
        }
        UpdateEvent::ComputerCommandDispatched(cmd) => {
            events.push(json!({
                "type": "computer_command_dispatched",
                "command": cmd,
            }));
        }
        UpdateEvent::ComputerCommandCancelled {
            command_id,
            computer_id,
        } => {
            events.push(json!({
                "type": "computer_command_cancelled",
                "command_id": command_id,
                "computer_id": computer_id,
            }));
        }
        UpdateEvent::BotActivityChanged {
            chat_id,
            bot_user_id,
            state,
            detail,
        } => {
            if let Some(store) = activity_store {
                let st_low = state.to_ascii_lowercase();
                let status = if st_low.contains("fail") || st_low.contains("error") {
                    BotActivityStatus::Failed
                } else if st_low.contains("pause") || st_low.contains("approval") {
                    BotActivityStatus::Paused
                } else if matches!(st_low.as_str(), "idle" | "done" | "completed" | "finished") {
                    BotActivityStatus::Completed
                } else {
                    BotActivityStatus::Running
                };
                let title = detail
                    .as_deref()
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .unwrap_or(&state)
                    .to_string();
                let _ = store.record(RecordBotActivityInput {
                    bot_id: bot_user_id.0.to_string(),
                    kind: BotActivityKind::Tool,
                    title,
                    detail: detail.clone().unwrap_or_default(),
                    status,
                    source_ref: Some(format!("chat:{}", chat_id.0)),
                    topic_id: None,
                    created_at_ms: Some(chrono::Utc::now().timestamp_millis()),
                });
            }
            events.push(json!({
                "type": "bot_activity_changed",
                "chat_id": chat_id.0,
                "bot_user_id": bot_user_id.0,
                "state": state,
                "detail": detail,
            }));
        }
        UpdateEvent::AgentFloorChanged {
            chat_id,
            current_speaker,
            queued_count,
            loop_hops,
        } => {
            events.push(json!({
                "type": "agent_floor_changed",
                "chat_id": chat_id.0,
                "current_speaker": current_speaker,
                "queued_count": queued_count,
                "loop_hops": loop_hops,
            }));
        }
        UpdateEvent::AgentHandoffEvent {
            chat_id,
            from_agent,
            to_agent,
            hop,
            max_hops,
        } => {
            events.push(json!({
                "type": "agent_handoff",
                "chat_id": chat_id.0,
                "from_agent": from_agent,
                "to_agent": to_agent,
                "hop": hop,
                "max_hops": max_hops,
            }));
        }
        UpdateEvent::MiniAppWebMcpCommand(cmd) => {
            events.push(json!({
                "type": "miniapp_webmcp_command",
                "command": cmd,
            }));
        }
        UpdateEvent::MiniAppControlStatus {
            bot_username,
            short_name,
            chat_id,
            bot_user_id,
            app_title,
            mode,
            status_text,
            active_tool,
        } => {
            events.push(json!({
                "type": "miniapp_control_status",
                "bot_username": bot_username,
                "short_name": short_name,
                "chat_id": chat_id.0,
                "bot_user_id": bot_user_id.0,
                "app_title": app_title,
                "mode": mode,
                "status_text": status_text,
                "active_tool": active_tool,
            }));
        }
        UpdateEvent::CallbackQueryAnswered {
            query_id,
            chat_id,
            message_id,
            text,
            show_alert,
            url,
        } => {
            events.push(json!({
                "type": "callback_query_answered",
                "query_id": query_id,
                "chat_id": chat_id.0,
                "message_id": message_id.0,
                "text": text,
                "show_alert": show_alert,
                "url": url,
            }));
        }
        _ => {}
    }
}

pub fn message_item_to_historical(item: &MessageItem) -> HistoricalMessage {
    let (text, entities) = match &item.content {
        MessageContent::Text { text, entities } => (text.clone(), entities.clone()),
        MessageContent::Photo { caption, .. }
        | MessageContent::Video { caption, .. }
        | MessageContent::Document { caption, .. }
        | MessageContent::Audio { caption, .. } => (caption.clone().unwrap_or_default(), Vec::new()),
        _ => (String::new(), Vec::new()),
    };
    let reactions_json: Vec<Value> = item
        .reactions
        .iter()
        .map(|r| {
            json!({
                "emoji": r.emoji,
                "count": r.count,
                "chosen": r.is_chosen_by_me,
            })
        })
        .collect();
    let val = json!({
        "message_id": item.id.0.max(0) as u64,
        "sender_id": item.sender_id.0,
        "text": text,
        "content": serde_json::to_value(&item.content).ok(),
        "date": item.date.timestamp_millis(),
        "edit_date_ms": item.edit_date.map(|d| d.timestamp_millis()),
        "reply_to": item.reply_to.as_ref().map(|r| r.reply_to_msg_id.0.max(0) as u64),
        "is_outgoing": item.flags.is_out,
        "reactions": reactions_json,
        "ttl_seconds": item.ttl_seconds,
        "expires_at_ms": item.expires_at_ms,
        "grouped_id": item.grouped_id,
        "media_spoiler": item.media_spoiler,
        "invert_caption": item.invert_caption,
        "reply_markup": item.reply_markup,
        "inline_keyboard": item.inline_keyboard,
        "entities": entities,
        "topic_id": item.topic_id.map(|t| t.0),
    });
    serde_json::from_value(val).expect("HistoricalMessage deserialization from canonical JSON")
}

pub fn handle_sync_rpc(host: &AndroidHost, sub: &str, params: &Value) -> HostResult {
    match sub {
        "wsConnect" => {
            let token = host.require_token()?;
            let client = host.client();
            let device_id = host.state.lock().device_id.clone();
            client.set_token(Some(token));
            client.ws_transport.set_device_id(Some(device_id.clone()));
            client.ws_transport.start();
            let status = host.ws_status_wire();
            Ok(json!({
                "status": if status == "disconnected" { "connecting" } else { status },
                "device_id": device_id,
            }))
        }
        "wsDisconnect" => {
            host.client().ws_transport.stop();
            Ok(json!({ "status": "disconnected" }))
        }
        "wsStatus" => {
            let device_id = host.state.lock().device_id.clone();
            Ok(json!({
                "status": host.ws_status_wire(),
                "device_id": device_id,
            }))
        }
        "pollEvents" => {
            let max_events = opt_u64(params, &["max_events", "maxEvents"])
                .unwrap_or(64)
                .clamp(1, 512) as usize;
            let timeout_ms = opt_u64(params, &["timeout_ms", "timeoutMs"]).unwrap_or(0);
            let events_buf = host.events.clone();
            let (events, dropped_count) = host
                .runtime
                .block_on(events_buf.wait_and_drain(max_events, timeout_ms));
            Ok(json!({
                "events": events,
                "dropped_count": dropped_count,
                "ws_status": host.ws_status_wire(),
            }))
        }
        "difference" => {
            let token = host.require_token()?;
            let chat_id = opt_i64(params, &["chat_id", "chatId"])
                .ok_or_else(|| HostError::invalid_params("sync.difference requires 'chat_id'"))?;
            let client = host.client();
            let pts = opt_u64(params, &["pts"])
                .unwrap_or_else(|| client.sync_coordinator.last_pts(ChatId(chat_id)));
            let limit = opt_u64(params, &["limit"]).unwrap_or(100).clamp(1, 500) as u32;
            let fc = FabushiClient::new(client.http_client.clone()).with_token(token);
            let body = json!({ "chat_id": chat_id, "pts": pts, "limit": limit });
            let resp: Value = host
                .runtime
                .block_on(fc.send_json(Method::POST, "/api/v1/sync/difference", Some(&body)))
                .map_err(HostError::from_fabushi)?;

            if let Some(new_pts) = resp.get("new_pts").and_then(Value::as_u64) {
                client.sync_coordinator.set_pts(ChatId(chat_id), new_pts);
            }
            if chat_id > 0 {
                if let Some(msgs) = resp.get("messages").and_then(Value::as_array) {
                    for m in msgs {
                        if let Ok(hist) = serde_json::from_value::<HistoricalMessage>(m.clone()) {
                            client
                                .local_store
                                .upsert_cached_historical_message(chat_id as u64, hist);
                        }
                    }
                }
            }
            Ok(resp)
        }
        "cachedSnapshot" => {
            let client = host.client();
            let chats = client.local_store.get_cached_dialog_summaries();
            let folders = client.local_store.get_folders();
            let contacts = client.local_store.get_cached_contacts();
            let mut drafts_map = serde_json::Map::new();
            for chat in &chats {
                if let Some(d) = client.local_store.get_draft(ChatId(chat.chat_id as i64)) {
                    if let Ok(val) = serde_json::to_value(d) {
                        drafts_map.insert(chat.chat_id.to_string(), val);
                    }
                }
            }
            Ok(json!({
                "chats": chats,
                "folders": folders,
                "drafts": Value::Object(drafts_map),
                "contacts": contacts,
            }))
        }
        other => Err(HostError::invalid_params(format!(
            "Unsupported sync method: sync.{other}"
        ))),
    }
}
