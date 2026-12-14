package io.github.lengsukq.opaldesk.compositor

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.prefs.PerformanceHudConfig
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
    val ramTotalKb: Long = -1L,
    val ramAvailKb: Long = -1L,
    val cpuTempC: Float = Float.NaN,
    val gpuTempC: Float = Float.NaN,
    val batTempC: Float = Float.NaN,
    val ddrTempC: Float = Float.NaN,
    val camTempC: Float = Float.NaN,
)

data class WindowFpsPayload(
    val fps: Float = -1f,
    val frameTimeMs: Float = -1f,
)

data class PerformanceHudSnapshot(
    val deviceTitle: String = "",
    val refreshHz: Int = 60,
    val windowLabel: String = "",
    val fps: Float = 0f,
    val minFps: Float = 0f,
    val maxFps: Float = 0f,
    val frameTimeMs: Float = 0f,
    val fpsHistory: List<Float> = emptyList(),
    val frameTimeHistory: List<Float> = emptyList(),
    val cpuPct: Int = -1,
    val cpuFreqMhz: Int = -1,
    val cores: List<CpuCoreTelemetry> = emptyList(),
    val gpuPct: Int = -1,
    val gpuFreqMhz: Int = -1,
    val ramUsedBytes: Long = -1L,
    val ramFreeBytes: Long = -1L,
    val ramTotalBytes: Long = -1L,
    val cpuTempC: Float = Float.NaN,
    val gpuTempC: Float = Float.NaN,
    val batTempC: Float = Float.NaN,
    val ddrTempC: Float = Float.NaN,
    val camTempC: Float = Float.NaN,
    val batteryPct: Int = -1,
    val isCharging: Boolean = false,
    val powerWatts: Float = Float.NaN,
    val currentMa: Int = 0,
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
                ramTotalKb = j.optLong("ramTotalKb", -1L),
                ramAvailKb = j.optLong("ramAvailKb", -1L),
                cpuTempC = j.optDouble("cpuTempC", -1.0).toFloat().let { if (it < 0f) Float.NaN else it },
                gpuTempC = j.optDouble("gpuTempC", -1.0).toFloat().let { if (it < 0f) Float.NaN else it },
                batTempC = j.optDouble("batTempC", -1.0).toFloat().let { if (it < 0f) Float.NaN else it },
                ddrTempC = j.optDouble("ddrTempC", -1.0).toFloat().let { if (it < 0f) Float.NaN else it },
                camTempC = j.optDouble("camTempC", -1.0).toFloat().let { if (it < 0f) Float.NaN else it },
            )
        }.getOrDefault(DaemonTelemetryPayload())
    }

    fun parseWindowFpsJson(raw: String?): WindowFpsPayload {
        if (raw.isNullOrBlank()) return WindowFpsPayload()
        return runCatching {
            val j = JSONObject(raw)
            WindowFpsPayload(
                fps = j.optDouble("fps", -1.0).toFloat().coerceAtLeast(0f),
                frameTimeMs = j.optDouble("frameMs", -1.0).toFloat().coerceAtLeast(0f),
            )
        }.getOrDefault(WindowFpsPayload())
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

    fun formatTempCompact(tempC: Float): String {
        if (!tempC.isFinite() || tempC <= 0f) return "—"
        return String.format(Locale.US, "%.0f°C", tempC)
    }

    fun formatFreqMhz(mhz: Int): String {
        if (mhz <= 0) return "—"
        return if (mhz >= 1000) {
            String.format(Locale.US, "%.2fGHz", mhz / 1000f)
        } else {
            "${mhz}MHz"
        }
    }

    fun normalizeCurrentMa(rawCurrentNow: Int): Int {
        if (rawCurrentNow == Int.MIN_VALUE || rawCurrentNow == 0) return 0
        val absVal = abs(rawCurrentNow)
        val ma = if (absVal > 20_000) (absVal / 1000f).roundToInt() else absVal
        return if (rawCurrentNow < 0) -ma else ma
    }
}

private data class PowerSnapshot(
    val batteryPct: Int,
    val isCharging: Boolean,
    val powerWatts: Float,
    val currentMa: Int,
    val batTempC: Float,
)

