package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opalcast.net.CastTargetGate

internal enum class CastSetting(val terms: String) {
    CODEC("画质与性能 视频与解码 视频解码 编码 硬解 性能 自动 推荐 codec video decoding hardware quality auto h264 h.264 hevc h265 h.265 av1"),
    BITRATE("画质与性能 视频码率 默认码率 清晰度 网速 带宽 码率 比特率 自动 quality video performance bitrate mbps bandwidth auto"),
    USB("连接与安全 USB 网络共享 USB共享 有线 connection tethering network"),
    TRUST("连接与安全 清除信任设备 已信任设备 证书 配对 授权 connection security clear trusted devices certificate pairing"),
    THEME("外观与语言 主题 深色 浅色 系统 appearance theme dark light system"),
    LANGUAGE("外观与语言 中文 英文 系统 appearance language chinese english system"),
    ABOUT("关于与帮助 版本更新 意见反馈 社区 about version update help feedback github qq opalcast");

    fun matches(query: String) = query.trim().split(Regex("\\s+")).all { terms.contains(it, ignoreCase = true) }
}

internal fun castDeviceKey(host: String, port: Int, verifiedFingerprint: String?) =
    verifiedFingerprint?.takeIf { it.isNotBlank() } ?: CastTargetGate.endpoint(host, port)

internal fun compactCastToolbar(widthDp: Float, fontScale: Float) =
    widthDp < 420f || (fontScale >= 1.3f && widthDp < 480f)
