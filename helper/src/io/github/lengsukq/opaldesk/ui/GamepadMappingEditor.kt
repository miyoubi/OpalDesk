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
    var area by remember(packageName) { mutableStateOf(IntSize.Zero) }

    if (profile == null) return
    DisposableEffect(windowId) {
        BridgeClient.setGamepadSuspendedAsync(true)
        onDispose { BridgeClient.setGamepadSuspendedAsync(false) }
    }
    val selected = profile.buttons.firstOrNull { it.id == selectedId }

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
                    OpalNumericControl(value = selected.radius, range = 0.02f..0.2f, defaultValue = 0.05f,
                        decimals = 2, onCommit = { v -> GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.firstOrNull { it.id == selected.id }?.radius = v; p } })
                    OpalNumericControl(value = selected.rapidFireJitter, range = 0f..1f, defaultValue = 0f,
                        decimals = 2, onCommit = { v -> GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.firstOrNull { it.id == selected.id }?.rapidFireJitter = v; p } })
                }
                OpalText("Camera", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                OpalSegmentedRow(options = listOf("Swipe", "Joystick"), selectedIndex = profile.camera.mode.ordinal,
                    onSelect = { idx -> GamepadMappingRepository.update(ctx, packageName) { it.camera.mode = CameraMode.entries[idx]; it } })
                OpalSegmentedRow(options = listOf("Linear", "Standard", "Dynamic", "Boost"),
                    selectedIndex = profile.camera.curve.ordinal,
                    onSelect = { idx -> GamepadMappingRepository.update(ctx, packageName) { it.camera.responseCurve = AimCurve.entries[idx]; it } })
                OpalSwitchRow(title = "Anti-recoil", subtitle = "", checked = profile.camera.antiRecoil,
                    onCheckedChange = { v -> GamepadMappingRepository.update(ctx, packageName) { it.camera.antiRecoilEnabled = v; it } })
                OpalSwitchRow(title = "Controller gyro", subtitle = "", checked = profile.camera.gyro,
                    onCheckedChange = { v -> GamepadMappingRepository.update(ctx, packageName) { it.camera.gyroEnabled = v; it } })
                OpalSwitchRow(title = "RAA", subtitle = "", checked = profile.joystick.raaKeepAlive,
                    onCheckedChange = { v -> GamepadMappingRepository.update(ctx, packageName) { it.joystick.raaKeepAlive = v; it } })
                OpalSwitchRow(title = "Jiggle strafe", subtitle = "", checked = profile.joystick.jiggleStrafe,
                    onCheckedChange = { v -> GamepadMappingRepository.update(ctx, packageName) { it.joystick.jiggleStrafe = v; it } })
                OpalSwitchRow(title = "Haptics", subtitle = "", checked = profile.settings.hapticFeedback,
                    onCheckedChange = { v -> GamepadMappingRepository.update(ctx, packageName) { it.settings.hapticFeedback = v; it } })
                OpalButton("Done", onDismiss, compact = true)
            }
        }
    }
}
