package io.github.lengsukq.opaldesk.extensions.moonlight;

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightExtension;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings;
import io.github.lengsukq.opaldesk.daemon.stream.gamestream.GameStreamStreamConfig;
import io.github.lengsukq.opaldesk.daemon.stream.gamestream.GameStreamRtspNegotiation.Backend;
import java.security.SecureRandom;
import java.util.function.LongSupplier;

public final class MoonlightExtensionImpl implements MoonlightExtension {
    public int apiVersion() { return 1; }
    @Override public io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings settings() {
        return new io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings(java.util.List.of(
            new io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings.Option("streaming",
                io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings.Kind.HOST_PANEL,
                "串流与设备配对", "Streaming & pairing", "串流开关、连接状态、PIN 配对及信任设备", "Streaming, connection status, PIN pairing and trusted clients"),
            new PluginSettings.Option("touch_backend", PluginSettings.Kind.SELECT,
                "触摸注入方式", "Touch backend", "root 使用系统触摸命令，兼容只接受触摸的应用",
                "root uses the system touch command for apps that require real touch input",
                "injected", java.util.List.of(
                    new PluginSettings.Choice("injected", "直接注入", "Injected"),
                    new PluginSettings.Choice("root", "Root 触摸", "Root touch")),0,0,0),
            new PluginSettings.Option("input_mode", PluginSettings.Kind.SELECT,
                "输入方式", "Input mode", "部分应用只响应触摸，不响应鼠标事件",
                "Some apps only accept touch, not mouse events",
                "mouse", java.util.List.of(
                    new PluginSettings.Choice("mouse", "鼠标", "Mouse"),
                    new PluginSettings.Choice("touch", "触摸", "Touch")),0,0,0),
            new PluginSettings.Option("cursor_mode", PluginSettings.Kind.SELECT,
                "指针方式", "Cursor mode", "root 使用 Android 系统指针；软件方式绘制到视频中",
                "root uses the Android system pointer; software draws it into video",
                "client", java.util.List.of(
                    new PluginSettings.Choice("client", "客户端绘制", "Client"),
                    new PluginSettings.Choice("software", "软件绘制", "Software"),
                    new PluginSettings.Choice("root", "Root 系统指针", "Root system")),0,0,0),
            new PluginSettings.Option("video_codec", PluginSettings.Kind.SELECT,
                "视频编码", "Video codec", "H.264 通常延迟更低；自动沿用客户端协商结果",
                "H.264 usually has lower latency; auto keeps client negotiation",
                "auto", java.util.List.of(
                    new PluginSettings.Choice("auto", "自动", "Auto"),
                    new PluginSettings.Choice("h264", "H.264", "H.264"),
                    new PluginSettings.Choice("hevc", "HEVC", "HEVC")),0,0,0),
            new PluginSettings.Option("max_width", PluginSettings.Kind.SELECT,
                "最大分辨率宽度", "Max resolution width", "降低分辨率可显著减少编码负载",
                "Lower resolution significantly reduces encoder load",
                "1920", java.util.List.of(
                    new PluginSettings.Choice("1280", "1280 (720p)", "1280 (720p)"),
                    new PluginSettings.Choice("1920", "1920 (1080p)", "1920 (1080p)")),0,0,0),
            new PluginSettings.Option("max_fps", PluginSettings.Kind.SELECT,
                "最大帧率", "Max frame rate", "30 FPS 更稳定，60 FPS 更流畅",
                "30 FPS is steadier; 60 FPS is smoother",
                "60", java.util.List.of(
                    new PluginSettings.Choice("30", "30 FPS", "30 FPS"),
                    new PluginSettings.Choice("60", "60 FPS", "60 FPS")),0,0,0),
            new PluginSettings.Option("max_bitrate_kbps", PluginSettings.Kind.SLIDER,
                "最大视频码率", "Max video bitrate", "限制编码码率，降低无线拥塞与排队延迟",
                "Caps encoder bitrate to reduce wireless congestion and queueing",
                "60000", java.util.List.of(),2000,80000,1000),
            new PluginSettings.Option("video_fec_percent", PluginSettings.Kind.SLIDER,
                "视频纠错比例", "Video FEC", "降低可减少带宽与排队，网络不稳时请调高",
                "Lower reduces bandwidth and queueing; raise on unstable networks",
                "20", java.util.List.of(),0,40,5),
            new PluginSettings.Option("show_diagnostics", PluginSettings.Kind.SWITCH,
                "显示详细串流统计", "Show detailed streaming statistics", "在插件设置中显示编码、帧率和音频诊断", "Show encoder, frame rate and audio diagnostics in settings",
                "true", java.util.List.of(),0,0,0),
            new PluginSettings.Option("reset_settings", PluginSettings.Kind.ACTION,
                "恢复插件默认设置", "Reset plugin settings", "保留设备配对信任", "Keep trusted clients")));
    }
    @Override public io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightControlPlane controlPlane(java.net.Inet4Address address, int prefix,
            io.github.lengsukq.opaldesk.daemon.security.SelfSignedCertGenerator.ServerIdentity identity, java.io.File pins,
            io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightControlPlane.DesktopBackend desktop) throws Exception {
        return new ControlPlane(address,prefix,identity,pins,desktop);
    }
    @Override public JavaOpusEncoder createJavaOpus(int bitrate) throws Exception {
        return new JavaOpusFallback(bitrate);
    }
    @Override public io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightSession createSession(String fingerprint,
            io.github.lengsukq.opaldesk.daemon.stream.GameStreamDesktopResources desktop, android.content.Context context,
            java.net.Inet4Address bind, java.net.Inet4Address peer, byte[] key, int keyId,
            int audioBitrate, boolean splitAudio, java.util.function.Supplier<java.util.Collection<Integer>> audioUids,
            io.github.lengsukq.opaldesk.daemon.stream.GameStreamEncoderCapabilities capabilities,
            java.util.function.Consumer<io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightSession> ended) {
        return new GameStreamDesktopSession(fingerprint,desktop,context,bind,peer,key,keyId,audioBitrate,splitAudio,audioUids,capabilities,ended);
    }
    @Override public io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightDiscovery discovery(android.content.Context context, java.net.Inet4Address address) {
        return new LanDiscovery(context,address);
    }
    public GameStreamStreamConfig parse(String sdp, GameStreamStreamConfig.Limits limits) {
        return SdpParser.parse(sdp, limits);
    }
    public Session negotiate(String peer, GameStreamStreamConfig.Limits limits, Backend backend,
                             SecureRandom random, LongSupplier clock) {
        return new RtspSession(peer, limits, backend, random, clock);
    }
}
