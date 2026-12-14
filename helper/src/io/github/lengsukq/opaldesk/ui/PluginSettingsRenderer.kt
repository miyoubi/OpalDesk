package io.github.lengsukq.opaldesk.ui

import android.view.Display
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.PluginSettingOption
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.readOfficialPluginSettings
import io.github.lengsukq.opaldesk.changeOfficialPluginSetting
import io.github.lengsukq.opaldesk.cast.OpalPeerCastMutex
import io.github.lengsukq.opaldesk.net.Ipv6PairingLink
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Host-owned renderer registry. New official panels register here, not in navigation pages. */
private val panelRenderers: Map<String, @Composable (Boolean, Boolean, Map<String,String>) -> Unit> = mapOf(
    "moonlight.streaming" to { connected, zh, values -> MoonlightSharingSection(connected, zh, values["show_diagnostics"] != "false") },
    "ipv6.public_access" to { connected, zh, _ -> PublicIpv6PluginPanel(connected, zh) },
    "ipv6.ddns" to { _, zh, _ ->
        val remote by BridgeClient.remoteStatusFlow.collectAsState()
        if (remote.isPublicIpv6Enabled && LocalView.current.display?.displayId == Display.DEFAULT_DISPLAY)
            DdnsSettingsCard(LocalContext.current, remote)
        else OpalText(text = if (zh) "Please enable public network remote control on the home screen of your mobile phone first." else "Enable public access on the phone first.",
            fontSize = 12.sp, color = OpalPalette.TextMuted)
    },
)

@Composable
internal fun RegisteredPluginSettings(id: String, version: Long, bundled: Boolean, connected: Boolean, isZh: Boolean) {
    val onPhone = LocalView.current.display?.displayId == Display.DEFAULT_DISPLAY
    val scope = rememberCoroutineScope()
    var saving by remember(id,version,connected) { mutableStateOf(false) }
    var message by remember(id,version,connected) { mutableStateOf("") }
    var options by remember(id, version, bundled, connected) { mutableStateOf<List<PluginSettingOption>?>(null) }
    var loading by remember(id, version, bundled, connected) { mutableStateOf(true) }
    var retry by remember { mutableIntStateOf(0) }
    var advanced by remember(id,version) { mutableStateOf(false) }
    LaunchedEffect(id, version, bundled, connected, retry) {
        loading = true
        options = if (connected && (version > 0 || bundled)) withContext(Dispatchers.IO) {
            BridgeClient.readOfficialPluginSettings(id, version)
        } else null
        loading = false
    }
    if (loading) {
        OpalText(text = if (isZh) "Reading plugin configuration..." else "Loading plugin settings…", fontSize = 12.sp)
        return
    }
    val registered = options
    if (registered == null) {
        OpalText(text = if (isZh) "Plug-in configuration is temporarily unavailable" else "Plugin settings unavailable", fontSize = 12.sp)
        OpalButton(label = if (isZh) "Try again" else "Retry", compact = true, filled = false, onClick = { retry++ })
        return
    }
    if (registered.isEmpty()) OpalText(text = if (isZh) "No additional configuration yet" else "No extra settings", fontSize = 12.sp)
    val values = registered.associate { it.id to it.value }
    fun change(option: PluginSettingOption, value: String) {
        if (!connected || !onPhone || saving || (option.kind != "ACTION" && option.value == value)) return
        saving = true
        message = ""
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { BridgeClient.changeOfficialPluginSetting(id, version, option.id, value) }
                val latest = withContext(Dispatchers.IO) { BridgeClient.readOfficialPluginSettings(id, version) }
                options = latest
                message = if (result.isEmpty() && latest != null) "" else if (isZh) "The configuration could not be confirmed, please read again." else "Setting not confirmed; reload settings."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = if (isZh) "Save failed" else "Save failed" }
            finally { saving = false }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(OpalShapes.control)
            .background(OpalPalette.ChipFill)
            .border(0.75.dp, OpalPalette.BorderHairline, OpalShapes.control)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!onPhone) OpalText(text = if (isZh) "Please complete configuration modifications on the home screen of your mobile phone." else "Change settings on the phone.", fontSize = 11.5.sp, color = OpalPalette.AccentAmber)
        val advancedIds = if (id == "carplay") setOf("accessory_pin", "accessory_peer", "algorithm", "wired_peer", "airplay_port") else emptySet()
        if (registered.any { it.id in advancedIds }) {
            OpalButton(label = if (isZh) (if (advanced) "Collapse advanced settings" else "Advanced Settings (Certificates/USB Network)")
                else (if (advanced) "Hide advanced settings" else "Advanced settings (certificate / USB network)"),
                compact = true, filled = false, onClick = { advanced = !advanced })
        }
        registered.filter { advanced || it.id !in advancedIds }.forEach { option ->
            key(option.id) {
                if (option.kind == "HOST_PANEL") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OpalText(text = option.title(isZh), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        if (option.description(isZh).isNotBlank()) {
                            OpalText(text = option.description(isZh), fontSize = 11.5.sp, color = OpalPalette.TextMuted)
                        }
                    }
                    val renderer = panelRenderers["$id.${option.id}"]
                    if (renderer != null) renderer(connected, isZh, values)
                    else OpalText(text = if (isZh) "This setting is not supported in the current version" else "Unsupported setting", fontSize = 11.5.sp, color = OpalPalette.TextMuted)
                } else GenericPluginOption(option, isZh, connected && onPhone && !saving) { change(option, it) }
            }
        }
        if (saving) OpalText(text = if (isZh) "Saving…" else "Saving…", fontSize = 11.5.sp, color = OpalPalette.AccentBlue)
        if (message.isNotBlank()) OpalText(text = message, fontSize = 12.sp, color = OpalPalette.TextSecondary)
    }
}

