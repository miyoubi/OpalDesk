package io.github.lengsukq.opaldesk.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.protocol.WindowTilingLayout

/**
 * Stable identifiers for toggleable OpalDesk desktop global shortcuts.
 * Persisted as comma-separated [prefKey] values in [AppPrefs].
 */
enum class WorkstationShortcutId(val prefKey: String) {
    OPEN_SPOTLIGHT("open_spotlight"),
    SWITCH_WINDOW("alt_tab"),
    CLOSE_WINDOW("ctrl_w"),
    TOGGLE_FULLSCREEN("alt_enter"),
    EXIT_FULLSCREEN_ESC("esc_exit_fullscreen"),
    WINDOW_TILING("alt_tiling"),
    ;

    companion object {
        val ALL_PREF_KEYS: Set<String> = entries.map { it.prefKey }.toSet()
    }
}

typealias GlobalShortcutId = WorkstationShortcutId

data class ShortcutCheatItem(
    val keys: List<String>,
    val title: String,
    val subtitle: String,
    val toggleId: WorkstationShortcutId? = null,
)

sealed interface GlobalShortcutAction {
    data object OpenSpotlight : GlobalShortcutAction
    data object SwitchNextWindow : GlobalShortcutAction
    data object CloseFocusedWindow : GlobalShortcutAction
    data object ToggleFullscreen : GlobalShortcutAction
    data object ExitFullscreen : GlobalShortcutAction
    data class ApplyTiling(val layout: WindowTilingLayout) : GlobalShortcutAction
}

/**
 * Single Source of Truth for OpalDesk workstation keyboard shortcuts, shared by
 * [WorkstationKeyDispatcher], [DexKeyboardShortcutsPopover], [ConsoleKeyboardShortcutsCard],
 * and JVM unit tests.
 */
object WorkstationShortcutCatalog {
    val windowShortcuts: List<ShortcutCheatItem> = listOf(
        ShortcutCheatItem(
            keys = listOf("Alt", "Space"),
            title = "Global Search Spotlight",
            subtitle = "Also supports Ctrl+K · Second search window, application, desktop commands and settings",
            toggleId = WorkstationShortcutId.OPEN_SPOTLIGHT,
        ),
        ShortcutCheatItem(
            keys = listOf("Alt", "Tab"),
            title = "Switch focus window",
            subtitle = "Cycle through open windows",
            toggleId = WorkstationShortcutId.SWITCH_WINDOW,
        ),
        ShortcutCheatItem(
            keys = listOf("Ctrl", "W"),
            title = "Close current window",
            subtitle = "Can be closed separately when conflicting with browser tabs or terminals",
            toggleId = WorkstationShortcutId.CLOSE_WINDOW,
        ),
        ShortcutCheatItem(
            keys = listOf("Alt", "Enter"),
            title = "Full screen/restore window",
            subtitle = "Toggles the true full-screen state of the currently focused window",
            toggleId = WorkstationShortcutId.TOGGLE_FULLSCREEN,
        ),
        ShortcutCheatItem(
            keys = listOf("Esc"),
            title = "Exit window full screen",
            subtitle = "It only takes effect when the window is full screen. If it is not full screen, the application will be transparently transmitted directly.",
            toggleId = WorkstationShortcutId.EXIT_FULLSCREEN_ESC,
        ),
    )

    val tilingShortcuts: List<ShortcutCheatItem> = listOf(
        ShortcutCheatItem(listOf("Alt", "2"), "Left and right dual screen", "Two columns of equal width", WorkstationShortcutId.WINDOW_TILING),
        ShortcutCheatItem(listOf("Alt", "3"), "three rows side by side", "Three columns of equal width", WorkstationShortcutId.WINDOW_TILING),
        ShortcutCheatItem(listOf("Alt", "4"), "four rows side by side", "Four columns of equal width", WorkstationShortcutId.WINDOW_TILING),
        ShortcutCheatItem(listOf("Alt", "5"), "Five columns side by side", "Five columns of equal width", WorkstationShortcutId.WINDOW_TILING),
        ShortcutCheatItem(listOf("Alt", "G"), "2×2 four-square grid", "Four window grid", WorkstationShortcutId.WINDOW_TILING),
        ShortcutCheatItem(listOf("Alt", "6"), "3×2 six-square grid", "Six window grid", WorkstationShortcutId.WINDOW_TILING),
        ShortcutCheatItem(listOf("Alt", "8"), "4×2 eight square grid", "eight window grid", WorkstationShortcutId.WINDOW_TILING),
    )

