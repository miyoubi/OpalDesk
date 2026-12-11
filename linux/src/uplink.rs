//! Constructors for OpalCast uplink frames used by the parity features.

use crate::protocol::{
    Frame, CAMERA_CONFIG, FILE_OP_REQUEST, FILE_TRANSFER_CHUNK, INPUT_TEXT, LIST_APPS, MEDIA_ACTION, MIC_CONFIG,
    NOTIFICATION_ACTION, REQUEST_IDR, RESIZE_CONFIG, WINDOW_ACTION, APK_INSTALL_REQUEST, CALL_ACTION,
    now_us,
};
use anyhow::Result;

pub const CHUNK_START: u8 = 0x01;
pub const CHUNK_DATA: u8 = 0x02;
pub const CHUNK_END: u8 = 0x04;
pub const CHUNK_ABORT: u8 = 0x08;

pub fn file_transfer_chunk(
    transfer_id: i32,
    flags: u8,
    name: &str,
    total_size: i64,
    data: &[u8],
) -> Result<Frame> {
    let mut payload = Vec::with_capacity(15 + name.len() + data.len());
    payload.extend_from_slice(&transfer_id.to_be_bytes());
    payload.push(flags);
    if flags & CHUNK_START != 0 {
        payload.extend_from_slice(&(name.len() as u16).to_be_bytes());
        payload.extend_from_slice(name.as_bytes());
        payload.extend_from_slice(&total_size.to_be_bytes());
    }
    payload.extend_from_slice(data);
    Frame::new(FILE_TRANSFER_CHUNK, 0, now_us(), payload)
}

pub fn list_apps() -> Result<Frame> {
    Frame::new(LIST_APPS, 0, now_us(), Vec::new())
}

pub fn request_idr() -> Result<Frame> {
    Frame::new(REQUEST_IDR, 0, now_us(), Vec::new())
}

pub fn resize_config(
    width: u16,
    height: u16,
    dpi: u16,
    fps_x100: u16,
    bitrate_kbps: i32,
    display_mode: u8,
    rotation: u8,
) -> Result<Frame> {
    let mut payload = Vec::with_capacity(14);
    payload.extend_from_slice(&(width & !7).to_be_bytes());
    payload.extend_from_slice(&height.to_be_bytes());
    payload.extend_from_slice(&dpi.to_be_bytes());
    payload.extend_from_slice(&fps_x100.to_be_bytes());
    payload.extend_from_slice(&bitrate_kbps.to_be_bytes());
    payload.push(display_mode);
    payload.push(rotation);
    Frame::new(RESIZE_CONFIG, 0, now_us(), payload)
}

pub fn text(mode: u8, seq: i64, value: &str, png: bool) -> Result<Frame> {
    let mut payload = Vec::with_capacity(9 + value.len());
    payload.push(mode);
    payload.extend_from_slice(&seq.to_be_bytes());
    payload.extend_from_slice(value.as_bytes());
    Frame::new(INPUT_TEXT, if png { 0x01 } else { 0 }, now_us(), payload)
}

fn json_frame(ty: u8, value: &serde_json::Value) -> Result<Frame> {
    Frame::new(ty, 0, now_us(), serde_json::to_vec(value)?)
}

pub fn file_op_request(value: &serde_json::Value) -> Result<Frame> {
    json_frame(FILE_OP_REQUEST, value)
}

pub fn notification_action(value: &serde_json::Value) -> Result<Frame> {
    json_frame(NOTIFICATION_ACTION, value)
}

pub fn media_action(value: &serde_json::Value) -> Result<Frame> {
    json_frame(MEDIA_ACTION, value)
}

pub fn window_action(value: &serde_json::Value) -> Result<Frame> {
    json_frame(WINDOW_ACTION, value)
}

pub fn mic_config(value: &serde_json::Value) -> Result<Frame> {
    json_frame(MIC_CONFIG, value)
}

pub fn camera_config(value: &serde_json::Value) -> Result<Frame> {
    json_frame(CAMERA_CONFIG, value)
}

pub fn apk_install_request(value: &serde_json::Value) -> Result<Frame> {
    json_frame(APK_INSTALL_REQUEST, value)
}

pub fn call_action(value: &serde_json::Value) -> Result<Frame> {
    json_frame(CALL_ACTION, value)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resize_payload_is_14_bytes() {
        let frame = resize_config(1920, 1080, 160, 6000, 16000, 0, 0).unwrap();
        assert_eq!(frame.payload.len(), 14);
        assert_eq!(u16::from_be_bytes(frame.payload[0..2].try_into().unwrap()), 1920);
        assert_eq!(frame.payload[13], 0);
    }
}
