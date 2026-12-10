package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.FpsTargetMode
import io.github.lengsukq.opaldesk.prefs.HudCorner
import io.github.lengsukq.opaldesk.prefs.HudScale
import io.github.lengsukq.opaldesk.prefs.PerformanceHudConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceHudTest {

    @Test
    fun configJsonRoundTripPreservesAllFields() {
        val original = PerformanceHudConfig(
            enabled = true,
            corner = HudCorner.BOTTOM_LEFT,
            dragOffsetXdp = 42.5f,
            dragOffsetYdp = -18.0f,
            opacity = 0.72f,
            scale = HudScale.LARGE,
            refreshIntervalMs = 500,
            touchPassThrough = true,
            fpsTargetMode = FpsTargetMode.SPECIFIC_APP,
            pinnedAppPackage = "com.example.game",
            pinnedAppLabel = "Example Game",
            showDeviceSpecs = false,
            showFpsAndGraph = true,
            showCpuCores = true,
            showGpu = false,
            showTemperatures = true,
            showMemory = true,
            showBatteryPower = false,
            showDdrSpeed = true,
        )
        val decoded = PerformanceHudConfig.fromJsonString(original.toJsonString())
        assertEquals(original, decoded)
    }

    @Test
    fun parseDaemonTelemetryJsonAndFormatting() {
        val json = """
            {
              "cpuPct": 37,
              "cores": [
                {"i":0,"u":20,"f":1800,"m":2400,"o":1},
                {"i":1,"u":0,"f":0,"m":2400,"o":0}
              ],
              "gpuPct": 62,
              "gpuMhz": 710,
              "gpuMemBytes": 268435456,
              "ramTotalKb": 12582912,
              "ramAvailKb": 4194304,
              "cpuTempC": 58.4,
              "gpuTempC": 51.2,
              "batTempC": 36.5,
              "ddrMhz": 2750,
              "ddrMaxMhz": 3200
            }
        """.trimIndent()
        val parsed = PerformanceHudParser.parseDaemonJson(json)
        assertEquals(37, parsed.cpuPct)
        assertEquals(2, parsed.cores.size)
        assertTrue(parsed.cores[0].online)
        assertFalse(parsed.cores[1].online)
        assertEquals(62, parsed.gpuPct)
        assertEquals(710, parsed.gpuMhz)
        assertEquals(268435456L, parsed.gpuMemBytes)
        assertEquals(2750, parsed.ddrMhz)
        assertEquals("58.4°C", PerformanceHudParser.formatTemp(parsed.cpuTempC))
        assertEquals("1.80GHz", PerformanceHudParser.formatFreqMhz(1800))
        assertEquals("256.0MB", PerformanceHudParser.formatBytesCompact(parsed.gpuMemBytes))
    }

    @Test
    fun windowFpsTrackerMeasuresHookedWindowFrames() {
        WindowFpsTracker.unregisterWindow(99)
        val baseNs = 10_000_000_000L
        // 60 frames over 1 second (16.666ms apart)
        for (i in 0 until 60) {
            WindowFpsTracker.recordWindowFrame(99, baseNs + i * 16_666_667L)
        }
        val stats = WindowFpsTracker.sampleWindow(99, baseNs + 59 * 16_666_667L)
        assertTrue(stats.hasRecentFrames)
        assertEquals(60f, stats.fps, 1.5f)
        assertEquals(16.67f, stats.frameTimeMs, 0.5f)
        WindowFpsTracker.unregisterWindow(99)
    }
}