    val passthroughShortcuts: List<ShortcutCheatItem> = listOf(
        ShortcutCheatItem(
            keys = listOf("Shift", "Space"),
            title = "Switch between Chinese and English/input method",
            subtitle = "Also supports Ctrl+Space and keyboard globe key to reach the current window directly.",
        ),
        ShortcutCheatItem(
            keys = listOf("Ctrl", "C / V / A"),
            title = "Copy / Paste / Select All",
            subtitle = "It is always transmitted directly to the current application and is not affected by the shortcut key switch.",
        ),
    )

    val allShortcuts: List<ShortcutCheatItem> = windowShortcuts + tilingShortcuts + passthroughShortcuts

    val totalGlobalShortcutCount: Int = windowShortcuts.size + tilingShortcuts.size

    fun countActiveGlobalShortcuts(globalEnabled: Boolean, disabledIds: Set<String>): Int {
        if (!globalEnabled) return 0
        var active = 0
        for (item in windowShortcuts) {
            val id = item.toggleId?.prefKey ?: continue
            if (id !in disabledIds) active++
        }
        if (WorkstationShortcutId.WINDOW_TILING.prefKey !in disabledIds) {
            active += tilingShortcuts.size
        }
        return active
    }

    fun hasCustomizations(globalEnabled: Boolean, disabledIds: Set<String>): Boolean =
        !globalEnabled || disabledIds.any { it in WorkstationShortcutId.ALL_PREF_KEYS }

    fun formatCompactStatus(globalEnabled: Boolean, disabledIds: Set<String>): String {
        val active = countActiveGlobalShortcuts(globalEnabled, disabledIds)
        return when {
            !globalEnabled || active == 0 -> "Closed"
            active == totalGlobalShortcutCount -> "Already enabled · ${totalGlobalShortcutCount} item"
            else -> "Already enabled · $active/${totalGlobalShortcutCount} item"
        }
    }

    fun formatDetailSubtitle(globalEnabled: Boolean, disabledIds: Set<String>): String {
        val active = countActiveGlobalShortcuts(globalEnabled, disabledIds)
        return when {
            !globalEnabled || active == 0 -> "Closed · The key combination is directly transmitted to the current application"
            active == totalGlobalShortcutCount -> "All $totalGlobalShortcutCount items are in effect · View the list or close as needed"
            else -> "$active/$totalGlobalShortcutCount items have been enabled · Click to view and adjust"
        }
    }

    fun serializeDisabledIds(disabledIds: Set<String>): String =
        disabledIds
            .asSequence()
            .map { it.trim() }
            .filter { it in WorkstationShortcutId.ALL_PREF_KEYS }
            .distinct()
            .sorted()
            .joinToString(",")

    fun parseDisabledIds(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return raw.split(',')
            .asSequence()
            .map { it.trim() }
            .filter { it in WorkstationShortcutId.ALL_PREF_KEYS }
            .toSet()
    }

