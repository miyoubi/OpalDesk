package io.github.lengsukq.opaldesk.ui

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.compositor.AppCatalogRepository
import io.github.lengsukq.opaldesk.compositor.InstalledAppEntry
import io.github.lengsukq.opaldesk.fetchGamepadState
import io.github.lengsukq.opaldesk.gamepad.GamepadMappingRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Per-app gamepad profiles, shown like the Performance HUD's app list. */
@Composable
internal fun GamepadMappingSettings() {
    val ctx = LocalContext.current
    val profiles by GamepadMappingRepository.profiles.collectAsState()
    val scene by BridgeClient.sceneFlow.collectAsState()
    var installed by remember { mutableStateOf(emptyList<InstalledAppEntry>()) }
    var query by remember { mutableStateOf("") }
    var gamepadState by remember { mutableStateOf("{}") }
    var connectedPads by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) { installed = AppCatalogRepository.loadLaunchableApps(ctx) }
    LaunchedEffect(Unit) {
        while (true) {
            gamepadState = withContext(Dispatchers.IO) { BridgeClient.fetchGamepadState() }
            delay(400L)
        }
    }
    LaunchedEffect(Unit) {
        val im = ctx.getSystemService(Context.INPUT_SERVICE) as? InputManager
        connectedPads = im?.inputDeviceIds?.asIterable()?.mapNotNull { id ->
            im.getInputDevice(id)?.takeIf { it.isExternal && it.name?.contains("Wireless Controller", true) == true ||
                (it.isExternal && (it.sources and (InputDevice.SOURCE_GAMEPAD or
                    InputDevice.SOURCE_JOYSTICK or InputDevice.SOURCE_KEYBOARD)) != 0) }
                ?.let { device ->
                    val kinds = mutableListOf<String>()
                    if (device.sources and InputDevice.SOURCE_GAMEPAD != 0) kinds += "gamepad"
                    if (device.sources and InputDevice.SOURCE_JOYSTICK != 0) kinds += "joystick"
                    if (device.sources and InputDevice.SOURCE_KEYBOARD != 0) kinds += "keyboard"
                    "${device.name} [${kinds.joinToString()}]"
                }
        }.orEmpty()
    }

    val added = profiles.keys
    val running = scene.visibleWindows
        .filter { it.pkg.isNotBlank() && it.pkg !in added }
        .distinctBy { it.pkg }
    val filtered = installed
        .filter { query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true) }
        .sortedWith(compareBy({ it.pkg !in added }, { it.label.lowercase() }))

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OpalText("Gamepad test", fontSize = 12.5.sp)
        OpalText("Connected: ${connectedPads.joinToString().ifEmpty { "none" }}", fontSize = 11.sp,
            color = OpalPalette.TextSecondary)
        val state = runCatching { JSONObject(gamepadState) }.getOrNull()
        if (state != null) {
            OpalText("Sticks  L ${state.optDouble("lx", 0.0)} / ${state.optDouble("ly", 0.0)}   " +
                "R ${state.optDouble("rx", 0.0)} / ${state.optDouble("ry", 0.0)}", fontSize = 10.sp,
                color = OpalPalette.TextSecondary)
            OpalText("Held: ${state.optString("held", "-")}  LT ${state.optBoolean("lt")}  RT ${state.optBoolean("rt")}",
                fontSize = 10.sp, color = OpalPalette.TextSecondary)
            OpalText("Reader ${state.optBoolean("reader")}  nodes ${state.optInt("nodes")}  events ${state.optInt("events")}",
                fontSize = 10.sp, color = OpalPalette.TextSecondary)
            val held = state.optString("held", "").split(',').map { it.trim() }.toSet()
            profiles.values.forEach { p ->
                val active = p.buttons.filter { held.contains(it.gamepadButton) || held.contains(it.gamepadKey) }
                OpalText("${p.label}: ${active.size}/${p.buttons.size} active" +
                    if (active.isNotEmpty()) " · ${active.joinToString { it.label }}" else "",
                    fontSize = 10.sp, color = OpalPalette.TextSecondary)
            }
        }
        OpalText("Gamepad mappings (${added.size} selected)", fontSize = 12.5.sp)
        OpalText("Each app has its own buttons and camera settings.", fontSize = 11.sp,
            color = OpalPalette.TextSecondary)
        OpalTextInput(value = query, onValueChange = { query = it },
            placeholder = "Search app name or package", modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OpalButton("Select results", compact = true, filled = false, onClick = {
                filtered.forEach { GamepadMappingRepository.addApp(ctx, it.pkg, it.label) }
            })
            OpalButton("Clear results", compact = true, filled = false, onClick = {
                filtered.forEach { GamepadMappingRepository.removeApp(ctx, it.pkg) }
            })
        }
        if (running.isNotEmpty()) {
            OpalText("Running apps", fontSize = 11.sp, color = OpalPalette.TextSecondary)
            running.forEach { win ->
                OpalSwitchRow(
                    title = win.title.ifBlank { win.pkg.substringAfterLast('.') },
                    subtitle = win.pkg,
                    checked = false,
                    onCheckedChange = { if (it) GamepadMappingRepository.addApp(ctx, win.pkg, win.title) },
                )
            }
        }
        OpalText("All apps", fontSize = 11.sp, color = OpalPalette.TextSecondary)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
            items(filtered, key = { it.appKey }) { app ->
                OpalSwitchRow(
                    title = app.label,
                    subtitle = app.pkg,
                    checked = app.pkg in added,
                    onCheckedChange = { enabled ->
                        if (enabled) GamepadMappingRepository.addApp(ctx, app.pkg, app.label)
                        else GamepadMappingRepository.removeApp(ctx, app.pkg)
                    },
                )
            }
        }
    }
}
