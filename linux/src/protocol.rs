//! OPD1 wire codec for the native OpalCast receiver. All integers are big-endian.

use anyhow::{bail, Result};
use serde::{Deserialize, Serialize};
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};

pub const MAGIC: [u8; 4] = *b"OPD1";
pub const HEADER_LEN: usize = 18;
pub const MAX_PAYLOAD: usize = 16 * 1024 * 1024;
pub const DEFAULT_PORT: u16 = 19878;

pub const VIDEO_CONFIG: u8 = 0x01;
pub const VIDEO_FRAME: u8 = 0x02;
pub const AUDIO_CONFIG: u8 = 0x03;
pub const AUDIO_FRAME: u8 = 0x04;
pub const DEVICE_STATE: u8 = 0x10;
pub const CLIPBOARD_PUSH: u8 = 0x11;
pub const AUTH_RESULT: u8 = 0x12;
pub const FILE_TRANSFER_ACK: u8 = 0x13;
pub const WIFI_UPGRADE_READY: u8 = 0x14;
pub const APP_LIST: u8 = 0x15;
pub const IME_REQUEST: u8 = 0x16;
pub const MIC_STATE: u8 = 0x17;
pub const CAMERA_STATE: u8 = 0x18;
pub const NOTIFICATION_EVENT: u8 = 0x19;
pub const MEDIA_STATE: u8 = 0x1a;
pub const FILE_OP_RESPONSE: u8 = 0x1b;
pub const FILE_PULL_CHUNK: u8 = 0x1c;
pub const APK_INSTALL_STATUS: u8 = 0x1d;
pub const CALL_STATE: u8 = 0x1e;
pub const PONG: u8 = 0x1f;

pub const HELLO: u8 = 0x20;
pub const RESIZE_CONFIG: u8 = 0x21;
pub const REQUEST_IDR: u8 = 0x22;
pub const INPUT_MOUSE: u8 = 0x23;
pub const INPUT_TOUCH: u8 = 0x24;
pub const INPUT_KEY: u8 = 0x25;
pub const INPUT_TEXT: u8 = 0x26;
pub const SYSTEM_ACTION: u8 = 0x27;
pub const FILE_TRANSFER_CHUNK: u8 = 0x28;
pub const LIST_APPS: u8 = 0x2a;
pub const WINDOW_ACTION: u8 = 0x2b;
pub const MIC_CONFIG: u8 = 0x2c;
pub const MIC_FRAME: u8 = 0x2d;
pub const CAMERA_CONFIG: u8 = 0x2e;
pub const PING: u8 = 0x2f;
pub const CAMERA_FRAME: u8 = 0x30;
pub const NOTIFICATION_ACTION: u8 = 0x31;
pub const MEDIA_ACTION: u8 = 0x32;
pub const FILE_OP_REQUEST: u8 = 0x33;
pub const APK_INSTALL_REQUEST: u8 = 0x34;
pub const CALL_ACTION: u8 = 0x35;

pub const FLAG_VIDEO_KEYFRAME: u8 = 0x01;
pub const FLAG_VIDEO_CONFIG_INLINE: u8 = 0x02;

#[derive(Clone, Debug)]
pub struct Frame {
    pub ty: u8,
    pub flags: u8,
    pub timestamp_us: u64,
    pub payload: Vec<u8>,
}

impl Frame {
    pub fn new(ty: u8, flags: u8, timestamp_us: u64, payload: Vec<u8>) -> Result<Self> {
        if payload.len() > MAX_PAYLOAD {
            bail!("payload too large: {}", payload.len());
        }
        Ok(Self { ty, flags, timestamp_us, payload })
    }

    pub async fn read<R: AsyncRead + Unpin + ?Sized>(reader: &mut R) -> Result<Self> {
        let mut header = [0u8; HEADER_LEN];
        reader.read_exact(&mut header).await?;
        if &header[0..4] != &MAGIC {
            bail!("invalid OPD1 magic");
        }
        let len = u32::from_be_bytes(header[6..10].try_into()?) as usize;
        if len > MAX_PAYLOAD {
            bail!("invalid payload length: {}", len);
        }
        let timestamp_us = u64::from_be_bytes(header[10..18].try_into()?);
        let mut payload = vec![0u8; len];
        reader.read_exact(&mut payload).await?;
        Ok(Self { ty: header[4], flags: header[5], timestamp_us, payload })
    }

    pub async fn write<W: AsyncWrite + Unpin + ?Sized>(&self, writer: &mut W) -> Result<()> {
        if self.payload.len() > MAX_PAYLOAD {
            bail!("payload too large: {}", self.payload.len());
        }
        let mut header = [0u8; HEADER_LEN];
        header[0..4].copy_from_slice(&MAGIC);
        header[4] = self.ty;
        header[5] = self.flags;
        header[6..10].copy_from_slice(&(self.payload.len() as u32).to_be_bytes());
        header[10..18].copy_from_slice(&self.timestamp_us.to_be_bytes());
        writer.write_all(&header).await?;
        writer.write_all(&self.payload).await?;
        writer.flush().await?;
        Ok(())
    }
}

pub fn now_us() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .as_micros() as u64
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Hello<'a> {
    pub protocol_version: u8,
    pub client_name: &'a str,
    pub client_id: &'a str,
    pub preferred_codec: &'a str,
    pub width: u32,
    pub height: u32,
    pub dpi: u32,
    pub fps: u32,
    pub bitrate_kbps: u32,
    pub display_mode: u8,
    pub audio_enabled: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub auth_token: Option<&'a str>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub pin_code: Option<&'a str>,
    pub transport_hint: &'a str,
    pub client_platform: &'a str,
    pub session_role: &'a str,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub app_package: Option<&'a str>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub app_activity: Option<&'a str>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub app_user_id: Option<i32>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthResult {
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub auth_token: String,
    #[serde(default)]
    pub permanent: bool,
    #[serde(default)]
    pub message: String,
    #[serde(default)]
    pub device_name: String,
    #[serde(default)]
    pub cert_fingerprint: String,
}

pub fn parse_auth_result(frame: &Frame) -> Result<AuthResult> {
    if frame.ty != AUTH_RESULT || frame.payload.is_empty() {
        bail!("expected AUTH_RESULT frame");
    }
    if frame.payload[0] == 0 {
        return Ok(AuthResult {
            ok: false,
            auth_token: String::new(),
            permanent: false,
            message: String::from_utf8_lossy(&frame.payload[1..]).into_owned(),
            device_name: String::new(),
            cert_fingerprint: String::new(),
        });
    }
    Ok(serde_json::from_slice(&frame.payload[1..])?)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn frame_round_trip() {
        let frame = Frame::new(HELLO, 0, 1234, b"{\"protocolVersion\":1}".to_vec()).unwrap();
        let mut buffer = Vec::new();
        futures::executor::block_on(frame.write(&mut buffer)).unwrap();
        assert_eq!(&buffer[0..4], &MAGIC);
        assert_eq!(u32::from_be_bytes(buffer[6..10].try_into().unwrap()), 21);
        let decoded = futures::executor::block_on(Frame::read(&mut buffer.as_slice())).unwrap();
        assert_eq!(decoded.ty, HELLO);
        assert_eq!(decoded.timestamp_us, 1234);
        assert_eq!(decoded.payload, frame.payload);
    }
}
