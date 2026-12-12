mod adb;
mod features;
mod input;
mod media;
mod net;
mod protocol;
mod uplink;

use anyhow::Result;
use clap::Parser;
use eframe::egui;
use features::FeatureState;
use input::{android_keycode_egui, InputEncoder, BUTTON_PRIMARY, BUTTON_SECONDARY, BUTTON_TERTIARY};
use media::{AudioPipeline, VideoPipeline};
use net::Session;
use protocol::{
    Frame, Hello, AUDIO_CONFIG, AUDIO_FRAME, PING, PONG, VIDEO_CONFIG, VIDEO_FRAME,
};
use std::time::Duration;
use tokio::runtime::Runtime;
use tokio::time::timeout;

#[derive(Parser, Debug)]
#[command(name = "opalcast-linux")]
struct Args {
    #[arg(long, default_value = "192.168.1.244")]
    host: String,
    #[arg(long, default_value_t = protocol::DEFAULT_PORT)]
    port: u16,
    #[arg(long, default_value = "")]
    pin: String,
    #[arg(long, default_value = "")]
    token: String,
    #[arg(long, default_value_t = 1280)]
    width: u32,
    #[arg(long, default_value_t = 720)]
    height: u32,
    #[arg(long, default_value_t = 160)]
    dpi: u32,
    #[arg(long, default_value_t = 60)]
    fps: u32,
    #[arg(long, default_value = "hevc")]
    codec: String,
    #[arg(long, default_value = "wifi", help = "wifi or usb (ADB forward)")]
    transport: String,
    #[arg(long, default_value = "", help = "ADB device serial")]
    serial: String,
    #[arg(long, default_value = "", help = "path to adb binary")]
    adb: String,
    #[arg(long, help = "connect automatically using CLI arguments")]
    connect: bool,
}

struct App {
    runtime: Runtime,
    host: String,
    port: u16,
    pin: String,
    token: String,
    width: u32,
    height: u32,
    dpi: u32,
    fps: u32,
    codec: String,
    transport: String,
    serial: String,
    adb_path: String,
    auto_connect: bool,
    session: Option<Session>,
    video: Option<VideoPipeline>,
    audio: Option<AudioPipeline>,
    features: FeatureState,
    input: InputEncoder,
    texture: Option<egui::TextureHandle>,
    remote_size: (u32, u32),
    status: String,
    error: Option<String>,
    clipboard_draft: String,
    file_op_draft: String,
    seq: i64,
    pointer_down: bool,
    last_pointer: Option<egui::Pos2>,
}

impl App {
    fn new(args: Args, runtime: Runtime) -> Self {
        let width = args.width;
        let height = args.height;
        let auto_connect = args.connect;
        let mut app = Self {
            runtime,
            host: args.host,
            port: args.port,
            pin: args.pin,
            token: args.token,
            width,
            height,
            dpi: args.dpi,
            fps: args.fps,
            codec: args.codec,
            transport: args.transport,
            serial: args.serial,
            adb_path: args.adb,
            auto_connect,
            session: None,
            video: None,
            audio: None,
            features: FeatureState::default(),
            input: InputEncoder::new(width, height),
            texture: None,
            remote_size: (width, height),
            status: "Disconnected".into(),
            error: None,
            clipboard_draft: String::new(),
            file_op_draft: r#"{"requestId":1,"op":"list","path":"/sdcard","maxDepth":1}"#.into(),
            seq: 1,
            pointer_down: false,
            last_pointer: None,
        };
        if auto_connect {
            app.connect();
        }
        app
    }

