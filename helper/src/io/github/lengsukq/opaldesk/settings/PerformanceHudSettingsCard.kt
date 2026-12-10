package io.github.lengsukq.opaldesk.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.compositor.AppCatalogRepository
import io.github.lengsukq.opaldesk.compositor.InstalledAppEntry
import io.github.lengsukq.opaldesk.compositor.WindowFpsTracker
import io.github.lengsukq.opaldesk.prefs.FpsTargetMode
import io.github.lengsukq.opaldesk.prefs.HudCorner
import io.github.lengsukq.opaldesk.prefs.HudScale
import io.github.lengsukq.opaldesk.prefs.PerformanceHudPrefs
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalGlassSlider
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalSegmentedRow
import io.github.lengsukq.opaldesk.ui.OpalSwitchRow
import io.github.lengsukq.opaldesk.ui.OpalText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PerformanceHudSettingsGroup(
    bridge: BridgeClient,
    isZh: Boolean,
) {
    val ctx = LocalContext.current
    val hud by remember(ctx) { PerformanceHudPrefs.observe(ctx) }.collectAsState()
    val scene by bridge.sceneFlow.collectAsState()
    var installedApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }

    LaunchedEffect(hud.enabled, hud.fpsTargetMode) {
        if (hud.enabled && hud.fpsTargetMode == FpsTargetMode.SPECIFIC_APP && installedApps.isEmpty()) {
            installedApps = withContext(Dispatchers.IO) {
                AppCatalogRepository.loadLaunchableApps(ctx).take(16)
            }
        }
    }

    DexSettingsGroupCard(
        title = if (isZh) "性能监控 HUD（Metal 风格）" else "Performance Monitor HUD (Metal Style)",
    ) {
        OpalSwitchRow(
            title = if (isZh) "启用性能监控浮层" else "Enable Performance HUD",
            subtitle = if (isZh) "显示 FPS 曲线、全核 CPU/频率、GPU、温度、RAM、功耗与 DDR 速率"
            else "Show FPS graph, per-core CPU & clocks, GPU, temps, RAM, power & DDR",
            checked = hud.enabled,
            onCheckedChange = { enabled ->
                PerformanceHudPrefs.update(ctx) { it.copy(enabled = enabled) }
            },
        )

        if (hud.enabled) {
            DexSettingsDivider()
            OpalText(
                text = if (isZh) "FPS 挂钩目标" else "FPS Hook Target",
                fontSize = 12.5.sp,
                color = OpalPalette.TextSecondary,
            )
            OpalSegmentedRow(
                options = if (isZh) listOf("合成器全局", "当前焦点窗口", "指定应用")
                else listOf("Compositor", "Focused Win", "Specific App"),
                selectedIndex = hud.fpsTargetMode.id,
                onSelect = { idx ->
                    val mode = FpsTargetMode.fromId(idx)
                    WindowFpsTracker.resetAllMinMax()
                    PerformanceHudPrefs.update(ctx) { it.copy(fpsTargetMode = mode) }
                },
            )

            if (hud.fpsTargetMode == FpsTargetMode.SPECIFIC_APP) {
                val running = scene.visibleWindows.distinctBy { it.pkg }
                if (running.isNotEmpty()) {
                    OpalText(
                        text = if (isZh) "运行中窗口" else "Running Windows",
                        fontSize = 11.5.sp,
                        color = OpalPalette.TextSecondary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        running.forEach { win ->
                            val selected = hud.pinnedAppPackage == win.pkg
                            DexSettingsInlineChip(
                                label = win.title.ifBlank { win.pkg.substringAfterLast('.') },
                                selected = selected,
                                onClick = {
                                    WindowFpsTracker.resetAllMinMax()
                                    PerformanceHudPrefs.update(ctx) {
                                        it.copy(
                                            pinnedAppPackage = win.pkg,
                                            pinnedAppLabel = win.title.ifBlank { win.pkg.substringAfterLast('.') },
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
                if (installedApps.isNotEmpty()) {
                    OpalText(
                        text = if (isZh) "或选择应用" else "Or Pick App",
                        fontSize = 11.5.sp,
                        color = OpalPalette.TextSecondary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        installedApps.forEach { app ->
                            val selected = hud.pinnedAppPackage == app.pkg
                            DexSettingsInlineChip(
                                label = app.label,
                                selected = selected,
                                onClick = {
                                    WindowFpsTracker.resetAllMinMax()
                                    PerformanceHudPrefs.update(ctx) {
                                        it.copy(
                                            pinnedAppPackage = app.pkg,
                                            pinnedAppLabel = app.label,
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }

            DexSettingsDivider()
            OpalText(
                text = if (isZh) "显示位置" else "HUD Position",
                fontSize = 12.5.sp,
                color = OpalPalette.TextSecondary,
            )
            OpalSegmentedRow(
                options = if (isZh) listOf("左上", "右上", "左下", "右下")
                else listOf("Top-L", "Top-R", "Bot-L", "Bot-R"),
                selectedIndex = hud.corner.id,
                onSelect = { idx ->
                    PerformanceHudPrefs.update(ctx) {
                        it.copy(corner = HudCorner.fromId(idx), dragOffsetXdp = 0f, dragOffsetYdp = 0f)
                    }
                },
            )

            if (hud.dragOffsetXdp != 0f || hud.dragOffsetYdp != 0f) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    OpalButton(
                        label = if (isZh) "重置拖拽位置" else "Reset Drag Offset",
                        compact = true,
                        filled = false,
                        onClick = {
                            PerformanceHudPrefs.update(ctx) {
                                it.copy(dragOffsetXdp = 0f, dragOffsetYdp = 0f)
                            }
                        },
                    )
                }
            }

            OpalText(
                text = if (isZh) "浮层大小" else "HUD Scale",
                fontSize = 12.5.sp,
                color = OpalPalette.TextSecondary,
            )
            OpalSegmentedRow(
                options = if (isZh) listOf("紧凑", "标准", "大号") else listOf("Compact", "Standard", "Large"),
                selectedIndex = hud.scale.id,
                onSelect = { idx ->
                    PerformanceHudPrefs.update(ctx) { it.copy(scale = HudScale.fromId(idx)) }
                },
            )

            OpalText(
                text = if (isZh) "刷新频率" else "Refresh Interval",
                fontSize = 12.5.sp,
                color = OpalPalette.TextSecondary,
            )
            val refreshIdx = when (hud.refreshIntervalMs) {
                500 -> 0
                2000 -> 2
                else -> 1
            }
            OpalSegmentedRow(
                options = listOf("500ms", "1.0s", "2.0s"),
                selectedIndex = refreshIdx,
                onSelect = { idx ->
                    val ms = when (idx) {
                        0 -> 500
                        2 -> 2000
                        else -> 1000
                    }
                    PerformanceHudPrefs.update(ctx) { it.copy(refreshIntervalMs = ms) }
                },
            )

            var opacityDraft by remember { mutableStateOf<Float?>(null) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OpalText(text = if (isZh) "背景不透明度" else "Background Opacity", fontSize = 12.5.sp)
                Spacer(Modifier.weight(1f))
                OpalText(
                    text = "${((opacityDraft ?: hud.opacity) * 100f).roundToInt()}%",
                    fontSize = 12.5.sp,
                    color = OpalPalette.TextSecondary,
                )
            }
            OpalGlassSlider(
                value = hud.opacity,
                valueRange = 0.35f..0.96f,
                onDraft = { opacityDraft = it },
                onCommit = { v ->
                    opacityDraft = null
                    PerformanceHudPrefs.update(ctx) { it.copy(opacity = v) }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            OpalSwitchRow(
                title = if (isZh) "点击穿透" else "Touch Pass-Through",
                subtitle = if (isZh) "开启后不拦截触控，关闭后可拖拽浮层位置"
                else "Clicks pass through to windows; turn off to drag HUD",
                checked = hud.touchPassThrough,
                onCheckedChange = { pass ->
                    PerformanceHudPrefs.update(ctx) { it.copy(touchPassThrough = pass) }
                },
            )

            DexSettingsDivider()
            OpalText(
                text = if (isZh) "监控指标" else "Visible Metrics",
                fontSize = 12.5.sp,
                color = OpalPalette.TextSecondary,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                OpalSwitchRow(
                    title = if (isZh) "设备规格与分辨率" else "Device Specs & Resolution",
                    subtitle = "",
                    checked = hud.showDeviceSpecs,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showDeviceSpecs = v) } },
                )
                OpalSwitchRow(
                    title = if (isZh) "FPS 与帧时间曲线" else "FPS & Frame Time Graph",
                    subtitle = "",
                    checked = hud.showFpsAndGraph,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showFpsAndGraph = v) } },
                )
                OpalSwitchRow(
                    title = if (isZh) "CPU 全核使用率与频率" else "CPU All Cores & Frequencies",
                    subtitle = "",
                    checked = hud.showCpuCores,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showCpuCores = v) } },
                )
                OpalSwitchRow(
                    title = if (isZh) "GPU 负载、频率与显存" else "GPU Usage, Clock & Memory",
                    subtitle = "",
                    checked = hud.showGpu,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showGpu = v) } },
                )
                OpalSwitchRow(
                    title = if (isZh) "内存使用与可用空间" else "RAM Used & Free",
                    subtitle = "",
                    checked = hud.showMemory,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showMemory = v) } },
                )
                OpalSwitchRow(
                    title = if (isZh) "DDR 内存总线频率" else "DDR Speed",
                    subtitle = "",
                    checked = hud.showDdrSpeed,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showDdrSpeed = v) } },
                )
                OpalSwitchRow(
                    title = if (isZh) "CPU / GPU / 电池温度" else "CPU / GPU / Battery Temps",
                    subtitle = "",
                    checked = hud.showTemperatures,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showTemperatures = v) } },
                )
                OpalSwitchRow(
                    title = if (isZh) "电池电量与实时功耗" else "Battery & Power Draw (W / mA)",
                    subtitle = "",
                    checked = hud.showBatteryPower,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showBatteryPower = v) } },
                )
            }
        }
    }
}
