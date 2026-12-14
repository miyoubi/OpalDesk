package io.github.lengsukq.opaldesk.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size as layoutSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.compositor.LiveWindowPreviewRegistry
import io.github.lengsukq.opaldesk.gamepad.GamepadButtonConfig
import io.github.lengsukq.opaldesk.gamepad.AimCurve
import io.github.lengsukq.opaldesk.gamepad.CameraMode
import io.github.lengsukq.opaldesk.gamepad.GamepadButtonMode
import io.github.lengsukq.opaldesk.gamepad.GamepadButtonRole
import io.github.lengsukq.opaldesk.gamepad.GamepadMappingRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt

private val GAMEPAD_KEYS = listOf(
    "BUTTON_A", "BUTTON_B", "BUTTON_X", "BUTTON_Y", "BUTTON_L1", "BUTTON_R1",
    "TRIGGER_L2", "TRIGGER_R2", "BUTTON_START", "BUTTON_SELECT", "HAT_UP", "HAT_DOWN",
    "HAT_LEFT", "HAT_RIGHT", "BUTTON_PADDLE1", "BUTTON_PADDLE2", "BUTTON_PADDLE3", "BUTTON_PADDLE4",
)
private val MODES = listOf("Hold", "Tap", "Rapid fire")
private val ROLE_LABELS = listOf("Normal", "Reload", "Fire", "ADS", "Aim", "Anti-recoil", "Strafe", "Switch profile")

