mod adb;
mod config;
mod features;
mod gpu;
mod input;
mod media;
mod net;
mod protocol;
mod tether;
mod uplink;

use anyhow::Result;
use arboard::Clipboard;
use clap::Parser;
use eframe::egui;
use features::FeatureState;
use input::{
    android_keycode_egui, InputEncoder, BUTTON_PRIMARY, BUTTON_SECONDARY, BUTTON_TERTIARY,
    TOUCH_CANCEL, TOUCH_DOWN, TOUCH_MOVE, TOUCH_POINTER_DOWN, TOUCH_POINTER_UP, TOUCH_UP,
};
use media::{AudioPipeline, VideoPipeline};
use net::Session;
use protocol::{
    Frame, Hello, AUDIO_CONFIG, AUDIO_FRAME, CLIPBOARD_PUSH, PING, PONG, VIDEO_CONFIG, VIDEO_FRAME,
};
use std::time::{Duration, Instant};
use tokio::io::WriteHalf;
use tokio::runtime::Runtime;
use tokio::sync::mpsc;

#[derive(Parser, Debug)]
#[command(name = "opalcast-linux")]
struct Args {
    #[arg(long)] host: Option<String>,
    #[arg(long)] port: Option<u16>,
    #[arg(long)] pin: Option<String>,
    #[arg(long)] token: Option<String>,
    #[arg(long)] width: Option<u32>,
    #[arg(long)] height: Option<u32>,
    #[arg(long)] dpi: Option<u32>,
    #[arg(long)] fps: Option<u32>,
    #[arg(long)] codec: Option<String>,
    #[arg(long, help = "wifi or usb (ADB forward)")] transport: Option<String>,
    #[arg(long, help = "ADB device serial")] serial: Option<String>,
    #[arg(long, help = "path to adb binary")] adb: Option<String>,
    #[arg(long, help = "connect automatically using saved/CLI arguments")] connect: bool,
    #[arg(long, help = "session role: desktop, standalone_app, app_catalog, companion")]
    role: Option<String>,
    #[arg(long)] app_package: Option<String>,
    #[arg(long)] app_activity: Option<String>,
}

struct App {
    runtime: Runtime,
    config: config::Config,
    strings: config::Strings,
    role: String,
    app_package: String,
    app_activity: String,
    reconnecting: bool,
    was_connected: bool,
    reconnect_at: Option<std::time::Instant>,
    backoff_secs: u64,
    host: String,
    port: u16,
    pin: String,
    token: String,
    width: u32,
    height: u32,
    dpi: u32,
    fps: u32,
    bitrate_kbps: i32,
    codec: String,
    transport: String,
    serial: String,
    adb_path: String,
    auto_connect: bool,
    session: Option<Session>,
    writer: Option<WriteHalf<net::Stream>>,
    frame_rx: Option<mpsc::UnboundedReceiver<Result<Frame, String>>>,
    video: Option<VideoPipeline>,
    gpu_video: Option<gpu::GpuVideo>,
    gpu_state: Option<egui_wgpu::RenderState>,
    video_csd: Vec<u8>,
    video_codec: u8,
    show_settings: bool,
    show_home: bool,
    home_tab: String,
    show_connect: bool,
    show_quality: bool,
    tether_hosts: Vec<tether::UsbTetherDevice>,
    tether_status: String,
    next_app_refresh: Instant,
    show_performance: bool,
    decode_fps: f64,
    audio: Option<AudioPipeline>,
    features: FeatureState,
    input: InputEncoder,
    texture: Option<egui::TextureHandle>,
    first_frame_logged: bool,
    video_frames: u64,
    texture_frames: u64,
    push_us: u64,
    texture_us: u64,
    last_stats: Instant,
    remote_size: (u32, u32),
    status: String,
    error: Option<String>,
    clipboard_draft: String,
    app_query: String,
    file_op_draft: String,
    seq: i64,
    pointer_down: bool,
    last_pointer: Option<egui::Pos2>,
    touch_mode: bool,
    mouse_touch_active: bool,
    touch_events: u64,
    pointer_events: u64,
    touch_points: Vec<(i32, f32, f32, f32)>,
    video_rect: egui::Rect,
    toolbar_rect: egui::Rect,
    connect_rect: egui::Rect,
    settings_rect: egui::Rect,
    quality_rect: egui::Rect,
    audio_volume: f64,
    audio_muted: bool,
}

impl App {
    fn new(args: Args, runtime: Runtime, gpu_state: Option<egui_wgpu::RenderState>) -> Self {
        let mut cfg = config::load();
        if let Some(v) = args.host { cfg.host = v; }
        if let Some(v) = args.port { cfg.port = v; }
        if let Some(v) = args.pin { cfg.pin = v; }
        if let Some(v) = args.token { cfg.token = v; }
        if let Some(v) = args.width { cfg.width = v; }
        if let Some(v) = args.height { cfg.height = v; }
        if let Some(v) = args.dpi { cfg.dpi = v; }
        if let Some(v) = args.fps { cfg.fps = v; }
        if let Some(v) = args.codec { cfg.codec = v; }
        if let Some(v) = args.transport { cfg.transport = v; }
        if let Some(v) = args.serial { cfg.serial = v; }
        if let Some(v) = args.adb { cfg.adb_path = v; }
        let strings = config::strings(&cfg.language);
        let width = cfg.width;
        let height = cfg.height;
        let role = args.role.unwrap_or_else(|| "desktop".into());
        let app_package = args.app_package.unwrap_or_default();
        let app_activity = args.app_activity.unwrap_or_default();
        let auto_connect = args.connect;
        let mut app = Self {
            runtime,
            config: cfg.clone(),
            strings,
            role,
            app_package,
            app_activity,
            reconnecting: false,
            was_connected: false,
            reconnect_at: None,
            backoff_secs: 2,
            host: String::new(),
            port: 0,
            pin: String::new(),
            token: String::new(),
            width,
            height,
            dpi: 0,
            fps: 0,
            bitrate_kbps: cfg.bitrate_kbps,
            codec: String::new(),
            transport: String::new(),
            serial: String::new(),
            adb_path: String::new(),
            auto_connect: false,
            session: None,
            writer: None,
            frame_rx: None,
            video: None,
            gpu_video: None,
            gpu_state,
            video_csd: Vec::new(),
            video_codec: 0,
            show_settings: false,
            show_home: false,
            home_tab: "Devices".into(),
            show_connect: false,
            show_quality: false,
            tether_hosts: Vec::new(),
            tether_status: String::new(),
            next_app_refresh: Instant::now(),
            show_performance: false,
            decode_fps: 0.0,
            audio: None,
            features: FeatureState::default(),
            input: InputEncoder::new(width, height),
            texture: None,
            first_frame_logged: false,
            video_frames: 0,
            texture_frames: 0,
            push_us: 0,
            texture_us: 0,
            last_stats: Instant::now(),
            remote_size: (width, height),
            status: "Disconnected".into(),
            error: None,
            clipboard_draft: String::new(),
            app_query: String::new(),
            file_op_draft: r#"{"requestId":1,"op":"list","path":"/sdcard","maxDepth":1}"#.into(),
            seq: 1,
            pointer_down: false,
            last_pointer: None,
            touch_mode: true,
            mouse_touch_active: false,
            touch_events: 0,
            pointer_events: 0,
            touch_points: Vec::new(),
            video_rect: egui::Rect::from_min_size(egui::Pos2::ZERO, egui::Vec2::ZERO),
            toolbar_rect: egui::Rect::from_min_size(egui::Pos2::ZERO, egui::Vec2::ZERO),
            connect_rect: egui::Rect::from_min_size(egui::Pos2::ZERO, egui::Vec2::ZERO),
            settings_rect: egui::Rect::from_min_size(egui::Pos2::ZERO, egui::Vec2::ZERO),
            quality_rect: egui::Rect::from_min_size(egui::Pos2::ZERO, egui::Vec2::ZERO),
            audio_volume: 1.0,
            audio_muted: false,
        };
        app.host = app.config.host.clone();
        app.port = app.config.port;
        app.pin = app.config.pin.clone();
        app.token = app.config.token.clone();
        app.dpi = app.config.dpi;
        app.fps = app.config.fps;
        app.bitrate_kbps = app.config.bitrate_kbps;
        app.codec = app.config.codec.clone();
        app.transport = app.config.transport.clone();
        app.serial = app.config.serial.clone();
        app.adb_path = app.config.adb_path.clone();
        app.auto_connect = auto_connect;
        if auto_connect {
            app.connect();
        }
        app
    }