private fun readPowerSnapshot(ctx: Context): PowerSnapshot {
    val intent = runCatching {
        ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }.getOrNull()
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
    val pct = if (level >= 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else -1
    val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL
    val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
    val rawCurrent = runCatching {
        (ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: Int.MIN_VALUE
    }.getOrDefault(Int.MIN_VALUE)
    val watts = if (rawCurrent != Int.MIN_VALUE && voltageMv > 0) {
        DockTelemetryMath.computePowerWatts(rawCurrent, voltageMv)
    } else {
        Float.NaN
    }
    val tempRaw = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
    return PowerSnapshot(
        batteryPct = pct,
        isCharging = charging,
        powerWatts = watts,
        currentMa = PerformanceHudParser.normalizeCurrentMa(rawCurrent),
        batTempC = if (tempRaw != Int.MIN_VALUE) tempRaw / 10f else Float.NaN,
    )
}

@Composable
internal fun rememberPerformanceHudSnapshot(
    config: PerformanceHudConfig,
    windowId: Int,
    taskId: Int,
    pkg: String,
    windowLabel: String,
    isFullscreen: Boolean,
): PerformanceHudSnapshot {
    val ctx = LocalContext.current
    val status by BridgeClient.statusFlow.collectAsState()
    var snapshot by remember(windowId) { mutableStateOf(PerformanceHudSnapshot()) }

    LaunchedEffect(
        windowId, taskId, pkg, isFullscreen, config.enabled, config.refreshIntervalMs,
        status.connected,
    ) {
        if (!config.enabled) return@LaunchedEffect
        val maxHistory = 36
        val fpsHist = ArrayDeque<Float>(maxHistory)
        val ftHist = ArrayDeque<Float>(maxHistory)
        var prevLocalCpuIdle = -1L
        var prevLocalCpuTotal = -1L
        var prevFrameCount = -1L
        var prevFrameTimeMs = 0L

        while (true) {
            val intervalMs = config.refreshIntervalMs.toLong().coerceIn(200L, 3000L)
            val next = withContext(Dispatchers.IO) {
                val daemonRaw = if (status.connected) {
                    BridgeClient.fetchDeviceTelemetryJson()
                } else ""
                val daemon = PerformanceHudParser.parseDaemonJson(daemonRaw)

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

                val power = readPowerSnapshot(ctx)
                val batPct = power.batteryPct
                val charging = power.isCharging
                val powerWatts = power.powerWatts
                val currentMa = power.currentMa
                val batTempC = if (daemon.batTempC.isFinite()) daemon.batTempC else power.batTempC

                // Sample the same presented-frame counter as the window's live surface. This is
                // the host-visible frame rate and does not drop when a latency dump is empty.
                val frames = LiveWindowPreviewRegistry.frameCounter(windowId).get()
                val nowMs = SystemClock.elapsedRealtime()
                val fps = if (prevFrameCount >= 0L && nowMs > prevFrameTimeMs) {
                    ((frames - prevFrameCount).coerceAtLeast(0L) * 1000f) / (nowMs - prevFrameTimeMs)
                } else -1f
                val frameMs = if (fps > 0f) 1000f / fps else -1f
                prevFrameCount = frames
                prevFrameTimeMs = nowMs

                if (fpsHist.size >= maxHistory) fpsHist.removeFirst()
                fpsHist.addLast(fps)
                if (ftHist.size >= maxHistory) ftHist.removeFirst()
                ftHist.addLast(frameMs)

                val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.orEmpty().trim() else ""
                val deviceTitle = if (soc.isNotBlank() && soc != Build.UNKNOWN) soc else Build.MODEL.orEmpty().ifBlank { "Android" }
                val positiveFps = fpsHist.filter { it > 0f }
                val cpuFreqMhz = daemon.cores.filter { it.online }.maxOfOrNull { it.curFreqMhz } ?: -1

                PerformanceHudSnapshot(
                    deviceTitle = deviceTitle,
                    refreshHz = if (status.targetFps > 0) status.targetFps else 60,
                    windowLabel = windowLabel,
                    fps = fps,
                    minFps = positiveFps.minOrNull() ?: 0f,
                    maxFps = positiveFps.maxOrNull() ?: 0f,
                    frameTimeMs = frameMs,
                    fpsHistory = fpsHist.toList(),
                    frameTimeHistory = ftHist.toList(),
                    cpuPct = cpuPct,
                    cpuFreqMhz = cpuFreqMhz,
                    cores = daemon.cores,
                    gpuPct = daemon.gpuPct,
                    gpuFreqMhz = daemon.gpuMhz,
                    ramUsedBytes = ramUsed,
                    ramFreeBytes = ramFree,
                    ramTotalBytes = ramTotal,
                    cpuTempC = daemon.cpuTempC,
                    gpuTempC = daemon.gpuTempC,
                    batTempC = batTempC,
                    ddrTempC = daemon.ddrTempC,
                    camTempC = daemon.camTempC,
                    batteryPct = batPct,
                    isCharging = charging,
                    powerWatts = powerWatts,
                    currentMa = currentMa,
                )
            }
            snapshot = next
            delay(intervalMs)
        }
    }

    // Power draw changes faster than the rest of the telemetry; refresh it at half the interval.
    LaunchedEffect(config.enabled, config.refreshIntervalMs) {
        if (!config.enabled) return@LaunchedEffect
        val interval = (config.refreshIntervalMs.coerceAtLeast(250) / 2).coerceAtLeast(100).toLong()
        while (true) {
            val power = withContext(Dispatchers.IO) { readPowerSnapshot(ctx) }
            snapshot = snapshot.copy(
                batteryPct = power.batteryPct,
                isCharging = power.isCharging,
                powerWatts = power.powerWatts,
                currentMa = power.currentMa,
                batTempC = if (snapshot.batTempC.isFinite()) snapshot.batTempC else power.batTempC,
            )
            delay(interval)
        }
    }

    return snapshot
}