    fn connect(&mut self) {
        self.error = None;
        self.status = "Connecting…".into();
        let use_usb = self.transport.eq_ignore_ascii_case("usb") || self.transport.eq_ignore_ascii_case("adb");
        let key = if use_usb { format!("adb:{}", self.serial.trim()) } else { self.host.clone() };
        let token = if self.token.is_empty() { net::saved_token(&key) } else { Some(self.token.clone()) };
        let pin = if token.is_some() { None } else if self.pin.is_empty() { None } else { Some(self.pin.clone()) };
        let hint = if use_usb { adb::transport_hint(&self.serial) } else { "wifi_tls" };
        let hello = Hello {
            protocol_version: 1,
            client_name: "OpalCast Linux",
            client_id: "opalcast-linux",
            preferred_codec: &self.codec,
            width: self.width,
            height: self.height,
            dpi: self.dpi,
            fps: self.fps,
            bitrate_kbps: 16000,
            display_mode: 0,
            audio_enabled: true,
            auth_token: token.as_deref(),
            pin_code: pin.as_deref(),
            transport_hint: hint,
            client_platform: "linux",
            session_role: "desktop",
        };
        let result = if use_usb {
            self.runtime.block_on(net::connect_adb(
                if self.adb_path.is_empty() { None } else { Some(&self.adb_path) },
                &self.serial,
                &hello,
            ))
        } else {
            self.runtime.block_on(net::connect(&self.host, self.port, &hello))
        };
        match result {
            Ok(session) => {
                self.status = if session.fingerprint.is_empty() {
                    format!("Connected via {hint} · {}", session.key)
                } else {
                    format!("Connected · {}", session.fingerprint)
                };
                self.session = Some(session);
            }
            Err(err) => {
                self.status = "Connection failed".into();
                self.error = Some(format!("{err:#}"));
            }
        }
    }

    fn send(&mut self, frame: Frame) {
        let Some(session) = self.session.as_mut() else { return };
        let _ = self.runtime.block_on(net::write_frame(&mut *session.stream, &frame));
    }

    fn drain(&mut self, max_frames: usize) {
        for _ in 0..max_frames {
            let Some(session) = self.session.as_mut() else { return };
            let read = self.runtime.block_on(async {
                timeout(Duration::from_millis(1), Frame::read(&mut *session.stream)).await
            });
            let frame = match read {
                Ok(Ok(frame)) => frame,
                _ => return,
            };
            match frame.ty {
                VIDEO_CONFIG => {
                    if frame.payload.len() < 11 { continue; }
                    let codec = frame.payload[0];
                    let width = u16::from_be_bytes(frame.payload[1..3].try_into().unwrap()) as u32;
                    let height = u16::from_be_bytes(frame.payload[3..5].try_into().unwrap()) as u32;
                    self.remote_size = (width, height);
                    self.input = InputEncoder::new(width, height);
                    match VideoPipeline::new(codec, width, height) {
                        Ok(pipeline) => self.video = Some(pipeline),
                        Err(err) => self.error = Some(format!("video: {err:#}")),
                    }
                }
                VIDEO_FRAME => {
                    if let Some(pipeline) = self.video.as_ref() {
                        if let Err(err) = pipeline.push(&frame.payload) {
                            tracing::warn!("video push: {err:#}");
                        }
                    }
                }
                AUDIO_CONFIG => {
                    if frame.payload.len() < 6 { continue; }
                    if frame.payload[0] == media::AUDIO_AAC_LC {
                        let rate = i32::from_be_bytes(frame.payload[1..5].try_into().unwrap());
                        let channels = frame.payload[5];
                        if let Ok(pipeline) = AudioPipeline::new(rate, channels, &frame.payload[6..]) {
                            self.audio = Some(pipeline);
                        }
                    }
                }
                AUDIO_FRAME => {
                    if let Some(pipeline) = self.audio.as_ref() {
                        let _ = pipeline.push(&frame.payload);
                    }
                }
                PING => {
                    let pong = Frame::new(PONG, 0, frame.timestamp_us, frame.payload).unwrap();
                    self.send(pong);
                }
                _ => {
                    if let Err(err) = self.features.accept(frame.ty, frame.flags, &frame.payload) {
                        tracing::warn!("feature frame 0x{:02x}: {err:#}", frame.ty);
                    }
                }
            }
        }
    }

