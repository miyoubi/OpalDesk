//! Zero-CPU-copy video path: VA-API decode -> dmabuf -> wgpu texture -> egui paint callback.

use anyhow::{bail, Context, Result};
use egui_wgpu::{Callback, CallbackResources, CallbackTrait, RenderState};
use gstreamer as gst;
use gstreamer::glib::translate::ToGlibPtr;
use gstreamer::prelude::*;
use libloading::{Library, Symbol};
use std::ffi::c_void;
use std::os::fd::{FromRawFd, OwnedFd};
use std::str::FromStr;
use std::sync::{Arc, RwLock};
use wgpu_external_frame::dma_buf::{DmaBufFormat, DmaBufFrame, DmaBufImporter, DmaBufPlane};

use crate::media::{CODEC_H264, CODEC_HEVC};

const VA_SURFACE_ATTRIB_MEM_TYPE_DRM_PRIME: u32 = 0x2000_0000;
const VA_SURFACE_ATTRIB_MEM_TYPE_DRM_PRIME_2: u32 = 0x4000_0000;
const VA_EXPORT_SURFACE_READ_ONLY: u32 = 0x0001;
const VA_EXPORT_SURFACE_SEPARATE_LAYERS: u32 = 0x0004;
const VA_EXPORT_SURFACE_COMPOSED_LAYERS: u32 = 0x0008;
const VA_INVALID_ID: u32 = 0xffff_ffff;

type GetSurface = unsafe extern "C" fn(*mut c_void) -> u32;
type PeekDisplay = unsafe extern "C" fn(*mut c_void) -> *mut c_void;
type DisplayVaDpy = unsafe extern "C" fn(*mut c_void) -> *mut c_void;
type ExportSurface = unsafe extern "C" fn(*mut c_void, u32, u32, u32, *mut c_void) -> i32;

#[repr(C)]
#[derive(Clone, Copy, Default)]
struct VaObject {
    fd: i32,
    size: u32,
    modifier: u64,
}

#[repr(C)]
#[derive(Clone, Copy, Default)]
struct VaLayer {
    drm_format: u32,
    num_planes: u32,
    object_index: [u32; 4],
    offset: [u32; 4],
    pitch: [u32; 4],
}

