mod features;
mod input;
mod media;
mod net;
mod protocol;
mod uplink;

use anyhow::Result;
use clap::Parser;
use features::FeatureState;
use input::{android_keycode, InputEncoder, BUTTON_PRIMARY, BUTTON_SECONDARY, BUTTON_TERTIARY};
use media::{AudioPipeline, VideoPipeline, AUDIO_AAC_LC};
use net::Session;
use protocol::{
    Frame, Hello, AUTH_RESULT, AUDIO_CONFIG, AUDIO_FRAME, PING, PONG, RESIZE_CONFIG, VIDEO_CONFIG,
    VIDEO_FRAME,
};
use raw_window_handle::HasRawWindowHandle;
use std::cell::RefCell;
use std::rc::Rc;
use std::time::Duration;
use tokio::runtime::Runtime;
use tokio::time::timeout;
use tracing::info;
use winit::event::{ElementState, Event, KeyEvent, MouseButton, MouseScrollDelta, WindowEvent};
use winit::event_loop::{ActiveEventLoop, ControlFlow, EventLoop};
use winit::keyboard::PhysicalKey;
use winit::window::{Window, WindowAttributes};

#[derive(Parser, Debug)]
#[command(name = "opalcast-linux")]
struct Args {
    #[arg(long)]
    host: String,
    #[arg(long, default_value_t = protocol::DEFAULT_PORT)]
    port: u16,
    #[arg(long)]
    pin: Option<String>,
    #[arg(long)]
    token: Option<String>,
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
}

fn main() -> Result<()> {
    tracing_subscriber::fmt()
        .with_env_filter(tracing_subscriber::EnvFilter::from_default_env())
        .init();
    let args = Args::parse();

    let token = args.token.clone().or_else(|| net::saved_token(&args.host));
    let mut hello = Hello {
        protocol_version: 1,
        client_name: "OpalCast Linux",
        client_id: "opalcast-linux",
        preferred_codec: &args.codec,
        width: args.width,
        height: args.height,
        dpi: args.dpi,
        fps: args.fps,
        bitrate_kbps: 16000,
        display_mode: 0,
        audio_enabled: true,
        auth_token: token.as_deref(),
        pin_code: args.pin.as_deref(),
        transport_hint: "wifi_tls",
        client_platform: "linux",
        session_role: "desktop",
    };
    if token.is_some() {
        hello.pin_code = None;
    }

    let runtime = Runtime::new()?;
    let session = runtime.block_on(net::connect(&args.host, args.port, &hello))?;
    info!("connected to {} fingerprint={}", args.host, session.fingerprint);

    let event_loop = EventLoop::new()?;

    let session = Rc::new(RefCell::new(Some(session)));
    let video = Rc::new(RefCell::new(None::<VideoPipeline>));
    let audio = Rc::new(RefCell::new(None::<AudioPipeline>));
    let features = Rc::new(RefCell::new(FeatureState::default()));
    let input = Rc::new(RefCell::new(InputEncoder::new(args.width, args.height)));
    let mut cursor = (0.0f32, 0.0f32);
    let mut window: Option<Rc<Window>> = None;

    event_loop.run(move |event, eloop: &ActiveEventLoop| {
        eloop.set_control_flow(ControlFlow::Poll);
        if window.is_none() {
            let attrs = WindowAttributes::default().with_title("OpalCast");
            window = Some(Rc::new(eloop.create_window(attrs).expect("create Wayland window")));
        }
        let window = window.as_ref().unwrap();
        match event {
            Event::WindowEvent { window_id, event } if window_id == window.id() => match event {
                WindowEvent::CloseRequested => {
                    let frame = InputEncoder::system(8, 0).unwrap();
                    send(&runtime, &session, frame);
                    eloop.exit();
                }
                WindowEvent::CursorMoved { position, .. } => {
                    cursor = (position.x as f32, position.y as f32);
                    if let Ok(frame) = input.borrow_mut().move_abs(cursor.0, cursor.1) {
                        send(&runtime, &session, frame);
                    }
                }
                WindowEvent::MouseInput { state, button, .. } => {
                    let mask = match button {
                        MouseButton::Left => BUTTON_PRIMARY,
                        MouseButton::Right => BUTTON_SECONDARY,
                        MouseButton::Middle => BUTTON_TERTIARY,
                        _ => 0,
                    };
                    if mask == 0 { return; }
                    let down = state == ElementState::Pressed;
                    if let Ok(frame) = input.borrow_mut().button(cursor.0, cursor.1, mask, down) {
                        send(&runtime, &session, frame);
                    }
                }
                WindowEvent::MouseWheel { delta, .. } => {
                    let (h, v) = match delta {
                        MouseScrollDelta::LineDelta(x, y) => (x, -y),
                        MouseScrollDelta::PixelDelta(p) => (p.x as f32 / 48.0, -p.y as f32 / 48.0),
                    };
                    if let Ok(frame) = input.borrow_mut().scroll(cursor.0, cursor.1, h, v) {
                        send(&runtime, &session, frame);
                    }
                }
                WindowEvent::KeyboardInput { event: KeyEvent { physical_key: PhysicalKey::Code(code), state, repeat, .. }, .. } => {
                    let keycode = android_keycode(code);
                    if keycode == 0 { return; }
                    let action = if state == ElementState::Pressed { 0 } else { 1 };
                    if let Ok(frame) = input.borrow().key(action, keycode, repeat as i32) {
                        send(&runtime, &session, frame);
                    }
                }
                _ => {}
            },
            Event::AboutToWait => {
                drain_frames(&runtime, &session, &video, &audio, &features, &input, &window);
            }
            _ => {}
        }
    })?;

    Ok(())
}

