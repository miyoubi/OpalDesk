//! Auxiliary OpalCast channels: device state, apps, clipboard, notifications, media, files, call.

use crate::protocol::{
    APK_INSTALL_STATUS, APP_LIST, CAMERA_STATE, CLIPBOARD_PUSH, DEVICE_STATE, FILE_OP_RESPONSE,
    FILE_PULL_CHUNK, FILE_TRANSFER_ACK, IME_REQUEST, MEDIA_STATE, MIC_STATE, NOTIFICATION_EVENT,
    WIFI_UPGRADE_READY,
};
use anyhow::{bail, Context, Result};
use serde::Deserialize;
use std::collections::BTreeMap;
use std::path::PathBuf;

fn be_i32(bytes: &[u8], offset: usize) -> Option<i32> {
    Some(i32::from_be_bytes(bytes.get(offset..offset + 4)?.try_into().ok()?))
}

fn be_i64(bytes: &[u8], offset: usize) -> Option<i64> {
    Some(i64::from_be_bytes(bytes.get(offset..offset + 8)?.try_into().ok()?))
}

fn be_u16(bytes: &[u8], offset: usize) -> Option<u16> {
    Some(u16::from_be_bytes(bytes.get(offset..offset + 2)?.try_into().ok()?))
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct DeviceState {
    #[serde(default)] pub device_name: String,
    #[serde(default)] pub sink_type: i32,
    #[serde(default)] pub display_mode: i32,
    #[serde(default)] pub width: i32,
    #[serde(default)] pub height: i32,
    #[serde(default)] pub dpi: i32,
    #[serde(default)] pub fps: f64,
    #[serde(default)] pub rotation: i32,
    #[serde(default)] pub bitrate_kbps: i32,
    #[serde(default)] pub battery_pct: i32,
    #[serde(default)] pub blackout: bool,
    #[serde(default)] pub audio_enabled: bool,
    #[serde(default)] pub inject_status: i32,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct AppEntry {
    #[serde(default)] pub pkg: String,
    #[serde(default)] pub cls: String,
    #[serde(default)] pub label: String,
    #[serde(default)] pub running_on_ext: bool,
    #[serde(default)] pub task_id: i32,
    #[serde(default)] pub open_count: i32,
    #[serde(default)] pub user_id: i32,
    #[serde(default)] pub profile_type: String,
    #[serde(default)] pub icon: String,
}

#[derive(Debug, Clone, Deserialize, Default)]
struct AppListPayload {
    #[serde(default)] apps: Vec<AppEntry>,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct FileEntry {
    #[serde(default)] pub name: String,
    #[serde(default)] pub path: String,
    #[serde(default)] pub is_dir: bool,
    #[serde(default)] pub size: u64,
    #[serde(default)] pub modified_ms: i64,
    #[serde(default)] pub mime: String,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct FileStorageInfo {
    #[serde(default)] pub total_bytes: u64,
    #[serde(default)] pub free_bytes: u64,
    #[serde(default)] pub used_bytes: u64,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct FileOpResponse {
    #[serde(default)] pub request_id: i64,
    #[serde(default)] pub op: String,
    #[serde(default)] pub ok: bool,
    #[serde(default)] pub error: String,
    #[serde(default)] pub path: String,
    #[serde(default)] pub entries: Vec<FileEntry>,
    #[serde(default)] pub total_size: u64,
    #[serde(default)] pub thumbnail_base64: String,
    #[serde(default)] pub storage: Option<FileStorageInfo>,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NotificationPayload {
    #[serde(default)] pub action: String,
    #[serde(default)] pub key: String,
    #[serde(default)] pub items: Vec<serde_json::Value>,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct MediaState {
    #[serde(default)] pub active: bool,
    #[serde(default)] pub pkg: String,
    #[serde(default)] pub app_label: String,
    #[serde(default)] pub title: String,
    #[serde(default)] pub artist: String,
    #[serde(default)] pub playing: bool,
    #[serde(default)] pub position_ms: i64,
    #[serde(default)] pub duration_ms: i64,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct CallState {
    #[serde(default)] pub state: String,
    #[serde(default)] pub number: String,
    #[serde(default)] pub contact_name: String,
    #[serde(default)] pub is_muted: bool,
    #[serde(default)] pub is_speaker_on: bool,
    #[serde(default)] pub can_answer: bool,
    #[serde(default)] pub can_reject: bool,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct MicState {
    #[serde(default)] pub active: bool,
    #[serde(default)] pub supported: bool,
    #[serde(default)] pub message: String,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct CameraState {
    #[serde(default)] pub active: bool,
    #[serde(default)] pub supported: bool,
    #[serde(default)] pub message: String,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct ApkInstallStatus {
    #[serde(default)] pub install_id: i64,
    #[serde(default)] pub stage: String,
    #[serde(default)] pub progress: i32,
    #[serde(default)] pub package_name: String,
    #[serde(default)] pub message: String,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct ImeRequest {
    #[serde(default)] pub show: bool,
    #[serde(default)] pub input_type: i32,
}

#[derive(Debug, Clone, Default)]
pub struct FileTransferAck {
    pub transfer_id: i32,
    pub status: u8,
    pub path_or_error: String,
}

#[derive(Debug, Clone)]
pub struct DownloadState {
    pub transfer_id: i32,
    pub name: String,
    pub total_size: i64,
    pub data: Vec<u8>,
    pub path: Option<PathBuf>,
}

#[derive(Debug, Default)]
pub struct FeatureState {
    pub device: Option<DeviceState>,
    pub apps: Vec<AppEntry>,
    pub clipboard_text: Option<String>,
    pub clipboard_image: Option<Vec<u8>>,
    pub notifications: Vec<serde_json::Value>,
    pub media: Option<MediaState>,
    pub call: Option<CallState>,
    pub mic: Option<MicState>,
    pub camera: Option<CameraState>,
    pub apk_status: Option<ApkInstallStatus>,
    pub ime: ImeRequest,
    pub last_file_response: Option<FileOpResponse>,
    pub last_ack: Option<FileTransferAck>,
    pub wifi_upgrade_ready: Option<serde_json::Value>,
    pub downloads: BTreeMap<i32, DownloadState>,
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
            crate::protocol::CALL_STATE => {
                self.call = Some(serde_json::from_slice(payload).context("call state")?);
            }
            MIC_STATE => self.mic = Some(serde_json::from_slice(payload).context("mic state")?),
            CAMERA_STATE => self.camera = Some(serde_json::from_slice(payload).context("camera state")?),
            APK_INSTALL_STATUS => {
                self.apk_status = Some(serde_json::from_slice(payload).context("apk status")?);
            }
            IME_REQUEST => self.ime = serde_json::from_slice(payload).context("ime request")?,
            FILE_OP_RESPONSE => {
                self.last_file_response = Some(serde_json::from_slice(payload).context("file response")?);
            }
            FILE_TRANSFER_ACK => {
                if payload.len() < 6 { return Ok(()); }
                let text = String::from_utf8_lossy(&payload[5..]).into_owned();
                self.last_ack = Some(FileTransferAck {
                    transfer_id: be_i32(payload, 0).unwrap_or(0),
                    status: payload[4],
                    path_or_error: text,
                });
            }
            WIFI_UPGRADE_READY => {
                self.wifi_upgrade_ready = serde_json::from_slice(payload).ok();
            }
            FILE_PULL_CHUNK => self.accept_pull_chunk(payload)?,
            _ => {}
        }
        Ok(())
    }

    fn accept_pull_chunk(&mut self, payload: &[u8]) -> Result<()> {
        let transfer_id = be_i32(payload, 0).context("transfer id")?;
        let flags = *payload.get(4).context("chunk flags")?;
        let total_size = be_i64(payload, 5).unwrap_or(0);
        let name_len = be_u16(payload, 13).unwrap_or(0) as usize;
        let name_start = 15usize;
        let data_start = name_start.saturating_add(name_len);
        let name = String::from_utf8_lossy(payload.get(name_start..data_start).unwrap_or_default()).into_owned();
        if flags & 0x08 != 0 {
            self.downloads.remove(&transfer_id);
            return Ok(());
        }
        let entry = self.downloads.entry(transfer_id).or_insert_with(|| DownloadState {
            transfer_id,
            name: name.clone(),
            total_size,
            data: Vec::new(),
            path: None,
        });
        if let Some(data) = payload.get(data_start..) {
            entry.data.extend_from_slice(data);
        }
        if flags & 0x04 != 0 {
            let safe_name = name.rsplit('/').next().unwrap_or("opalcast-download").to_string();
            let dir = PathBuf::from(std::env::var("HOME").unwrap_or_else(|_| "/tmp".into()))
                .join("Downloads/opalcast");
            std::fs::create_dir_all(&dir)?;
            let path = dir.join(safe_name);
            std::fs::write(&path, &entry.data)?;
            entry.path = Some(path);
        }
        Ok(())
    }
}
