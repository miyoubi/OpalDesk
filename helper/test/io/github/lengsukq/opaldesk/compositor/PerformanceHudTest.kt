package io.github.lengsukq.opaldesk.compositor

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
            rootTelemetry = true,
            enabledApps = setOf("com.example.game", "com.example.other"),
            showDeviceSpecs = false,
            showFpsAndGraph = true,
            showCpuCores = true,
            showGpu = false,
            showTemperatures = true,
            showMemory = true,
            showBatteryPower = false,
        )
        val decoded = PerformanceHudConfig.fromJsonString(original.toJsonString())
        assertEquals(original, decoded)
    }

    @Test
    fun configMigratesLegacyPinnedApp() {
        val legacy = """{"enabled":true,"pinnedPkg":"com.example.game"}"""
        assertEquals(setOf("com.example.game"), PerformanceHudConfig.fromJsonString(legacy).enabledApps)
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
              "ramTotalKb": 12582912,
              "ramAvailKb": 4194304,
              "cpuTempC": 58.4,
              "gpuTempC": 51.2,
              "batTempC": 36.5,
              "ddrTempC": 47.3,
              "camTempC": 42.1
            }
        """.trimIndent()
        val parsed = PerformanceHudParser.parseDaemonJson(json)
        assertEquals(37, parsed.cpuPct)
        assertEquals(2, parsed.cores.size)
        assertTrue(parsed.cores[0].online)
        assertFalse(parsed.cores[1].online)
        assertEquals(62, parsed.gpuPct)
        assertEquals(710, parsed.gpuMhz)
        assertEquals(47.3f, parsed.ddrTempC, 0.01f)
        assertEquals(42.1f, parsed.camTempC, 0.01f)
        assertEquals("58.4°C", PerformanceHudParser.formatTemp(parsed.cpuTempC))
        assertEquals("58°C", PerformanceHudParser.formatTempCompact(parsed.cpuTempC))
        assertEquals("1.80GHz", PerformanceHudParser.formatFreqMhz(1800))
    }

    @Test
    fun hudPlacementClampsToWindow() {
        assertEquals(0f, clampHudDrag(-40f, 100f, positiveAllowed = true))
        assertEquals(-100f, clampHudDrag(-140f, 100f, positiveAllowed = false))
        assertEquals(60f, clampHudDrag(140f, 60f, positiveAllowed = true))
        assertEquals(0.43f, hudFitScale(1.18f, 120f, 100f), 0.02f)
    }

    @Test
    fun legacyConfigDropsStaleCompositorOffsets() {
        val legacy = """{"enabled":true,"pinnedPkg":"com.example.game","dragX":-800,"dragY":-600}"""
        val decoded = PerformanceHudConfig.fromJsonString(legacy)
        assertEquals(0f, decoded.dragOffsetXdp)
        assertEquals(0f, decoded.dragOffsetYdp)
        assertEquals(null, decoded.rootTelemetry)
    }

    @Test
    fun parseWindowFpsJson() {
        val payload = PerformanceHudParser.parseWindowFpsJson(
            """{"fps":58.7,"frameMs":17.04,"source":"gfxinfo"}"""
        )
        assertEquals(58.7f, payload.fps, 0.01f)
        assertEquals(17.04f, payload.frameTimeMs, 0.01f)
    }
}