    fn update_texture(&mut self, ctx: &egui::Context) {
        let Some(video) = self.video.as_ref() else { return };
        let Some((w, h, rgba)) = video.pull_rgba() else { return };
        if w == 0 || h == 0 || rgba.len() < (w * h * 4) as usize { return; }
        let image = egui::ColorImage::from_rgba_unmultiplied([w as usize, h as usize], &rgba);
        match self.texture.as_mut() {
            Some(texture) => texture.set(image, egui::TextureOptions::NEAREST),
            None => {
                self.texture = Some(ctx.load_texture("opalcast-video", image, egui::TextureOptions::NEAREST));
            }
        }
    }
}

impl eframe::App for App {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.drain(12);
        self.update_texture(ctx);

        let key_events: Vec<_> = ctx.input(|i| i.events.clone());
        for event in key_events {
            if let egui::Event::Key { key, pressed, repeat, .. } = event {
                let code = android_keycode_egui(key);
                if code == 0 { continue; }
                let frame = self.input.key(if pressed { 0 } else { 1 }, code, repeat as i32).unwrap();
                self.send(frame);
            }
        }

        egui::TopBottomPanel::top("opalcast-toolbar").show(ctx, |ui| {
            ui.horizontal(|ui| {
                ui.label("Host");
                ui.text_edit_singleline(&mut self.host);
                ui.label("PIN");
                ui.text_edit_singleline(&mut self.pin);
                ui.label("Transport");
                ui.text_edit_singleline(&mut self.transport);
                if self.transport.eq_ignore_ascii_case("usb") || self.transport.eq_ignore_ascii_case("adb") {
                    ui.label("Serial");
                    ui.text_edit_singleline(&mut self.serial);
                    ui.label("adb");
                    ui.text_edit_singleline(&mut self.adb_path);
                    if ui.button("Detect devices").clicked() {
                        match adb::locate_adb(if self.adb_path.is_empty() { None } else { Some(&self.adb_path) })
                            .and_then(|adb| adb::list_devices(&adb))
                        {
                            Ok(devices) => {
                                self.status = format!("ADB devices: {}", devices.join(", "));
                                if devices.len() == 1 { self.serial = devices[0].clone(); }
                            }
                            Err(err) => self.error = Some(format!("{err:#}")),
                        }
                    }
                }
                if ui.button("Connect").clicked() { self.connect(); }
                ui.separator();
                ui.label(&self.status);
                if ui.button("Home").clicked() {
                    let frame = InputEncoder::system(1, 0).unwrap(); self.send(frame);
                }
                if ui.button("Back").clicked() {
                    let frame = InputEncoder::system(2, 0).unwrap(); self.send(frame);
                }
                if ui.button("Recents").clicked() {
                    let frame = InputEncoder::system(3, 0).unwrap(); self.send(frame);
                }
                if ui.button("IDR").clicked() {
                    if let Ok(frame) = uplink::request_idr() { self.send(frame); }
                }
                if ui.button("Disconnect").clicked() {
                    let frame = InputEncoder::system(8, 0).unwrap(); self.send(frame);
                    self.session = None; self.video = None; self.audio = None;
                    self.status = "Disconnected".into();
                }
            });
            if let Some(err) = &self.error { ui.colored_label(egui::Color32::RED, err); }
        });

