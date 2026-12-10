package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.prefs.HudCorner
import io.github.lengsukq.opaldesk.prefs.HudTitlePrimary
import io.github.lengsukq.opaldesk.prefs.PerformanceHudConfig
import io.github.lengsukq.opaldesk.prefs.PerformanceHudPrefs
import io.github.lengsukq.opaldesk.ui.OpalText
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val MetalBgBase = Color(0xFF0A0C10)
private val MetalBorder = Color(0x28FFFFFF)
private val MetalWhite = Color(0xFFF2F4F8)
private val MetalMuted = Color(0xFF9BA3B0)
private val MetalRed = Color(0xFFE55B5B)
private val MetalCyan = Color(0xFF569CD6)
private val MetalGreen = Color(0xFF6AE07A)
private val MetalAmber = Color(0xFFF2B84B)
private val MetalSky = Color(0xFF9CDCFE)

private const val HUD_BASE_WIDTH_DP = 220f
private const val HUD_BASE_HEIGHT_DP = 188f

internal fun hudFitScale(configured: Float, widthDp: Float, heightDp: Float): Float {
    val widthFit = (widthDp - 20f).coerceAtLeast(64f) / HUD_BASE_WIDTH_DP
    val heightFit = (heightDp - 20f).coerceAtLeast(64f) / HUD_BASE_HEIGHT_DP
    return minOf(configured, widthFit, heightFit).coerceIn(0.35f, 1.18f)
}

internal fun clampHudDrag(offsetDp: Float, freeSpaceDp: Float, positiveAllowed: Boolean): Float =
    if (positiveAllowed) {
        offsetDp.coerceIn(0f, freeSpaceDp)
    } else {
        offsetDp.coerceIn(-freeSpaceDp, 0f)
    }

