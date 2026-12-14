package io.github.lengsukq.opaldesk.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.plugins.ProjectionConnectionService as Connection

@Composable
internal fun ProjectionPanel(id:Id,version:Long,zh:Boolean) {
    val context = LocalContext.current
    val status by Connection.status.collectAsState()
    val airplay = id == Id.CARPLAY
    var wiredRequest by remember { mutableStateOf(false) }
    var denial by remember { mutableStateOf(false) }
    var pin by remember(status.state) { mutableStateOf("") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        denial = it.isEmpty() || it.values.any { value -> !value }
        if (!denial) Connection.start(context,id,version,wiredRequest)
    }
    fun text(cn:String,en:String) = if (zh) cn else en
    if (!status.active) {
        if (denial) OpalText(text("Please allow finding nearby devices and connecting to local networks.","Allow nearby devices and local network access."))
        if (status.id == id && status.state == State.FAILED) {
            val reason = when(status.detail) {
                "bluetooth" -> text("Please turn on Bluetooth and allow nearby device permissions.","Enable Bluetooth and allow nearby devices.")
                "ble_scan", "timeout_SCANNING" -> text("Please open the car-machine interconnection pairing page, confirm that Bluetooth is turned on, and then search again.","Open the receiver pairing page, enable Bluetooth and scan again.")
                "not_carlink" -> text("Carlink service not found, please confirm that the car has entered ICCOA pairing mode.","No Carlink service. Enable ICCOA pairing on the receiver.")
                "ble_connect", "ble_link", "timeout_JOINING" -> text("The connection is interrupted or times out, please check the car-machine pairing mode and system network request.","Link failed or timed out. Check pairing mode and network prompts.")
                "usb_mismatch" -> text("USB accessory detected, but no unique matching ICCOA CarLink accessory. Please switch to the Internet mode on the car.","USB accessory detected. Switch the receiver to ICCOA CarLink mode.")
                "usb_permission", "usb_timeout" -> text("USB access authorization not granted, please replug and allow access.","Reconnect the cable and allow USB access.")
                "usb_open", "usb_accessory", "usb_mux" -> text("USB data channel establishment failed. Please check the data cable and car-computer interconnection port.","USB data channel failed. Check the cable and receiver port.")
                "usb_not_found" -> text("If the car is not recognized, please enable USB interconnection on the car and replug the cable.","Start USB projection on the head unit and reconnect the cable.")
                "p2p_setup" -> text("Unable to join Wi-Fi Direct group, please check Wi-Fi and car hotspot modes.","Could not join the Wi-Fi Direct group.")
                "network_lost" -> text("The car-machine network connection failed or was interrupted.","The receiver network is unavailable.")
                "certificate_required" -> text("Please check the certificate fingerprint in advanced settings, or update the CarPlay plug-in to use first-time trust.","Check the advanced certificate pin or update the CarPlay plugin for first-use trust.")
                "certificate_changed" -> text("The vehicle certificate has changed and the connection has been blocked. Please verify the identity of the device and confirm that the car is indeed reset before forgetting to pair it.","Receiver certificate changed. Connection blocked. Verify the device before forgetting its identity.")
                "certificate_mismatch" -> text("The car certificate does not match the trusted fingerprint in advanced settings and the connection is blocked.","The certificate does not match the configured trusted pin. Connection blocked.")
                "certificate_algorithm" -> text("The vehicle-machine signature algorithm is not currently supported or does not match the advanced settings.","Unsupported or mismatched accessory signature profile.")
                "certificate_peer" -> text("The car Bluetooth MAC format in advanced settings is invalid.","Invalid receiver Bluetooth MAC in advanced settings.")
                "bond_required" -> text("Please pair with the car via system Bluetooth first.","Pair with the receiver in Bluetooth settings first.")
                "iap2" -> text("Vehicle and machine authentication failed. Please check Bluetooth, car-machine pairing mode and trusted identity; when the identity changes, please verify the car-machine before forgetting to pair.","Accessory authentication failed. Check Bluetooth, pairing mode and trusted identity; verify the receiver before forgetting a changed identity.")
                "timeout_PAIRING" -> text("Pairing or first trust confirmation timed out, please reconnect.","Pairing or first-use confirmation timed out. Reconnect to try again.")
                "wired_address" -> text("Please fill in the car IP on the USB network in the settings.","Enter the wired receiver address in settings.")
                "usb_network" -> text("No unique matching USB network and car address found. Please confirm that the system has recognized the USB network, or fill in the car IP in the advanced settings.","No unique matching USB network and receiver address. Check the USB network or enter the receiver IP in advanced settings.")
                "airplay" -> text("AirPlay connection failed, please check port, pairing code, and saved identities.","Check the AirPlay port, pairing code and saved identity.")
                "plugin_api" -> text("The plug-in version does not match, please import the current batch of plug-ins.","Import the matching plugin version.")
                "saved_pair" -> text("The saved identity is not available, please try again after forgetting the pairing in the car and device list.","Forget the receiver and pair again.")
                "authentication" -> text("Pairing failed, please check the car verification code.","Pairing failed. Check the code on the head unit.")
                "peer_closed" -> text("The car and machine have finished casting the screen.","The receiver ended projection.")
                "desktop_closed" -> text("The desktop is disconnected, please check the engine and other casting sessions.","Desktop disconnected. Check the engine and active sessions.")
                else -> text("Connection not completed","Connection ended") + " · " + status.detail
            }
            OpalText(reason,color=OpalPalette.AccentDanger)
        }
        if (airplay) OpalText(text("Please pair the car with the system Bluetooth first. The new version of the plug-in supports automatic reading of certificates and confirmation of first-time trust; manual certificate fingerprinting is in advanced settings.","Pair the receiver in Bluetooth settings. The updated plugin reads its certificate automatically and requests first-use confirmation; manual pins are in advanced settings."))
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OpalButton(label=text("Find car machine","Scan"),compact=true,onClick={
                wiredRequest = false
                permission.launch(projectionPermissions())
            })
            OpalButton(label=if (airplay) text("USB network","USB network") else text("USB connection","USB"),
                compact=true,filled=false,onClick={
                    wiredRequest = true
                    if (airplay && Build.VERSION.SDK_INT >= 37)
                        permission.launch(arrayOf("android.permission.ACCESS_LOCAL_NETWORK"))
                    else Connection.start(context,id,version,true)
                })
        }
        return
    }
    if (status.id != id) return
    val trustToken = status.detail.takeIf { airplay && status.state == State.PAIRING &&
        (it.matches(Regex("trust:[0-9a-f]{64}")) || it.matches(Regex("trust:[0-9a-f]{32}:[0-9a-f]{64}:.{1,48}"))) }
    val message = when(status.state) {
        State.SCANNING -> text("Select a nearby car machine","Select a nearby head unit")
        State.PAIRING -> if (trustToken != null) text("Trust the car for the first time","First-use receiver trust")
            else if (airplay) text("Enter the car-machine pairing code (4 to 16 digits)","Enter the receiver code (4–16 digits)")
            else text("Enter the six-digit verification code displayed on the car","Enter the six-digit code")
        State.JOINING -> text("Connecting","Connecting")
        State.AUTHENTICATING -> text("Verifying pairing","Authenticating")
        State.NEGOTIATING -> text("Negotiating display parameters","Negotiating display")
        State.STREAMING -> text("Casting","Streaming")
        State.PAUSED -> text("Suspended","Paused")
        else -> ""
    }
    OpalText(listOf(message,if (trustToken == null) status.detail else "").filter { it.isNotEmpty() }.joinToString(" · "))
    OpalButton(label=text("Disconnect","Disconnect"),compact=true,filled=false,onClick={ Connection.stop() })
    if (status.state == State.SCANNING) status.devices.forEach { (device,name) ->
        key(device) {
            var known by remember { mutableStateOf(Connection.remembered(device)) }
            var confirm by remember { mutableStateOf(false) }
            OpalButton(label=if (known) "✓ $name" else name,compact=true,filled=false,
                onClick={ Connection.select(device) })
            if (known) OpalButton(label=if (confirm) text("Confirm forgotten pairing","Confirm forget") else text("Forgot to pair","Forget"),
                compact=true,filled=false,onClick={
                    if (!confirm) confirm=true else { Connection.forget(device); known=false }
                })
        }
    }
    if (trustToken != null) {
        var accepted by remember(trustToken) { mutableStateOf(false) }
        OpalText(text("The vehicle has proven that it holds the private key corresponding to the certificate, but has not yet verified the manufacturer's certificate chain. Only continue when the vehicle is parked and confirmed to be your own. If you cannot confirm your identity, please disconnect.","The receiver proved possession of the certificate key, but its manufacturer chain is unverified. Continue only while parked and after confirming it is your own receiver. Disconnect if unsure."))
        val fields = trustToken.split(':',limit=4)
        if (fields.size == 4) OpalText(fields[3])
        OpalText((if (fields.size == 4) fields[2] else fields[1]).chunked(16).joinToString("\n"),color=OpalPalette.TextSecondary)
        OpalButton(label=text("Confirm first trust (experimental)","Confirm first-use trust (experimental)"),compact=true,
            enabled=!accepted,onClick={ accepted=true; Connection.pair(trustToken) })
    } else if (status.state == State.PAIRING) {
        val digits = if (airplay) 4..16 else 6..6
        OpalTextInput(pin,{ pin=it.filter { c -> c in '0'..'9' }.take(digits.last) },"PIN",Modifier.fillMaxWidth(),password=true)
        OpalButton(label=text("pair","Pair"),compact=true,enabled=pin.length in digits,onClick={ Connection.pair(pin); pin="" })
    }
}