#[repr(C)]
#[derive(Clone, Copy)]
struct VaExternalBuffers {
    pixel_format: u32,
    width: u32,
    height: u32,
    data_size: u32,
    num_planes: u32,
    pitches: [u32; 4],
    offsets: [u32; 4],
    buffers: *mut usize,
    num_buffers: u32,
    flags: u32,
    private_data: *mut c_void,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct VaDrmPrimeDescriptor {
    fourcc: u32,
    width: u32,
    height: u32,
    num_objects: u32,
    objects: [VaObject; 4],
    num_layers: u32,
    layers: [VaLayer; 4],
}

impl Default for VaDrmPrimeDescriptor {
    fn default() -> Self {
        unsafe { std::mem::zeroed() }
    }
}

pub struct GpuVideo {
    pipeline: gst::Pipeline,
    appsrc: gst::Element,
    appsink: gstreamer_app::AppSink,
    csd: Vec<u8>,
    gstva: Library,
    libva: Library,
    importer: DmaBufImporter,
    texture: Option<wgpu::Texture>,
    view: Arc<RwLock<Option<wgpu::TextureView>>>,
    width: u32,
    height: u32,
}

impl GpuVideo {
    pub fn new(codec: u8, width: u32, height: u32, csd: &[u8], state: &RenderState) -> Result<Self> {
        gst::init()?;
        let info = state.adapter.get_info();
        eprintln!("OPALCAST_LINUX_WGPU_BACKEND {:?} {}", info.backend, info.name);
        let decoder_name = match codec {
            CODEC_H264 => "vah264dec",
            CODEC_HEVC => "vah265dec",
            other => bail!("unsupported video codec: {}", other),
        };
        if gst::ElementFactory::find(decoder_name).is_none() {
            bail!("{decoder_name} unavailable");
        }
        if gst::ElementFactory::find("vapostproc").is_none() {
            bail!("vapostproc unavailable");
        }

        let caps_name = if codec == CODEC_H264 { "video/x-h264" } else { "video/x-h265" };
        let src_caps = gst::Caps::builder(caps_name)
            .field("stream-format", "byte-stream")
            .field("alignment", "au")
            .field("width", width as i32)
            .field("height", height as i32)
            .build();
        let appsrc = gst::ElementFactory::make("appsrc")
            .property("name", "opalcast-appsrc-gpu")
            .property("is-live", true)
            .property("do-timestamp", true)
            .property("caps", src_caps)
            .build()?;
        let parser = gst::ElementFactory::make(
            if codec == CODEC_H264 { "h264parse" } else { "h265parse" },
        ).build()?;
        let decoder_caps = gst::Caps::builder(caps_name)
            .field("stream-format", "byte-stream")
            .field("alignment", "au")
            .field("width", width as i32)
            .field("height", height as i32)
            .build();
        let capsfilter = gst::ElementFactory::make("capsfilter")
            .property("caps", decoder_caps)
            .build()?;
        let decoder = gst::ElementFactory::make(decoder_name).build()?;
        let postproc = gst::ElementFactory::make("vapostproc").build()?;
        let rgba_caps = gst::Caps::from_str("video/x-raw(memory:VAMemory),format=RGBA")?;
        let rgba_filter = gst::ElementFactory::make("capsfilter")
            .property("caps", rgba_caps)
            .build()?;
        let sink = gst::ElementFactory::make("appsink")
            .property("sync", false)
            .property("max-buffers", 2u32)
            .property("drop", true)
            .build()?;
        let appsink = sink.clone().dynamic_cast::<gstreamer_app::AppSink>()
            .ok().context("appsink")?;

        let pipeline = gst::Pipeline::new();
        pipeline.add_many(&[&appsrc, &parser, &capsfilter, &decoder, &postproc, &rgba_filter, &sink])?;
        gst::Element::link_many(&[&appsrc, &parser, &capsfilter, &decoder, &postproc, &rgba_filter, &sink])?;
        pipeline.set_state(gst::State::Playing)?;

        let gstva = unsafe { Library::new("libgstva-1.0.so.0") }?;
        let libva = unsafe { Library::new("libva.so.2") }?;
        let importer = DmaBufImporter::new(&state.device, &state.queue, &state.adapter);

        Ok(Self {
            pipeline, appsrc, appsink, csd: csd.to_vec(), gstva, libva, importer,
            texture: None, view: Arc::new(RwLock::new(None)), width, height,
        })
    }

