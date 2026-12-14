package io.github.lengsukq.opaldesk.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.plugins.VehicleCandidate
import io.github.lengsukq.opaldesk.plugins.VehicleDiscovery
import kotlinx.coroutines.delay

internal fun projectionPermissions() = buildList {
    if (Build.VERSION.SDK_INT >= 31) {
        add("android.permission.BLUETOOTH_SCAN")
        add("android.permission.BLUETOOTH_CONNECT")
    }
    if (Build.VERSION.SDK_INT >= 33) add("android.permission.NEARBY_WIFI_DEVICES")
    else {
        add("android.permission.ACCESS_COARSE_LOCATION")
        add("android.permission.ACCESS_FINE_LOCATION")
    }
    if (Build.VERSION.SDK_INT >= 37) add("android.permission.ACCESS_LOCAL_NETWORK")
}.toTypedArray()

@Composable
internal fun NearbyVehicles(installed: Set<Id>, zh: Boolean, choose: (VehicleCandidate) -> Unit) {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var attempt by remember { mutableIntStateOf(0) }
    var dismissed by remember { mutableStateOf(false) }
    val candidates = remember(installed, attempt, lifecycle) { mutableStateMapOf<String, VehicleCandidate>() }
    var denied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        denied = it.isEmpty() || it.values.any { granted -> !granted }
        if (denied) OpalLogStore.w("Projection", "nearby_permission_denied") else attempt++
    }
    if (installed.isEmpty() || lifecycle != Lifecycle.State.RESUMED) return
    val granted = projectionPermissions().all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    var scanning by remember(attempt, installed, lifecycle) { mutableStateOf(true) }
    if (granted && scanning && !dismissed) {
        DisposableEffect(installed, attempt) {
            val discovery = VehicleDiscovery(context, installed) {
                if (candidates.size < 16) candidates[it.plugin.value + it.address] = it
            }
            discovery.start()
            onDispose {
                discovery.close()
                OpalLogStore.i("Projection", "nearby stop candidates=${candidates.size}")
            }
        }
        LaunchedEffect(installed, attempt) {
            delay(20000)
            scanning = false
        }
    }
    if (denied && !granted) OpalText(if (zh) "Please allow nearby devices and local network permissions in your system settings." else "Allow nearby devices and local network access in Settings.")
    if (granted && scanning && !dismissed) {
        OpalText(if (zh) "Looking for nearby car and machine, please open the car-machine interconnection pairing page..." else "Searching nearby. Open the receiver pairing screen…")
    } else {
        OpalButton(if (zh) "Find nearby vehicles" else "Find nearby receivers", {
            dismissed = false
            if (granted) attempt++ else permission.launch(projectionPermissions())
        }, compact = true)
    }
    if (dismissed || !granted || candidates.isEmpty()) return
    OpalPortalDialog(modalKey = "nearby-vehicles", onDismissRequest = { dismissed = true }) {
        Box(Modifier.fillMaxSize().background(OpalPalette.ScrimColor).padding(20.dp), contentAlignment = Alignment.Center) {
            MacGlassSectionCard(modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OpalText(if (zh) "Discover possible vehicles" else "Possible receivers nearby")
                    OpalText(if (zh) "Please confirm the device while parking. Bluetooth speakers may also appear here, and CarPlay needs to verify the identity of the car."
                        else "Confirm while parked. Car audio may also appear. CarPlay requires receiver identity verification.")
                    candidates.values.forEach { peer ->
                        val title = if (peer.plugin == Id.CARPLAY) "CarPlay" else "ICCOA"
                        val action = if (!peer.needsBond) "" else if (zh) "· Go to matchmaking" else " · Pair"
                        OpalButton("$title · ${peer.label}$action", {
                            if (peer.needsBond) {
                                runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                                    .onFailure { OpalLogStore.w("Projection", "bluetooth_settings_unavailable") }
                            } else {
                                dismissed = true
                                choose(peer)
                            }
                        }, Modifier.fillMaxWidth())
                    }
                    OpalButton(if (zh) "Not connected yet" else "Dismiss", { dismissed = true }, filled = false)
                }
            }
        }
    }
}
