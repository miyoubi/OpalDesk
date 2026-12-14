package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.setGamepadSuspendedAsync
import io.github.lengsukq.opaldesk.gamepad.AimCurve
import io.github.lengsukq.opaldesk.gamepad.CameraMode
import io.github.lengsukq.opaldesk.gamepad.GamepadButtonConfig
import io.github.lengsukq.opaldesk.gamepad.GamepadButtonMode
import io.github.lengsukq.opaldesk.gamepad.GamepadButtonRole
import io.github.lengsukq.opaldesk.gamepad.GamepadButtonType
import io.github.lengsukq.opaldesk.gamepad.GamepadMappingRepository
import java.util.UUID

private val GAMEPAD_KEYS = listOf(
    "BUTTON_A", "BUTTON_B", "BUTTON_X", "BUTTON_Y", "BUTTON_L1", "BUTTON_R1",
    "TRIGGER_L2", "TRIGGER_R2", "BUTTON_START", "BUTTON_SELECT", "HAT_UP", "HAT_DOWN",
    "HAT_LEFT", "HAT_RIGHT", "BUTTON_PADDLE1", "BUTTON_PADDLE2", "BUTTON_PADDLE3", "BUTTON_PADDLE4",
)
private val MODES = listOf("Hold", "Tap", "Rapid fire")
private val ROLE_LABELS = listOf("Normal", "Reload", "Fire", "ADS", "Aim", "Anti-recoil", "Strafe", "Switch profile")
private val GRID_STEPS = 10

