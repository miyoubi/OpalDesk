# OpalCast Linux (Wayland)

Native Wayland receiver for OpalDesk. Rust + `winit` for the Wayland window and input,
`gstreamer` for hardware/software video and audio decode, Tokio/rustls for the TLS wire.

## Status

Under development. The first target is a working receiver: manual host connect,
PIN pairing, H.264/HEVC video, keyboard/mouse input, and audio. Auxiliary channels
(app list, files, clipboard, notifications, media) are being added behind the same wire
codec; see `src/features.rs`.

## Build

System dependencies (Debian/Ubuntu):

```
sudo apt install libgstreamer1.0-dev libgstreamer-plugins-base1.0-dev \
  gstreamer1.0-plugins-good gstreamer1.0-plugins-bad gstreamer1.0-libav \
  libwayland-dev libxkbcommon-dev
```

Build and run:

```
cargo build --release
./target/release/opalcast-linux --host 192.168.1.244 --pin 1234
```

Wayland is selected automatically when `WAYLAND_DISPLAY` is set. X11 fallback is not
a goal of this crate.
