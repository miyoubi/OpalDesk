//! Persisted Linux client settings and lightweight i18n.

use anyhow::Result;
use serde::{Deserialize, Serialize};
use std::path::PathBuf;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct Config {
    pub host: String,
    pub port: u16,
    pub pin: String,
    pub token: String,
    pub codec: String,
    pub width: u32,
    pub height: u32,
    pub dpi: u32,
    pub fps: u32,
    pub bitrate_kbps: i32,
    pub transport: String,
    pub serial: String,
    pub adb_path: String,
    pub language: String,
    pub auto_reconnect: bool,
    pub audio_enabled: bool,
    pub hide_cursor: bool,
    pub companion_auto_connect: bool,
    pub notifications: bool,
    pub otp_autocopy: bool,
    pub media_mirror: bool,
    pub edge_gestures: bool,
    pub call_hud: bool,
    pub ble_scan: bool,
    pub temp_direct_open_max_mb: u32,
}

impl Default for Config {
    fn default() -> Self {
        Self {
            host: "192.168.1.244".into(),
            port: crate::protocol::DEFAULT_PORT,
            pin: String::new(),
            token: String::new(),
            codec: "hevc".into(),
            width: 1920,
            height: 1080,
            dpi: 160,
            fps: 60,
            bitrate_kbps: 16_000,
            transport: "wifi".into(),
            serial: String::new(),
            adb_path: String::new(),
            language: "system".into(),
            auto_reconnect: true,
            audio_enabled: true,
            hide_cursor: false,
            companion_auto_connect: false,
            notifications: true,
            otp_autocopy: true,
            media_mirror: true,
            edge_gestures: true,
            call_hud: true,
            ble_scan: false,
            temp_direct_open_max_mb: 64,
        }
    }
}

fn path() -> Result<PathBuf> {
    let home = std::env::var("HOME").unwrap_or_else(|_| "/tmp".into());
    Ok(PathBuf::from(home).join(".config/opalcast-linux/config.json"))
}

pub fn load() -> Config {
    let Ok(path) = path() else { return Config::default() };
    std::fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str(&raw).ok())
        .unwrap_or_default()
}

pub fn save(config: &Config) {
    let Ok(path) = path() else { return };
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    if let Ok(raw) = serde_json::to_string_pretty(config) {
        let _ = std::fs::write(path, raw);
    }
}

pub struct Strings {
    pub connect: &'static str,
    pub disconnect: &'static str,
    pub host: &'static str,
    pub pin: &'static str,
    pub transport: &'static str,
    pub serial: &'static str,
    pub detect: &'static str,
    pub apps: &'static str,
    pub files: &'static str,
    pub clipboard: &'static str,
    pub notifications: &'static str,
    pub media: &'static str,
    pub call: &'static str,
    pub settings: &'static str,
    pub no_video: &'static str,
}

pub fn strings(language: &str) -> Strings {
    if language.eq_ignore_ascii_case("zh") || language.eq_ignore_ascii_case("zh-cn") {
        Strings {
            connect: "连接", disconnect: "断开", host: "主机", pin: "配对码",
            transport: "传输", serial: "设备号", detect: "检测设备", apps: "应用",
            files: "文件", clipboard: "剪贴板", notifications: "通知", media: "媒体",
            call: "通话", settings: "设置", no_video: "连接 OpalDesk 主机以镜像桌面",
        }
    } else {
        Strings {
            connect: "Connect", disconnect: "Disconnect", host: "Host", pin: "PIN",
            transport: "Transport", serial: "Serial", detect: "Detect devices",
            apps: "Apps", files: "Files", clipboard: "Clipboard",
            notifications: "Notifications", media: "Media", call: "Call",
            settings: "Settings", no_video: "Connect to an OpalDesk host to mirror its desktop here.",
        }
    }
}
