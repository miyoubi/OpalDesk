//! Encoding of winit input events into OpalCast uplink frames.

use crate::protocol::{Frame, INPUT_KEY, INPUT_MOUSE, INPUT_TOUCH, SYSTEM_ACTION, now_us};
use anyhow::Result;
use winit::keyboard::KeyCode;

pub const MOUSE_MOVE_ABS: u8 = 0;
pub const MOUSE_BUTTON_DOWN: u8 = 1;
pub const MOUSE_BUTTON_UP: u8 = 2;
pub const MOUSE_SCROLL: u8 = 3;
pub const MOUSE_HOVER_EXIT: u8 = 4;

pub const TOUCH_DOWN: u8 = 0;
pub const TOUCH_UP: u8 = 1;
pub const TOUCH_MOVE: u8 = 2;
pub const TOUCH_CANCEL: u8 = 3;
pub const TOUCH_POINTER_DOWN: u8 = 5;
pub const TOUCH_POINTER_UP: u8 = 6;

pub const BUTTON_PRIMARY: i32 = 1;
pub const BUTTON_SECONDARY: i32 = 2;
pub const BUTTON_TERTIARY: i32 = 4;

pub const ACTION_HOME: u8 = 1;
pub const ACTION_BACK: u8 = 2;
pub const ACTION_RECENTS: u8 = 3;
pub const ACTION_DISCONNECT: u8 = 8;

pub struct InputEncoder {
    pub width: u32,
    pub height: u32,
    buttons: i32,
}

impl InputEncoder {
    pub fn new(width: u32, height: u32) -> Self {
        Self { width, height, buttons: 0 }
    }

    fn mouse_payload(action: u8, x: f32, y: f32, buttons: i32, action_button: i32, h: f32, v: f32) -> Vec<u8> {
        let mut payload = Vec::with_capacity(25);
        payload.push(action);
        payload.extend_from_slice(&x.to_be_bytes());
        payload.extend_from_slice(&y.to_be_bytes());
        payload.extend_from_slice(&buttons.to_be_bytes());
        payload.extend_from_slice(&action_button.to_be_bytes());
        payload.extend_from_slice(&h.to_be_bytes());
        payload.extend_from_slice(&v.to_be_bytes());
        payload
    }

    pub fn move_abs(&mut self, x: f32, y: f32) -> Result<Frame> {
        let (x, y) = self.clamp(x, y);
        Frame::new(INPUT_MOUSE, 0, now_us(), Self::mouse_payload(MOUSE_MOVE_ABS, x, y, self.buttons, 0, 0.0, 0.0))
    }

    pub fn button(&mut self, x: f32, y: f32, mask: i32, down: bool) -> Result<Frame> {
        let (x, y) = self.clamp(x, y);
        let action_button = mask;
        if down {
            self.buttons |= mask;
        } else {
            self.buttons &= !mask;
        }
        let action = if down { MOUSE_BUTTON_DOWN } else { MOUSE_BUTTON_UP };
        Frame::new(INPUT_MOUSE, 0, now_us(), Self::mouse_payload(action, x, y, self.buttons, action_button, 0.0, 0.0))
    }

    pub fn scroll(&mut self, x: f32, y: f32, h: f32, v: f32) -> Result<Frame> {
        let (x, y) = self.clamp(x, y);
        Frame::new(INPUT_MOUSE, 0, now_us(), Self::mouse_payload(MOUSE_SCROLL, x, y, self.buttons, 0, h, v))
    }

    pub fn key(&self, action: u8, keycode: i32, repeat: i32) -> Result<Frame> {
        let mut payload = Vec::with_capacity(13);
        payload.push(action);
        payload.extend_from_slice(&keycode.to_be_bytes());
        payload.extend_from_slice(&0i32.to_be_bytes()); // metaState
        payload.extend_from_slice(&repeat.to_be_bytes());
        Frame::new(INPUT_KEY, 0, now_us(), payload)
    }

    pub fn system(action: u8, arg: i32) -> Result<Frame> {
        let mut payload = Vec::with_capacity(5);
        payload.push(action);
        payload.extend_from_slice(&arg.to_be_bytes());
        Frame::new(SYSTEM_ACTION, 0, now_us(), payload)
    }