    /**
     * Pure JVM-testable resolver mapping a physical/remote `ACTION_DOWN` key event onto a
     * [GlobalShortcutAction], respecting both the master switch and per-shortcut disables.
     */
    fun resolveGlobalShortcutAction(
        keyCode: Int,
        metaState: Int,
        hasFocusedWindow: Boolean,
        focusedIsFullscreen: Boolean,
        globalEnabled: Boolean,
        disabledIds: Set<String>,
    ): GlobalShortcutAction? {
        if (!globalEnabled) return null
        val altPressed = (metaState and (KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON or KeyEvent.META_ALT_RIGHT_ON)) != 0
        val ctrlPressed = (metaState and (KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or KeyEvent.META_CTRL_RIGHT_ON)) != 0

        if ((altPressed && keyCode == KeyEvent.KEYCODE_SPACE) ||
            (ctrlPressed && keyCode == KeyEvent.KEYCODE_K)
        ) {
            return if (WorkstationShortcutId.OPEN_SPOTLIGHT.prefKey !in disabledIds) {
                GlobalShortcutAction.OpenSpotlight
            } else {
                null
            }
        }
        if (altPressed && keyCode == KeyEvent.KEYCODE_TAB) {
            return if (WorkstationShortcutId.SWITCH_WINDOW.prefKey !in disabledIds) {
                GlobalShortcutAction.SwitchNextWindow
            } else {
                null
            }
        }
        if (altPressed && keyCode == KeyEvent.KEYCODE_ENTER && hasFocusedWindow) {
            return if (WorkstationShortcutId.TOGGLE_FULLSCREEN.prefKey !in disabledIds) {
                GlobalShortcutAction.ToggleFullscreen
            } else {
                null
            }
        }
        if (altPressed) {
            val layout = when (keyCode) {
                KeyEvent.KEYCODE_2 -> WindowTilingLayout.SPLIT_2_COLS
                KeyEvent.KEYCODE_3 -> WindowTilingLayout.SPLIT_3_COLS
                KeyEvent.KEYCODE_4 -> WindowTilingLayout.SPLIT_4_COLS
                KeyEvent.KEYCODE_5 -> WindowTilingLayout.SPLIT_5_COLS
                KeyEvent.KEYCODE_6 -> WindowTilingLayout.SPLIT_6_GRID
                KeyEvent.KEYCODE_8 -> WindowTilingLayout.SPLIT_8_GRID
                KeyEvent.KEYCODE_G -> WindowTilingLayout.SPLIT_4_GRID
                else -> null
            }
            if (layout != null) {
                return if (WorkstationShortcutId.WINDOW_TILING.prefKey !in disabledIds) {
                    GlobalShortcutAction.ApplyTiling(layout)
                } else {
                    null
                }
            }
        }
        if (ctrlPressed && keyCode == KeyEvent.KEYCODE_W && hasFocusedWindow) {
            return if (WorkstationShortcutId.CLOSE_WINDOW.prefKey !in disabledIds) {
                GlobalShortcutAction.CloseFocusedWindow
            } else {
                null
            }
        }
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && hasFocusedWindow && focusedIsFullscreen) {
            return if (WorkstationShortcutId.EXIT_FULLSCREEN_ESC.prefKey !in disabledIds) {
                GlobalShortcutAction.ExitFullscreen
            } else {
                null
            }
        }
        return null
    }
}

/**
 * Floating Liquid Glass Keyboard Shortcuts Cheatsheet & Toggle Panel inside DeX Desktop.
 */
@Composable
fun DexKeyboardShortcutsPopover(
    maxHeight: Dp = 560.dp,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val globalEnabled by AppPrefs.globalShortcutsEnabledFlow.collectAsState()
    val disabledIds by AppPrefs.disabledShortcutIdsFlow.collectAsState()
    LaunchedEffect(Unit) { AppPrefs.hydrateFlows(ctx) }

    val activeCount = WorkstationShortcutCatalog.countActiveGlobalShortcuts(globalEnabled, disabledIds)
    val customized = WorkstationShortcutCatalog.hasCustomizations(globalEnabled, disabledIds)
    val shape = RoundedCornerShape(20.dp)

    Column(
        modifier = modifier
            .desktopPanelEntrance()
            .widthIn(max = 368.dp)
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .liquidGlassSurface(
                shape = shape,
                fill = OpalPalette.SolidPopoverFill,
                rim = OpalPalette.SolidPopoverRim,
                elevation = 26.dp,
            )
            .pointerInput(Unit) { detectTapGestures {} }
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.weight(1f),
            ) {
                OpalText(text = stringResource(R.string.shortcuts_popover_title), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                OpalStatusBadge(
                    label = WorkstationShortcutCatalog.formatCompactStatus(globalEnabled, disabledIds),
                    color = if (globalEnabled && activeCount > 0) OpalPalette.AccentEmerald else OpalPalette.TextMuted,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (customized) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(OpalPalette.ChipActiveFill)
                            .clickable { AppPrefs.resetKeyboardShortcuts(ctx) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        OpalText(
                            text = stringResource(R.string.common_restore_defaults),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = OpalPalette.AccentBlue,
                        )
                    }
                }
                OpalButton(label = stringResource(R.string.common_done), compact = true, filled = false, onClick = onDismiss)
            }
        }

        Spacer(Modifier.height(8.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .desktopVerticalScroll(rememberScrollState()),
        ) {
            KeyboardShortcutsBody(
                globalEnabled = globalEnabled,
                disabledIds = disabledIds,
                compact = true,
                onToggleGlobal = { AppPrefs.setGlobalShortcutsEnabled(ctx, it) },
                onToggleItem = { id, enabled -> AppPrefs.setShortcutEnabled(ctx, id, enabled) },
            )
        }
    }
}

/**
 * Inner content for [OpalCollapsibleSectionCard] in Tab 1 ("Display and peripherals") without nested outer glass cards.
 */