fn send(runtime: &Runtime, session: &Rc<RefCell<Option<Session>>>, frame: Frame) {
    runtime.block_on(async {
        if let Some(active) = session.borrow_mut().as_mut() {
            let _ = net::write_frame(&mut active.stream, &frame).await;
        }
    });
}

fn drain_frames(
    runtime: &Runtime,
    session: &Rc<RefCell<Option<Session>>>,
    video: &Rc<RefCell<Option<VideoPipeline>>>,
    audio: &Rc<RefCell<Option<AudioPipeline>>>,
    features: &Rc<RefCell<FeatureState>>,
    input: &Rc<RefCell<InputEncoder>>,
    window: &Rc<Window>,
) {
    loop {
        let mut guard = session.borrow_mut();
        let active = match guard.as_mut() {
            Some(s) => s,
            None => return,
        };
        let read = runtime.block_on(async {
            timeout(Duration::from_millis(2), Frame::read(&mut active.stream)).await
        });
        let frame = match read {
            Ok(Ok(f)) => f,
            _ => return,
        };
        drop(guard);

        match frame.ty {
            VIDEO_CONFIG => {
                if frame.payload.len() < 11 { continue; }
                let codec = frame.payload[0];
                let width = u16::from_be_bytes(frame.payload[1..3].try_into().unwrap()) as u32;
                let height = u16::from_be_bytes(frame.payload[3..5].try_into().unwrap()) as u32;
                let handle = window.raw_window_handle().expect("window handle");
                match VideoPipeline::new(codec, width, height, Some(handle)) {
                    Ok(pipeline) => *video.borrow_mut() = Some(pipeline),
                    Err(err) => tracing::error!("video pipeline: {:#}", err),
                }
                *input.borrow_mut() = InputEncoder::new(width, height);
                tracing::info!("video config {}x{} codec={}", width, height, codec);
            }
            VIDEO_FRAME => {
                if let Some(pipeline) = video.borrow().as_ref() {
                    if let Err(err) = pipeline.push(&frame.payload) {
                        tracing::warn!("video push: {:#}", err);
                    }
                }
            }
            AUDIO_CONFIG => {
                if frame.payload.len() < 6 { continue; }
                if frame.payload[0] != AUDIO_AAC_LC { continue; }
                let rate = i32::from_be_bytes(frame.payload[1..5].try_into().unwrap());
                let channels = frame.payload[5];
                match AudioPipeline::new(rate, channels, &frame.payload[6..]) {
                    Ok(pipeline) => *audio.borrow_mut() = Some(pipeline),
                    Err(err) => tracing::error!("audio pipeline: {:#}", err),
                }
            }
            AUDIO_FRAME => {
                if let Some(pipeline) = audio.borrow().as_ref() {
                    let _ = pipeline.push(&frame.payload);
                }
            }
            PING => {
                let pong = Frame::new(PONG, 0, frame.timestamp_us, frame.payload).unwrap();
                send(runtime, session, pong);
            }
            AUTH_RESULT | RESIZE_CONFIG => {}
            ty => {
                if let Err(err) = features.borrow_mut().accept(ty, frame.flags, &frame.payload) {
                    tracing::warn!("feature frame 0x{:02x}: {:#}", ty, err);
                }
            }
        }
    }
}