    fn connect(&mut self) {
        eprintln!("OPALCAST_LINUX_CONNECT transport={} host={} serial={} role={}",
            self.transport, self.host, self.serial, self.role);
        self.error = None;
        self.status = "Connecting…".into();
        let use_usb = self.transport.eq_ignore_ascii_case("usb") || self.transport.eq_ignore_ascii_case("adb");
        let use_tether = self.transport.eq_ignore_ascii_case("usb_tether") || self.transport.eq_ignore_ascii_case("tether");
        let key = if use_usb { format!("adb:{}", self.serial.trim()) } else { self.host.clone() };
        let token = if self.token.is_empty() { net::saved_token(&key) } else { Some(self.token.clone()) };
        let pin = if token.is_some() { None } else if self.pin.is_empty() { None } else { Some(self.pin.clone()) };
        let hint = if use_usb {
            adb::transport_hint(&self.serial)
        } else if use_tether {
            "usb_tether"
        } else {
            "wifi_tls"
        };
        let hello = Hello {
            protocol_version: 1,
            client_name: "OpalCast Linux",
            client_id: "opalcast-linux",
            preferred_codec: &self.codec,
            width: self.width,
            height: self.height,
            dpi: self.dpi,
            fps: self.fps,
            bitrate_kbps: self.bitrate_kbps.max(0) as u32,
            display_mode: 0,
            audio_enabled: true,
            auth_token: token.as_deref(),
            pin_code: pin.as_deref(),
            transport_hint: hint,
            client_platform: "linux",
            session_role: &self.role,
            app_package: if self.role.eq_ignore_ascii_case("standalone_app") && !self.app_package.is_empty() { Some(&self.app_package) } else { None },
            app_activity: if self.role.eq_ignore_ascii_case("standalone_app") && !self.app_activity.is_empty() { Some(&self.app_activity) } else { None },
            app_user_id: None,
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
            Ok(mut session) => {
                self.status = if session.fingerprint.is_empty() {
                    format!("Connected via {hint} · {}", session.key)
                } else {
                    format!("Connected · {}", session.fingerprint)
                };
                self.config.host = self.host.clone();
                self.config.port = self.port;
                self.config.pin = self.pin.clone();
                self.config.token = self.token.clone();
                self.config.codec = self.codec.clone();
                self.config.transport = self.transport.clone();
                self.config.serial = self.serial.clone();
                self.config.adb_path = self.adb_path.clone();
                config::save(&self.config);
                eprintln!("OPALCAST_LINUX_AUTH_OK key={}", session.key);
                self.was_connected = true;
                self.reconnect_at = None;
                self.backoff_secs = 2;
                let (reader, writer) = tokio::io::split(session.stream.take().unwrap());
                let (tx, rx) = mpsc::unbounded_channel::<Result<Frame, String>>();
                self.writer = Some(writer);
                self.frame_rx = Some(rx);
                self.runtime.spawn(async move {
                    let mut reader = reader;
                    loop {
                        match Frame::read(&mut reader).await {
                            Ok(frame) => {
                                if tx.send(Ok(frame)).is_err() { break; }
                            }
                            Err(err) => {
                                eprintln!("OPALCAST_LINUX_READ_FAILED {err:#}");
                                let _ = tx.send(Err(format!("{err:#}")));
                                break;
                            }
                        }
                    }
                });
                self.session = Some(session);
            }
            Err(err) => {
                eprintln!("OPALCAST_LINUX_CONNECT_FAILED {err:#}");
                self.status = "Connection failed".into();
                self.error = Some(format!("{err:#}"));
            }
        }
    }

    fn over_controls(&self, pos: egui::Pos2) -> bool {
        if self.show_home { return true; }
        self.toolbar_rect.contains(pos)
            || (self.show_connect && self.connect_rect.contains(pos))
            || (self.show_settings && self.settings_rect.contains(pos))
            || (self.show_quality && self.quality_rect.contains(pos))
    }

    fn remote_point(&self, pos: egui::Pos2) -> (f32, f32) {
        let (rw, rh) = self.remote_size;
        let x = (pos.x - self.video_rect.min.x) * rw as f32 / self.video_rect.width().max(1.0);
        let y = (pos.y - self.video_rect.min.y) * rh as f32 / self.video_rect.height().max(1.0);
        (
            x.clamp(0.0, rw.saturating_sub(1) as f32),
            y.clamp(0.0, rh.saturating_sub(1) as f32),
        )
    }

    fn handle_touch(
        &mut self,
        id: u64,
        phase: egui::TouchPhase,
        pos: egui::Pos2,
        force: Option<f32>,
        blocked: bool,
    ) {
        self.touch_events += 1;
        if self.touch_events <= 5 || self.touch_events % 60 == 0 {
            eprintln!("OPALCAST_LINUX_TOUCH id={id} phase={phase:?} pos=({:.0},{:.0}) blocked={blocked}", pos.x, pos.y);
        }
        if blocked {
            if !self.touch_points.is_empty() {
                let points = self.touch_points.clone();
                if let Ok(frame) = InputEncoder::touch(TOUCH_CANCEL, 0, &points) { self.send(frame); }
                self.touch_points.clear();
            }
            return;
        }
        let pid = (id & 0x7fff) as i32;
        let (x, y) = self.remote_point(pos);
        let pressure = force.unwrap_or(1.0).clamp(0.0, 1.0);
        let index = self.touch_points.iter().position(|p| p.0 == pid);
        let (action, action_index) = match phase {
            egui::TouchPhase::Start => {
                match index {
                    Some(i) => self.touch_points[i] = (pid, x, y, pressure),
                    None => self.touch_points.push((pid, x, y, pressure)),
                }
                let i = self.touch_points.iter().position(|p| p.0 == pid).unwrap_or(0);
                let action = if self.touch_points.len() == 1 { TOUCH_DOWN } else { TOUCH_POINTER_DOWN };
                (action, i)
            }
            egui::TouchPhase::Move => {
                if let Some(i) = index { self.touch_points[i] = (pid, x, y, pressure); }
                (TOUCH_MOVE, index.unwrap_or(0))
            }
            egui::TouchPhase::End => {
                let Some(i) = index else { return };
                let action = if self.touch_points.len() > 1 { TOUCH_POINTER_UP } else { TOUCH_UP };
                self.send_touch(action, i as u8);
                self.touch_points.remove(i);
                return;
            }
            egui::TouchPhase::Cancel => {
                self.send_touch(TOUCH_CANCEL, index.unwrap_or(0) as u8);
                self.touch_points.clear();
                return;
            }
        };
        self.send_touch(action, action_index as u8);
    }

    fn send_touch(&mut self, action: u8, index: u8) {
        let points = self.touch_points.clone();
        if let Ok(frame) = InputEncoder::touch(action, index, &points) { self.send(frame); }
    }

