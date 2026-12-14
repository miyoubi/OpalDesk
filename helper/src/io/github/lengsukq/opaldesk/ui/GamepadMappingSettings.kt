package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import io.github.lengsukq.opaldesk.compositor.AppCatalogRepository
import io.github.lengsukq.opaldesk.gamepad.GamepadMappingRepository

/** Per-app gamepad profiles, stored in OpalDesk settings. */
@Composable
internal fun GamepadMappingSettings() {
    val ctx = LocalContext.current
    val profiles by GamepadMappingRepository.profiles.collectAsState()
    var apps by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        apps = AppCatalogRepository.loadLaunchableApps(ctx).map { it.label to it.pkg }
    }
    val matches = apps.filter { (label, pkg) ->
        query.isBlank() || label.contains(query, true) || pkg.contains(query, true)
    }.take(12)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OpalText("Gamepad mappings", fontSize = 13.sp)
        OpalText("Each app keeps its own buttons and settings.", fontSize = 11.sp,
            color = OpalPalette.TextSecondary)
        OpalTextInput(value = query, onValueChange = { query = it }, placeholder = "Search installed apps")
        if (query.isNotBlank()) {
            LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(matches) { (label, pkg) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        OpalText("$label · $pkg", fontSize = 11.sp)
                        OpalButton("Add", {
                            GamepadMappingRepository.addApp(ctx, pkg, label)
                            query = ""
                        }, compact = true)
                    }
                }
            }
        }
        profiles.values.forEach { profile ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                OpalText("${profile.label} · ${profile.buttons.size} buttons", fontSize = 11.sp)
                OpalButton("Remove", {
                    GamepadMappingRepository.removeApp(ctx, profile.packageName)
                }, compact = true, filled = false)
            }
        }
    }
}
