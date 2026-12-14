package io.github.lengsukq.opaldesk.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.ime.ImeEditorSnapshot
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.DexImeRuntimeState

@Composable
internal fun DexImeSettingsBody(
    connected: Boolean,
    imeState: DexImeRuntimeState,
    bridgeEditor: ImeEditorSnapshot,
    options: List<DexImeOption>,
    displayMode: Int,
    lockedImeId: String,
    muteHostOnCast: Boolean,
    hardKbdMode: Int,
    autoBridgeOnCast: Boolean,
    compact: Boolean,
    showDisplayModeSection: Boolean = true,
    onOpenSystemImeSettings: () -> Unit,
    onApplyConfig: (
        displayMode: Int,
        lockedImeId: String,
        muteHostOnCast: Boolean,
        hardKbdMode: Int,
        autoBridgeOnCast: Boolean,
        toastMsg: String,
    ) -> Unit,
) {
    val cardShape = RoundedCornerShape(13.dp)
    val sectionGap = if (compact) 8.dp else 10.dp

    Column(verticalArrangement = Arrangement.spacedBy(sectionGap)) {
        if (connected && imeState.synced) {
            LiveDaemonImeStatusCard(
                imeState = imeState,
                bridgeEditor = bridgeEditor,
                options = options,
                lockedImeId = lockedImeId,
                compact = compact,
                cardShape = cardShape,
            )
        }

        if (showDisplayModeSection) {
            ImeDisplayLocationCard(
                displayMode = displayMode,
                compact = compact,
                cardShape = cardShape,
                onSelectDisplayMode = { nextMode ->
                    onApplyConfig(
                        nextMode,
                        lockedImeId,
                        muteHostOnCast,
                        hardKbdMode,
                        autoBridgeOnCast,
                        "The input method display position has been switched: ${DexImeCatalog.displayModeTitle(nextMode)}",
                    )
                },
            )
        }

        LockedImeSelectorCard(
            imeState = imeState,
            options = options,
            lockedImeId = lockedImeId,
            compact = compact,
            cardShape = cardShape,
            onOpenSystemImeSettings = onOpenSystemImeSettings,
            onSelectLockedIme = { nextLockedId, toastMsg ->
                onApplyConfig(
                    displayMode,
                    nextLockedId,
                    muteHostOnCast,
                    hardKbdMode,
                    autoBridgeOnCast,
                    toastMsg,
                )
            },
        )
    }
}

@Composable
private fun LiveDaemonImeStatusCard(
    imeState: DexImeRuntimeState,
    bridgeEditor: ImeEditorSnapshot,
    options: List<DexImeOption>,
    lockedImeId: String,
    compact: Boolean,
    cardShape: RoundedCornerShape,
) {
    val activeLabel = DexImeCatalog.resolveLabel(imeState.currentImeId, options)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(OpalPalette.AccentBlue.copy(alpha = if (OpalPalette.isDark) 0.14f else 0.08f))
            .border(0.75.dp, OpalPalette.AccentBlue.copy(alpha = 0.28f), cardShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(
                text = "Current input method: $activeLabel",
                fontSize = if (compact) 11.5.sp else 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = OpalPalette.TextPrimary,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            OpalStatusBadge(
                label = DexImeCatalog.effectivePolicyBadge(imeState.effectiveWindowImePolicy),
                color = when (imeState.effectiveWindowImePolicy) {
                    BridgeProtocol.DisplayImePolicy.LOCAL -> OpalPalette.AccentEmerald
                    BridgeProtocol.DisplayImePolicy.HIDE -> OpalPalette.AccentAmber
                    else -> OpalPalette.TextSecondary
                },
            )
        }
        val lockSummary = when {
            imeState.yieldedToDisplay0 ->
                "Currently typing on the home screen of the phone, the input method has been temporarily returned to the original phone input method (clicking back to the DeX window will automatically take over)"
            imeState.bridgeImeActive && bridgeEditor.inputActive && bridgeEditor.acceptingText ->
                "The built-in direct screen projection channel is running · The input box has been bound (${bridgeEditor.packageName.ifEmpty {"窗口" }})"
            imeState.bridgeImeActive ->
                "The built-in screen projection direct transmission channel has taken effect · There are zero pop-up windows in this machine, and direct transmission does not pollute the clipboard (automatic recovery on exit)"
            imeState.imeLockApplied &&
                imeState.effectiveWindowImePolicy == BridgeProtocol.DisplayImePolicy.LOCAL ->
                "Locked $activeLabel · Will pop up in the current desktop/mirror screen (exit automatic recovery)"
            imeState.imeLockApplied ->
                "Locked $activeLabel · Currently returns to the home screen display of the mobile phone (exiting automatically restores the original input method)"
            lockedImeId.isNotBlank() && !imeState.dexSessionActive ->
                "Scheduled lock · Automatically switch after entering DeX or mirroring"
            lockedImeId.isNotBlank() && imeState.dexSessionActive ->
                "The lock is not effective (please confirm that the selected input method is enabled in the system)"
            else -> "The user system's default input method is currently maintained (the underlying cross-screen focus anti-preemption is in effect)"
        }
        val kbdNote = if (imeState.physicalKeyboardDetected) "· Physical/magnetic keyboard detected" else ""
        OpalText(
            text = "$lockSummary$kbdNote",
            fontSize = if (compact) 10.sp else 11.sp,
            color = OpalPalette.TextSecondary,
        )
    }
}