    fn connection_ui(&mut self, ui: &mut egui::Ui) {
        ui.horizontal_wrapped(|ui| {
            ui.selectable_value(&mut self.transport, "wifi".into(), "Share host");
            ui.selectable_value(&mut self.transport, "usb".into(), "ADB wired");
            ui.selectable_value(&mut self.transport, "usb_tether".into(), "USB tether (beta)");
        });
        ui.separator();
        if self.transport.eq_ignore_ascii_case("usb") || self.transport.eq_ignore_ascii_case("adb") {
            ui.label("Wired ADB via `adb forward tcp:0 localabstract:opaldesk_stream`.");
            ui.horizontal(|ui| { ui.label("Serial"); ui.text_edit_singleline(&mut self.serial); });
            ui.horizontal(|ui| { ui.label("adb"); ui.text_edit_singleline(&mut self.adb_path); });
            if ui.button("Detect devices").clicked() {
                match adb::locate_adb(if self.adb_path.is_empty() { None } else { Some(&self.adb_path) })
                    .and_then(|adb| adb::list_devices(&adb))
                {
                    Ok(devices) => {
                        self.tether_status = format!("ADB devices: {}", devices.join(", "));
                        if devices.len() == 1 { self.serial = devices[0].clone(); }
                    }
                    Err(err) => self.error = Some(format!("{err:#}")),
                }
            }
            ui.label(&self.tether_status);
        } else if self.transport.eq_ignore_ascii_case("usb_tether") || self.transport.eq_ignore_ascii_case("tether") {
            ui.label("Experimental beta: connect over Android USB tethering (RNDIS / CDC‑NCM), no ADB.");
            if ui.button("Scan USB tether").clicked() {
                self.tether_hosts = tether::scan(self.port);
                self.tether_status = if self.tether_hosts.is_empty() {
                    "No USB tether gateway found.".into()
                } else {
                    format!("Found {} gateway(s)", self.tether_hosts.len())
                };
                if let Some(first) = self.tether_hosts.first() { self.host = first.host.clone(); }
            }
            for device in &self.tether_hosts {
                let label = format!("{} · {} ({})", device.host, device.interface, device.driver);
                ui.selectable_value(&mut self.host, device.host.clone(), label);
            }
            ui.label(&self.tether_status);
            ui.horizontal(|ui| { ui.label("Host"); ui.text_edit_singleline(&mut self.host); });
            ui.horizontal(|ui| { ui.label("Port"); ui.add(egui::DragValue::new(&mut self.port).range(1..=65535)); });
        } else {
            ui.label("Share host connects over Wi‑Fi TLS with TOFU certificate pinning.");
            ui.horizontal(|ui| { ui.label("Host"); ui.text_edit_singleline(&mut self.host); });
            ui.horizontal(|ui| { ui.label("Port"); ui.add(egui::DragValue::new(&mut self.port).range(1..=65535)); });
            ui.horizontal(|ui| { ui.label("PIN"); ui.text_edit_singleline(&mut self.pin); });
        }
        if ui.button("Connect").clicked() { self.connect(); }
        if let Some(err) = &self.error { ui.colored_label(egui::Color32::RED, err); }
    }

