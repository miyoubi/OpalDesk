package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.prefs.MousePointerConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class MousePointerPrefsTest {
    @Test fun cursorSizeIsClamped() {
        assertEquals(12f, MousePointerConfig(cursorSizeDp = 2f).normalized().cursorSizeDp)
        assertEquals(40f, MousePointerConfig(cursorSizeDp = 99f).normalized().cursorSizeDp)
        assertEquals(18f, MousePointerConfig(cursorSizeDp = Float.NaN).normalized().cursorSizeDp)
        assertEquals(24f, MousePointerConfig(cursorSizeDp = 24f).normalized().cursorSizeDp)
    }
}
