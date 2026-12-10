package io.github.lengsukq.opaldesk.compositor

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.view.Choreographer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.prefs.FpsTargetMode
import io.github.lengsukq.opaldesk.prefs.PerformanceHudConfig
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.widgets.DockTelemetryMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class CpuCoreTelemetry(
    val index: Int,
    val usagePct: Int,
    val curFreqMhz: Int,
    val maxFreqMhz: Int,
    val online: Boolean,
)

data class DaemonTelemetryPayload(
    val cpuPct: Int = -1,
    val cores: List<CpuCoreTelemetry> = emptyList(),
    val gpuPct: Int = -1,
    val gpuMhz: Int = -1,
    val gpuMemBytes: Long = -1L,
    val ramTotalKb: Long = -1L,
    val ramAvailKb: Long = -1L,
    val cpuTempC: Float = Float.NaN,
    val gpuTempC: Float = Float.NaN,
    val batTempC: Float = Float.NaN,
    val ddrMhz: Int = -1,
    val ddrMaxMhz: Int = -1,
)

data class PerformanceHudSnapshot(
    val deviceTitle: String = "",
    val resolutionLabel: String = "",
    val modeLabel: String = "",
    val refreshHz: Int = 60,
    val fpsTargetLabel: String = "Compositor",
    val fpsHookedWindow: Boolean = false,
    val fps: Float = 0f,
    val minFps: Float = 0f,
    val maxFps: Float = 0f,
    val frameTimeMs: Float = 0f,
    val fpsHistory: List<Float> = emptyList(),
    val frameTimeHistory: List<Float> = emptyList(),
    val cpuPct: Int = -1,
    val cores: List<CpuCoreTelemetry> = emptyList(),
    val gpuPct: Int = -1,
    val gpuFreqMhz: Int = -1,
    val gpuMemBytes: Long = -1L,
    val ramUsedBytes: Long = -1L,
    val ramFreeBytes: Long = -1L,
    val ramTotalBytes: Long = -1L,
    val cpuTempC: Float = Float.NaN,
    val gpuTempC: Float = Float.NaN,
    val batTempC: Float = Float.NaN,
    val batteryPct: Int = -1,
    val isCharging: Boolean = false,
    val powerWatts: Float = Float.NaN,
    val currentMa: Int = 0,
    val ddrMhz: Int = -1,
    val ddrMaxMhz: Int = -1,
)

object PerformanceHudParser {
    fun parseDaemonJson(raw: String?): DaemonTelemetryPayload {
        if (raw.isNullOrBlank()) return DaemonTelemetryPayload()
        return runCatching {
            val j = JSONObject(raw)
            val coresArr = j.optJSONArray("cores")
            val cores = if (coresArr != null) {
                List(coresArr.length()) { idx ->
                    val c = coresArr.getJSONObject(idx)
                    CpuCoreTelemetry(
                        index = c.optInt("i", idx),
                        usagePct = c.optInt("u", -1),
                        curFreqMhz = c.optInt("f", 0),
                        maxFreqMhz = c.optInt("m", 0),
                        online = c.optInt("o", 1) != 0,
                    )
                }
            } else {
                emptyList()
            }
            DaemonTelemetryPayload(
                cpuPct = j.optInt("cpuPct", -1),
                cores = cores,
                gpuPct = j.optInt("gpuPct", -1),
                gpuMhz = j.optInt("gpuMhz", -1),
                gpuMemBytes = j.optLong("gpuMemBytes", -1L),
                ramTotalKb = j.optLong("ramTotalKb", -1L),
                ramAvailKb = j.optLong("ramAvailKb", -1L),
                cpuTempC = j.optDouble("cpuTempC", -1.0).toFloat().let { if (it < 0f) Float.NaN else it },
                gpuTempC = j.optDouble("gpuTempC", -1.0).toFloat().let { if (it < 0f) Float.NaN else it },
                batTempC = j.optDouble("batTempC", -1.0).toFloat().let { if (it < 0f) Float.NaN else it },
                ddrMhz = j.optInt("ddrMhz", -1),
                ddrMaxMhz = j.optInt("ddrMaxMhz", -1),
            )
        }.getOrDefault(DaemonTelemetryPayload())
    }

    fun formatBytesCompact(bytes: Long): String {
        if (bytes < 0L) return "—"
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        if (gb >= 1.0) return String.format(Locale.US, "%.2fGB", gb)
        val mb = bytes / (1024.0 * 1024.0)
        if (mb >= 1.0) return String.format(Locale.US, "%.1fMB", mb)
        val kb = bytes / 1024.0
        return String.format(Locale.US, "%.0fKB", kb)
    }