@Composable
private fun ImeDisplayLocationCard(
    displayMode: Int,
    compact: Boolean,
    cardShape: RoundedCornerShape,
    onSelectDisplayMode: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(OpalPalette.ChipFill)
            .border(0.75.dp, OpalPalette.BorderHairline, cardShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OpalText(
            text = "Input method display position",
            fontSize = if (compact) 11.5.sp else 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = OpalPalette.TextPrimary,
        )
        OpalSegmentedRow(
            options = listOf(
                DexImeCatalog.displayModeTitle(BridgeProtocol.DexImeDisplayMode.AUTO),
                DexImeCatalog.displayModeTitle(BridgeProtocol.DexImeDisplayMode.ALWAYS_LOCAL),
                DexImeCatalog.displayModeTitle(BridgeProtocol.DexImeDisplayMode.FALLBACK_HOST),
            ),
            selectedIndex = displayMode.coerceIn(
                BridgeProtocol.DexImeDisplayMode.AUTO,
                BridgeProtocol.DexImeDisplayMode.FALLBACK_HOST,
            ),
            onSelect = onSelectDisplayMode,
        )
        OpalText(
            text = DexImeCatalog.displayModeDescription(displayMode),
            fontSize = if (compact) 9.8.sp else 10.8.sp,
            color = OpalPalette.TextMuted,
        )
    }
}

@Composable
private fun LockedImeSelectorCard(
    imeState: DexImeRuntimeState,
    options: List<DexImeOption>,
    lockedImeId: String,
    compact: Boolean,
    cardShape: RoundedCornerShape,
    onOpenSystemImeSettings: () -> Unit,
    onSelectLockedIme: (lockedImeId: String, toastMsg: String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(OpalPalette.ChipFill)
            .border(0.75.dp, OpalPalette.BorderHairline, cardShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                OpalText(
                    text = "Input method mode (auto/locked)",
                    fontSize = if (compact) 11.5.sp else 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = OpalPalette.TextPrimary,
                )
                OpalText(
                    text = "Automatic: Use the peer input method for screencasting, and the local DeX and external screen directly adjust the local input method (WeChat input method is preferred)",
                    fontSize = if (compact) 9.8.sp else 10.8.sp,
                    color = OpalPalette.TextMuted,
                )
            }
            Spacer(Modifier.width(6.dp))
            OpalButton(
                label = "system keyboard",
                compact = true,
                filled = false,
                accent = OpalPalette.AccentBlue,
                onClick = onOpenSystemImeSettings,
            )
        }

        ImeRadioOptionRow(
            title = "Automatic (recommended)",
            subtitle = "Use the peer input method for screen mirroring · Directly adjust the native DeX and external screen capabilities of the native machine",
            selected = lockedImeId.isBlank(),
            isSystemCurrent = false,
            isBuiltInBridge = false,
            isRecommended = true,
            disabledWarning = false,
            compact = compact,
            onClick = { onSelectLockedIme("", "Switched to automatic input method mode") },
        )

        if (options.isEmpty()) {
            OpalText(
                text = "The enabled system input method has not been read yet. You can click \"System Keyboard\" in the upper right corner to check or refresh.",
                fontSize = 10.5.sp,
                color = OpalPalette.TextMuted,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        } else {
            options.forEach { opt ->
                Box(modifier = Modifier.fillMaxWidth().height(0.7.dp).background(OpalPalette.DividerColor))
                ImeRadioOptionRow(
                    title = opt.label,
                    subtitle = opt.packageName,
                    selected = lockedImeId == opt.id,
                    isSystemCurrent = imeState.synced && imeState.currentImeId == opt.id,
                    isBuiltInBridge = opt.isBuiltInBridge,
                    isRecommended = DexImeCatalog.isWeTypeIme(opt.id),
                    disabledWarning = !opt.enabledInSystem,
                    compact = compact,
                    onClick = {
                        onSelectLockedIme(opt.id, "Locked input method: ${opt.label} (exit automatic recovery)")
                    },
                )
            }
        }
    }
}