        egui::SidePanel::right("opalcast-features").min_width(250.0).show(ctx, |ui| {
            ui.heading("Device");
            if let Some(device) = &self.features.device {
                ui.label(format!("{} · {}×{} @ {} {}", device.device_name, device.width, device.height, device.fps, device.device_name));
            } else { ui.label("No device state"); }
            ui.separator();
            ui.heading("Apps");
            for app in self.features.apps.iter().take(40) {
                ui.label(format!("{} — {}", app.label, app.pkg));
            }
            if self.features.apps.is_empty() { ui.label("No app list"); }
            if ui.button("Refresh apps").clicked() {
                if let Ok(frame) = uplink::list_apps() { self.send(frame); }
            }
            ui.separator();
            ui.heading("Clipboard");
            ui.text_edit_multiline(&mut self.clipboard_draft);
            if ui.button("Send text").clicked() {
                if let Ok(frame) = uplink::text(0, self.seq, &self.clipboard_draft, false) {
                    self.send(frame); self.seq += 1;
                }
            }
            if let Some(text) = &self.features.clipboard_text {
                ui.label(format!("Host clipboard: {text}"));
            }
            ui.separator();
            ui.heading("Files");
            ui.text_edit_singleline(&mut self.file_op_draft);
            if ui.button("Send file op").clicked() {
                if let Ok(value) = serde_json::from_str(&self.file_op_draft) {
                    if let Ok(frame) = uplink::file_op_request(&value) { self.send(frame); }
                }
            }
            if let Some(response) = &self.features.last_file_response {
                ui.label(format!("{}: {}", response.op, if response.ok { "ok" } else { &response.error }));
                for entry in response.entries.iter().take(20) { ui.label(format!("{} {}", entry.name, entry.path)); }
            }
            ui.separator();
            ui.heading("Media");
            if let Some(media) = &self.features.media {
                ui.label(format!("{} — {}", media.title, media.artist));
            }
            ui.heading("Notifications");
            for item in self.features.notifications.iter().take(20) {
                ui.label(item.to_string());
            }
        });

        egui::CentralPanel::default().show(ctx, |ui| {
            if let Some(texture) = self.texture.clone() {
                let available = ui.available_size();
                let (rw, rh) = self.remote_size;
                let scale = (available.x / rw as f32).min(available.y / rh as f32);
                let size = egui::vec2(rw as f32 * scale, rh as f32 * scale);
                let response = ui.add(
                    egui::Image::from_texture((texture.id(), texture.size_vec2()))
                        .fit_to_exact_size(size)
                        .sense(egui::Sense::click_and_drag()),
                );
                let pointer = ui.input(|i| i.pointer.hover_pos());
                if response.rect.contains(pointer.unwrap_or_default()) {
                    if let Some(pos) = pointer {
                        let x = (pos.x - response.rect.min.x) * rw as f32 / response.rect.width().max(1.0);
                        let y = (pos.y - response.rect.min.y) * rh as f32 / response.rect.height().max(1.0);
                        if self.last_pointer != Some(pos) {
                            if let Ok(frame) = self.input.move_abs(x, y) { self.send(frame); }
                            self.last_pointer = Some(pos);
                        }
                        let down = ui.input(|i| i.pointer.button_down(egui::PointerButton::Primary));
                        if down != self.pointer_down {
                            if let Ok(frame) = self.input.button(x, y, BUTTON_PRIMARY, down) { self.send(frame); }
                            self.pointer_down = down;
                        }
                        let scroll = ui.input(|i| i.smooth_scroll_delta + i.raw_scroll_delta);
                        if scroll != egui::Vec2::ZERO {
                            if let Ok(frame) = self.input.scroll(x, y, scroll.x / 48.0, -scroll.y / 48.0) {
                                self.send(frame);
                            }
                        }
                    }
                } else if self.pointer_down {
                    self.pointer_down = false;
                }
            } else {
                ui.centered_and_justified(|ui| {
                    ui.heading("OpalCast Linux");
                    ui.label("Connect to an OpalDesk host to mirror its desktop here.");
                });
            }
        });
    }
}

fn main() -> Result<()> {
    tracing_subscriber::fmt()
        .with_env_filter(tracing_subscriber::EnvFilter::from_default_env())
        .init();
    let args = Args::parse();
    let runtime = Runtime::new()?;

    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default()
            .with_title("OpalCast Linux")
            .with_inner_size([1280.0, 800.0]),
        ..Default::default()
    };
    if let Err(err) = eframe::run_native("OpalCast Linux", options, Box::new(move |_cc| {
        Ok(Box::new(App::new(args, runtime)))
    })) {
        eprintln!("OPALCAST_LINUX_GUI: {err}");
    }
    Ok(())
}