@Composable
private fun MetalRangeRow(
    label: String,
    value: String,
    range: String,
    labelColor: Color,
    valueColor: Color,
    rangeColor: Color = MetalMuted,
    labelWidth: Dp,
    fontSize: TextUnit,
    valueFontSize: TextUnit = fontSize,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OpalText(
            text = label,
            color = labelColor,
            fontSize = fontSize,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            modifier = Modifier.width(labelWidth),
        )
        OpalText(
            text = value,
            color = valueColor,
            fontSize = valueFontSize,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        OpalText(
            text = range,
            color = rangeColor,
            fontSize = valueFontSize,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
internal fun BoxScope.MetalPerformanceHudOverlay(
    config: PerformanceHudConfig,
    windowId: Int,
    taskId: Int,
    pkg: String,
    windowLabel: String,
    windowWidth: Int,
    windowHeight: Int,
    isFullscreen: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!config.enabled) return
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val snap = rememberPerformanceHudSnapshot(
        config = config,
        windowId = windowId,
        taskId = taskId,
        pkg = pkg,
        windowLabel = windowLabel,
        isFullscreen = isFullscreen,
    )

    // Fullscreen has no title bar, so always anchor to its top edge.
    val effectiveCorner = when {
        !isFullscreen -> config.corner
        config.corner == HudCorner.TOP_LEFT || config.corner == HudCorner.BOTTOM_LEFT -> HudCorner.TOP_LEFT
        else -> HudCorner.TOP_RIGHT
    }
    val alignment = when (effectiveCorner) {
        HudCorner.TOP_LEFT -> Alignment.TopStart
        HudCorner.TOP_RIGHT -> Alignment.TopEnd
        HudCorner.BOTTOM_LEFT -> Alignment.BottomStart
        HudCorner.BOTTOM_RIGHT -> Alignment.BottomEnd
    }

    var dragX by remember(config.dragOffsetXdp) { mutableFloatStateOf(config.dragOffsetXdp) }
    var dragY by remember(config.dragOffsetYdp) { mutableFloatStateOf(config.dragOffsetYdp) }

    // A saved offset belongs to the old window/corner. Start each target at the exact corner inset.
    LaunchedEffect(windowId, effectiveCorner) {
        if (dragX != 0f || dragY != 0f) {
            dragX = 0f
            dragY = 0f
            PerformanceHudPrefs.update(ctx) { it.copy(dragOffsetXdp = 0f, dragOffsetYdp = 0f) }
        }
    }

    // Adapt size and drag range to this window instead of the old compositor canvas.
    val contentWidthDp = with(density) { windowWidth.toDp().value }
    val contentHeightDp = with(density) { windowHeight.toDp().value }
    val scale = hudFitScale(config.scale.factor, contentWidthDp, contentHeightDp)
    val hudWidthDp = HUD_BASE_WIDTH_DP * scale
    val hudHeightDp = HUD_BASE_HEIGHT_DP * scale
    val edgeInsetDp = if (isFullscreen) 4f else 8f
    val freeX = (contentWidthDp - hudWidthDp - edgeInsetDp * 2f).coerceAtLeast(0f)
    val freeY = (contentHeightDp - hudHeightDp - edgeInsetDp * 2f).coerceAtLeast(0f)
    val dragXPositive = effectiveCorner == HudCorner.TOP_LEFT || effectiveCorner == HudCorner.BOTTOM_LEFT
    val dragYPositive = effectiveCorner == HudCorner.TOP_LEFT || effectiveCorner == HudCorner.TOP_RIGHT
    val effectiveDragX = clampHudDrag(dragX, freeX, dragXPositive)
    val effectiveDragY = clampHudDrag(dragY, freeY, dragYPositive)

    // Normalize offsets saved from larger windows or the old compositor overlay.
    LaunchedEffect(freeX, freeY, effectiveCorner) {
        val nextX = clampHudDrag(dragX, freeX, dragXPositive)
        val nextY = clampHudDrag(dragY, freeY, dragYPositive)
        if (nextX != dragX || nextY != dragY) {
            dragX = nextX
            dragY = nextY
            PerformanceHudPrefs.update(ctx) {
                it.copy(dragOffsetXdp = nextX, dragOffsetYdp = nextY)
            }
        }
    }

    val widthDp = hudWidthDp.dp
    val labelWidth = (40f * scale).dp
    val resolutionLabel = "${windowWidth}x${windowHeight}"
    val frameTimes = snap.frameTimeHistory.filter { it > 0f }
    val modeLabel = String.format(
        Locale.US, "%.1fx %s", density.density,
        if (isFullscreen) "Fullscreen" else "Windowed",
    )
    val fontSize = (10.5f * scale).sp
    val smallFontSize = (9.2f * scale).sp
    val shape = RoundedCornerShape(6.dp)

    val dragModifier = if (config.touchPassThrough) {
        Modifier
    } else {
        Modifier.pointerInput(effectiveCorner, freeX, freeY) {
            detectDragGestures(
                onDragEnd = {
                    val savedX = dragX
                    val savedY = dragY
                    PerformanceHudPrefs.update(ctx) {
                        it.copy(dragOffsetXdp = savedX, dragOffsetYdp = savedY)
                    }
                },
            ) { change, dragAmount ->
                change.consume()
                dragX = clampHudDrag(
                    effectiveDragX + dragAmount.x / density.density, freeX, dragXPositive,
                )
                dragY = clampHudDrag(
                    effectiveDragY + dragAmount.y / density.density, freeY, dragYPositive,
                )
            }
        }
    }

    Column(
        modifier = modifier
            .align(alignment)
            .padding(edgeInsetDp.dp)
            .offset {
                IntOffset(
                    (effectiveDragX * density.density).roundToInt(),
                    (effectiveDragY * density.density).roundToInt(),
                )
            }
            .then(dragModifier),
        verticalArrangement = Arrangement.spacedBy((6f * scale).dp),
    ) {
        Box(
            modifier = Modifier
                .width(widthDp)
                .widthIn(max = (contentWidthDp - edgeInsetDp * 2f).coerceAtLeast(48f).dp)
                .clip(shape)
                .background(MetalBgBase.copy(alpha = config.opacity))
                .border(1.dp, MetalBorder, shape)
                .padding(horizontal = (6f * scale).dp, vertical = (5f * scale).dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy((1.5f * scale).dp)) {
            if (config.showDeviceSpecs) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val chipsetText = snap.deviceTitle.ifBlank { "Android" }
                        val showChipsetTitle = config.showChipsetTitle && chipsetText.isNotBlank()
                        val showAppTitle = config.showAppTitle && windowLabel.isNotBlank()
                        val appPrimary = showAppTitle && (!showChipsetTitle || config.titlePrimary == HudTitlePrimary.APP)
                        val chipsetPrimary = showChipsetTitle && (!showAppTitle || config.titlePrimary == HudTitlePrimary.CHIPSET)
                        if (chipsetPrimary) {
                            OpalText(
                                text = chipsetText,
                                color = MetalWhite,
                                fontSize = fontSize,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                            )
                        }
                        if (appPrimary) {
                            OpalText(
                                text = windowLabel,
                                color = MetalWhite,
                                fontSize = fontSize,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (showChipsetTitle && !chipsetPrimary) {
                            OpalText(
                                text = chipsetText,
                                color = MetalSky,
                                fontSize = smallFontSize,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (showAppTitle && !appPrimary) {
                            OpalText(
                                text = windowLabel,
                                color = MetalSky,
                                fontSize = smallFontSize,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    OpalText(
                        text = "[$resolutionLabel]",
                        color = MetalWhite,
                        fontSize = fontSize,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        OpalText(
                            text = modeLabel.substringBefore(' '),
                            color = MetalWhite,
                            fontSize = fontSize,
                            fontFamily = FontFamily.Monospace,
                        )
                        OpalText(
                            text = modeLabel.substringAfter(' ', "Windowed"),
                            color = MetalRed,
                            fontSize = fontSize,
                            fontWeight = FontWeight.Medium,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    OpalText(
                        text = "${snap.refreshHz}Hz",
                        color = MetalWhite,
                        fontSize = fontSize,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            if (config.showFpsAndGraph) {
                MetalRangeRow(
                    label = "FPS:",
                    value = String.format(Locale.US, "%5.2f", snap.fps.coerceAtLeast(0f)),
                    range = String.format(Locale.US, "[%5.2f %5.2f]", snap.minFps, snap.maxFps),
                    labelColor = MetalWhite,
                    valueColor = MetalWhite,
                    labelWidth = labelWidth,
                    fontSize = fontSize,
                )
                MetalRangeRow(
                    label = "Pre:",
                    value = if (snap.frameTimeMs > 0f) {
                        String.format(Locale.US, "%.2f", snap.frameTimeMs)
                    } else "—",
                    range = if (frameTimes.isNotEmpty()) {
                        String.format(
                            Locale.US, "[%.2f %.2f]",
                            frameTimes.minOrNull() ?: 0f, frameTimes.maxOrNull() ?: 0f,
                        )
                    } else "",
                    labelColor = MetalCyan,
                    valueColor = MetalCyan,
                    labelWidth = labelWidth,
                    fontSize = fontSize,
                    valueFontSize = smallFontSize,
                )
            }

            if (config.showCpuCores) {
                val cpuStr = if (snap.cpuPct >= 0) "${snap.cpuPct}%" else "—"
                val cpuTempText = PerformanceHudParser.formatTempCompact(snap.cpuTempC)
                val cpuClock = if (snap.cpuFreqMhz > 0) {
                    "[${PerformanceHudParser.formatFreqMhz(snap.cpuFreqMhz)}]"
                } else ""
                MetalRangeRow(
                    label = "CPU:",
                    value = "$cpuStr $cpuTempText",
                    range = cpuClock,
                    labelColor = MetalCyan,
                    valueColor = MetalCyan,
                    labelWidth = labelWidth,
                    fontSize = fontSize,
                )
                if (snap.cores.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        if (config.clusterCores) {
                            val clusters = snap.cores.groupBy { it.maxFreqMhz }.values
                                .sortedByDescending { it.first().maxFreqMhz }
                            clusters.forEach { group ->
                                val active = group.filter { it.online && it.usagePct >= 0 }
                                val avgUsage = if (active.isEmpty()) -1 else {
                                    (active.sumOf { it.usagePct.toDouble() } / active.size).roundToInt()
                                }
                                val avgFreq = if (active.isEmpty()) -1 else {
                                    (active.sumOf { it.curFreqMhz.toDouble() } / active.size).roundToInt()
                                }
                                val name = if (group.size == 1) {
                                    "C${group.first().index}"
                                } else {
                                    "C${group.first().index}-C${group.last().index}"
                                }
                                MetalRangeRow(
                                    label = name,
                                    value = if (avgUsage >= 0) "$avgUsage%" else "—",
                                    range = if (avgFreq > 0) {
                                        "[${PerformanceHudParser.formatFreqMhz(avgFreq)}]"
                                    } else "",
                                    labelColor = MetalSky,
                                    valueColor = MetalSky,
                                    labelWidth = labelWidth,
                                    fontSize = smallFontSize,
                                )
                            }
                        } else {
                            snap.cores.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    pair.forEach { core ->
                                        val uStr = if (!core.online) "off" else if (core.usagePct >= 0) "${core.usagePct}%" else "—"
                                        val fStr = if (!core.online) "" else PerformanceHudParser.formatFreqMhz(core.curFreqMhz)
                                        OpalText(
                                            text = "C${core.index} $uStr $fStr",
                                            color = if (!core.online) MetalMuted else MetalSky,
                                            fontSize = smallFontSize,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            if (config.showGpu) {
                val gpuPctStr = if (snap.gpuPct >= 0) "${snap.gpuPct}%" else "—"
                val gpuFreqStr = PerformanceHudParser.formatFreqMhz(snap.gpuFreqMhz)
                MetalRangeRow(
                    label = "GPU:",
                    value = "$gpuPctStr ${PerformanceHudParser.formatTempCompact(snap.gpuTempC)}",
                    range = "[$gpuFreqStr]",
                    labelColor = MetalGreen,
                    valueColor = MetalGreen,
                    labelWidth = labelWidth,
                    fontSize = fontSize,
                    valueFontSize = smallFontSize,
                )
            }

            if (config.showMemory) {
                val usedStr = PerformanceHudParser.formatBytesCompact(snap.ramUsedBytes)
                val freeStr = PerformanceHudParser.formatBytesCompact(snap.ramFreeBytes)
                MetalRangeRow(
                    label = "Mem:",
                    value = usedStr,
                    range = "[$freeStr free]",
                    labelColor = MetalWhite,
                    valueColor = MetalWhite,
                    rangeColor = MetalGreen,
                    labelWidth = labelWidth,
                    fontSize = fontSize,
                )
            }

            if (config.showTemperatures) {
                if (!config.separateTempCard) {
                    listOf(
                        "DDR:" to PerformanceHudParser.formatTempCompact(snap.ddrTempC),
                        "BAT:" to PerformanceHudParser.formatTempCompact(snap.batTempC),
                    ).forEach { (label, value) ->
                        MetalRangeRow(
                            label = label,
                            value = value,
                            range = "",
                            labelColor = MetalAmber,
                            valueColor = MetalWhite,
                            labelWidth = labelWidth,
                            fontSize = fontSize,
                        )
                    }
                }
            }

            if (config.showBatteryPower) {
                val batStr = if (snap.batteryPct >= 0) "${snap.batteryPct}%" else "—"
                val wattStr = if (snap.powerWatts.isFinite()) {
                    val sign = if (snap.isCharging) "+" else "-"
                    String.format(Locale.US, "%s%.1fW", sign, abs(snap.powerWatts))
                } else {
                    "—W"
                }
                val maStr = if (snap.currentMa != 0) "${snap.currentMa}mA" else ""
                val powerColor = if (snap.isCharging) MetalGreen else MetalAmber
                MetalRangeRow(
                    label = "Pwr:",
                    value = batStr,
                    range = if (maStr.isEmpty()) "[$wattStr]" else "[$wattStr $maStr]",
                    labelColor = powerColor,
                    valueColor = powerColor,
                    labelWidth = labelWidth,
                    fontSize = fontSize,
                    valueFontSize = smallFontSize,
                )
            }

            if (config.showFpsAndGraph) {
                Spacer(Modifier.height(2.dp))
                MetalPerfSparklineGraph(
                    fpsHistory = snap.fpsHistory,
                    frameTimeHistory = snap.frameTimeHistory,
                    maxRefreshHz = snap.refreshHz.coerceAtLeast(60).toFloat(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((30f * scale).dp),
                )
            }
        }
        }
        if (config.separateTempCard && config.showTemperatures) {
            Box(
                modifier = Modifier
                    .width(widthDp)
                    .widthIn(max = (contentWidthDp - edgeInsetDp * 2f).coerceAtLeast(48f).dp)
                    .clip(shape)
                    .background(MetalBgBase.copy(alpha = config.opacity))
                    .border(1.dp, MetalBorder, shape)
                    .padding(horizontal = (6f * scale).dp, vertical = (5f * scale).dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy((1.5f * scale).dp)) {
                    MetalRangeRow(
                        label = "DDR:",
                        value = PerformanceHudParser.formatTempCompact(snap.ddrTempC),
                        range = "",
                        labelColor = MetalAmber,
                        valueColor = MetalWhite,
                        labelWidth = labelWidth,
                        fontSize = fontSize,
                    )
                    MetalRangeRow(
                        label = "BAT:",
                        value = PerformanceHudParser.formatTempCompact(snap.batTempC),
                        range = "",
                        labelColor = MetalAmber,
                        valueColor = MetalWhite,
                        labelWidth = labelWidth,
                        fontSize = fontSize,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetalPerfSparklineGraph(
    fpsHistory: List<Float>,
    frameTimeHistory: List<Float>,
    maxRefreshHz: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 2f) return@Canvas

        // Vertical gridlines + axes (matching Metal Performance HUD)
        val gridColor = Color.White.copy(alpha = 0.25f)
        val axisColor = Color.White.copy(alpha = 0.75f)
        val cols = 10
        for (i in 0..cols) {
            val x = (w * i) / cols
            drawLine(
                color = if (i == 0) axisColor else gridColor,
                start = Offset(x, 0f),
                end = Offset(x, h),
                strokeWidth = if (i == 0) 1.5f else 1f,
            )
        }
        drawLine(
            color = axisColor,
            start = Offset(0f, h - 1f),
            end = Offset(w, h - 1f),
            strokeWidth = 1.5f,
        )

        if (fpsHistory.size >= 2) {
            val fpsPath = Path()
            val n = fpsHistory.size
            for (i in 0 until n) {
                val x = (w * i) / (n - 1).coerceAtLeast(1)
                val norm = (fpsHistory[i] / maxRefreshHz).coerceIn(0f, 1f)
                val y = h - 2f - norm * (h - 6f)
                if (i == 0) fpsPath.moveTo(x, y) else fpsPath.lineTo(x, y)
            }
            drawPath(
                path = fpsPath,
                color = MetalGreen,
                style = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }

        if (frameTimeHistory.size >= 2) {
            val ftPath = Path()
            val n = frameTimeHistory.size
            val maxFt = 50f
            for (i in 0 until n) {
                val x = (w * i) / (n - 1).coerceAtLeast(1)
                val norm = (frameTimeHistory[i] / maxFt).coerceIn(0f, 1f)
                val y = h - 2f - norm * (h - 6f)
                if (i == 0) ftPath.moveTo(x, y) else ftPath.lineTo(x, y)
            }
            drawPath(
                path = ftPath,
                color = MetalCyan,
                style = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}
