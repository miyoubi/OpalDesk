package io.github.lengsukq.opaldesk.gamepad

import org.junit.Assert.assertEquals
import org.junit.Test

class GamepadMappingRepositoryTest {
    @Test fun profileJsonRoundTrip() {
        val profile = GamepadAppProfile("com.example.game", "Example").apply {
            buttons.add(GamepadButtonConfig("b1", "Fire", "BUTTON_A", 0.25f, 0.75f,
                radius = 0.05f, mode = GamepadButtonMode.RAPID_FIRE, rapidFireRateHz = 20))
        }
        val restored = GamepadAppProfile.fromJson(profile.toJson())!!
        assertEquals("com.example.game", restored.packageName)
        assertEquals(1, restored.buttons.size)
        assertEquals("BUTTON_A", restored.buttons[0].gamepadKey)
        assertEquals(GamepadButtonMode.RAPID_FIRE, restored.buttons[0].mode)
        assertEquals(20, restored.buttons[0].rapidFireRateHz)
    }
}
