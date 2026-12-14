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
        if (denial) OpalText(text("请允许查找附近设备与连接本地网络。","Allow nearby devices and local network access."))
        if (status.id == id && status.state == State.FAILED) {
            val reason = when(status.detail) {
                "bluetooth" -> text("请开启蓝牙并允许附近设备权限。","Enable Bluetooth and allow nearby devices.")
                "ble_scan", "timeout_SCANNING" -> text("请打开车机互联配对页，确认蓝牙已开启后重新查找。","Open the receiver pairing page, enable Bluetooth and scan again.")
                "not_carlink" -> text("未找到 Carlink 服务，请确认车机已进入 ICCOA 配对模式。","No Carlink service. Enable ICCOA pairing on the receiver.")
                "ble_connect", "ble_link", "timeout_JOINING" -> text("连接中断或超时，请检查车机配对模式和系统网络请求。","Link failed or timed out. Check pairing mode and network prompts.")
                "usb_mismatch" -> text("检测到 USB 配件，但没有唯一匹配的 ICCOA CarLink 配件。请在车机切换互联模式。","USB accessory detected. Switch the receiver to ICCOA CarLink mode.")
                "usb_permission", "usb_timeout" -> text("未获得 USB 访问授权，请重新插线并允许访问。","Reconnect the cable and allow USB access.")
                "usb_open", "usb_accessory", "usb_mux" -> text("USB 数据通道建立失败。请检查数据线和车机互联端口。","USB data channel failed. Check the cable and receiver port.")
                "usb_not_found" -> text("未识别到车机，请在车机开启 USB 互联并重新插线。","Start USB projection on the head unit and reconnect the cable.")
                "p2p_setup" -> text("无法加入 Wi-Fi Direct 群组，请检查 Wi-Fi 和车机热点模式。","Could not join the Wi-Fi Direct group.")
                "network_lost" -> text("车机网络连接失败或已中断。","The receiver network is unavailable.")
                "certificate_required" -> text("请检查高级设置中的证书指纹，或更新 CarPlay 插件后使用首次信任。","Check the advanced certificate pin or update the CarPlay plugin for first-use trust.")
                "certificate_changed" -> text("车机证书已变化，连接已阻止。请核实设备身份，确认车机确实重置后再忘记配对。","Receiver certificate changed. Connection blocked. Verify the device before forgetting its identity.")
                "certificate_mismatch" -> text("车机证书与高级设置中的可信指纹不匹配，连接已阻止。","The certificate does not match the configured trusted pin. Connection blocked.")
                "certificate_algorithm" -> text("车机签名算法暂不支持，或与高级设置不匹配。","Unsupported or mismatched accessory signature profile.")
                "certificate_peer" -> text("高级设置中的车机蓝牙 MAC 格式无效。","Invalid receiver Bluetooth MAC in advanced settings.")
                "bond_required" -> text("请先通过系统蓝牙与车机配对。","Pair with the receiver in Bluetooth settings first.")
                "iap2" -> text("车机认证失败。请检查蓝牙、车机配对模式和可信身份；身份变化时请核实车机后再忘记配对。","Accessory authentication failed. Check Bluetooth, pairing mode and trusted identity; verify the receiver before forgetting a changed identity.")
                "timeout_PAIRING" -> text("配对或首次信任确认超时，请重新连接。","Pairing or first-use confirmation timed out. Reconnect to try again.")
                "wired_address" -> text("请在设置中填写 USB 网络上的车机 IP。","Enter the wired receiver address in settings.")
                "usb_network" -> text("未找到唯一匹配的 USB 网络及车机地址。请确认系统已识别 USB 网络，或在高级设置填写车机 IP。","No unique matching USB network and receiver address. Check the USB network or enter the receiver IP in advanced settings.")
                "airplay" -> text("AirPlay 连接失败，请检查端口、配对码和已保存的身份。","Check the AirPlay port, pairing code and saved identity.")
                "plugin_api" -> text("插件版本不匹配，请导入当前批次的插件。","Import the matching plugin version.")
                "saved_pair" -> text("已保存的身份不可用，请在车机列表中忘记配对后重试。","Forget the receiver and pair again.")
                "authentication" -> text("配对失败，请检查车机验证码。","Pairing failed. Check the code on the head unit.")
                "peer_closed" -> text("车机已结束投屏。","The receiver ended projection.")
                "desktop_closed" -> text("桌面已断开，请检查引擎和其他投屏会话。","Desktop disconnected. Check the engine and active sessions.")
                else -> text("连接未完成","Connection ended") + " · " + status.detail
            }
            OpalText(reason,color=OpalPalette.AccentDanger)
        }
        if (airplay) OpalText(text("请先在系统蓝牙中配对车机。新版插件支持自动读取证书并确认首次信任；手动证书指纹在高级设置中。","Pair the receiver in Bluetooth settings. The updated plugin reads its certificate automatically and requests first-use confirmation; manual pins are in advanced settings."))
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OpalButton(label=text("查找车机","Scan"),compact=true,onClick={
                wiredRequest = false
                permission.launch(projectionPermissions())
            })
            OpalButton(label=if (airplay) text("USB 网络","USB network") else text("USB 连接","USB"),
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
        State.SCANNING -> text("选择附近的车机","Select a nearby head unit")
        State.PAIRING -> if (trustToken != null) text("首次信任车机","First-use receiver trust")
            else if (airplay) text("输入车机配对码（4 至 16 位）","Enter the receiver code (4–16 digits)")
            else text("输入车机显示的六位验证码","Enter the six-digit code")
        State.JOINING -> text("正在连接","Connecting")
        State.AUTHENTICATING -> text("正在验证配对","Authenticating")
        State.NEGOTIATING -> text("正在协商显示参数","Negotiating display")
        State.STREAMING -> text("正在投屏","Streaming")
        State.PAUSED -> text("已暂停","Paused")
        else -> ""
    }
    OpalText(listOf(message,if (trustToken == null) status.detail else "").filter { it.isNotEmpty() }.joinToString(" · "))
    OpalButton(label=text("断开连接","Disconnect"),compact=true,filled=false,onClick={ Connection.stop() })
    if (status.state == State.SCANNING) status.devices.forEach { (device,name) ->
        key(device) {
            var known by remember { mutableStateOf(Connection.remembered(device)) }
            var confirm by remember { mutableStateOf(false) }
            OpalButton(label=if (known) "✓ $name" else name,compact=true,filled=false,
                onClick={ Connection.select(device) })
            if (known) OpalButton(label=if (confirm) text("确认忘记配对","Confirm forget") else text("忘记配对","Forget"),
                compact=true,filled=false,onClick={
                    if (!confirm) confirm=true else { Connection.forget(device); known=false }
                })
        }
    }
    if (trustToken != null) {
        var accepted by remember(trustToken) { mutableStateOf(false) }
        OpalText(text("车机已证明持有证书对应的私钥，但尚未验证厂商证书链。仅在驻车且确认是自己的车机时继续。若无法确认身份，请断开连接。","The receiver proved possession of the certificate key, but its manufacturer chain is unverified. Continue only while parked and after confirming it is your own receiver. Disconnect if unsure."))
        val fields = trustToken.split(':',limit=4)
        if (fields.size == 4) OpalText(fields[3])
        OpalText((if (fields.size == 4) fields[2] else fields[1]).chunked(16).joinToString("\n"),color=OpalPalette.TextSecondary)
        OpalButton(label=text("确认首次信任（实验性）","Confirm first-use trust (experimental)"),compact=true,
            enabled=!accepted,onClick={ accepted=true; Connection.pair(trustToken) })
    } else if (status.state == State.PAIRING) {
        val digits = if (airplay) 4..16 else 6..6
        OpalTextInput(pin,{ pin=it.filter { c -> c in '0'..'9' }.take(digits.last) },"PIN",Modifier.fillMaxWidth(),password=true)
        OpalButton(label=text("配对","Pair"),compact=true,enabled=pin.length in digits,onClick={ Connection.pair(pin); pin="" })
    }
}
