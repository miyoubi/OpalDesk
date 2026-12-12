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
    csd: Vec<u8>,
}

impl VideoPipeline {
    pub fn new(codec: u8, width: u32, height: u32, csd: &[u8]) -> Result<Self> {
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
        let parser = gst::ElementFactory::make(
            if codec == CODEC_H264 { "h264parse" } else { "h265parse" },
        ).build()?;
        let decoder_name = if codec == CODEC_H264 {
            if gst::ElementFactory::find("avdec_h264").is_some() { "avdec_h264" } else { "vah264dec" }
        } else if gst::ElementFactory::find("libde265dec").is_some() {
            "libde265dec"
        } else if gst::ElementFactory::find("avdec_h265").is_some() {
            "avdec_h265"
        } else {
            bail!("no HEVC decoder available")
        };
        let decoder = gst::ElementFactory::make(decoder_name).build()?;
        let convert = gst::ElementFactory::make("videoconvert").build()?;
        let sink_caps = gst::Caps::builder("video/x-raw").field("format", "RGBA").build();
        let sink_element = gst::ElementFactory::make("appsink")
            .property("caps", sink_caps)
            .property("sync", false)
            .property("max-buffers", 2u32)
            .property("drop", true)
            .build()?;
        let appsink = sink_element.clone().dynamic_cast::<gstreamer_app::AppSink>()
            .ok()
            .context("appsink")?;

        pipeline.add_many(&[&appsrc, &parser, &decoder, &convert, &sink_element])?;
        gst::Element::link_many(&[&appsrc, &parser, &decoder, &convert, &sink_element])?;
        pipeline.set_state(gst::State::Playing)?;
        Ok(Self { pipeline, appsrc, appsink, csd: csd.to_vec() })
    }

    pub fn push(&self, data: &[u8], key: bool, inline_config: bool) -> Result<()> {
        let prefixed = key && !inline_config && !self.csd.is_empty();
        let total = data.len() + if prefixed { self.csd.len() } else { 0 };
        let mut buffer = gst::Buffer::with_size(total).context("video buffer")?;
        {
            let mut mapped = buffer.get_mut().unwrap().map_writable()?;
            let mut offset = 0;
            if prefixed {
                mapped[..self.csd.len()].copy_from_slice(&self.csd);
                offset = self.csd.len();
            }
            mapped[offset..].copy_from_slice(data);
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