@Composable
fun ConsoleKeyboardShortcutsSectionContent() {
    val ctx = LocalContext.current
    val globalEnabled by AppPrefs.globalShortcutsEnabledFlow.collectAsState()
    val disabledIds by AppPrefs.disabledShortcutIdsFlow.collectAsState()
    LaunchedEffect(Unit) { AppPrefs.hydrateFlows(ctx) }

    val customized = WorkstationShortcutCatalog.hasCustomizations(globalEnabled, disabledIds)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (customized) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                OpalText(
                    text = WorkstationShortcutCatalog.formatDetailSubtitle(globalEnabled, disabledIds),
                    fontSize = 11.5.sp,
                    color = OpalPalette.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                OpalText(
                    text = stringResource(R.string.common_restore_defaults),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = OpalPalette.AccentBlue,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(OpalPalette.ChipActiveFill)
                        .clickable { AppPrefs.resetKeyboardShortcuts(ctx) }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }
        KeyboardShortcutsBody(
            globalEnabled = globalEnabled,
            disabledIds = disabledIds,
            compact = false,
            showMasterSwitch = true,
            onToggleGlobal = { AppPrefs.setGlobalShortcutsEnabled(ctx, it) },
            onToggleItem = { id, enabled -> AppPrefs.setShortcutEnabled(ctx, id, enabled) },
        )
    }
}

/**
 * Console Settings card under "Display and Peripherals → Keyboard, Mouse and Wallpaper" allowing users to discover all
 * OpalDesk keyboard shortcuts and toggle them globally or individually before entering DeX.
 */
@Composable
fun ConsoleKeyboardShortcutsCard(
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val globalEnabled by AppPrefs.globalShortcutsEnabledFlow.collectAsState()
    val disabledIds by AppPrefs.disabledShortcutIdsFlow.collectAsState()
    var expanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { AppPrefs.hydrateFlows(ctx) }

    val activeCount = WorkstationShortcutCatalog.countActiveGlobalShortcuts(globalEnabled, disabledIds)
    val customized = WorkstationShortcutCatalog.hasCustomizations(globalEnabled, disabledIds)

    MacGlassSectionCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                OpalText(text = stringResource(R.string.shortcuts_card_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                OpalText(
                    text = WorkstationShortcutCatalog.formatDetailSubtitle(globalEnabled, disabledIds),
                    fontSize = 12.sp,
                    color = OpalPalette.TextSecondary,
                )
            }
            Spacer(Modifier.width(8.dp))
            OpalStatusBadge(
                label = WorkstationShortcutCatalog.formatCompactStatus(globalEnabled, disabledIds),
                color = if (globalEnabled && activeCount > 0) OpalPalette.AccentEmerald else OpalPalette.TextMuted,
            )
        }

        Spacer(Modifier.height(8.dp))
        OpalSwitchRow(
            title = "Enable desktop global shortcut keys",
            subtitle = "After closing, Alt+Tab / Ctrl+W / Alt+Enter / Split screen and other key combinations are transparently transmitted to the current application as they are.",
            checked = globalEnabled,
            onCheckedChange = { AppPrefs.setGlobalShortcutsEnabled(ctx, it) },
        )

        Spacer(Modifier.height(6.dp))
        val previewShape = RoundedCornerShape(12.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(previewShape)
                .background(OpalPalette.ChipFill)
                .border(0.75.dp, OpalPalette.BorderHairline, previewShape)
                .clickable { expanded = !expanded }
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                OpalText(
                    text = if (expanded) "Collapse shortcut list" else "View all shortcut keys and individual switches",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = OpalPalette.AccentBlue,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (customized && expanded) {
                    OpalText(
                        text = "Restore default",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = OpalPalette.AccentBlue,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(OpalPalette.ChipActiveFill)
                            .clickable { AppPrefs.resetKeyboardShortcuts(ctx) }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                OpalText(
                    text = if (expanded) "Collapse ▴" else "Expand ▾",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = OpalPalette.TextSecondary,
                )
            }
        }

        if (expanded) {
            Spacer(Modifier.height(10.dp))
            KeyboardShortcutsBody(
                globalEnabled = globalEnabled,
                disabledIds = disabledIds,
                compact = false,
                showMasterSwitch = false,
                onToggleGlobal = { AppPrefs.setGlobalShortcutsEnabled(ctx, it) },
                onToggleItem = { id, enabled -> AppPrefs.setShortcutEnabled(ctx, id, enabled) },
            )
        }
    }
}
