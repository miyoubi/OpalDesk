package io.github.lengsukq.opalcast.ui

import org.junit.Assert.*
import org.junit.Test

class CastUiPolicyTest {
    @Test fun settingsAreFilteredByControl() {
        fun matches(query: String) = CastSetting.entries.filter { it.matches(query) }
        assertEquals(listOf(CastSetting.CODEC), matches("  硬解 AV1 "))
        assertEquals(listOf(CastSetting.BITRATE), matches("quality Mbps"))
        assertEquals(listOf(CastSetting.TRUST), matches("安全 信任"))
        assertEquals(listOf(CastSetting.LANGUAGE), matches("English"))
        assertEquals(CastSetting.entries.toList(), matches(""))
        assertTrue(matches("not-a-setting").isEmpty())
    }

    @Test fun onlyVerifiedRoutesMergeAcrossAddresses() {
        val identity = "a".repeat(64)
        assertEquals(castDeviceKey("a", 1, identity), castDeviceKey("b", 2, identity))
        assertNotEquals(castDeviceKey("a", 1, null), castDeviceKey("a", 2, null))
        assertEquals(castDeviceKey("[::1]", 4, null), castDeviceKey("::1", 4, null))
    }

    @Test fun toolbarAdaptsToViewportAndTextSize() {
        assertTrue(compactCastToolbar(360f, 1f))
        assertFalse(compactCastToolbar(960f, 1f))
        assertFalse(compactCastToolbar(960f, 1.5f))
        assertFalse(compactCastToolbar(600f, 1f))
        assertTrue(compactCastToolbar(440f, 1.5f))
    }
}
