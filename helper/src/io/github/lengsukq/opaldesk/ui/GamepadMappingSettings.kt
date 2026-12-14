package io.github.lengsukq.opaldesk.ui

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
import io.github.lengsukq.opaldesk.gamepad.GamepadMappingRepository

/** Per-app gamepad profiles, shown like the Performance HUD's app list. */
@Composable
internal fun GamepadMappingSettings() {
    val ctx = LocalContext.current
    val profiles by GamepadMappingRepository.profiles.collectAsState()
    val scene by BridgeClient.sceneFlow.collectAsState()
    var installed by remember { mutableStateOf(emptyList<InstalledAppEntry>()) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { installed = AppCatalogRepository.loadLaunchableApps(ctx) }

    val added = profiles.keys
    val running = scene.visibleWindows
        .filter { it.pkg.isNotBlank() && it.pkg !in added }
        .distinctBy { it.pkg }
    val filtered = installed
        .filter { query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true) }
        .sortedWith(compareBy({ it.pkg !in added }, { it.label.lowercase() }))

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