    pub fn view_handle(&self) -> Arc<RwLock<Option<wgpu::TextureView>>> {
        Arc::clone(&self.view)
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

    pub fn pull(&mut self) -> Result<bool> {
        let Some(sample) = self.appsink.try_pull_sample(gst::ClockTime::ZERO) else { return Ok(false) };
        let Some(buffer) = sample.buffer() else { return Ok(false) };
        let buffer_ptr = buffer.as_ptr() as *mut c_void;

        unsafe {
            let get_surface: Symbol<GetSurface> = self.gstva.get(b"gst_va_buffer_get_surface\0")?;
            let peek_display: Symbol<PeekDisplay> = self.gstva.get(b"gst_va_buffer_peek_display\0")?;
            let display_dpy: Symbol<DisplayVaDpy> = self.gstva.get(b"gst_va_display_get_va_dpy\0")?;
            let export: Symbol<ExportSurface> = self.libva.get(b"vaExportSurfaceHandle\0")?;

            let surface = get_surface(buffer_ptr);
            if surface == VA_INVALID_ID { bail!("no VA surface in buffer"); }
            let display = peek_display(buffer_ptr);
            if display.is_null() { bail!("no VA display in buffer"); }
            let dpy = display_dpy(display);
            if dpy.is_null() { bail!("no VADisplay in buffer"); }

            let mut desc = VaDrmPrimeDescriptor::default();
            let mut status = -1;
            for flags in [
                VA_EXPORT_SURFACE_READ_ONLY | VA_EXPORT_SURFACE_COMPOSED_LAYERS,
                VA_EXPORT_SURFACE_READ_ONLY | VA_EXPORT_SURFACE_SEPARATE_LAYERS,
                VA_EXPORT_SURFACE_READ_ONLY,
            ] {
                status = export(dpy, surface, VA_SURFACE_ATTRIB_MEM_TYPE_DRM_PRIME_2, flags, &mut desc as *mut _ as *mut c_void);
                if status == 0 { break; }
            }
            let (format, modifier, raw_fd, offset, stride, width, height) = if status == 0 {
                if desc.num_layers == 0 || desc.layers[0].num_planes == 0 {
                    bail!("empty dmabuf descriptor");
                }
                let layer = desc.layers[0];
                let format = DmaBufFormat::from_fourcc(layer.drm_format);
                if format != DmaBufFormat::Rgba8 {
                    bail!("unexpected dmabuf format 0x{:08x}", layer.drm_format);
                }
                let object = desc.objects[layer.object_index[0] as usize];
                (
                    format, object.modifier, object.fd, layer.offset[0], layer.pitch[0],
                    if desc.width > 0 { desc.width } else { self.width },
                    if desc.height > 0 { desc.height } else { self.height },
                )
            } else {
                let mut buffers = [0usize; 4];
                let mut ext = VaExternalBuffers {
                    pixel_format: 0, width: 0, height: 0, data_size: 0, num_planes: 0,
                    pitches: [0; 4], offsets: [0; 4], buffers: buffers.as_mut_ptr(),
                    num_buffers: 4, flags: 0, private_data: std::ptr::null_mut(),
                };
                let legacy = export(
                    dpy, surface, VA_SURFACE_ATTRIB_MEM_TYPE_DRM_PRIME,
                    VA_EXPORT_SURFACE_READ_ONLY, &mut ext as *mut _ as *mut c_void,
                );
                if legacy != 0 { bail!("vaExportSurfaceHandle failed: {status}/{legacy}"); }
                eprintln!("OPALCAST_LINUX_LEGACY_DMABUF fourcc=0x{:08x} planes={}", ext.pixel_format, ext.num_planes);
                (
                    DmaBufFormat::Rgba8, 0, buffers[0] as i32,
                    ext.offsets[0], ext.pitches[0],
                    if ext.width > 0 { ext.width } else { self.width },
                    if ext.height > 0 { ext.height } else { self.height },
                )
            };
            let raw_fd = libc::dup(raw_fd);
            if raw_fd < 0 { bail!("dup dmabuf fd failed"); }
            let plane = DmaBufPlane {
                fd: OwnedFd::from_raw_fd(raw_fd),
                offset,
                stride,
            };
            let frame = DmaBufFrame::new(width, height, format, modifier, vec![plane], None);
            let texture = self.importer.copy_to_texture(frame);
            let view = texture.create_view(&wgpu::TextureViewDescriptor::default());
            *self.view.write().unwrap() = Some(view);
            self.texture = Some(texture);
        }
        Ok(true)
    }
}

impl Drop for GpuVideo {
    fn drop(&mut self) {
        let _ = self.pipeline.set_state(gst::State::Null);
    }
}

const SHADER: &str = "
struct Out {
    @builtin(position) position: vec4f,
    @location(0) uv: vec2f,
};

@vertex
fn vs(@builtin(vertex_index) index: u32) -> Out {
    let positions = array<vec2f, 3>(vec2f(-1.0, -1.0), vec2f(3.0, -1.0), vec2f(-1.0, 3.0));
    let uvs = array<vec2f, 3>(vec2f(0.0, 1.0), vec2f(2.0, 1.0), vec2f(0.0, -1.0));
    var out: Out;
    out.position = vec4f(positions[index], 0.0, 1.0);
    out.uv = uvs[index];
    return out;
}

@group(0) @binding(0) var video_texture: texture_2d<f32>;
@group(0) @binding(1) var video_sampler: sampler;

@fragment
fn fs(in: Out) -> @location(0) vec4f {
    return textureSample(video_texture, video_sampler, in.uv);
}
";

struct VideoResources {
    device: wgpu::Device,
    sampler: wgpu::Sampler,
    layout: wgpu::BindGroupLayout,
    pipeline: wgpu::RenderPipeline,
}

pub struct VideoPaint {
    view: Arc<RwLock<Option<wgpu::TextureView>>>,
    target_format: wgpu::TextureFormat,
}

impl VideoPaint {
    pub fn callback(rect: egui::Rect, view: Arc<RwLock<Option<wgpu::TextureView>>>, target_format: wgpu::TextureFormat) -> egui::PaintCallback {
        Callback::new_paint_callback(rect, Self { view, target_format })
    }
}

impl CallbackTrait for VideoPaint {
    fn prepare(
        &self,
        device: &wgpu::Device,
        _queue: &wgpu::Queue,
        _screen: &egui_wgpu::ScreenDescriptor,
        _encoder: &mut wgpu::CommandEncoder,
        resources: &mut CallbackResources,
    ) -> Vec<wgpu::CommandBuffer> {
        if resources.get::<VideoResources>().is_none() {
            let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
                mag_filter: wgpu::FilterMode::Linear,
                min_filter: wgpu::FilterMode::Linear,
                ..Default::default()
            });
            let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
                label: Some("opalcast-video-bgl"),
                entries: &[
                    wgpu::BindGroupLayoutEntry {
                        binding: 0,
                        visibility: wgpu::ShaderStages::FRAGMENT,
                        ty: wgpu::BindingType::Texture {
                            sample_type: wgpu::TextureSampleType::Float { filterable: true },
                            view_dimension: wgpu::TextureViewDimension::D2,
                            multisampled: false,
                        },
                        count: None,
                    },
                    wgpu::BindGroupLayoutEntry {
                        binding: 1,
                        visibility: wgpu::ShaderStages::FRAGMENT,
                        ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                        count: None,
                    },
                ],
            });
            let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
                label: Some("opalcast-video-pipeline-layout"),
                bind_group_layouts: &[Some(&layout)],
                immediate_size: 0,
            });
            let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
                label: Some("opalcast-video-shader"),
                source: wgpu::ShaderSource::Wgsl(SHADER.into()),
            });
            let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
                label: Some("opalcast-video-pipeline"),
                layout: Some(&pipeline_layout),
                vertex: wgpu::VertexState {
                    module: &shader,
                    entry_point: Some("vs"),
                    compilation_options: Default::default(),
                    buffers: &[],
                },
                fragment: Some(wgpu::FragmentState {
                    module: &shader,
                    entry_point: Some("fs"),
                    compilation_options: Default::default(),
                    targets: &[Some(wgpu::ColorTargetState {
                        format: self.target_format,
                        blend: None,
                        write_mask: wgpu::ColorWrites::ALL,
                    })],
                }),
                primitive: wgpu::PrimitiveState::default(),
                depth_stencil: None,
                multisample: wgpu::MultisampleState::default(),
                multiview_mask: None,
                cache: None,
            });
            resources.insert(VideoResources { device: device.clone(), sampler, layout, pipeline });
        }
        Vec::new()
    }

    fn paint(
        &self,
        info: egui::epaint::PaintCallbackInfo,
        render_pass: &mut wgpu::RenderPass<'static>,
        resources: &CallbackResources,
    ) {
        let Some(res) = resources.get::<VideoResources>() else { return };
        let Some(view) = self.view.read().unwrap().clone() else { return };
        let bind_group = res.device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("opalcast-video-bind-group"),
            layout: &res.layout,
            entries: &[
                wgpu::BindGroupEntry { binding: 0, resource: wgpu::BindingResource::TextureView(&view) },
                wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::Sampler(&res.sampler) },
            ],
        });
        let p = info.pixels_per_point;
        let rect = info.viewport;
        render_pass.set_viewport(
            rect.min.x * p,
            rect.min.y * p,
            rect.width() * p,
            rect.height() * p,
            0.0,
            1.0,
        );
        render_pass.set_pipeline(&res.pipeline);
        render_pass.set_bind_group(0, &bind_group, &[]);
        render_pass.draw(0..3, 0..1);
    }
}