/** Transparent window overlay: the live app remains visible behind the grid and button markers. */
@Composable
internal fun GamepadMappingEditor(
    packageName: String,
    windowId: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val profiles by GamepadMappingRepository.profiles.collectAsState()
    val profile = profiles[packageName]
    var selectedId by remember(packageName) { mutableStateOf<String?>(null) }
    var comboModifier by remember(packageName) { mutableStateOf(GAMEPAD_KEYS[4]) }
    var comboTrigger by remember(packageName) { mutableStateOf(GAMEPAD_KEYS[0]) }
    var area by remember(packageName) { mutableStateOf(IntSize.Zero) }

    if (profile == null) return
    DisposableEffect(windowId) {
        BridgeClient.setGamepadSuspendedAsync(true)
        onDispose { BridgeClient.setGamepadSuspendedAsync(false) }
    }
    val selected = profile.buttons.firstOrNull { it.id == selectedId }
    fun edit(block: (io.github.lengsukq.opaldesk.gamepad.GamepadAppProfile) -> Unit) {
        GamepadMappingRepository.update(ctx, packageName) { block(it); it }
    }

    Box(modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { area = it.size }
                .pointerInput(packageName, "tap") {
                    detectTapGestures { pos ->
                        val w = area.width.coerceAtLeast(1)
                        val h = area.height.coerceAtLeast(1)
                        val hit = profile.buttons.firstOrNull { b ->
                            val dx = (b.x * w - pos.x) / (b.radius * h).coerceAtLeast(12f)
                            val dy = (b.y * h - pos.y) / (b.radius * h).coerceAtLeast(12f)
                            dx * dx + dy * dy <= 1f
                        }
                        selectedId = hit?.id
                    }
                }
                .pointerInput(packageName, "drag") {
                    detectDragGestures { change, drag ->
                        val w = area.width.coerceAtLeast(1)
                        val h = area.height.coerceAtLeast(1)
                        val pos = change.position
                        val target = profile.buttons.firstOrNull { b ->
                            val dx = (b.x * w - pos.x) / (b.radius * h).coerceAtLeast(12f)
                            val dy = (b.y * h - pos.y) / (b.radius * h).coerceAtLeast(12f)
                            dx * dx + dy * dy <= 1.4f
                        }
                        if (target != null) {
                            change.consume()
                            selectedId = target.id
                            GamepadMappingRepository.update(ctx, packageName) { p ->
                                p.buttons.firstOrNull { it.id == target.id }?.let { b ->
                                    b.x = (b.x + drag.x / w).coerceIn(0f, 1f)
                                    b.y = (b.y + drag.y / h).coerceIn(0f, 1f)
                                }
                                p
                            }
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            for (i in 1 until GRID_STEPS) {
                val x = w * i / GRID_STEPS
                val y = h * i / GRID_STEPS
                drawLine(Color.White.copy(alpha = 0.18f), Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                drawLine(Color.White.copy(alpha = 0.18f), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            profile.buttons.forEach { b ->
                val center = Offset(b.x * w, b.y * h)
                val r = (b.radius * h).coerceAtLeast(12f)
                val active = b.id == selectedId
                val accent = if (active) Color(0xFF3B82F6) else Color(0xFF34D399)
                drawCircle(color = accent.copy(alpha = 0.35f), radius = r, center = center)
                drawCircle(color = accent, radius = r, center = center, style = Stroke(width = 2f))
            }
        }

        OpalGlassCard(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight(0.92f)
                .widthIn(min = 190.dp, max = 280.dp)
                .pointerInput(Unit) { },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    OpalText("Gamepad mapping", fontSize = 14.sp)
                    OpalButton("Close", onDismiss, compact = true, filled = false)
                }
                OpalText(profile.label, fontSize = 11.sp, color = OpalPalette.TextSecondary)
                OpalText("Buttons: ${profile.buttons.size}", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                OpalButton("Add button", {
                    val id = UUID.randomUUID().toString()
                    GamepadMappingRepository.update(ctx, packageName) { p ->
                        p.buttons.add(GamepadButtonConfig(
                            id, "Button ${p.buttons.size + 1}",
                            GAMEPAD_KEYS[p.buttons.size % GAMEPAD_KEYS.size], 0.5f, 0.5f))
                        p
                    }
                    selectedId = id
                }, compact = true)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OpalButton("Add movement stick", {
                        val id = "move_${UUID.randomUUID()}"
                        GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.add(GamepadButtonConfig(id, "Movement stick", "LEFT_STICK",
                                0.22f, 0.72f, radius = 0.10f, type = GamepadButtonType.MOVEMENT_JOYSTICK))
                            p
                        }
                        selectedId = id
                    }, compact = true, filled = false)
                    OpalButton("Add camera stick", {
                        val id = "cam_${UUID.randomUUID()}"
                        GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.add(GamepadButtonConfig(id, "Camera stick", "RIGHT_STICK",
                                0.74f, 0.70f, radius = 0.12f, type = GamepadButtonType.CAMERA_JOYSTICK))
                            p
                        }
                        selectedId = id
                    }, compact = true, filled = false)
                }
                if (selected != null) {
                    OpalButton("Delete selected", {
                        GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.removeAll { it.id == selected.id }
                            p
                        }
                        selectedId = null
                    }, compact = true, filled = false)
                    OpalText("Type", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                    OpalSegmentedRow(options = listOf("Button", "Movement", "Camera"),
                        selectedIndex = selected.type.ordinal,
                        onSelect = { idx -> GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.firstOrNull { it.id == selected.id }?.type = GamepadButtonType.entries[idx]; p } })
                    OpalText("Button", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                    OpalSegmentedRow(
                        options = GAMEPAD_KEYS,
                        selectedIndex = GAMEPAD_KEYS.indexOf(selected.gamepadKey).coerceAtLeast(0),
                        onSelect = { idx -> GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.firstOrNull { it.id == selected.id }?.gamepadButton = GAMEPAD_KEYS[idx]; p } },
                    )
                    OpalText("Mode", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                    OpalSegmentedRow(options = MODES, selectedIndex = selected.mode.ordinal,
                        onSelect = { idx -> GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.firstOrNull { it.id == selected.id }?.mode = GamepadButtonMode.entries[idx]; p } })
                    OpalText("Role (fire, ADS, aim, engine actions)", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                    OpalSegmentedRow(options = ROLE_LABELS, selectedIndex = selected.role.ordinal,
                        onSelect = { idx -> GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.firstOrNull { it.id == selected.id }?.role = GamepadButtonRole.entries[idx]; p } })
                    OpalTextInput(value = selected.gamepadButton, onValueChange = { text ->
                        GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.firstOrNull { it.id == selected.id }?.gamepadButton = text.trim().uppercase(); p }
                    }, placeholder = "Gamepad key or MOD+TRIGGER combo")
                    OpalText("Combo learning", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                    OpalSegmentedRow(options = GAMEPAD_KEYS.take(10),
                        selectedIndex = GAMEPAD_KEYS.indexOf(comboModifier).coerceAtLeast(0),
                        onSelect = { comboModifier = GAMEPAD_KEYS[it] })
                    OpalSegmentedRow(options = GAMEPAD_KEYS.take(10),
                        selectedIndex = GAMEPAD_KEYS.indexOf(comboTrigger).coerceAtLeast(0),
                        onSelect = { comboTrigger = GAMEPAD_KEYS[it] })
                    OpalButton("Set combo", {
                        val key = "$comboModifier+$comboTrigger"
                        edit { p -> p.buttons.firstOrNull { it.id == selected.id }?.gamepadButton = key }
                    }, compact = true, filled = false)
                    OpalNumericControl(value = selected.radius, range = 0.02f..0.2f, defaultValue = 0.05f,
                        decimals = 2, onCommit = { v -> GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.firstOrNull { it.id == selected.id }?.radius = v; p } })
                    OpalNumericControl(value = selected.rapidFireJitter, range = 0f..1f, defaultValue = 0f,
                        decimals = 2, onCommit = { v -> GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.firstOrNull { it.id == selected.id }?.rapidFireJitter = v; p } })
                }
                OpalText("Camera", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                OpalSegmentedRow(options = listOf("Swipe", "Joystick"), selectedIndex = profile.camera.mode.ordinal,
                    onSelect = { idx -> edit { it.camera.mode = CameraMode.entries[idx] } })
                OpalSegmentedRow(options = listOf("Linear", "Standard", "Dynamic", "Boost"),
                    selectedIndex = profile.camera.responseCurve.ordinal,
                    onSelect = { idx -> edit { it.camera.responseCurve = AimCurve.entries[idx] } })
                OpalNumericControl(value = profile.camera.sensitivityX, range = .1f..10f, defaultValue = 1f,
                    decimals = 2, onCommit = { v -> edit { it.camera.sensitivityX = v } })
                OpalNumericControl(value = profile.camera.sensitivityY, range = .1f..10f, defaultValue = .9f,
                    decimals = 2, onCommit = { v -> edit { it.camera.sensitivityY = v } })
                OpalNumericControl(value = profile.camera.deadzone, range = 0f..0.9f, defaultValue = .08f,
                    decimals = 2, onCommit = { v -> edit { it.camera.deadzone = v } })
                OpalNumericControl(value = profile.camera.smoothing, range = 0f..0.8f, defaultValue = .2f,
                    decimals = 2, onCommit = { v -> edit { it.camera.smoothing = v } })
                OpalNumericControl(value = profile.camera.acceleration, range = .1f..5f, defaultValue = 1.25f,
                    decimals = 2, onCommit = { v -> edit { it.camera.acceleration = v } })
                OpalNumericControl(value = profile.camera.flickBoost, range = 1f..5f, defaultValue = 2.5f,
                    decimals = 2, onCommit = { v -> edit { it.camera.flickBoost = v } })
                OpalNumericControl(value = profile.camera.adsSensitivityMultiplier, range = .05f..3f, defaultValue = .75f,
                    decimals = 2, onCommit = { v -> edit { it.camera.adsSensitivityMultiplier = v } })
                OpalSwitchRow(title = "ADS sensitivity", subtitle = "", checked = profile.camera.adsSensitivityEnabled,
                    onCheckedChange = { v -> edit { it.camera.adsSensitivityEnabled = v } })
                OpalSwitchRow(title = "Invert X / Y", subtitle = "", checked = profile.camera.invertX,
                    onCheckedChange = { v -> edit { it.camera.invertX = v; it.camera.invertY = v } })
                OpalSwitchRow(title = "Anti-recoil", subtitle = "", checked = profile.camera.antiRecoilEnabled,
                    onCheckedChange = { v -> edit { it.camera.antiRecoilEnabled = v } })
                OpalNumericControl(value = profile.camera.antiRecoilSpeed, range = 0f..20f, defaultValue = 1f,
                    decimals = 2, onCommit = { v -> edit { it.camera.antiRecoilSpeed = v } })
                OpalSwitchRow(title = "Anti-recoil ADS only", subtitle = "", checked = profile.camera.antiRecoilAdsOnly,
                    onCheckedChange = { v -> edit { it.camera.antiRecoilAdsOnly = v } })
                OpalSwitchRow(title = "Controller gyro", subtitle = "", checked = profile.camera.gyroEnabled,
                    onCheckedChange = { v -> edit { it.camera.gyroEnabled = v } })
                OpalNumericControl(value = profile.camera.gyroSensitivity, range = .1f..10f, defaultValue = 1f,
                    decimals = 2, onCommit = { v -> edit { it.camera.gyroSensitivity = v } })
                OpalNumericControl(value = profile.camera.joystickRadius, range = .02f..1f, defaultValue = .12f,
                    decimals = 2, onCommit = { v -> edit { it.camera.joystickRadius = v } })
                OpalText("Camera zone", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                OpalNumericControl(value = profile.camera.rectX1, range = 0f..1f, defaultValue = .50f,
                    decimals = 2, onCommit = { v -> edit { it.camera.rectX1 = v } })
                OpalNumericControl(value = profile.camera.rectY1, range = 0f..1f, defaultValue = .15f,
                    decimals = 2, onCommit = { v -> edit { it.camera.rectY1 = v } })
                OpalNumericControl(value = profile.camera.rectX2, range = 0f..1f, defaultValue = .98f,
                    decimals = 2, onCommit = { v -> edit { it.camera.rectX2 = v } })
                OpalNumericControl(value = profile.camera.rectY2, range = 0f..1f, defaultValue = .90f,
                    decimals = 2, onCommit = { v -> edit { it.camera.rectY2 = v } })
                OpalText("Movement", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                OpalNumericControl(value = profile.joystick.centerX, range = 0f..1f, defaultValue = .18f,
                    decimals = 2, onCommit = { v -> edit { it.joystick.centerX = v } })
                OpalNumericControl(value = profile.joystick.centerY, range = 0f..1f, defaultValue = .72f,
                    decimals = 2, onCommit = { v -> edit { it.joystick.centerY = v } })
                OpalNumericControl(value = profile.joystick.radius, range = .02f..1f, defaultValue = .12f,
                    decimals = 2, onCommit = { v -> edit { it.joystick.radius = v } })
                OpalNumericControl(value = profile.joystick.sprintThreshold, range = .1f..1f, defaultValue = .85f,
                    decimals = 2, onCommit = { v -> edit { it.joystick.sprintThreshold = v } })
                OpalSwitchRow(title = "RAA keep-alive", subtitle = "", checked = profile.joystick.raaKeepAlive,
                    onCheckedChange = { v -> edit { it.joystick.raaKeepAlive = v } })
                OpalSwitchRow(title = "Jiggle strafe", subtitle = "", checked = profile.joystick.jiggleStrafe,
                    onCheckedChange = { v -> edit { it.joystick.jiggleStrafe = v } })
                OpalSwitchRow(title = "Random jiggle", subtitle = "", checked = profile.joystick.jiggleRandomPattern,
                    onCheckedChange = { v -> edit { it.joystick.jiggleRandomPattern = v } })
                OpalSwitchRow(title = "Humanize jiggle", subtitle = "", checked = profile.joystick.jiggleHumanize,
                    onCheckedChange = { v -> edit { it.joystick.jiggleHumanize = v } })
                OpalNumericControl(value = profile.joystick.jiggleRandomness, range = 0f..1f, defaultValue = .35f,
                    decimals = 2, onCommit = { v -> edit { it.joystick.jiggleRandomness = v } })
                OpalNumericControl(value = profile.joystick.jiggleSpeed, range = .1f..10f, defaultValue = 1f,
                    decimals = 2, onCommit = { v -> edit { it.joystick.jiggleSpeed = v } })
                OpalText("Engine", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                OpalNumericControl(value = profile.settings.pollingRateHz.toFloat(), range = 30f..240f,
                    defaultValue = 120f, decimals = 0,
                    onCommit = { v -> edit { it.settings.pollingRateHz = v.toInt() } })
                OpalSwitchRow(title = "Controller vibration", subtitle = "", checked = profile.settings.hapticController,
                    onCheckedChange = { v -> edit { it.settings.hapticController = v } })
                OpalSwitchRow(title = "Reload haptics", subtitle = "", checked = profile.settings.hapticReload,
                    onCheckedChange = { v -> edit { it.settings.hapticReload = v } })
                OpalSwitchRow(title = "Exclusive controller", subtitle = "", checked = profile.settings.exclusiveController,
                    onCheckedChange = { v -> edit { it.settings.exclusiveController = v } })
                OpalButton("Done", onDismiss, compact = true)
            }
        }
    }
}
