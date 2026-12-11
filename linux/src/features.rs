//! Auxiliary OpalCast channels: device state, apps, clipboard, notifications, media, files.

use crate::protocol::{
    APP_LIST, CLIPBOARD_PUSH, DEVICE_STATE, FILE_OP_RESPONSE, FILE_PULL_CHUNK, MEDIA_STATE,
    NOTIFICATION_EVENT,
};
use anyhow::{Context, Result};
use serde::Deserialize;

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct DeviceState {
    #[serde(default)]
    pub device_name: String,
    #[serde(default)]
    pub sink_type: i32,
    #[serde(default)]
    pub display_mode: i32,
    #[serde(default)]
    pub width: i32,
    #[serde(default)]
    pub height: i32,
    #[serde(default)]
    pub dpi: i32,
    #[serde(default)]
    pub fps: f64,
    #[serde(default)]
    pub rotation: i32,
    #[serde(default)]
    pub bitrate_kbps: i32,
    #[serde(default)]
    pub battery_pct: i32,
    #[serde(default)]
    pub blackout: bool,
    #[serde(default)]
    pub audio_enabled: bool,
    #[serde(default)]
    pub inject_status: i32,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppEntry {
    #[serde(default)]
    pub pkg: String,
    #[serde(default)]
    pub cls: String,
    #[serde(default)]
    pub label: String,
    #[serde(default)]
    pub running_on_ext: bool,
    #[serde(default)]
    pub task_id: i32,
    #[serde(default)]
    pub user_id: i32,
}

#[derive(Debug, Clone, Deserialize, Default)]
struct AppListPayload {
    #[serde(default)]
    apps: Vec<AppEntry>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FileEntry {
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub path: String,
    #[serde(default)]
    pub is_dir: bool,
    #[serde(default)]
    pub size: u64,
    #[serde(default)]
    pub modified_ms: i64,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct FileOpResponse {
    #[serde(default)]
    pub request_id: i64,
    #[serde(default)]
    pub op: String,
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub error: String,
    #[serde(default)]
    pub path: String,
    #[serde(default)]
    pub entries: Vec<FileEntry>,
    #[serde(default)]
    pub total_size: u64,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NotificationPayload {
    #[serde(default)]
    pub action: String,
    #[serde(default)]
    pub key: String,
    #[serde(default)]
    pub items: Vec<serde_json::Value>,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct MediaState {
    #[serde(default)]
    pub active: bool,
    #[serde(default)]
    pub pkg: String,
    #[serde(default)]
    pub app_label: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub artist: String,
    #[serde(default)]
    pub playing: bool,
    #[serde(default)]
    pub position_ms: i64,
    #[serde(default)]
    pub duration_ms: i64,
}

#[derive(Debug, Default)]
pub struct FeatureState {
    pub device: Option<DeviceState>,
    pub apps: Vec<AppEntry>,
    pub clipboard_text: Option<String>,
    pub clipboard_image: Option<Vec<u8>>,
    pub notifications: Vec<serde_json::Value>,
    pub media: Option<MediaState>,
    pub last_file_response: Option<FileOpResponse>,
    pub file_chunks: Vec<Vec<u8>>,
}

impl FeatureState {
    pub fn accept(&mut self, ty: u8, flags: u8, payload: &[u8]) -> Result<()> {
        match ty {
            DEVICE_STATE => self.device = Some(serde_json::from_slice(payload).context("device state")?),
            APP_LIST => {
                let parsed: AppListPayload = serde_json::from_slice(payload).context("app list")?;
                self.apps = parsed.apps;
            }
            CLIPBOARD_PUSH => {
                if payload.len() < 8 { return Ok(()); }
                let data = &payload[8..];
                if flags & 0x01 != 0 {
                    self.clipboard_image = Some(data.to_vec());
                    self.clipboard_text = None;
                } else {
                    self.clipboard_text = Some(String::from_utf8_lossy(data).into_owned());
                    self.clipboard_image = None;
                }
            }
            NOTIFICATION_EVENT => {
                let parsed: NotificationPayload = serde_json::from_slice(payload).context("notification")?;
                if parsed.action == "snapshot" {
                    self.notifications = parsed.items;
                }
            }
            MEDIA_STATE => self.media = Some(serde_json::from_slice(payload).context("media state")?),
            FILE_OP_RESPONSE => {
                self.last_file_response = Some(serde_json::from_slice(payload).context("file response")?);
            }
            FILE_PULL_CHUNK => self.file_chunks.push(payload.to_vec()),
            _ => {}
        }
        Ok(())
    }
}