    pub fn touch(action: u8, index: u8, points: &[(i32, f32, f32, f32)]) -> Result<Frame> {
        let count = points.len().min(10);
        let mut payload = Vec::with_capacity(3 + 16 * count);
        payload.push(action);
        payload.push(index);
        payload.push(count as u8);
        for point in points.iter().take(count) {
            payload.extend_from_slice(&point.0.to_be_bytes());
            payload.extend_from_slice(&point.1.to_be_bytes());
            payload.extend_from_slice(&point.2.to_be_bytes());
            payload.extend_from_slice(&point.3.to_be_bytes());
        }
        Frame::new(INPUT_TOUCH, 0, now_us(), payload)
    }

    fn clamp(&self, x: f32, y: f32) -> (f32, f32) {
        (
            x.clamp(0.0, self.width.saturating_sub(1) as f32),
            y.clamp(0.0, self.height.saturating_sub(1) as f32),
        )
    }
}

pub fn android_keycode_egui(key: egui::Key) -> i32 {
    use egui::Key;
    match key {
        Key::Escape => 111,
        Key::Backspace => 67,
        Key::Tab => 61,
        Key::Enter => 66,
        Key::Space => 62,
        Key::ArrowLeft => 21,
        Key::ArrowRight => 22,
        Key::ArrowUp => 19,
        Key::ArrowDown => 20,
        Key::Home => 122,
        Key::End => 123,
        Key::PageUp => 92,
        Key::PageDown => 93,
        Key::Delete => 112,
        Key::Insert => 124,
        Key::F1 | Key::F2 | Key::F3 | Key::F4 | Key::F5 | Key::F6
        | Key::F7 | Key::F8 | Key::F9 | Key::F10 | Key::F11 | Key::F12 =>
            131 + (key as i32 - Key::F1 as i32),
        Key::Num0 => 7,
        Key::Num1 => 8,
        Key::Num2 => 9,
        Key::Num3 => 10,
        Key::Num4 => 11,
        Key::Num5 => 12,
        Key::Num6 => 13,
        Key::Num7 => 14,
        Key::Num8 => 15,
        Key::Num9 => 16,
        Key::A => 29,
        Key::B => 30,
        Key::C => 31,
        Key::D => 32,
        Key::E => 33,
        Key::F => 34,
        Key::G => 35,
        Key::H => 36,
        Key::I => 37,
        Key::J => 38,
        Key::K => 39,
        Key::L => 40,
        Key::M => 41,
        Key::N => 42,
        Key::O => 43,
        Key::P => 44,
        Key::Q => 45,
        Key::R => 46,
        Key::S => 47,
        Key::T => 48,
        Key::U => 49,
        Key::V => 50,
        Key::W => 51,
        Key::X => 52,
        Key::Y => 53,
        Key::Z => 54,
        _ => 0,
    }
}

pub fn android_keycode(key: KeyCode) -> i32 {
    use KeyCode::*;
    match key {
        Escape => 111,
        Backspace => 67,
        Tab => 61,
        Enter | NumpadEnter => 66,
        Space => 62,
        ShiftLeft | ShiftRight => 59,
        ControlLeft | ControlRight => 113,
        AltLeft | AltRight => 57,
        SuperLeft | SuperRight => 117,
        ArrowLeft => 21,
        ArrowRight => 22,
        ArrowUp => 19,
        ArrowDown => 20,
        Home => 122,
        End => 123,
        PageUp => 92,
        PageDown => 93,
        Delete => 112,
        Insert => 124,
        F1 => 131,
        F2 => 132,
        F3 => 133,
        F4 => 134,
        F5 => 135,
        F6 => 136,
        F7 => 137,
        F8 => 138,
        F9 => 139,
        F10 => 140,
        F11 => 141,
        F12 => 142,
        Digit0 => 7,
        Digit1 => 8,
        Digit2 => 9,
        Digit3 => 10,
        Digit4 => 11,
        Digit5 => 12,
        Digit6 => 13,
        Digit7 => 14,
        Digit8 => 15,
        Digit9 => 16,
        KeyA => 29,
        KeyB => 30,
        KeyC => 31,
        KeyD => 32,
        KeyE => 33,
        KeyF => 34,
        KeyG => 35,
        KeyH => 36,
        KeyI => 37,
        KeyJ => 38,
        KeyK => 39,
        KeyL => 40,
        KeyM => 41,
        KeyN => 42,
        KeyO => 43,
        KeyP => 44,
        KeyQ => 45,
        KeyR => 46,
        KeyS => 47,
        KeyT => 48,
        KeyU => 49,
        KeyV => 50,
        KeyW => 51,
        KeyX => 52,
        KeyY => 53,
        KeyZ => 54,
        _ => 0,
    }
}