    fun formatTemp(tempC: Float): String {
        if (!tempC.isFinite() || tempC <= 0f) return "—"
        return String.format(Locale.US, "%.1f°C", tempC)
    }

    fun formatFreqMhz(mhz: Int): String {
        if (mhz <= 0) return "—"
        return if (mhz >= 1000) {
            String.format(Locale.US, "%.2fGHz", mhz / 1000f)
        } else {
            "${mhz}MHz"
        }
    }

    fun formatDdrSpeed(mhz: Int): String {
        if (mhz <= 0) return "—"
        return "${mhz}MHz"
    }

    fun normalizeCurrentMa(rawCurrentNow: Int): Int {
        if (rawCurrentNow == Int.MIN_VALUE || rawCurrentNow == 0) return 0
        val absVal = abs(rawCurrentNow)
        val ma = if (absVal > 20_000) (absVal / 1000f).roundToInt() else absVal
        return if (rawCurrentNow < 0) -ma else ma
    }
}

@Composable
internal fun rememberPerformanceHudSnapshot(
    config: PerformanceHudConfig,
    scene: CompositorScene,
    daemonConnected: Boolean,
    canvasW: Int,
    canvasH: Int,
    densityScale: Float,
    refreshHz: Int,
    isExternalMonitor: Boolean,
): PerformanceHudSnapshot {
    val ctx = LocalContext.current
    var snapshot by remember { mutableStateOf(PerformanceHudSnapshot()) }

    // Track global compositor Choreographer frames while HUD is enabled
    DisposableEffect(config.enabled) {
        if (!config.enabled) return@DisposableEffect onDispose {}
        val choreographer = Choreographer.getInstance()
        var running = true
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!running) return
                WindowFpsTracker.recordCompositorFrame(SystemClock.elapsedRealtimeNanos())
                choreographer.postFrameCallback(this)
            }
        }
        choreographer.postFrameCallback(callback)
        onDispose {
            running = false
            choreographer.removeFrameCallback(callback)
        }
    }

    val socLabel = remember {
        val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.orEmpty().trim() else ""
        if (soc.isNotBlank() && soc != Build.UNKNOWN) soc else Build.MODEL.orEmpty().ifBlank { "Android" }
    }

    LaunchedEffect(config.enabled, config.refreshIntervalMs, config.fpsTargetMode, config.pinnedAppPackage, daemonConnected) {
        if (!config.enabled) return@LaunchedEffect
        val maxHistory = 36
        val fpsHist = ArrayDeque<Float>(maxHistory)
        val ftHist = ArrayDeque<Float>(maxHistory)
        var prevLocalCpuIdle = -1L
        var prevLocalCpuTotal = -1L

        while (true) {
            val intervalMs = config.refreshIntervalMs.toLong().coerceIn(400L, 3000L)
            val next = withContext(Dispatchers.IO) {
                val daemonRaw = if (daemonConnected) BridgeClient.fetchDeviceTelemetryJson() else ""
                val daemon = PerformanceHudParser.parseDaemonJson(daemonRaw)

                // Local fallback for CPU total when daemon offline
                var cpuPct = daemon.cpuPct
                if (cpuPct < 0) {
                    val line = runCatching { File("/proc/stat").useLines { it.firstOrNull() } }.getOrNull()
                    val ticks = DockTelemetryMath.parseCpuTicks(line)
                    if (ticks != null && prevLocalCpuTotal > 0L) {
                        val dTot = ticks.total - prevLocalCpuTotal
                        val dIdle = ticks.idle - prevLocalCpuIdle
                        if (dTot > 0L) {
                            cpuPct = (((dTot - dIdle).coerceAtLeast(0L) * 100.0) / dTot).roundToInt().coerceIn(0, 100)
                        }
                    }
                    if (ticks != null) {
                        prevLocalCpuIdle = ticks.idle
                        prevLocalCpuTotal = ticks.total
                    }
                }

                // Memory (prefer daemon /proc/meminfo, fallback ActivityManager)
                var ramTotal = if (daemon.ramTotalKb > 0L) daemon.ramTotalKb * 1024L else -1L
                var ramFree = if (daemon.ramAvailKb >= 0L) daemon.ramAvailKb * 1024L else -1L
                if (ramTotal <= 0L) {
                    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    if (am != null) {
                        val mi = ActivityManager.MemoryInfo()
                        am.getMemoryInfo(mi)
                        ramTotal = mi.totalMem
                        ramFree = mi.availMem
                    }
                }
                val ramUsed = if (ramTotal > 0L && ramFree >= 0L) (ramTotal - ramFree).coerceAtLeast(0L) else -1L

                // Battery & Power
                val batIntent = runCatching {
                    ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                }.getOrNull()
                val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
                val batPct = if (level >= 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else -1
                val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                val voltageMv = batIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
                val rawCurrent = runCatching {
                    (ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager)
                        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: Int.MIN_VALUE
                }.getOrDefault(Int.MIN_VALUE)
                val powerWatts = if (rawCurrent != Int.MIN_VALUE && voltageMv > 0) {
                    DockTelemetryMath.computePowerWatts(rawCurrent, voltageMv)
                } else {
                    Float.NaN
                }
                val currentMa = PerformanceHudParser.normalizeCurrentMa(rawCurrent)
                val batTempIntent = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
                val batTempC = when {
                    daemon.batTempC.isFinite() -> daemon.batTempC
                    batTempIntent != Int.MIN_VALUE -> batTempIntent / 10f
                    else -> Float.NaN
                }

                // Resolve FPS target (Specific App -> Focused Window -> Compositor)
                val nowNs = SystemClock.elapsedRealtimeNanos()
                val visible = scene.visibleWindows.filter { it.isLive && !it.isMinimized }
                val targetWin = when (config.fpsTargetMode) {
                    FpsTargetMode.COMPOSITOR -> null
                    FpsTargetMode.FOCUSED_WINDOW -> visible.firstOrNull { it.focused } ?: visible.lastOrNull()
                    FpsTargetMode.SPECIFIC_APP -> {
                        val pkg = config.pinnedAppPackage
                        if (pkg.isNotBlank()) visible.firstOrNull { it.pkg == pkg } else null
                    }
                }
                val fpsStats = if (targetWin != null) {
                    WindowFpsTracker.sampleWindow(targetWin.windowId, nowNs)
                } else if (config.fpsTargetMode == FpsTargetMode.SPECIFIC_APP && config.pinnedAppPackage.isNotBlank()) {
                    FpsSampleStats(fps = 0f, hasRecentFrames = false)
                } else {
                    WindowFpsTracker.sampleCompositor(nowNs)
                }

                val targetLabel = when {
                    targetWin != null -> targetWin.title.ifBlank { targetWin.pkg.substringAfterLast('.') }
                    config.fpsTargetMode == FpsTargetMode.SPECIFIC_APP && config.pinnedAppPackage.isNotBlank() ->
                        "${config.pinnedAppLabel.ifBlank { config.pinnedAppPackage.substringAfterLast('.') }} (Idle)"
                    else -> "Compositor"
                }

                if (fpsHist.size >= maxHistory) fpsHist.removeFirst()
                fpsHist.addLast(fpsStats.fps)
                if (ftHist.size >= maxHistory) ftHist.removeFirst()
                ftHist.addLast(fpsStats.frameTimeMs)

                val resLabel = if (targetWin != null) {
                    "${targetWin.contentWidth}x${targetWin.contentHeight}"
                } else {
                    "${canvasW}x${canvasH}"
                }
                val modeStr = if (isExternalMonitor) "External" else "Composited"
                val scaleStr = String.format(Locale.US, "%.1fx %s", densityScale, modeStr)

                PerformanceHudSnapshot(
                    deviceTitle = socLabel,
                    resolutionLabel = resLabel,
                    modeLabel = scaleStr,
                    refreshHz = refreshHz,
                    fpsTargetLabel = targetLabel,
                    fpsHookedWindow = targetWin != null,
                    fps = fpsStats.fps,
                    minFps = fpsStats.minFps,
                    maxFps = fpsStats.maxFps,
                    frameTimeMs = fpsStats.frameTimeMs,
                    fpsHistory = fpsHist.toList(),
                    frameTimeHistory = ftHist.toList(),
                    cpuPct = cpuPct,
                    cores = daemon.cores,
                    gpuPct = daemon.gpuPct,
                    gpuFreqMhz = daemon.gpuMhz,
                    gpuMemBytes = daemon.gpuMemBytes,
                    ramUsedBytes = ramUsed,
                    ramFreeBytes = ramFree,
                    ramTotalBytes = ramTotal,
                    cpuTempC = daemon.cpuTempC,
                    gpuTempC = daemon.gpuTempC,
                    batTempC = batTempC,
                    batteryPct = batPct,
                    isCharging = charging,
                    powerWatts = powerWatts,
                    currentMa = currentMa,
                    ddrMhz = daemon.ddrMhz,
                    ddrMaxMhz = daemon.ddrMaxMhz,
                )
            }
            snapshot = next
            delay(intervalMs)
        }
    }

    return snapshot
}
