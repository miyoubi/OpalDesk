package io.github.lengsukq.opaldesk.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import io.github.lengsukq.opaldesk.prefs.HudCorner
import io.github.lengsukq.opaldesk.prefs.HudScale
import io.github.lengsukq.opaldesk.prefs.HudTitlePrimary
import io.github.lengsukq.opaldesk.prefs.PerformanceHudPrefs
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalGlassSlider
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalSegmentedRow
import io.github.lengsukq.opaldesk.ui.OpalSwitchRow
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.OpalTextInput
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
    val daemonStatus by bridge.statusFlow.collectAsState()
    var installedApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }
    var appQuery by remember { mutableStateOf("") }

    LaunchedEffect(hud.enabled) {
        if (hud.enabled && installedApps.isEmpty()) {
            installedApps = withContext(Dispatchers.IO) {
                AppCatalogRepository.loadLaunchableApps(ctx)
            }
        }
    }

    DexSettingsGroupCard(
        title = if (isZh) "性能监控 HUD（Metal 风格）" else "Performance Monitor HUD (Metal Style)",
    ) {
        OpalSwitchRow(
            title = if (isZh) "启用性能监控浮层" else "Enable Performance HUD",
            subtitle = if (isZh) "在已开启的应用窗口上显示 FPS 曲线、CPU、GPU、温度、RAM 与功耗"
            else "Show FPS, CPU, GPU, temps, RAM and power inside enabled app windows",
            checked = hud.enabled,
            onCheckedChange = { enabled ->
                PerformanceHudPrefs.update(ctx) { it.copy(enabled = enabled) }
            },
        )

        if (hud.enabled) {
            DexSettingsDivider()
            OpalText(
                text = if (isZh) "监控应用（可多选，浮层显示在窗口内）"
                else "Monitored Apps (multi-select, HUD overlays each window)",
                fontSize = 12.5.sp,
                color = OpalPalette.TextSecondary,
            )
            val running = scene.visibleWindows.distinctBy { it.pkg }
                .sortedWith(compareBy({ !hud.enabledApps.contains(it.pkg) }, { it.title.lowercase() }))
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
                        DexSettingsInlineChip(
                            label = win.title.ifBlank { win.pkg.substringAfterLast('.') },
                            selected = hud.enabledApps.contains(win.pkg),
                            onClick = {
                                PerformanceHudPrefs.update(ctx) { cur ->
                                    val apps = if (hud.enabledApps.contains(win.pkg)) {
                                        cur.enabledApps - win.pkg
                                    } else {
                                        cur.enabledApps + win.pkg
                                    }
                                    cur.copy(enabled = true, enabledApps = apps)
                                }
                            },
                        )
                    }
                }
            }
            if (installedApps.isNotEmpty()) {
                val query = appQuery.trim().lowercase()
                val filteredApps = installedApps
                    .filter { query.isEmpty() || it.label.lowercase().contains(query) || it.pkg.lowercase().contains(query) }
                    .sortedWith(compareBy({ !hud.enabledApps.contains(it.pkg) }, { it.label.lowercase() }))
                OpalText(
                    text = if (isZh) "全部应用（已选 ${hud.enabledApps.size}）"
                    else "All apps (${hud.enabledApps.size} selected)",
                    fontSize = 11.5.sp,
                    color = OpalPalette.TextSecondary,
                )
                OpalTextInput(
                    value = appQuery,
                    onValueChange = { appQuery = it },
                    placeholder = if (isZh) "搜索应用名称或包名" else "Search app name or package",
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OpalButton(
                        label = if (isZh) "全选结果" else "Select results",
                        compact = true,
                        filled = false,
                        onClick = {
                            PerformanceHudPrefs.update(ctx) { cur ->
                                val add = filteredApps.map { it.pkg }.toSet()
                                cur.copy(enabled = true, enabledApps = cur.enabledApps + add)
                            }
                        },
                    )
                    OpalButton(
                        label = if (isZh) "取消结果" else "Clear results",
                        compact = true,
                        filled = false,
                        onClick = {
                            val remove = filteredApps.map { it.pkg }.toSet()
                            PerformanceHudPrefs.update(ctx) { cur ->
                                cur.copy(enabledApps = cur.enabledApps - remove)
                            }
                        },
                    )
                }
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                    items(filteredApps, key = { it.appKey }) { app ->
                        OpalSwitchRow(
                            title = app.label,
                            subtitle = app.pkg,
                            checked = hud.enabledApps.contains(app.pkg),
                            onCheckedChange = { checked ->
                                PerformanceHudPrefs.update(ctx) { cur ->
                                    val apps = if (checked) cur.enabledApps + app.pkg else cur.enabledApps - app.pkg
                                    cur.copy(enabled = true, enabledApps = apps)
                                }
                            },
                        )
                    }
                }
                if (filteredApps.isEmpty()) {
                    OpalText(
                        text = if (isZh) "没有匹配的应用" else "No matching apps",
                        fontSize = 11.5.sp,
                        color = OpalPalette.TextSecondary,
                    )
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
                250 -> 0
                500 -> 1
                2000 -> 3
                else -> 2
            }
            OpalSegmentedRow(
                options = listOf("250ms", "500ms", "1.0s", "2.0s"),
                selectedIndex = refreshIdx,
                onSelect = { idx ->
                    val ms = when (idx) {
                        0 -> 250
                        1 -> 500
                        3 -> 2000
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
            OpalSwitchRow(
                title = if (isZh) "Root 读取 GPU 频率" else "Root-Assisted GPU Clock",
                subtitle = if (isZh) "Root 模式下默认开启；部分 ROM 禁止 shell 读取 GPU 节点时通过 su 读取时钟"
                else "On by default under root; bounded su read when ROM hides GPU nodes from shell",
                checked = hud.rootTelemetry ?: daemonStatus.rootEnhanced,
                onCheckedChange = { enabled ->
                    PerformanceHudPrefs.update(ctx) { it.copy(rootTelemetry = enabled) }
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
                    title = if (isZh) "核心按集群显示" else "Cluster CPU Cores",
                    subtitle = if (isZh) "按频率集群合并核心，关闭则逐核显示"
                    else "Group cores by clock cluster; off shows every core",
                    checked = hud.clusterCores,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(clusterCores = v) } },
                )
                OpalSwitchRow(
                    title = if (isZh) "显示应用标题" else "Show App Title",
                    subtitle = "",
                    checked = hud.showAppTitle,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showAppTitle = v) } },
                )
                OpalSwitchRow(
                    title = if (isZh) "显示芯片组标题" else "Show Chipset Title",
                    subtitle = "",
                    checked = hud.showChipsetTitle,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showChipsetTitle = v) } },
                )
                OpalText(
                    text = if (isZh) "主标题" else "Primary Title",
                    fontSize = 12.5.sp,
                    color = OpalPalette.TextSecondary,
                )
                OpalSegmentedRow(
                    options = if (isZh) listOf("应用名", "芯片组") else listOf("App", "Chipset"),
                    selectedIndex = hud.titlePrimary.id,
                    onSelect = { idx ->
                        PerformanceHudPrefs.update(ctx) {
                            it.copy(titlePrimary = HudTitlePrimary.fromId(idx))
                        }
                    },
                )
                OpalSwitchRow(
                    title = if (isZh) "显示 DDR 温度" else "Show DDR Temperature",
                    subtitle = "",
                    checked = hud.showDdrTemp,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showDdrTemp = v) } },
                )
                OpalSwitchRow(
                    title = if (isZh) "显示相机温度" else "Show CAM Temperature",
                    subtitle = if (isZh) "部分设备不提供相机温度传感器" else "Some devices do not expose a camera sensor",
                    checked = hud.showCamTemp,
                    onCheckedChange = { v -> PerformanceHudPrefs.update(ctx) { it.copy(showCamTemp = v) } },
                )
                OpalSwitchRow(
                    title = if (isZh) "GPU 负载与频率" else "GPU Usage & Clock",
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
