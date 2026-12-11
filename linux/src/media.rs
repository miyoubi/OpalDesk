//! GStreamer video and audio pipelines fed from OPD1 frames.

use anyhow::{bail, Context, Result};
use gstreamer as gst;
use gstreamer::prelude::*;
use gstreamer_video::prelude::VideoOverlayExtManual;
use gstreamer_video as gst_video;

pub const CODEC_H264: u8 = 1;
pub const CODEC_HEVC: u8 = 2;
pub const AUDIO_AAC_LC: u8 = 1;

fn handle_usize(handle: raw_window_handle::RawWindowHandle) -> usize {
    use raw_window_handle::RawWindowHandle;
    match handle {
        RawWindowHandle::Wayland(h) => h.surface.as_ptr() as usize,
        RawWindowHandle::Xlib(h) => h.window as usize,
        RawWindowHandle::Xcb(h) => h.window.get() as usize,
        RawWindowHandle::Win32(h) => h.hwnd.get() as usize,
        _ => 0,
    }
}

pub struct VideoPipeline {
    pipeline: gst::Pipeline,
    appsrc: gst::Element,
}

impl VideoPipeline {
    pub fn new(codec: u8, width: u32, height: u32, window: Option<raw_window_handle::RawWindowHandle>) -> Result<Self> {
        gst::init()?;
        let pipeline = gst::Pipeline::new();
        let caps_name = match codec {
            CODEC_H264 => "video/x-h264",
            CODEC_HEVC => "video/x-h265",
            other => bail!("unsupported video codec: {}", other),
        };
        let caps = gst::Caps::builder(caps_name)
            .field("stream-format", "byte-stream")
            .field("alignment", "au")
            .field("width", width)
            .field("height", height)
            .build();
        let appsrc = gst::ElementFactory::make("appsrc")
            .property("name", "opalcast-appsrc")
            .property("is-live", true)
            .property("do-timestamp", true)
            .property("caps", caps)
            .build()?;

        let parser_name = if codec == CODEC_H264 { "h264parse" } else { "h265parse" };
        let parser = gst::ElementFactory::make(parser_name).build()?;
        let decoder = gst::ElementFactory::make("decodebin").build()?;
        let convert = gst::ElementFactory::make("videoconvert").build()?;
        let sink = gst::ElementFactory::make("autovideosink").build()?;

        pipeline.add_many(&[&appsrc, &parser, &decoder, &convert, &sink])?;
        gst::Element::link_many(&[&appsrc, &parser, &decoder])?;
        gst::Element::link_many(&[&convert, &sink])?;
        decoder.connect_pad_added(move |_, pad| {
            let caps = match pad.current_caps() {
                Some(c) => c,
                None => return,
            };
            if !caps.to_string().starts_with("video/") {
                return;
            }
            if let Some(sink_pad) = convert.static_pad("sink") {
                let _ = pad.link(&sink_pad);
            }
        });

        if let Some(handle) = window.map(handle_usize).filter(|h| *h != 0) {
            if let Ok(overlay) = sink.dynamic_cast::<gst_video::VideoOverlay>() {
                unsafe { overlay.set_window_handle(handle) };
            }
        }

        pipeline.set_state(gst::State::Playing)?;
        Ok(Self { pipeline, appsrc })
    }

    pub fn push(&self, data: &[u8]) -> Result<()> {
        let mut buffer = gst::Buffer::with_size(data.len()).context("video buffer")?;
        {
            let mut mapped = buffer.get_mut().unwrap().map_writable()?;
            mapped.copy_from_slice(data);
        }
        let result: gst::FlowReturn = self.appsrc.emit_by_name("push-buffer", &[&buffer]);
        if result != gst::FlowReturn::Ok {
            bail!("appsrc push-buffer failed: {:?}", result);
        }
        Ok(())
    }

    pub fn request_keyframe(&self) {
        let _ = self.appsrc.emit_by_name::<bool>("force-key-unit", &[&0i32]);
    }
}

impl Drop for VideoPipeline {
    fn drop(&mut self) {
        let _ = self.pipeline.set_state(gst::State::Null);
    }
}

pub struct AudioPipeline {
    pipeline: gst::Pipeline,
    appsrc: gst::Element,
}

impl AudioPipeline {
    pub fn new(sample_rate: i32, channels: u8, config: &[u8]) -> Result<Self> {
        gst::init()?;
        let pipeline = gst::Pipeline::new();
        let mut caps = gst::Caps::builder("audio/mpeg")
            .field("mpegversion", 4i32)
            .field("codec", "mp4a.40.2")
            .field("rate", sample_rate)
            .field("channels", channels as i32);
        if !config.is_empty() {
            caps = caps.field("codec_data", gst::Buffer::from_slice(config.to_vec()));
        }
        let appsrc = gst::ElementFactory::make("appsrc")
            .property("is-live", true)
            .property("caps", caps.build())
            .build()?;
        let decode = gst::ElementFactory::make("decodebin").build()?;
        let convert = gst::ElementFactory::make("audioconvert").build()?;
        let sink = gst::ElementFactory::make("autoaudiosink").build()?;
        pipeline.add_many(&[&appsrc, &decode, &convert, &sink])?;
        gst::Element::link_many(&[&appsrc, &decode])?;
        gst::Element::link_many(&[&convert, &sink])?;
        decode.connect_pad_added(move |_, pad| {
            let caps = match pad.current_caps() {
                Some(c) => c,
                None => return,
            };
            if !caps.to_string().starts_with("audio/") {
                return;
            }
            if let Some(sink_pad) = convert.static_pad("sink") {
                let _ = pad.link(&sink_pad);
            }
        });
        pipeline.set_state(gst::State::Playing)?;
        Ok(Self { pipeline, appsrc })
    }

    pub fn push(&self, data: &[u8]) -> Result<()> {
        let mut buffer = gst::Buffer::with_size(data.len()).context("audio buffer")?;
        {
            let mut mapped = buffer.get_mut().unwrap().map_writable()?;
            mapped.copy_from_slice(data);
        }
        let result: gst::FlowReturn = self.appsrc.emit_by_name("push-buffer", &[&buffer]);
        if result != gst::FlowReturn::Ok {
            bail!("appsrc push-buffer failed: {:?}", result);
        }
        Ok(())
    }
}

impl Drop for AudioPipeline {
    fn drop(&mut self) {
        let _ = self.pipeline.set_state(gst::State::Null);
    }
}