@Composable
private fun ImeRadioOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    isSystemCurrent: Boolean,
    isBuiltInBridge: Boolean,
    isRecommended: Boolean = false,
    disabledWarning: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val rowShape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(
                if (selected) {
                    OpalPalette.AccentBlue.copy(alpha = if (OpalPalette.isDark) 0.18f else 0.10f)
                } else {
                    Color.Transparent
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                OpalText(
                    text = title,
                    fontSize = if (compact) 12.sp else 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
                    maxLines = 1,
                )
                if (isRecommended) {
                    ImeTagChip("recommend", OpalPalette.AccentEmerald)
                }
                if (isBuiltInBridge) {
                    ImeTagChip("Screen projection channel", OpalPalette.AccentCyan)
                }
                if (isSystemCurrent) {
                    ImeTagChip("current", OpalPalette.AccentEmerald, bgAlpha = 0.14f)
                }
                if (disabledWarning) {
                    ImeTagChip("Not enabled", OpalPalette.AccentAmber)
                }
            }
            OpalText(
                text = subtitle,
                fontSize = if (compact) 9.8.sp else 10.8.sp,
                fontFamily = if (isBuiltInBridge) FontFamily.Default else FontFamily.Monospace,
                color = OpalPalette.TextMuted,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(if (selected) OpalPalette.AccentBlue else Color.Transparent)
                .border(
                    width = if (selected) 0.dp else 1.3.dp,
                    color = if (selected) OpalPalette.AccentBlue else OpalPalette.BorderSubtle,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                OpalText(
                    text = "✓",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun ImeTagChip(label: String, color: Color, bgAlpha: Float = 0.16f) {
    OpalText(
        text = label,
        fontSize = 9.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = bgAlpha))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

internal fun applyDexImeConfig(
    ctx: Context,
    connected: Boolean,
    displayMode: Int,
    lockedImeId: String,
    muteHostOnCast: Boolean,
    hardKbdMode: Int,
    autoBridgeOnCast: Boolean,
    successMessage: String,
) {
    BridgeClient.setDexImeConfigAsync(
        ctx = ctx,
        displayMode = displayMode,
        lockedImeId = lockedImeId,
        muteHostOnCast = muteHostOnCast,
        showWithHardKbd = hardKbdMode,
        autoBridgeImeOnCast = autoBridgeOnCast,
    ) { ok, _ ->
        val msg = when {
            !connected -> "The configuration has been saved and will automatically take effect after activating the guardian service."
            ok -> successMessage
            else -> "The configuration has been saved, but the synchronization daemon service failed. Please try again later."
        }
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }
}

internal fun openSystemImeSettingsFallback(ctx: Context) {
    try {
        ctx.startActivity(
            Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (_: Throwable) {
        Toast.makeText(ctx, "Unable to open system input method settings", Toast.LENGTH_SHORT).show()
    }
}
