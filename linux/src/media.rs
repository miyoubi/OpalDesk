//! GStreamer pipelines: OPD1 video frames -> RGBA buffers for the GUI, AAC -> audio device.

use anyhow::{bail, Context, Result};
use gstreamer as gst;
use gstreamer::prelude::*;

pub const CODEC_H264: u8 = 1;
pub const CODEC_HEVC: u8 = 2;
pub const AUDIO_AAC_LC: u8 = 1;

pub struct VideoPipeline {
    pipeline: gst::Pipeline,
    appsrc: gst::Element,
    appsink: gstreamer_app::AppSink,
}

impl VideoPipeline {
    pub fn new(codec: u8, width: u32, height: u32) -> Result<Self> {
        gst::init()?;
        let pipeline = gst::Pipeline::new();
        let caps_name = match codec {
            CODEC_H264 => "video/x-h264",
            CODEC_HEVC => "video/x-h265",
            other => bail!("unsupported video codec: {}", other),
        };
        let src_caps = gst::Caps::builder(caps_name)
            .field("stream-format", "byte-stream")
            .field("alignment", "au")
            .field("width", width)
            .field("height", height)
            .build();
        let appsrc = gst::ElementFactory::make("appsrc")
            .property("name", "opalcast-appsrc")
            .property("is-live", true)
            .property("do-timestamp", true)
            .property("caps", src_caps)
            .build()?;
        let decoder = gst::ElementFactory::make("decodebin").build()?;
        let convert = gst::ElementFactory::make("videoconvert").build()?;
        let sink_caps = gst::Caps::builder("video/x-raw").field("format", "RGBA").build();
        let sink_element = gst::ElementFactory::make("appsink")
            .property("caps", sink_caps)
            .property("sync", false)
            .property("max-buffers", 2i32)
            .property("drop", true)
            .build()?;
        let appsink = sink_element.clone().dynamic_cast::<gstreamer_app::AppSink>()
            .ok()
            .context("appsink")?;

        pipeline.add_many(&[&appsrc, &decoder, &convert, &sink_element])?;
        gst::Element::link_many(&[&appsrc, &decoder])?;
        gst::Element::link_many(&[&convert, &sink_element])?;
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
        pipeline.set_state(gst::State::Playing)?;
        Ok(Self { pipeline, appsrc, appsink })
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

    /// Latest decoded RGBA frame, replacing older buffered frames.
    pub fn pull_rgba(&self) -> Option<(u32, u32, Vec<u8>)> {
        let sample = self.appsink.try_pull_sample(gst::ClockTime::from_seconds(0))?;
        let caps = sample.caps()?;
        let structure = caps.structure(0)?;
        let width = structure.get::<i32>("width").ok()? as u32;
        let height = structure.get::<i32>("height").ok()? as u32;
        let buffer = sample.buffer()?;
        let map = buffer.map_readable().ok()?;
        Some((width, height, map.as_slice().to_vec()))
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