    fn home_ui(&mut self, ctx: &egui::Context, screen: egui::Rect) {
        if !self.show_home { return; }
        egui::Area::new(egui::Id::new("opalcast-home-dim"))
            .fixed_pos(screen.min)
            .show(ctx, |ui| {
                let response = ui.allocate_rect(screen, egui::Sense::click());
                ui.painter().rect_filled(screen, 0, egui::Color32::from_black_alpha(200));
                if response.clicked() { self.show_home = false; }
            });

        let size = egui::vec2(screen.width().min(1100.0), screen.height().min(760.0));
        let pos = screen.min + egui::vec2((screen.width() - size.x) / 2.0, (screen.height() - size.y) / 2.0);
        egui::Window::new("OpalCast Home")
            .fixed_pos(pos)
            .fixed_size(size)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
                ui.horizontal_top(|ui| {
                    ui.vertical(|ui| {
                        ui.set_width(180.0);
                        ui.set_min_height(size.y - 40.0);
                        ui.add_space(6.0);
                        ui.heading("Menu");
                        ui.separator();
                        for tab in [
                            "Devices", "Connections", "Apps", "Files", "Clipboard",
                            "Media", "Notifications", "Calls", "Settings", "Diagnostics",
                        ] {
                            let selected = self.home_tab == tab;
                            if ui.selectable_label(selected, tab).clicked() {
                                self.home_tab = tab.to_string();
                                if tab == "Apps" {
                                    if let Ok(frame) = uplink::list_apps() { self.send(frame); }
                                }
                            }
                        }
                        ui.separator();
                        if ui.button("Close menu").clicked() { self.show_home = false; }
                    });
                    ui.separator();
                    egui::ScrollArea::vertical().auto_shrink(false).show(ui, |ui| {
                        ui.set_width(size.x - 220.0);
                        self.home_page(ui);
                    });
                });
            });
    }

    fn home_page(&mut self, ui: &mut egui::Ui) {
        match self.home_tab.as_str() {
            "Connections" => {
                ui.heading("Connections");
                ui.label("Choose how this Linux receiver reaches the OpalDesk host.");
                self.connection_ui(ui);
            }
            "Apps" => {
                ui.heading("Apps");
                ui.horizontal(|ui| {
                    ui.text_edit_singleline(&mut self.app_query);
                    if ui.button("Refresh apps").clicked() {
                        if let Ok(frame) = uplink::list_apps() { self.send(frame); }
                    }
                });
                let query = self.app_query.to_lowercase();
                let apps: Vec<_> = self.features.apps.iter()
                    .filter(|a| query.is_empty() || a.label.to_lowercase().contains(&query) || a.pkg.contains(&query))
                    .take(80).cloned().collect();
                for app in apps {
                    ui.horizontal(|ui| {
                        ui.label(format!("{} — {}", app.label, app.pkg));
                        if ui.button("Launch").clicked() {
                            self.launch_app(&app.pkg, &app.cls, app.user_id);
                            self.show_home = false;
                        }
                    });
                }
            }
            "Files" => {
                ui.heading("Files");
                ui.label("Remote file browser requests use the OpalCast file protocol.");
                ui.text_edit_multiline(&mut self.file_op_draft);
                ui.horizontal(|ui| {
                    if ui.button("Send file op").clicked() {
                        if let Ok(value) = serde_json::from_str(&self.file_op_draft) {
                            if let Ok(frame) = uplink::file_op_request(&value) { self.send(frame); }
                        }
                    }
                    if ui.button("Upload file").clicked() { self.upload_file(); }
                });
                if let Some(response) = &self.features.last_file_response {
                    ui.label(format!("{}: {}", response.op, if response.ok { "ok" } else { &response.error }));
                    for entry in response.entries.iter().take(40) {
                        ui.label(format!("{} {}", entry.name, entry.path));
                    }
                }
                for download in self.features.downloads.values() {
                    ui.label(format!("Download {}: {} bytes", download.name, download.data.len()));
                }
            }
            "Clipboard" => {
                ui.heading("Clipboard");
                ui.text_edit_multiline(&mut self.clipboard_draft);
                ui.horizontal(|ui| {
                    if ui.button("Send text").clicked() {
                        if let Ok(frame) = uplink::text(0, self.seq, &self.clipboard_draft, false) {
                            self.send(frame); self.seq += 1;
                        }
                    }
                    if ui.button("Clipboard only").clicked() { self.send_local_clipboard(1); }
                    if ui.button("Send OS clipboard").clicked() { self.send_local_clipboard(0); }
                });
                if let Some(text) = &self.features.clipboard_text { ui.label(format!("Host clipboard: {text}")); }
                if self.features.clipboard_image.is_some() { ui.label("Host clipboard image received"); }
            }
            "Media" => {
                ui.heading("Media");
                if let Some(media) = self.features.media.clone() {
                    ui.label(format!("{} — {}", media.title, media.artist));
                    ui.horizontal(|ui| {
                        if ui.button("Previous").clicked() { self.json_action(protocol::MEDIA_ACTION, serde_json::json!({"op":"previous"})); }
                        if ui.button(if media.playing { "Pause" } else { "Play" }).clicked() {
                            self.json_action(protocol::MEDIA_ACTION, serde_json::json!({"op":"toggle"}));
                        }
                        if ui.button("Next").clicked() { self.json_action(protocol::MEDIA_ACTION, serde_json::json!({"op":"next"})); }
                    });
                } else { ui.label("No media state"); }
            }
            "Notifications" => {
                ui.heading("Notifications");
                for item in self.features.notifications.iter().take(40) { ui.label(item.to_string()); }
                ui.horizontal(|ui| {
                    if ui.button("Sync notifications").clicked() {
                        self.json_action(protocol::NOTIFICATION_ACTION, serde_json::json!({"op":"sync"}));
                    }
                    if ui.button("Clear notifications").clicked() {
                        self.json_action(protocol::NOTIFICATION_ACTION, serde_json::json!({"op":"clear_all"}));
                    }
                });
            }
            "Calls" => {
                ui.heading("Calls");
                if let Some(call) = self.features.call.clone() {
                    ui.label(format!("{} · {} · {}", call.state, call.number, call.contact_name));
                    ui.horizontal(|ui| {
                        for (label, op) in [("Answer", "answer"), ("Reject", "reject"), ("Hang up", "hangup")] {
                            if ui.button(label).clicked() { self.json_action(protocol::CALL_ACTION, serde_json::json!({"op":op})); }
                        }
                        if ui.button(if call.is_muted { "Unmute" } else { "Mute" }).clicked() {
                            self.json_action(protocol::CALL_ACTION, serde_json::json!({"op":"toggle_mute"}));
                        }
                    });
                } else { ui.label("No active call"); }
                ui.horizontal(|ui| {
                    if ui.button(if self.features.mic.as_ref().map(|m| m.active).unwrap_or(false) { "Mic off" } else { "Mic on" }).clicked() {
                        let enabled = !self.features.mic.as_ref().map(|m| m.active).unwrap_or(false);
                        self.json_action(protocol::MIC_CONFIG, serde_json::json!({"enabled":enabled,"codec":"pcm16","sampleRate":16000,"channels":1}));
                    }
                    if ui.button(if self.features.camera.as_ref().map(|c| c.active).unwrap_or(false) { "Camera off" } else { "Camera on" }).clicked() {
                        let enabled = !self.features.camera.as_ref().map(|c| c.active).unwrap_or(false);
                        self.json_action(protocol::CAMERA_CONFIG, serde_json::json!({"enabled":enabled}));
                    }
                });
            }
            "Settings" => {
                ui.heading("Settings");
                ui.collapsing("Session", |ui| {
                    ui.horizontal(|ui| { ui.label("Role"); ui.text_edit_singleline(&mut self.role); });
                    ui.horizontal(|ui| { ui.label("Package"); ui.text_edit_singleline(&mut self.app_package); });
                    ui.horizontal(|ui| { ui.label("Activity"); ui.text_edit_singleline(&mut self.app_activity); });
                    ui.horizontal(|ui| { ui.label("Codec"); ui.text_edit_singleline(&mut self.config.codec); });
                    ui.horizontal(|ui| { ui.label("Language"); ui.text_edit_singleline(&mut self.config.language); });
                    if ui.button("Save settings").clicked() {
                        self.strings = config::strings(&self.config.language);
                        config::save(&self.config);
                    }
                });
                ui.collapsing("Audio", |ui| {
                    ui.checkbox(&mut self.config.audio_enabled, "Remote audio");
                    if ui.checkbox(&mut self.audio_muted, "Mute").changed() {
                        if let Some(a) = self.audio.as_mut() { a.set_muted(self.audio_muted); }
                    }
                    if ui.add(egui::Slider::new(&mut self.audio_volume, 0.0..=1.0).text("Volume")).changed() {
                        if let Some(a) = self.audio.as_mut() { a.set_volume(self.audio_volume); }
                    }
                });
                ui.collapsing("Input", |ui| {
                    ui.checkbox(&mut self.touch_mode, "Left drag sends touch swipes");
                    ui.checkbox(&mut self.config.hide_cursor, "Hide local cursor");
                });
                ui.collapsing("Advanced", |ui| {
                    ui.checkbox(&mut self.config.auto_reconnect, "Auto reconnect");
                    ui.checkbox(&mut self.config.notifications, "Mirror notifications");
                    ui.checkbox(&mut self.config.otp_autocopy, "Auto-copy OTP");
                    ui.checkbox(&mut self.config.media_mirror, "Mirror media state");
                    ui.checkbox(&mut self.config.edge_gestures, "Edge gestures");
                    ui.checkbox(&mut self.config.call_hud, "Call controls");
                    ui.checkbox(&mut self.config.ble_scan, "Nearby scan (BLE)");
                    ui.horizontal(|ui| {
                        ui.label("Temp direct-open MB");
                        ui.add(egui::DragValue::new(&mut self.config.temp_direct_open_max_mb).range(1..=1024));
                    });
                    if ui.button("Save settings").clicked() { config::save(&self.config); }
                });
            }
            "Diagnostics" => {
                ui.heading("Diagnostics");
                ui.label(egui::RichText::new("OpalCast Linux · native receiver").strong());
                ui.monospace(format!(
                    "status: {}\nremote: {}×{}\nrequested: {}×{} @ {}fps\ndecode: {:.0} fps\nvideo buffer: {}\ntransport: {}",
                    self.status, self.remote_size.0, self.remote_size.1,
                    self.width, self.height, self.fps, self.decode_fps,
                    self.frame_rx.as_ref().map_or(0, |rx| rx.len()), self.transport,
                ));
                if let Some(state) = &self.gpu_state {
                    ui.monospace(format!("gpu: {:?} {}", state.adapter.get_info().backend, state.adapter.get_info().name));
                }
                if let Some(err) = &self.error { ui.colored_label(egui::Color32::RED, err); }
            }
            _ => {
                ui.heading("Devices");
                ui.label(egui::RichText::new("Selected device").small().color(egui::Color32::GRAY));
                ui.heading(if let Some(device) = &self.features.device {
                    device.device_name.clone()
                } else { self.status.clone() });
                if let Some(device) = &self.features.device {
                    ui.label(format!("{}×{} @ {:.0}fps · {}% battery", device.width, device.height, device.fps, device.battery_pct));
                }
                ui.separator();
                ui.horizontal_wrapped(|ui| {
                    if ui.button("Start cast").clicked() {
                        self.home_tab = "Connections".into();
                    }
                    if ui.button("Stop cast").clicked() {
                        let frame = InputEncoder::system(8, 0).unwrap(); self.send(frame);
                        self.session = None; self.writer = None; self.frame_rx = None;
                        self.video = None; self.gpu_video = None; self.audio = None;
                        self.status = "Disconnected".into();
                    }
                    if ui.button("Home key").clicked() {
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
                });
                ui.separator();
                ui.heading("Device tools");
                ui.horizontal_wrapped(|ui| {
                    if ui.button("Apps").clicked() { self.home_tab = "Apps".into(); }
                    if ui.button("Files").clicked() { self.home_tab = "Files".into(); }
                    if ui.button("Clipboard").clicked() { self.home_tab = "Clipboard".into(); }
                    if ui.button("Media").clicked() { self.home_tab = "Media".into(); }
                });
            }
        }
    }

    fn apply_resize(&mut self) {
        self.config.width = self.width;
        self.config.height = self.height;
        self.config.dpi = self.dpi;
        self.config.fps = self.fps;
        self.config.bitrate_kbps = self.bitrate_kbps;
        config::save(&self.config);
        self.input = InputEncoder::new(self.width, self.height);
        self.remote_size = (self.width, self.height);
        let width = (self.width & !7).min(u16::MAX as u32) as u16;
        let height = self.height.min(u16::MAX as u32) as u16;
        let fps_x100 = (self.fps.saturating_mul(100)).min(u16::MAX as u32) as u16;
        if let Ok(frame) = uplink::resize_config(
            width, height, self.dpi.min(u16::MAX as u32) as u16,
            fps_x100, self.bitrate_kbps, 0, 0,
        ) {
            self.send(frame);
        }
    }

    fn send(&mut self, frame: Frame) {
        let Some(writer) = self.writer.as_mut() else { return };
        let _ = self.runtime.block_on(frame.write(writer));
    }

    fn drain(&mut self, max_frames: usize) {
        for _ in 0..max_frames {
            let Some(rx) = self.frame_rx.as_mut() else { return };
            let frame = match rx.try_recv() {
                Ok(Ok(frame)) => frame,
                Ok(Err(err)) => {
                    eprintln!("OPALCAST_LINUX_READ_FAILED {err}");
                    self.session = None;
                    self.writer = None;
                    self.frame_rx = None;
                    self.schedule_reconnect();
                    return;
                }
                Err(mpsc::error::TryRecvError::Empty) => return,
                Err(mpsc::error::TryRecvError::Disconnected) => {
                    self.session = None;
                    self.writer = None;
                    self.frame_rx = None;
                    self.schedule_reconnect();
                    return;
                }
            };
            match frame.ty {
                VIDEO_CONFIG => {
                    if frame.payload.len() < 11 { continue; }
                    let codec = frame.payload[0];
                    let width = u16::from_be_bytes(frame.payload[1..3].try_into().unwrap()) as u32;
                    let height = u16::from_be_bytes(frame.payload[3..5].try_into().unwrap()) as u32;
                    self.remote_size = (width, height);
                    self.input = InputEncoder::new(width, height);
                    let csd = &frame.payload[11..];
                    self.video_csd = csd.to_vec();
                    self.video_codec = codec;
                    self.video = None;
                    self.gpu_video = None;
                    if let Some(state) = self.gpu_state.clone() {
                        match gpu::GpuVideo::new(codec, width, height, csd, &state) {
                            Ok(pipeline) => {
                                eprintln!("OPALCAST_LINUX_VIDEO_GPU {}x{} codec={}", width, height, codec);
                                self.gpu_video = Some(pipeline);
                            }
                            Err(err) => eprintln!("OPALCAST_LINUX_GPU_FALLBACK {err:#}"),
                        }
                    }
                    if self.gpu_video.is_none() {
                        match VideoPipeline::new(codec, width, height, csd) {
                            Ok(pipeline) => {
                                eprintln!("OPALCAST_LINUX_VIDEO_CPU {}x{} codec={}", width, height, codec);
                                self.video = Some(pipeline);
                                if let Ok(frame) = uplink::request_idr() { self.send(frame); }
                            }
                            Err(err) => {
                                tracing::error!("video pipeline failed: {err:#}");
                                self.error = Some(format!("video: {err:#}"));
                            }
                        }
                    }
                }
                VIDEO_FRAME => {
                    self.video_frames += 1;
                    let key = frame.flags & protocol::FLAG_VIDEO_KEYFRAME != 0;
                    let inline = frame.flags & protocol::FLAG_VIDEO_CONFIG_INLINE != 0;
                    let started = Instant::now();
                    let result = if let Some(pipeline) = self.gpu_video.as_ref() {
                        pipeline.push(&frame.payload, key, inline)
                    } else if let Some(pipeline) = self.video.as_ref() {
                        pipeline.push(&frame.payload, key, inline)
                    } else { Ok(()) };
                    if let Err(err) = result { tracing::warn!("video push: {err:#}"); }
                    self.push_us += started.elapsed().as_micros() as u64;
                }
                AUDIO_CONFIG => {
                    if frame.payload.len() < 6 { continue; }
                    if frame.payload[0] == media::AUDIO_AAC_LC {
                        let rate = i32::from_be_bytes(frame.payload[1..5].try_into().unwrap());
                        let channels = frame.payload[5];
                        if let Ok(mut pipeline) = AudioPipeline::new(rate, channels, &frame.payload[6..]) {
                            pipeline.set_muted(self.audio_muted);
                            pipeline.set_volume(self.audio_volume);
                            eprintln!("OPALCAST_LINUX_AUDIO_READY {}Hz {}ch", rate, channels);
                            self.audio = Some(pipeline);
                        }
                    }
                }
                AUDIO_FRAME => {
                    if let Some(pipeline) = self.audio.as_mut() {
                        if let Err(err) = pipeline.push(&frame.payload) {
                            tracing::warn!("audio push: {err:#}");
                        }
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
                    if frame.ty == CLIPBOARD_PUSH {
                        self.sync_host_clipboard();
                    }
                }
            }
        }
    }

    fn update_texture(&mut self, ctx: &egui::Context) {
        let started = Instant::now();
        let Some(video) = self.video.as_ref() else { return };
        let Some((w, h, rgba)) = video.pull_rgba() else { return };
        if w == 0 || h == 0 || rgba.len() < (w * h * 4) as usize { return; }
        if !self.first_frame_logged {
            eprintln!("OPALCAST_LINUX_FIRST_FRAME {}x{} rgba={}", w, h, rgba.len());
            self.first_frame_logged = true;
        }
        let image = egui::ColorImage::from_rgba_unmultiplied([w as usize, h as usize], &rgba);
        match self.texture.as_mut() {
            Some(texture) => texture.set(image, egui::TextureOptions::NEAREST),
            None => {
                self.texture = Some(ctx.load_texture("opalcast-video", image, egui::TextureOptions::NEAREST));
            }
        }
        self.texture_frames += 1;
        self.texture_us += started.elapsed().as_micros() as u64;
    }

    fn schedule_reconnect(&mut self) {
        if !self.was_connected || !self.config.auto_reconnect { return; }
        self.reconnect_at = Some(std::time::Instant::now() + Duration::from_secs(self.backoff_secs));
        self.backoff_secs = self.backoff_secs.saturating_mul(2).min(60);
    }

    fn sync_host_clipboard(&mut self) {
        let text = self.features.clipboard_text.clone();
        let image = self.features.clipboard_image.clone();
        if text.is_none() && image.is_none() { return; }
        if let Ok(mut clipboard) = Clipboard::new() {
            if let Some(bytes) = image {
                if let Ok(decoded) = image::load_from_memory(&bytes) {
                    let rgba = decoded.to_rgba8();
                    let _ = clipboard.set_image(arboard::ImageData {
                        width: rgba.width() as usize,
                        height: rgba.height() as usize,
                        bytes: rgba.into_raw().into(),
                    });
                }
            } else if let Some(value) = text {
                let _ = clipboard.set_text(value);
            }
        }
    }

    fn send_local_clipboard(&mut self, mode: u8) {
        let Ok(mut clipboard) = Clipboard::new() else { return };
        if let Ok(text) = clipboard.get_text() {
            if text.is_empty() { return; }
            if let Ok(frame) = uplink::text(mode, self.seq, &text, false) {
                self.send(frame);
                self.seq += 1;
            }
        }
    }

    fn upload_file(&mut self) {
        let Some(path) = rfd::FileDialog::new().pick_file() else { return };
        let Ok(data) = std::fs::read(&path) else { return };
        let name = path.file_name().and_then(|n| n.to_str()).unwrap_or("upload").to_string();
        let transfer_id = self.seq as i32;
        self.seq += 1;
        let mut offset = 0usize;
        let chunk = 64 * 1024;
        while offset < data.len() {
            let end = (offset + chunk).min(data.len());
            let flags = if offset == 0 { uplink::CHUNK_START } else { 0 }
                | if end == data.len() { uplink::CHUNK_END } else { uplink::CHUNK_DATA };
            if let Ok(frame) = uplink::file_transfer_chunk(transfer_id, flags, &name, data.len() as i64, &data[offset..end]) {
                self.send(frame);
            }
            offset = end;
        }
    }

    fn launch_app(&mut self, pkg: &str, cls: &str, user_id: i32) {
        self.role = "standalone_app".into();
        self.app_package = pkg.to_string();
        self.app_activity = cls.to_string();
        self.session = None;
        self.writer = None;
        self.frame_rx = None;
        self.video = None;
        self.gpu_video = None;
        self.audio = None;
        self.status = "Launching standalone app…".into();
        self.connect();
    }

    fn json_action(&mut self, ty: u8, value: serde_json::Value) {
        let frame = match ty {
            protocol::NOTIFICATION_ACTION => uplink::notification_action(&value),
            protocol::MEDIA_ACTION => uplink::media_action(&value),
            protocol::CALL_ACTION => uplink::call_action(&value),
            protocol::WINDOW_ACTION => uplink::window_action(&value),
            protocol::MIC_CONFIG => uplink::mic_config(&value),
            protocol::CAMERA_CONFIG => uplink::camera_config(&value),
            _ => return,
        };
        if let Ok(frame) = frame { self.send(frame); }
    }
}

impl eframe::App for App {
    fn logic(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        if self.session.is_none() && self.was_connected && self.config.auto_reconnect {
            if let Some(at) = self.reconnect_at {
                if std::time::Instant::now() >= at {
                    self.reconnect_at = None;
                    self.status = "Reconnecting…".into();
                    self.connect();
                }
            }
        }
        if self.session.is_some() {
            ctx.request_repaint_after(Duration::from_millis(16));
        }
        self.drain(120);
        if self.session.is_some() && std::time::Instant::now() >= self.next_app_refresh {
            if let Ok(frame) = uplink::list_apps() { self.send(frame); }
            self.next_app_refresh = std::time::Instant::now() + Duration::from_secs(20);
        }
        if let Some(gpu) = self.gpu_video.as_mut() {
            match gpu.pull() {
                Ok(true) => self.texture_frames += 1,
                Ok(false) => {}
                Err(err) => {
                    eprintln!("OPALCAST_LINUX_GPU_PULL_FAILED {err:#}");
                    self.gpu_video = None;
                    if let Ok(pipeline) = media::VideoPipeline::new(
                        self.video_codec, self.remote_size.0, self.remote_size.1, &self.video_csd,
                    ) {
                        self.video = Some(pipeline);
                        if let Ok(frame) = uplink::request_idr() { self.send(frame); }
                    }
                }
            }
        } else {
            self.update_texture(ctx);
        }
        if self.texture_frames > 0 && self.last_stats.elapsed() >= Duration::from_secs(2) {
            let elapsed = self.last_stats.elapsed().as_secs_f64();
            self.decode_fps = self.texture_frames as f64 / elapsed;
            if std::env::var_os("OPALCAST_LINUX_STATS").is_some() {
                eprintln!(
                    "OPALCAST_LINUX_STATS recv={:.1}fps decode={:.1}fps push={:.1}ms texture={:.1}ms backlog={}",
                    self.video_frames as f64 / elapsed,
                    self.decode_fps,
                    self.push_us as f64 / self.video_frames.max(1) as f64 / 1000.0,
                    self.texture_us as f64 / self.texture_frames.max(1) as f64 / 1000.0,
                    self.frame_rx.as_ref().map_or(0, |rx| rx.len()),
                );
            }
            self.video_frames = 0;
            self.texture_frames = 0;
            self.push_us = 0;
            self.texture_us = 0;
            self.last_stats = Instant::now();
        }

        let events: Vec<_> = ctx.input(|i| i.events.clone());
        for event in events {
            match event {
                egui::Event::Key { key, pressed, repeat, .. } => {
                    let code = android_keycode_egui(key);
                    if code == 0 { continue; }
                    let frame = self.input.key(if pressed { 0 } else { 1 }, code, repeat as i32).unwrap();
                    self.send(frame);
                }
                egui::Event::Touch { id, phase, pos, force, .. } if self.touch_mode && !self.show_home => {
                    let blocked = self.over_controls(pos);
                    self.handle_touch(id.0, phase, pos, force, blocked);
                }
                egui::Event::PointerButton { pos, button, pressed, .. } => {
                    self.pointer_events += 1;
                    if self.pointer_events <= 8 && button == egui::PointerButton::Primary {
                        eprintln!("OPALCAST_LINUX_POINTER pos=({:.0},{:.0}) pressed={pressed} blocked={}", pos.x, pos.y, self.over_controls(pos));
                    }
                }
                _ => {}
            }
        }

    }

    fn ui(&mut self, ui: &mut egui::Ui, _frame: &mut eframe::Frame) {
        let ctx = ui.ctx().clone();
        self.home_ui(&ctx, ui.max_rect());
        egui::Area::new(egui::Id::new("opalcast-toolbar"))
            .anchor(egui::Align2::CENTER_TOP, egui::vec2(0.0, 10.0))
            .show(&ctx, |ui| {
            let mut toolbar_rect = egui::Rect::from_min_size(egui::Pos2::ZERO, egui::Vec2::ZERO);
            let frame = egui::Frame {
                inner_margin: egui::Margin::symmetric(14, 7),
                fill: egui::Color32::from_black_alpha(230),
                stroke: egui::Stroke::new(1.0, egui::Color32::from_white_alpha(38)),
                corner_radius: egui::CornerRadius::same(255),
                shadow: egui::Shadow {
                    offset: [0, 8],
                    blur: 24,
                    spread: 0,
                    color: egui::Color32::from_black_alpha(110),
                },
                ..Default::default()
            };
            frame.show(ui, |ui| {
            ui.horizontal(|ui| {
                ui.label(egui::RichText::new("⠿").color(egui::Color32::GRAY));
                ui.label(egui::RichText::new(if self.session.is_some() { "●" } else { "○" })
                    .color(if self.session.is_some() { egui::Color32::from_rgb(74, 222, 128) } else { egui::Color32::GRAY }));
                if ui.button("Connect").clicked() {
                    self.home_tab = "Connections".into();
                    self.show_home = true;
                    self.show_settings = false;
                    self.show_quality = false;
                }
                ui.label(egui::RichText::new(&self.status).small());
                ui.label(egui::RichText::new(format!(
                    "{}×{} · {:.0}fps", self.remote_size.0, self.remote_size.1, self.decode_fps
                )).small().color(egui::Color32::LIGHT_GRAY));
                ui.separator();
                if ui.button("‹").clicked() {
                    let frame = InputEncoder::system(2, 0).unwrap(); self.send(frame);
                }
                if ui.button("⌂").clicked() {
                    self.home_tab = "Devices".into();
                    self.show_home = !self.show_home;
                    self.show_settings = false;
                    self.show_quality = false;
                }
                ui.separator();
                if ui.button("Apps").clicked() {
                    self.home_tab = "Apps".into();
                    self.show_home = true;
                }
                let mode = if self.touch_mode { "Touch" } else { "Mouse" };
                if ui.button(mode).clicked() {
                    self.touch_mode = !self.touch_mode;
                    self.mouse_touch_active = false;
                    self.touch_points.clear();
                }
                if ui.button("Quality").clicked() {
                    self.show_quality = !self.show_quality;
                    self.show_settings = false;
                }
                ui.separator();
                if ui.button("⌨").clicked() {
                    self.features.ime.show = !self.features.ime.show;
                    self.show_settings = true;
                    self.show_quality = false;
                }
                let audio = if self.audio_muted { "Audio off" } else { "Audio" };
                if ui.button(audio).clicked() {
                    self.audio_muted = !self.audio_muted;
                    if let Some(a) = self.audio.as_mut() { a.set_muted(self.audio_muted); }
                }
                let fullscreen = ctx.input(|i| i.viewport().fullscreen.unwrap_or(false));
                if ui.button(if fullscreen { "⤡" } else { "⛶" }).clicked() {
                    ctx.send_viewport_cmd(egui::ViewportCommand::Fullscreen(!fullscreen));
                }
                if ui.button("Stats").clicked() { self.show_performance = !self.show_performance; }
                ui.separator();
                if ui.button("Menu").clicked() {
                    self.show_home = !self.show_home;
                    self.show_settings = false;
                    self.show_quality = false;
                }
                if ui.button("Disconnect").clicked() {
                    let frame = InputEncoder::system(8, 0).unwrap(); self.send(frame);
                    self.session = None; self.writer = None; self.frame_rx = None; self.video = None; self.gpu_video = None; self.audio = None;
                    self.status = "Disconnected".into();
                }
            });
            toolbar_rect = ui.min_rect();
            });
            self.toolbar_rect = toolbar_rect;
        });

        if self.show_connect {
            egui::Area::new(egui::Id::new("opalcast-connect"))
                .anchor(egui::Align2::CENTER_TOP, egui::vec2(0.0, 56.0))
                .show(&ctx, |ui| {
                    let frame = egui::Frame {
                        inner_margin: egui::Margin::symmetric(16, 14),
                        fill: egui::Color32::from_black_alpha(240),
                        stroke: egui::Stroke::new(1.0, egui::Color32::from_white_alpha(28)),
                        corner_radius: egui::CornerRadius::same(20),
                        ..Default::default()
                    };
                    frame.show(ui, |ui| {
                        ui.set_min_width(440.0);
                        ui.horizontal(|ui| {
                            ui.heading("Connect to OpalDesk");
                            if ui.button("Close").clicked() { self.show_connect = false; }
                        });
                        self.connection_ui(ui);
                    });
                    self.connect_rect = ui.min_rect();
                });
        }

        if self.show_quality {
            egui::Area::new(egui::Id::new("opalcast-quality"))
                .anchor(egui::Align2::CENTER_TOP, egui::vec2(0.0, 56.0))
                .show(&ctx, |ui| {
                    let frame = egui::Frame::new()
                        .fill(egui::Color32::from_black_alpha(235))
                        .inner_margin(14.0)
                        .corner_radius(egui::CornerRadius::same(20));
                    frame.show(ui, |ui| {
                        ui.set_min_width(360.0);
                        ui.horizontal(|ui| {
                            ui.heading("Quality & Resolution");
                            if ui.button("Close").clicked() { self.show_quality = false; }
                        });
                        ui.horizontal_wrapped(|ui| {
                            if ui.button("Fit window").clicked() {
                                self.width = self.remote_size.0; self.height = self.remote_size.1;
                                self.apply_resize();
                            }
                            if ui.button("1080p").clicked() {
                                self.width = 1920; self.height = 1080; self.fps = 60; self.apply_resize();
                            }
                            if ui.button("2K").clicked() {
                                self.width = 2560; self.height = 1440; self.fps = 60; self.apply_resize();
                            }
                            if ui.button("720p saver").clicked() {
                                self.width = 1280; self.height = 720; self.fps = 60; self.apply_resize();
                            }
                        });
                        ui.horizontal(|ui| {
                            ui.label("Width"); ui.add(egui::DragValue::new(&mut self.width).range(320..=3840));
                            ui.label("Height"); ui.add(egui::DragValue::new(&mut self.height).range(240..=2160));
                        });
                        ui.horizontal(|ui| {
                            ui.label("FPS"); ui.add(egui::DragValue::new(&mut self.fps).range(15..=120));
                            ui.label("DPI"); ui.add(egui::DragValue::new(&mut self.dpi).range(96..=640));
                        });
                        ui.add(egui::Slider::new(&mut self.bitrate_kbps, 4_000..=100_000).text("Bitrate (kbps)"));
                        ui.checkbox(&mut self.config.hide_cursor, "Hide local cursor");
                        if ui.button("Apply").clicked() { self.apply_resize(); }
                        ui.label(format!("Streaming {}×{} @ {}fps", self.width, self.height, self.fps));
                    });
                    self.quality_rect = ui.min_rect();
                });
        }

        if self.show_settings {
        egui::Area::new(egui::Id::new("opalcast-features"))
            .anchor(egui::Align2::CENTER_TOP, egui::vec2(0.0, 56.0))
            .show(&ctx, |ui| {
            let frame = egui::Frame::new()
                .fill(egui::Color32::from_black_alpha(235))
                .inner_margin(12.0)
                .corner_radius(egui::CornerRadius::same(16));
            frame.show(ui, |ui| {
            ui.set_max_width(420.0);
            ui.set_min_width(360.0);

            ui.collapsing("Connection", |ui| {
                ui.horizontal(|ui| { ui.label("Host"); ui.text_edit_singleline(&mut self.host); });
                ui.horizontal(|ui| { ui.label("PIN"); ui.text_edit_singleline(&mut self.pin); });
                ui.horizontal(|ui| { ui.label("Transport"); ui.text_edit_singleline(&mut self.transport); });
                if self.transport.eq_ignore_ascii_case("usb") || self.transport.eq_ignore_ascii_case("adb") {
                    ui.horizontal(|ui| { ui.label("Serial"); ui.text_edit_singleline(&mut self.serial); });
                    ui.horizontal(|ui| { ui.label("adb"); ui.text_edit_singleline(&mut self.adb_path); });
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
                ui.horizontal(|ui| {
                    if ui.button("Connect").clicked() { self.connect(); }
                    if ui.button("IDR").clicked() {
                        if let Ok(frame) = uplink::request_idr() { self.send(frame); }
                    }
                });
            });

            ui.heading("Device");
            if let Some(device) = &self.features.device {
                ui.label(format!("{} · {}×{} @ {:.0}fps · {}% battery",
                    device.device_name, device.width, device.height, device.fps, device.battery_pct));
            } else { ui.label("No device state"); }

            ui.collapsing(self.strings.apps, |ui| {
                ui.text_edit_singleline(&mut self.app_query);
                if ui.button("Refresh apps").clicked() {
                    if let Ok(frame) = uplink::list_apps() { self.send(frame); }
                }
                let query = self.app_query.to_lowercase();
                let apps: Vec<_> = self.features.apps.iter()
                    .filter(|a| query.is_empty() || a.label.to_lowercase().contains(&query) || a.pkg.contains(&query))
                    .take(60).cloned().collect();
                for app in apps {
                    ui.horizontal(|ui| {
                        ui.label(format!("{} — {}", app.label, app.pkg));
                        if ui.button("Launch").clicked() {
                            self.launch_app(&app.pkg, &app.cls, app.user_id);
                        }
                    });
                }
            });

            ui.collapsing(self.strings.clipboard, |ui| {
                ui.text_edit_multiline(&mut self.clipboard_draft);
                if ui.button("Send text").clicked() {
                    if let Ok(frame) = uplink::text(0, self.seq, &self.clipboard_draft, false) {
                        self.send(frame); self.seq += 1;
                    }
                }
                if ui.button("Clipboard only").clicked() { self.send_local_clipboard(1); }
                if ui.button("Send OS clipboard").clicked() { self.send_local_clipboard(0); }
                if let Some(text) = &self.features.clipboard_text {
                    ui.label(format!("Host clipboard: {text}"));
                }
                if self.features.clipboard_image.is_some() { ui.label("Host clipboard image received"); }
            });

            ui.collapsing(self.strings.files, |ui| {
                ui.text_edit_singleline(&mut self.file_op_draft);
                if ui.button("Send file op").clicked() {
                    if let Ok(value) = serde_json::from_str(&self.file_op_draft) {
                        if let Ok(frame) = uplink::file_op_request(&value) { self.send(frame); }
                    }
                }
                if ui.button("Upload file").clicked() { self.upload_file(); }
                if let Some(response) = &self.features.last_file_response {
                    ui.label(format!("{}: {}", response.op, if response.ok { "ok" } else { &response.error }));
                    for entry in response.entries.iter().take(20) {
                        ui.label(format!("{} {}", entry.name, entry.path));
                    }
                }
                for download in self.features.downloads.values() {
                    ui.label(format!("Download {}: {} bytes", download.name, download.data.len()));
                    if let Some(path) = &download.path { ui.label(path.display().to_string()); }
                }
            });

            ui.collapsing(self.strings.media, |ui| {
                let media = self.features.media.clone();
                if let Some(media) = &media {
                    ui.label(format!("{} — {}", media.title, media.artist));
                    if ui.button("Previous").clicked() {
                        self.json_action(protocol::MEDIA_ACTION, serde_json::json!({"op":"previous"}));
                    }
                    if ui.button(if media.playing { "Pause" } else { "Play" }).clicked() {
                        self.json_action(protocol::MEDIA_ACTION, serde_json::json!({"op":"toggle"}));
                    }
                    if ui.button("Next").clicked() {
                        self.json_action(protocol::MEDIA_ACTION, serde_json::json!({"op":"next"}));
                    }
                } else { ui.label("No media state"); }
            });

            ui.collapsing(self.strings.notifications, |ui| {
                for item in self.features.notifications.iter().take(20) {
                    ui.label(item.to_string());
                }
                if ui.button("Sync notifications").clicked() {
                    self.json_action(protocol::NOTIFICATION_ACTION, serde_json::json!({"op":"sync"}));
                }
                if ui.button("Clear notifications").clicked() {
                    self.json_action(protocol::NOTIFICATION_ACTION, serde_json::json!({"op":"clear_all"}));
                }
            });

            ui.collapsing(self.strings.call, |ui| {
                let call_state = self.features.call.clone();
                if let Some(call) = &call_state {
                    ui.label(format!("{} · {} · {}", call.state, call.number, call.contact_name));
                    if ui.button("Answer").clicked() {
                        self.json_action(protocol::CALL_ACTION, serde_json::json!({"op":"answer"}));
                    }
                    if ui.button("Reject").clicked() {
                        self.json_action(protocol::CALL_ACTION, serde_json::json!({"op":"reject"}));
                    }
                    if ui.button("Hang up").clicked() {
                        self.json_action(protocol::CALL_ACTION, serde_json::json!({"op":"hangup"}));
                    }
                    if ui.button(if call.is_muted { "Unmute" } else { "Mute" }).clicked() {
                        self.json_action(protocol::CALL_ACTION, serde_json::json!({"op":"toggle_mute"}));
                    }
                } else { ui.label("No active call"); }
                if ui.button(if self.features.mic.as_ref().map(|m| m.active).unwrap_or(false) { "Mic off" } else { "Mic on" }).clicked() {
                    let enabled = !self.features.mic.as_ref().map(|m| m.active).unwrap_or(false);
                    self.json_action(protocol::MIC_CONFIG, serde_json::json!({"enabled":enabled,"codec":"pcm16","sampleRate":16000,"channels":1}));
                }
                if ui.button(if self.features.camera.as_ref().map(|c| c.active).unwrap_or(false) { "Camera off" } else { "Camera on" }).clicked() {
                    let enabled = !self.features.camera.as_ref().map(|c| c.active).unwrap_or(false);
                    self.json_action(protocol::CAMERA_CONFIG, serde_json::json!({"enabled":enabled}));
                }
            });

            if self.features.ime.show {
                ui.collapsing("IME", |ui| {
                    ui.text_edit_singleline(&mut self.clipboard_draft);
                    if ui.button("Commit text").clicked() {
                        if let Ok(frame) = uplink::text(0, self.seq, &self.clipboard_draft, false) {
                            self.send(frame); self.seq += 1;
                        }
                    }
                });
            }

            ui.collapsing("Audio", |ui| {
                ui.checkbox(&mut self.config.audio_enabled, "Remote audio");
                if ui.checkbox(&mut self.audio_muted, "Mute").changed() {
                    if let Some(a) = self.audio.as_mut() { a.set_muted(self.audio_muted); }
                }
                if ui.add(egui::Slider::new(&mut self.audio_volume, 0.0..=1.0).text("Volume")).changed() {
                    if let Some(a) = self.audio.as_mut() { a.set_volume(self.audio_volume); }
                }
            });

            ui.collapsing("Input", |ui| {
                ui.checkbox(&mut self.touch_mode, "Left drag sends touch swipes");
                ui.label(if self.touch_mode {
                    "Touch mode: drag on video to swipe the remote screen."
                } else {
                    "Mouse mode: drag on video to move the remote pointer."
                });
                ui.checkbox(&mut self.config.hide_cursor, "Hide local cursor");
            });

            ui.collapsing("Advanced", |ui| {
                ui.checkbox(&mut self.config.auto_reconnect, "Auto reconnect");
                ui.checkbox(&mut self.config.notifications, "Mirror notifications");
                ui.checkbox(&mut self.config.otp_autocopy, "Auto-copy OTP");
                ui.checkbox(&mut self.config.media_mirror, "Mirror media state");
                ui.checkbox(&mut self.config.edge_gestures, "Edge gestures");
                ui.checkbox(&mut self.config.call_hud, "Call controls");
                ui.checkbox(&mut self.config.ble_scan, "Nearby scan (BLE)");
                ui.horizontal(|ui| {
                    ui.label("Temp direct-open MB");
                    ui.add(egui::DragValue::new(&mut self.config.temp_direct_open_max_mb).range(1..=1024));
                });
                if ui.button("Save settings").clicked() { config::save(&self.config); }
            });

            ui.collapsing(self.strings.settings, |ui| {
                ui.text_edit_singleline(&mut self.role);
                ui.text_edit_singleline(&mut self.app_package);
                ui.text_edit_singleline(&mut self.app_activity);
                ui.text_edit_singleline(&mut self.config.language);
                ui.checkbox(&mut self.config.auto_reconnect, "Auto reconnect");
                ui.checkbox(&mut self.config.otp_autocopy, "OTP auto-copy");
                if ui.button("Save settings").clicked() {
                    self.strings = config::strings(&self.config.language);
                    config::save(&self.config);
                }
            });
        });
        self.settings_rect = ui.min_rect();
        });
        }

        if self.show_performance {
            egui::Area::new(egui::Id::new("opalcast-performance"))
                .anchor(egui::Align2::RIGHT_BOTTOM, egui::vec2(-12.0, -12.0))
                .show(&ctx, |ui| {
                    egui::Frame::new()
                        .fill(egui::Color32::from_black_alpha(200))
                        .inner_margin(10.0)
                        .corner_radius(egui::CornerRadius::same(12))
                        .show(ui, |ui| {
                            ui.label(egui::RichText::new("Performance").strong().small());
                            ui.monospace(format!(
                                "{}×{} · {:.0} fps\nvideo {}×{}\nbuffer {}",
                                self.remote_size.0, self.remote_size.1, self.decode_fps,
                                self.width, self.height,
                                self.frame_rx.as_ref().map_or(0, |rx| rx.len()),
                            ));
                        });
                });
        }

        egui::CentralPanel::default()
            .frame(egui::Frame::new().fill(egui::Color32::from_rgb(5, 7, 13)))
            .show(ui, |ui| {
            let available = ui.available_rect_before_wrap();
            let (rw, rh) = self.remote_size;
            let scale = (available.width() / rw.max(1) as f32).min(available.height() / rh.max(1) as f32);
            let rect = egui::Rect::from_center_size(
                available.center(),
                egui::vec2(rw as f32 * scale, rh as f32 * scale),
            );
            self.video_rect = rect;
            let response = ui.allocate_rect(rect, egui::Sense::click_and_drag());
            if let Some(gpu) = self.gpu_video.as_ref() {
                let view = gpu.view_handle();
                if view.read().unwrap().is_some() {
                    let format = self.gpu_state.as_ref().map(|s| s.target_format)
                        .unwrap_or(wgpu::TextureFormat::Rgba8Unorm);
                    ui.painter().add(gpu::VideoPaint::callback(rect, view, format));
                }
            } else if let Some(texture) = self.texture.clone() {
                let uv = egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0));
                ui.painter().image(texture.id(), rect, uv, egui::Color32::WHITE);
            } else {
                ui.centered_and_justified(|ui| {
                    ui.heading("OpalCast Linux");
                    ui.label(self.strings.no_video);
                });
            }

            let (rw, rh) = self.remote_size;
            let pointer = ui.input(|i| i.pointer.hover_pos());
            let over_controls = pointer.map_or(false, |pos| self.over_controls(pos));
            if response.rect.contains(pointer.unwrap_or_default()) && !over_controls && !self.show_home {
                if let Some(pos) = pointer {
                    let x = (pos.x - rect.min.x) * rw as f32 / rect.width().max(1.0);
                    let y = (pos.y - rect.min.y) * rh as f32 / rect.height().max(1.0);
                    let down = ui.input(|i| i.pointer.button_down(egui::PointerButton::Primary));
                    if self.touch_mode {
                        if down && !self.mouse_touch_active {
                            self.handle_touch(0, egui::TouchPhase::Start, pos, None, false);
                            self.mouse_touch_active = true;
                        } else if down && self.mouse_touch_active {
                            self.handle_touch(0, egui::TouchPhase::Move, pos, None, false);
                        } else if !down && self.mouse_touch_active {
                            self.handle_touch(0, egui::TouchPhase::End, pos, None, false);
                            self.mouse_touch_active = false;
                        }
                    } else {
                        if self.last_pointer != Some(pos) {
                            if let Ok(frame) = self.input.move_abs(x, y) { self.send(frame); }
                            self.last_pointer = Some(pos);
                        }
                        if down != self.pointer_down {
                            if let Ok(frame) = self.input.button(x, y, BUTTON_PRIMARY, down) { self.send(frame); }
                            self.pointer_down = down;
                        }
                    }
                    let scroll = ui.input(|i| i.smooth_scroll_delta);
                    if scroll != egui::Vec2::ZERO {
                        if let Ok(frame) = self.input.scroll(x, y, scroll.x / 48.0, -scroll.y / 48.0) {
                            self.send(frame);
                        }
                    }
                }
            } else {
                if self.mouse_touch_active {
                    self.handle_touch(0, egui::TouchPhase::Cancel, pointer.unwrap_or_default(), None, true);
                    self.mouse_touch_active = false;
                }
                if self.pointer_down {
                    self.pointer_down = false;
                }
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
    if let Err(err) = eframe::run_native("OpalCast Linux", options, Box::new(move |cc| {
        Ok(Box::new(App::new(args, runtime, cc.wgpu_render_state.clone())))
    })) {
        eprintln!("OPALCAST_LINUX_GUI: {err}");
    }
    Ok(())
}
