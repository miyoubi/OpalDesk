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
        match codec {
            CODEC_H264 | CODEC_HEVC => {}
            other => bail!("unsupported video codec: {}", other),
        }
        let candidates: &[&str] = if codec == CODEC_H264 {
            &["vah264dec", "avdec_h264"]
        } else {
            &["vah265dec", "libde265dec", "avdec_h265"]
        };
        let mut last_err = None;
        for decoder_name in candidates {
            if gst::ElementFactory::find(decoder_name).is_none() { continue; }
            match Self::with_decoder(decoder_name, codec, width, height, csd) {
                Ok(pipeline) => return Ok(pipeline),
                Err(err) => {
                    eprintln!("OPALCAST_LINUX_DECODER_FAILED {decoder_name}: {err:#}");
                    last_err = Some(err);
                }
            }
        }
        Err(last_err.unwrap_or_else(|| anyhow::anyhow!("no video decoder available")))
    }

    fn with_decoder(decoder_name: &str, codec: u8, width: u32, height: u32, csd: &[u8]) -> Result<Self> {
        let pipeline = gst::Pipeline::new();
        let caps_name = if codec == CODEC_H264 { "video/x-h264" } else { "video/x-h265" };
        let src_caps = gst::Caps::builder(caps_name)
            .field("stream-format", "byte-stream")
            .field("alignment", "au")
            .field("width", width as i32)
            .field("height", height as i32)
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
        eprintln!("OPALCAST_LINUX_DECODER {}", decoder_name);
        let mut decoder_caps = gst::Caps::builder(caps_name);
        decoder_caps = decoder_caps
            .field("stream-format", "byte-stream")
            .field("alignment", "au")
            .field("width", width as i32)
            .field("height", height as i32);
        let decoder_caps = decoder_caps.build();
        let capsfilter = gst::ElementFactory::make("capsfilter")
            .property("caps", decoder_caps)
            .build()?;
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

        pipeline.add_many(&[&appsrc, &parser, &capsfilter, &decoder, &convert, &sink_element])?;
        gst::Element::link_many(&[&appsrc, &parser, &capsfilter, &decoder, &convert, &sink_element])?;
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
    sink: gst::Element,
    next_pts_ns: u64,
    frame_ns: u64,
}

impl AudioPipeline {
    pub fn new(sample_rate: i32, channels: u8, config: &[u8]) -> Result<Self> {
        gst::init()?;
        let decoder = if gst::ElementFactory::find("faad").is_some() {
            "faad"
        } else if gst::ElementFactory::find("avdec_aac").is_some() {
            "avdec_aac"
        } else {
            bail!("no AAC decoder available")
        };
        let sink_name = if gst::ElementFactory::find("pulsesink").is_some() {
            "pulsesink"
        } else {
            "autoaudiosink"
        };
        let mut caps = gst::Caps::builder("audio/mpeg")
            .field("mpegversion", 4i32)
            .field("codec", "mp4a.40.2")
            .field("stream-format", "raw")
            .field("rate", sample_rate)
            .field("channels", channels as i32);
        if !config.is_empty() {
            caps = caps.field("codec_data", gst::Buffer::from_slice(config.to_vec()));
        }
        let appsrc = gst::ElementFactory::make("appsrc")
            .property("is-live", true)
            .property("do-timestamp", false)
            .property("caps", caps.build())
            .build()?;
        let parser = gst::ElementFactory::make("aacparse").build()?;
        let decode = gst::ElementFactory::make(decoder).build()?;
        let convert = gst::ElementFactory::make("audioconvert").build()?;
        let resample = gst::ElementFactory::make("audioresample").build()?;
        let queue = gst::ElementFactory::make("queue")
            .property("max-size-time", 250_000_000u64)
            .build()?;
        let sink = gst::ElementFactory::make(sink_name).build()?;
        let pipeline = gst::Pipeline::new();
        pipeline.add_many(&[&appsrc, &parser, &decode, &convert, &resample, &queue, &sink])?;
        gst::Element::link_many(&[&appsrc, &parser, &decode, &convert, &resample, &queue, &sink])?;
        pipeline.set_state(gst::State::Playing)?;
        Ok(Self {
            pipeline, appsrc, sink, next_pts_ns: 0,
            frame_ns: 1024 * 1_000_000_000 / sample_rate.max(1) as u64,
        })
    }

    pub fn set_volume(&self, volume: f64) {
        let _ = self.sink.set_property("volume", volume.clamp(0.0, 1.0));
    }

    pub fn set_muted(&self, muted: bool) {
        let _ = self.sink.set_property("mute", muted);
    }

    pub fn push(&mut self, data: &[u8]) -> Result<()> {
        if data.is_empty() { return Ok(()); }
        let pts = self.next_pts_ns;
        self.next_pts_ns = self.next_pts_ns.saturating_add(self.frame_ns);
        let mut buffer = gst::Buffer::with_size(data.len()).context("audio buffer")?;
        {
            let buf = buffer.get_mut().unwrap();
            buf.set_pts(gst::ClockTime::from_nseconds(pts));
            let mut mapped = buf.map_writable()?;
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