@Composable
private fun GenericPluginOption(option: PluginSettingOption, zh: Boolean, enabled: Boolean, onChange: (String) -> Unit) {
    if (option.kind == "SWITCH") {
        OpalSwitchRow(option.title(zh), option.description(zh), option.value == "true",
            { onChange(it.toString()) }, enabled = enabled)
        return
    }
    OpalText(text = option.title(zh), fontSize = if (option.kind == "SECTION") 15.sp else 13.sp)
    if (option.description(zh).isNotBlank()) OpalText(text = option.description(zh), fontSize = 11.sp, color = OpalPalette.TextMuted)
    when (option.kind) {
        "SELECT" -> OpalSegmentedRow(
            options = option.choices.map { if (zh) it.zh else it.en },
            selectedIndex = option.choices.indexOfFirst { it.value == option.value },
            onSelect = { index -> if (enabled) option.choices.getOrNull(index)?.let { onChange(it.value) } },
            disabledIndices = if (enabled) emptySet() else option.choices.indices.toSet(),
        )
        "SLIDER" -> {
            var draft by remember(option.value) { mutableStateOf<Float?>(null) }
            val value = option.value.toFloatOrNull() ?: return
            fun snapped(v: Float) = (option.min + ((v - option.min) / option.step).roundToInt() * option.step).coerceIn(option.min, option.max)
            OpalText(text = snapped(draft ?: value).toString(), fontSize = 12.sp)
            if (enabled) OpalGlassSlider(value, option.min.toFloat()..option.max.toFloat(),
                onCommit = { onChange(snapped(it).toString()) }, modifier = Modifier.fillMaxWidth(), onDraft = { draft = it })
        }
        "INPUT" -> {
            var draft by remember(option.value) { mutableStateOf(option.value) }
            if (enabled) {
                OpalTextInput(value = draft, onValueChange = { draft = it.filterNot(Char::isISOControl).take(option.max) },
                    placeholder = option.title(zh), modifier = Modifier.fillMaxWidth())
                OpalButton(label = if (zh) "application" else "Apply", compact = true, enabled = draft != option.value,
                    onClick = { onChange(draft) })
            } else OpalText(text = option.value, fontSize = 12.sp)
        }
        "ACTION" -> {
            var confirm by remember { mutableStateOf(false) }
            if (!confirm) OpalButton(label = option.title(zh), compact = true, filled = false, enabled = enabled,
                onClick = { confirm = true })
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OpalButton(label = if (zh) "Cancel" else "Cancel", compact = true, filled = false, onClick = { confirm = false })
                OpalButton(label = if (zh) "Confirm recovery" else "Confirm reset", compact = true, enabled = enabled,
                    onClick = { confirm = false; onChange("") })
            }
        }
    }
}

@Composable
private fun PublicIpv6PluginPanel(connected: Boolean, isZh: Boolean) {
    val ctx = LocalContext.current
    val onPhone = LocalView.current.display?.displayId == Display.DEFAULT_DISPLAY
    val remote by BridgeClient.remoteStatusFlow.collectAsState()
    val role by OpalPeerCastMutex.roleFlow.collectAsState()
    var busy by remember { mutableStateOf(false) }
    val allowed = connected && onPhone && remote.publicIpv6PluginAvailable &&
        (remote.isPublicIpv6Enabled || remote.isLanShareActive && !role.isReceiving)
    OpalSwitchRow(
        title = stringResource(R.string.interconnect_public_ipv6_title),
        subtitle = if (remote.isLanShareActive) stringResource(R.string.interconnect_public_ipv6_hint)
            else if (isZh) "Please enable LAN screen sharing first" else "Enable LAN sharing first",
        checked = remote.isPublicIpv6Enabled,
        enabled = allowed && !busy,
        onCheckedChange = { enable ->
            if (!allowed || busy) return@OpalSwitchRow
            busy = true
            BridgeClient.setWifiStreamEnabledAsync(true, remote.wifiPort,
                if (enable) BridgeProtocol.TlsBindScope.PUBLIC_IPV6 else BridgeProtocol.TlsBindScope.ALL) { busy = false }
        },
    )
    if (!onPhone) OpalText(text = if (isZh) "Please configure public network access on the home screen of your mobile phone." else "Configure public access on the phone.",
        fontSize = 11.sp, color = OpalPalette.TextMuted)
    if (remote.isPublicIpv6Enabled && onPhone) {
        if (remote.publicIpv6Address.isNotBlank()) {
            CopyableInfoLine(ctx, stringResource(R.string.interconnect_public_ipv6_title),
                Ipv6PairingLink.formatEndpoint(remote.publicIpv6Address, remote.wifiPort))
            PublicIpv6QrCard(remote)
        } else OpalText(text = stringResource(R.string.interconnect_public_ipv6_unavailable),
            fontSize = 11.sp, color = OpalPalette.TextMuted)
    }
}