/** Window-local editor for one app's gamepad mapping. Rendered above the compositor canvas. */
@Composable
internal fun GamepadMappingEditor(
    packageName: String,
    windowId: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val profiles by GamepadMappingRepository.profiles.collectAsState()
    val profile = profiles[packageName]
    var selectedId by remember(packageName) { mutableStateOf<String?>(null) }
    val preview by produceState<Bitmap?>(null, windowId) {
        value = withContext(Dispatchers.Main.immediate) {
            LiveWindowPreviewRegistry.captureLivePreview(windowId)
        }
    }
    if (profile == null) {
        OpalGlassCard(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            OpalText("No mapping for $packageName", fontSize = 13.sp)
            OpalButton("Close", onDismiss, compact = true)
        }
        return
    }
    val selected = profile.buttons.firstOrNull { it.id == selectedId }

    Box(modifier.background(Color(0xD9000000)).pointerInput(Unit) { }) {
        Box(
            Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.94f)
                .align(Alignment.Center)
                .background(OpalPalette.GlassSurface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    OpalText("Gamepad mapping · ${profile.label}", fontSize = 15.sp)
                    OpalButton("Close", onDismiss, compact = true, filled = false)
                }
                OpalText("Drag a button to place it over the game control.", fontSize = 11.sp,
                    color = OpalPalette.TextSecondary)

                var boardPx by remember(packageName) { mutableStateOf(IntSize.Zero) }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .background(Color(0xFF101418))
                        .onGloballyPositioned { boardPx = it.size },
                ) {
                    val boardWidth = boardPx.width.coerceAtLeast(1)
                    val boardHeight = boardPx.height.coerceAtLeast(1)
                    preview?.let {
                        Image(it.asImageBitmap(), contentDescription = null,
                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    profile.buttons.forEach { button ->
                        val color = if (button.id == selectedId) OpalPalette.AccentBlue else OpalPalette.AccentEmerald
                        Box(
                            Modifier
                                .offset {
                                    IntOffset(
                                        (button.x * boardWidth).roundToInt() - (button.radius * boardHeight).roundToInt(),
                                        (button.y * boardHeight).roundToInt() - (button.radius * boardHeight).roundToInt(),
                                    )
                                }
                                .layoutSize((button.radius * 200f).dp)
                                .background(color.copy(alpha = 0.55f), CircleShape)
                                .pointerInput(button.id) {
                                    detectDragGestures { change, drag ->
                                        change.consume()
                                        GamepadMappingRepository.update(ctx, packageName) { p ->
                                            p.buttons.firstOrNull { it.id == button.id }?.let { b ->
                                                b.x = (b.x + drag.x / boardWidth).coerceIn(0f, 1f)
                                                b.y = (b.y + drag.y / boardHeight).coerceIn(0f, 1f)
                                            }
                                            p
                                        }
                                    }
                                }
                                .pointerInput(button.id) {
                                    detectTapGestures { selectedId = button.id }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            OpalText(button.label, fontSize = 10.sp, color = Color.White)
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OpalButton("Add button", {
                        val id = UUID.randomUUID().toString()
                        GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.add(GamepadButtonConfig(id, "Button ${p.buttons.size + 1}",
                                GAMEPAD_KEYS[p.buttons.size % GAMEPAD_KEYS.size], 0.5f, 0.5f))
                            p
                        }
                        selectedId = id
                    }, compact = true)
                    if (selected != null) {
                        OpalButton("Delete", {
                            GamepadMappingRepository.update(ctx, packageName) { p ->
                                p.buttons.removeAll { it.id == selected.id }
                                p
                            }
                            selectedId = null
                        }, compact = true, filled = false)
                    }
                }

                if (selected != null) {
                    OpalText("Gamepad button", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                    OpalSegmentedRow(
                        options = GAMEPAD_KEYS,
                        selectedIndex = GAMEPAD_KEYS.indexOf(selected.gamepadKey).coerceAtLeast(0),
                        onSelect = { idx ->
                            GamepadMappingRepository.update(ctx, packageName) { p ->
                                p.buttons.firstOrNull { it.id == selected.id }?.gamepadKey = GAMEPAD_KEYS[idx]
                                p
                            }
                        },
                    )
                    OpalText("Mode", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                    OpalSegmentedRow(
                        options = MODES,
                        selectedIndex = selected.mode.ordinal,
                        onSelect = { idx ->
                            GamepadMappingRepository.update(ctx, packageName) { p ->
                                p.buttons.firstOrNull { it.id == selected.id }?.mode =
                                    GamepadButtonMode.entries[idx]
                                p
                            }
                        },
                    )
                    OpalNumericControl(
                        value = selected.radius,
                        range = 0.02f..0.2f,
                        defaultValue = 0.05f,
                        decimals = 2,
                        onCommit = { value ->
                            GamepadMappingRepository.update(ctx, packageName) { p ->
                                p.buttons.firstOrNull { it.id == selected.id }?.radius = value
                                p
                            }
                        },
                    )
                    OpalText("Role", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                    OpalSegmentedRow(
                        options = ROLE_LABELS,
                        selectedIndex = selected.role.ordinal,
                        onSelect = { idx ->
                            GamepadMappingRepository.update(ctx, packageName) { p ->
                                p.buttons.firstOrNull { it.id == selected.id }?.role = GamepadButtonRole.entries[idx]
                                p
                            }
                        },
                    )
                    OpalTextInput(value = selected.comboKey, onValueChange = { text ->
                        GamepadMappingRepository.update(ctx, packageName) { p ->
                            p.buttons.firstOrNull { it.id == selected.id }?.comboKey = text
                            p
                        }
                    }, placeholder = "Combo (e.g. BUTTON_R1+BUTTON_X)")
                    OpalNumericControl(
                        value = selected.rapidJitter,
                        range = 0f..1f,
                        defaultValue = 0f,
                        decimals = 2,
                        onCommit = { value ->
                            GamepadMappingRepository.update(ctx, packageName) { p ->
                                p.buttons.firstOrNull { it.id == selected.id }?.rapidJitter = value
                                p
                            }
                        },
                    )
                }

                OpalText("Camera", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                OpalSegmentedRow(
                    options = listOf("Swipe", "Joystick"),
                    selectedIndex = profile.camera.mode.ordinal,
                    onSelect = { idx -> GamepadMappingRepository.update(ctx, packageName) {
                        it.camera.mode = CameraMode.entries[idx]; it } },
                )
                OpalSegmentedRow(
                    options = listOf("Linear", "Standard", "Dynamic", "Boost"),
                    selectedIndex = profile.camera.curve.ordinal,
                    onSelect = { idx -> GamepadMappingRepository.update(ctx, packageName) {
                        it.camera.curve = AimCurve.entries[idx]; it } },
                )
                OpalNumericControl(value = profile.camera.sensitivityX, range = .1f..10f, defaultValue = 1f,
                    decimals = 2, onCommit = { v -> GamepadMappingRepository.update(ctx, packageName) { it.camera.sensitivityX = v; it } })
                OpalNumericControl(value = profile.camera.sensitivityY, range = .1f..10f, defaultValue = 1f,
                    decimals = 2, onCommit = { v -> GamepadMappingRepository.update(ctx, packageName) { it.camera.sensitivityY = v; it } })
                OpalSwitchRow(title = "Anti-recoil", subtitle = "", checked = profile.camera.antiRecoil,
                    onCheckedChange = { v -> GamepadMappingRepository.update(ctx, packageName) { it.camera.antiRecoil = v; it } })
                OpalNumericControl(value = profile.camera.antiRecoilSpeed, range = .1f..20f, defaultValue = 1f,
                    decimals = 2, onCommit = { v -> GamepadMappingRepository.update(ctx, packageName) { it.camera.antiRecoilSpeed = v; it } })
                OpalSwitchRow(title = "Controller gyro", subtitle = "Android 12+", checked = profile.camera.gyro,
                    onCheckedChange = { v -> GamepadMappingRepository.update(ctx, packageName) { it.camera.gyro = v; it } })

                OpalText("Movement & assists", fontSize = 11.sp, color = OpalPalette.TextSecondary)
                OpalSwitchRow(title = "RAA keep-alive", subtitle = "", checked = profile.joystick.raaKeepAlive,
                    onCheckedChange = { v -> GamepadMappingRepository.update(ctx, packageName) { it.joystick.raaKeepAlive = v; it } })
                OpalSwitchRow(title = "Jiggle strafe", subtitle = "", checked = profile.joystick.jiggleStrafe,
                    onCheckedChange = { v -> GamepadMappingRepository.update(ctx, packageName) { it.joystick.jiggleStrafe = v; it } })
                OpalNumericControl(value = profile.joystick.jiggleSpeed, range = .1f..10f, defaultValue = 1f,
                    decimals = 2, onCommit = { v -> GamepadMappingRepository.update(ctx, packageName) { it.joystick.jiggleSpeed = v; it } })
                OpalSwitchRow(title = "Haptics", subtitle = "", checked = profile.settings.hapticFeedback,
                    onCheckedChange = { v -> GamepadMappingRepository.update(ctx, packageName) { it.settings.hapticFeedback = v; it } })
            }
        }
    }
}
