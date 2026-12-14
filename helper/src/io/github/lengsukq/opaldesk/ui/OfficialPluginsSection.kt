package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.settings.SettingId
import android.view.Display
import androidx.compose.ui.res.stringResource
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.DownloadRoute
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.OfficialPluginState
import io.github.lengsukq.opaldesk.officialPluginState
import io.github.lengsukq.opaldesk.installOfficialPlugin
import io.github.lengsukq.opaldesk.verifyOfficialPluginManifest
import io.github.lengsukq.opaldesk.uninstallOfficialPlugin
import io.github.lengsukq.opaldesk.plugins.OfficialPluginCatalog
import io.github.lengsukq.opaldesk.plugins.ProjectionConnectionService
import io.github.lengsukq.opaldesk.plugins.OfficialPluginDownloads
import io.github.lengsukq.opaldesk.plugins.OfficialPluginImport
import io.github.lengsukq.opaldesk.plugins.OfficialPluginUpdateChecker
import io.github.lengsukq.opaldesk.plugins.OfficialPluginVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shows official plugins and explicit preview build capabilities. */
@Composable
internal fun OfficialPluginsSection(connected: Boolean, isZh: Boolean, navController: ConsoleNavigationController? = null) {
    val ctx = LocalContext.current
    val onPhone = LocalView.current.display?.displayId == Display.DEFAULT_DISPLAY
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(OfficialPluginState()) }
    val busy by OfficialPluginUpdateChecker.activeOperation.collectAsState()
    val projection by ProjectionConnectionService.status.collectAsState()
    val allReleases by OfficialPluginUpdateChecker.releaseFlow.collectAsState()
    val routeIndex by AppPrefs.updateDownloadRouteFlow.collectAsState()
    val route = DownloadRoute.fromIndex(routeIndex)
    val releases = allReleases.filterValues { it.route == route }
    var operationJob by remember { mutableStateOf<Job?>(null) }
    var installing by remember { mutableStateOf(false) }
    val remote by BridgeClient.remoteStatusFlow.collectAsState()
    var progress by remember { mutableStateOf<Int?>(null) }
    var message by remember { mutableStateOf("") }
    val plugins = OfficialPluginCatalog.entries.filter { !it.localOnly || it.supported(state) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var checkRequest by remember { mutableIntStateOf(0) }
    LaunchedEffect(connected, state.supported, state.ipv6Supported, checkRequest, route) {
        if (!connected || (!state.supported && !state.ipv6Supported)) return@LaunchedEffect
        var manual = checkRequest > 0
        while (true) {
            checking = true
            try {
                plugins.filter { it.supported(state) }.forEach { OfficialPluginUpdateChecker.check(ctx, it.id, force = manual, route = route) }
            } finally { checking = false }
            manual = false
            val failed = plugins.filter { it.supported(state) }.any { OfficialPluginUpdateChecker.releaseFlow.value[it.id]?.takeIf { release -> release.route == route }?.version == OfficialPluginVersion.UNKNOWN }
            kotlinx.coroutines.delay(if (failed) 60_000L else 6 * 60 * 60 * 1000L)
        }
    }

    LaunchedEffect(connected) {
        if (!connected) { state = OfficialPluginState(); return@LaunchedEffect }
        while (true) {
            val latest = withContext(Dispatchers.IO) { BridgeClient.officialPluginState() }
            if (busy == null) state = latest
            kotlinx.coroutines.delay(3000)
        }
    }

    fun operation(id: String, remove: Boolean, localUri: Uri? = null) {
        val descriptor = OfficialPluginCatalog.find(id) ?: return
        if (ProjectionConnectionService.status.value.owns(descriptor.key)) return
        if (busy != null || !connected || !onPhone || !descriptor.supported(state) ||
            (if (remove) descriptor.removalBlocked(state) else descriptor.updateBlocked(state, remote))) return
        val release = if (remove || localUri != null) null else releases[id] ?: return
        val header = release?.header()
        if (!remove && localUri == null && (header == null || release?.channel == null)) return
        if (!OfficialPluginUpdateChecker.tryBeginOperation(id)) return
        progress = null
        message = ""
        installing = remove
        operationJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (remove) BridgeClient.uninstallOfficialPlugin(id)
                    else {
                        val file = if (localUri != null) OfficialPluginImport.copy(ctx, id, localUri)
                            else OfficialPluginDownloads.download(ctx, id, requireNotNull(release?.channel), requireNotNull(release).route) { progress = it }
                        try {
                            currentCoroutineContext().ensureActive()
                            installing = true
                            val signedHeader = if (localUri != null) file.inputStream().use { OfficialPluginImport.header(it, id) }
                                else requireNotNull(header)
                            if (localUri != null) {
                                val candidate = BridgeClient.verifyOfficialPluginManifest(id, signedHeader)
                                if (candidate !in 1..OfficialPluginVersion.MAX_CODE) return@withContext "invalid_package"
                                val installed = descriptor.version(BridgeClient.officialPluginState())
                                if (installed > candidate) return@withContext "downgrade"
                            }
                            BridgeClient.installOfficialPlugin(id, file, signedHeader)
                        }
                        finally { file.delete() }
                    }
                }
                message = when (result) {
                    "" -> if (isZh) "操作完成" else "Completed"
                    "restart_required" -> if (isZh) "请先重启引擎" else "Restart the engine first"
                    "disable_required" -> if (isZh) "请先关闭公网远程控制" else "Disable public remote access first"
                    "release_changed" -> if (isZh) "发布版本已变化，请重新检查更新" else "Release changed; check for updates again"
                    "downgrade" -> if (isZh) "不允许安装低于当前版本的插件" else "Plugin downgrade is not allowed"
                    else -> if (isZh) "插件验证或安装失败" else "Plugin verification or installation failed"
                }
                if (result == "release_changed") checkRequest++
            } catch (e: CancellationException) {
                message = if (isZh) "下载已取消" else "Download cancelled"
                throw e
            }
            catch (e: Exception) {
                message = if (e.message == "release_changed") {
                    checkRequest++
                    if (isZh) "发布版本已变化，请重新检查更新" else "Release changed; check for updates again"
                } else if (e.message == "not_published") {
                    if (isZh) "官方插件尚未发布" else "Official plugin has not been published"
                } else if (localUri != null) {
                    if (isZh) "本地插件读取或验证失败，请选择对应的正式签名包" else "Local plugin invalid; choose a matching official signed package"
                } else if (isZh) "下载失败，请检查网络或切换上方下载线路" else "Download failed; check your network or switch the download route above"
            } finally {
                OfficialPluginUpdateChecker.endOperation()
                progress = null
                installing = false
            }
            state = withContext(Dispatchers.IO) {
                BridgeClient.refreshRemoteStatus()
                BridgeClient.officialPluginState()
            }
        }
    }

    var importId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = importId
        importId = null
        if (uri != null && id != null) operation(id, false, uri)
    }
    Column(
        modifier = Modifier.fillMaxWidth().consoleSearchAnchor(navController, ConsoleSectionKeys.PLUGINS),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val updateCount = plugins.count { it.supported(state) && OfficialPluginVersion.hasUpdate(it.version(state), releases[it.id]?.version ?: -1) }
        val isDark = OpalPalette.isDark

        // Header Frosted Glass Card
        MacGlassSectionCard(
            modifier = Modifier.fillMaxWidth(),
            accentBorder = if (updateCount > 0) OpalPalette.AccentBlue else null,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        OpalText(
                            text = if (isZh) "官方插件中心" else "Official plugins",
                            modifier = Modifier.settingSearchHighlight(SettingId.PLUGIN_CENTER),
                            fontSize = 16.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                        )
                        if (updateCount > 0) {
                            PluginStatusPill(
                                text = if (isZh) "$updateCount 项可更新" else "$updateCount updates",
                                tone = OpalPalette.AccentBlue,
                            )
                        }
                    }
                    OpalText(
                        text = if (isZh) "按需扩展公网穿透、串流增强与诊断能力" else "Extend streaming, public access & diagnostics on demand",
                        fontSize = 12.sp,
                        color = OpalPalette.TextSecondary,
                    )
                }
                OpalButton(
                    label = if (checking) { if (isZh) "检查中…" else "Checking…" }
                    else if (isZh) "检查更新" else "Check updates",
                    compact = true,
                    filled = updateCount > 0,
                    enabled = connected && plugins.any { it.supported(state) } && !checking && busy == null,
                    onClick = { checkRequest++ },
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    OpalText(text = stringResource(R.string.update_route_title), fontSize = 12.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                    OpalText(text = if (isZh) route.detail else if (route == DownloadRoute.DIRECT) "GitHub" else route.proxyHost,
                        fontSize = 11.sp, color = OpalPalette.TextSecondary)
                }
                OpalSegmentedRow(
                    options = listOf(stringResource(R.string.update_route_direct),
                        stringResource(R.string.update_route_proxy1), stringResource(R.string.update_route_proxy2)),
                    selectedIndex = route.index,
                    disabledIndices = if (busy != null) setOf(0, 1, 2) else emptySet(),
                    onSelect = { index ->
                        if (busy == null && index != route.index) {
                            AppPrefs.setUpdateDownloadRoute(ctx, index)
                            message = ""
                            checkRequest++
                        }
                    },
                )
                OpalText(text = if (isZh) "与应用更新共用线路，用于插件检查和下载。"
                    else "Shared with app updates; used for plugin checks and downloads.",
                    fontSize = 11.sp, color = OpalPalette.TextMuted)
            }
        }

        if (!connected || !onPhone) {
            MacGlassSectionCard(
                modifier = Modifier.fillMaxWidth(),
                accentBorder = OpalPalette.AccentAmber.copy(alpha = 0.45f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!connected) {
                        OpalText(
                            text = if (isZh) "连接主机引擎后即可管理插件。" else "Connect the host engine to manage plugins.",
                            fontSize = 12.5.sp,
                            color = OpalPalette.TextPrimary,
                        )
                    }
                    if (!onPhone) {
                        OpalText(
                            text = if (isZh) "请在手机主屏安装、更新或卸载插件。" else "Install, update or uninstall plugins on the phone.",
                            fontSize = 12.5.sp,
                            color = OpalPalette.TextSecondary,
                        )
                    }
                }
            }
        }

        val vehicles = plugins.filter { it.key.connector != null && it.supported(state) && it.version(state) > 0 }
        val canConnect = connected && onPhone && busy == null && !projection.active
        val usbPrompt = if (connected && onPhone && vehicles.isNotEmpty()) {
            VehicleUsbPrompt(vehicles.associate { it.key to it.version(state) }, canConnect, isZh) { id ->
                val plugin = vehicles.first { it.key == id }
                expanded = plugin.id
                ProjectionConnectionService.start(ctx, id, plugin.version(state), true)
            }
        } else false
        if (canConnect && expanded == null && !usbPrompt) {
            NearbyVehicles(vehicles.map { it.key }.toSet(), isZh) { peer ->
                val plugin = vehicles.first { it.key == peer.plugin }
                expanded = plugin.id
                ProjectionConnectionService.start(ctx, peer.plugin, plugin.version(state), false, peer.address)
            }
        }
        val sessionPlugin = plugins.find { it.key == projection.id && (projection.active || it.id == expanded) }
        if (connected && onPhone && sessionPlugin != null && sessionPlugin.version(state) > 0) {
            MacGlassSectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OpalText(sessionPlugin.title(isZh))
                    ProjectionPanel(sessionPlugin.key, sessionPlugin.version(state), isZh)
                }
            }
        }
        plugins.forEach { plugin ->
            key(plugin.id) {
                val inUse = projection.owns(plugin.key)
                val version = plugin.version(state)
                val bundled = plugin.bundled(state)
                val supported = plugin.supported(state)
                val latest = releases[plugin.id]?.version ?: OfficialPluginVersion.UNKNOWN
                val hasUpdate = OfficialPluginVersion.hasUpdate(version, latest)
                val note = when {
                    plugin.key.connector != null -> if (isZh) "实验插件，尚未完成原厂车机兼容性验证，请在驻车时配对和操作。" else "Experimental plugin; OEM head unit compatibility is unverified. Pair and interact only while parked."
                    plugin.localOnly -> if(isZh) "实验包仅供安装验证，暂不支持连接原厂车机。" else "Lab package for installation verification; vehicle connection is not available."
                    plugin.id == "moonlight" && state.restartRequired ->
                        if (isZh) "原生库已加载，更新或卸载前请重启引擎。" else "Restart the engine before updating or removing the loaded library."
                    plugin.id == "ipv6" && remote.isPublicIpv6Enabled ->
                        if (isZh) "更新前请关闭公网访问；卸载只断开公网连接。" else "Disable public access before updating; uninstall disconnects public peers only."
                    !supported && !bundled && connected && state.ipv6Bundled ->
                        if (isZh) "当前为预览构建，未配置官方插件通道。请安装正式构建。" else "Preview build without the official plugin channel. Install an official build."
                    !supported && !bundled && connected && plugin.id == "moonlight" && state.ipv6Supported ->
                        if (isZh) "Moonlight 插件仅支持 arm64-v8a 设备。" else "Moonlight requires an arm64-v8a device."
                    !supported && !bundled && connected ->
                        if (isZh) "当前构建或设备暂不支持此插件。" else "This build or device does not support this plugin."
                    else -> ""
                }
                MacGlassSectionCard(
                    modifier = Modifier.fillMaxWidth().settingSearchHighlight(
                        when (plugin.id) {
                            "moonlight" -> SettingId.MOONLIGHT
                            "ipv6" -> SettingId.IPV6
                            else -> null
                        },
                    ),
                    accentBorder = when {
                        version == -2L -> OpalPalette.AccentDanger
                        hasUpdate -> OpalPalette.AccentBlue
                        else -> null
                    },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OfficialPluginRow(
                            plugin.title(isZh), version, latest, plugin.description(isZh), note, isZh,
                            connected && onPhone && busy == null && supported && !inUse && !plugin.updateBlocked(state, remote),
                            connected && onPhone && busy == null && supported && !inUse && !plugin.removalBlocked(state),
                            { operation(plugin.id, false) }, { confirmRemove = plugin.id },
                            bundled = bundled, supported = supported,
                        )
                        if (connected && onPhone && supported && !bundled) {
                            OpalButton(
                                label = if (isZh) "导入本地插件包" else "Import local plugin",
                                compact = true, filled = false,
                                enabled = busy == null && importId == null && !inUse && !plugin.updateBlocked(state, remote),
                                onClick = { importId = plugin.id; importLauncher.launch(arrayOf("*/*")) },
                            )
                        }
                        if (plugin.id == "moonlight" && connected) {
                            OpalText(text = if (isZh) {
                                if (version > 0 || bundled) "请进入下方 Moonlight 设置并启用服务；普通无线投屏不提供 Moonlight 自动发现。"
                                else "使用 Moonlight 前请先安装插件，再启用 Moonlight 服务。"
                            } else {
                                if (version > 0 || bundled) "Enable Moonlight below; regular Wi-Fi casting does not advertise Moonlight."
                                else "Install the plugin before enabling the Moonlight service."
                            }, fontSize = 11.5.sp, color = OpalPalette.TextSecondary)
                        }
                        if (connected && (version > 0 || bundled)) {
                            OpalButton(
                                label = if (expanded == plugin.id) {
                                    if (isZh) "收起配置" else "Hide settings"
                                } else if (plugin.id == "moonlight") {
                                    if (isZh) "Moonlight 设置" else "Moonlight settings"
                                } else if (isZh) "插件设置" else "Plugin settings",
                                compact = true,
                                filled = false,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { expanded = if (expanded == plugin.id) null else plugin.id },
                            )
                            if (expanded == plugin.id) {
                                if (plugin != sessionPlugin && plugin.key.connector != null && onPhone && (busy != plugin.id || inUse)) {
                                    ProjectionPanel(plugin.key, version, isZh)
                                }
                                RegisteredPluginSettings(plugin.id, version, bundled, connected, isZh)
                            }
                        }
                        if (confirmRemove == plugin.id && connected && supported && (version > 0 || version == -2L)) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(OpalShapes.control)
                                    .background(OpalPalette.AccentDanger.copy(alpha = if (isDark) 0.14f else 0.08f))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OpalText(
                                    text = if (plugin.id == "ipv6" && remote.isPublicIpv6Enabled) {
                                        if (isZh) "卸载将断开公网连接，局域网投屏不受影响。" else "Uninstall disconnects public peers; LAN sharing stays available."
                                    } else if (isZh) "确定卸载此插件？" else "Uninstall this plugin?",
                                    fontSize = 12.5.sp,
                                    color = OpalPalette.TextPrimary,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OpalButton(
                                        label = if (isZh) "取消" else "Cancel",
                                        compact = true,
                                        filled = false,
                                        onClick = { confirmRemove = null },
                                    )
                                    OpalButton(
                                        label = if (isZh) "确认卸载" else "Confirm uninstall",
                                        compact = true,
                                        enabled = busy == null && onPhone && !inUse && !plugin.removalBlocked(state),
                                        onClick = { confirmRemove = null; expanded = null; operation(plugin.id, true) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (busy != null) {
            MacGlassSectionCard(
                modifier = Modifier.fillMaxWidth(),
                accentBorder = OpalPalette.AccentBlue.copy(alpha = 0.5f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    OpalText(
                        text = progress?.let { if (isZh) "正在下载… $it%" else "Downloading… $it%" }
                            ?: if (isZh) "正在处理…" else "Working…",
                        fontSize = 12.5.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                    )
                    if (!installing && operationJob?.isActive == true) {
                        OpalButton(
                            label = if (isZh) "取消下载" else "Cancel download",
                            compact = true,
                            filled = false,
                            onClick = { operationJob?.cancel() },
                        )
                    }
                }
            }
        }
        if (message.isNotBlank()) {
            MacGlassSectionCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                OpalText(text = message, fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
            }
        }
    }
}

@Composable
private fun PluginStatusPill(text: String, tone: androidx.compose.ui.graphics.Color) {
    val isDark = OpalPalette.isDark
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(tone.copy(alpha = if (isDark) 0.18f else 0.11f))
            .padding(horizontal = 9.dp, vertical = 3.5.dp),
    ) {
        OpalText(
            text = text,
            fontSize = 11.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            color = tone,
            maxLines = 1,
        )
    }
}

@Composable
private fun OfficialPluginRow(title: String, version: Long, latest: Long, description: String, note: String,
    isZh: Boolean, canInstall: Boolean, canRemove: Boolean, install: () -> Unit, remove: () -> Unit,
    bundled: Boolean, supported: Boolean) {
    val update = OfficialPluginVersion.hasUpdate(version, latest)
    val statusBadge: Pair<String, androidx.compose.ui.graphics.Color> = when {
        bundled -> (if (isZh) "内置预览" else "Bundled") to OpalPalette.AccentCyan
        version == -2L -> (if (isZh) "需修复" else "Repair") to OpalPalette.AccentDanger
        version == -3L -> (if (isZh) "存储不可用" else "Unavailable") to OpalPalette.AccentAmber
        version > 0 -> (if (isZh) "已安装 ${OfficialPluginVersion.name(version)}" else "v${OfficialPluginVersion.name(version)}") to OpalPalette.AccentEmerald
        else -> (if (isZh) "未安装" else "Not installed") to OpalPalette.TextMuted
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            OpalText(
                text = title,
                fontSize = 15.5.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PluginStatusPill(text = statusBadge.first, tone = statusBadge.second)
                if (update && supported && !bundled) {
                    PluginStatusPill(
                        text = if (isZh) "有新版" else "Update",
                        tone = OpalPalette.AccentBlue,
                    )
                }
            }
        }
        OpalText(text = description, fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        val latestLabel = when {
            update -> if (isZh) "可更新至 ${OfficialPluginVersion.name(latest)}" else "Update available · ${OfficialPluginVersion.name(latest)}"
            latest > 0 && version == latest -> if (isZh) "已是最新版本" else "Up to date"
            latest > 0 && latest < version -> if (isZh) "当前版本高于发布版本" else "Installed version is newer"
            latest > 0 -> if (isZh) "最新版本 · ${OfficialPluginVersion.name(latest)}" else "Latest · ${OfficialPluginVersion.name(latest)}"
            latest == OfficialPluginVersion.NOT_PUBLISHED -> if (isZh) "尚未发布" else "Not published"
            else -> if (isZh) "暂未确认最新版本" else "Latest version not verified"
        }
        if (supported && !bundled) OpalText(text = latestLabel, fontSize = 11.5.sp, color = OpalPalette.TextMuted)
        if (note.isNotEmpty()) OpalText(text = note, fontSize = 11.5.sp, color = OpalPalette.AccentAmber)
        if (supported && !bundled) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OpalButton(label = if (version > 0) {
                if (update) { if (isZh) "更新至 ${OfficialPluginVersion.name(latest)}" else "Update to ${OfficialPluginVersion.name(latest)}" }
                else if (isZh) "已安装" else "Installed"
            } else if (version == -2L) { if (isZh) "修复插件" else "Repair" }
            else if (isZh) "下载并安装" else "Download & install",
                compact = true, enabled = canInstall && latest > 0 && (version == 0L || version == -2L || update), onClick = install)
            if (version > 0 || version == -2L) OpalButton(label = if (isZh) "卸载" else "Uninstall",
                compact = true, filled = false, enabled = canRemove, onClick = remove)
        }
    }
}
