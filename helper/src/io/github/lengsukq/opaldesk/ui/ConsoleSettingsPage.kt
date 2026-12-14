package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.ConsoleSectionKeys as Keys
import io.github.lengsukq.opaldesk.search.SpotlightItem

internal enum class ConsoleSettingsPage(val zh: String, val en: String, vararg val sections: String) {
    DESKTOP("Desktop and startup", "Desktop & startup", Keys.STARTUP_APPS, Keys.SLOTS_AUTO_LAYOUT),
    MEDIA("Audio and media", "Audio & media", Keys.AUDIO_MEDIA),
    COMPANION("Notifications and device collaboration", "Notifications & devices", Keys.NOTIFICATIONS_COMPANION),
    CONNECT("USB tethering", "USB tethering", Keys.USB_TETHER_BETA),
    LANGUAGE("language", "Language", Keys.LANGUAGE),
    ADVANCED("Advanced settings and automation", "Advanced & automation", Keys.ENGINE_LOWLEVEL, Keys.AUTOMATION),
    MAINTENANCE("Diagnosis and maintenance", "Diagnostics & maintenance", Keys.MAINTENANCE),
    ABOUT("About and updates", "About & updates", Keys.APP_UPDATE_GUIDE);

    fun title(isZh: Boolean) = if (isZh) zh else en

    companion object {
        fun forSection(key: String) = entries.firstOrNull { key in it.sections }
    }
}

@Composable
internal fun SettingsLink(
    icon: ChromeGlyph,
    label: String,
    summary: String = "",
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(OpalShapes.control)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(32.dp).clip(OpalShapes.control).background(OpalPalette.AccentBlue.copy(alpha = .11f)),
            contentAlignment = Alignment.Center) {
            OpalGlyphIcon(icon, OpalPalette.AccentBlue, 18.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            OpalText(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (summary.isNotBlank()) OpalText(summary, fontSize = 12.sp, color = OpalPalette.TextSecondary)
        }
        if (icon != ChromeGlyph.BACK) OpalText("›", fontSize = 20.sp, color = OpalPalette.TextMuted)
    }
}

internal fun SpotlightItem.withSettingsDestination(zh: Boolean): SpotlightItem {
    val key = sectionKey ?: return this
    val page = ConsoleSettingsPage.forSection(key)
    val english = when (key) {
        Keys.STARTUP_APPS -> "Startup & app list"
        Keys.SLOTS_AUTO_LAYOUT -> "Profiles & automatic layout"
        Keys.ENGINE_LOWLEVEL -> "Input routing & display limits"
        Keys.AUTOMATION -> "MCP automation"
        Keys.MAINTENANCE -> "Close windows, stop engine or uninstall"
        Keys.AUDIO_MEDIA -> "Audio routing, microphone & camera"
        Keys.NOTIFICATIONS_COMPANION -> "Notifications, calls & Bluetooth"
        Keys.APP_UPDATE_GUIDE -> "Updates, guides & FAQ"
        Keys.LANGUAGE -> "Language"
        Keys.USB_TETHER_BETA -> "USB tethering (Beta)"
        Keys.FPS_DPI -> "Frame rate, DPI & display quality"
        Keys.CUSTOM_RESOLUTION -> "Custom resolution"
        Keys.PER_APP_DPI -> "Per-app DPI"
        Keys.PERIPHERALS_WALLPAPER -> "Peripherals & wallpaper"
        Keys.EXTERNAL_DISPLAY -> "External display"
        Keys.APPEARANCE -> "Appearance"
        Keys.DEX_IME -> "Keyboard & input method"
        Keys.KEYBOARD_SHORTCUTS -> "Keyboard shortcuts"
        else -> return this
    }
    val path = if (page == null) {
        if (zh) "Display and peripherals" else "Display & peripherals"
    } else if (zh) "Settings › ${page.zh}" else "Settings › ${page.en}"
    return copy(
        title = if (zh) title else english,
        subtitle = if (zh) "$path · $subtitle" else path,
        badge = if (zh || badge.all { it.code < 128 }) badge else "",
        keywords = keywords + listOf(title, english, page?.zh.orEmpty(), page?.en.orEmpty()).filter { it.isNotEmpty() },
    )
}
