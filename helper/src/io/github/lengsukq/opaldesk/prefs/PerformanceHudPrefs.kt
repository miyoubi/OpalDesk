package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

enum class HudCorner(val id: Int) {
    TOP_LEFT(0),
    TOP_RIGHT(1),
    BOTTOM_LEFT(2),
    BOTTOM_RIGHT(3);

    companion object {
        fun fromId(id: Int): HudCorner = entries.firstOrNull { it.id == id } ?: TOP_RIGHT
    }
}

enum class HudScale(val id: Int, val factor: Float) {
    COMPACT(0, 0.85f),
    STANDARD(1, 1.0f),
    LARGE(2, 1.18f);

    companion object {
        fun fromId(id: Int): HudScale = entries.firstOrNull { it.id == id } ?: STANDARD
    }
}

enum class FpsTargetMode(val id: Int) {
    COMPOSITOR(0),
    FOCUSED_WINDOW(1),
    SPECIFIC_APP(2);

    companion object {
        fun fromId(id: Int): FpsTargetMode = entries.firstOrNull { it.id == id } ?: FOCUSED_WINDOW
    }
}

data class PerformanceHudConfig(
    val enabled: Boolean = false,
    val corner: HudCorner = HudCorner.TOP_RIGHT,
    val dragOffsetXdp: Float = 0f,
    val dragOffsetYdp: Float = 0f,
    val opacity: Float = 0.82f,
    val scale: HudScale = HudScale.STANDARD,
    val refreshIntervalMs: Int = 1000,
    val touchPassThrough: Boolean = false,
    val fpsTargetMode: FpsTargetMode = FpsTargetMode.FOCUSED_WINDOW,
    val pinnedAppPackage: String = "",
    val pinnedAppLabel: String = "",
    val showDeviceSpecs: Boolean = true,
    val showFpsAndGraph: Boolean = true,
    val showCpuCores: Boolean = true,
    val showGpu: Boolean = true,
    val showTemperatures: Boolean = true,
    val showMemory: Boolean = true,
    val showBatteryPower: Boolean = true,
    val showDdrSpeed: Boolean = true,
) {
    fun toJsonString(): String = JSONObject().apply {
        put("enabled", enabled)
        put("corner", corner.id)
        put("dragX", dragOffsetXdp.toDouble())
        put("dragY", dragOffsetYdp.toDouble())
        put("opacity", opacity.toDouble())
        put("scale", scale.id)
        put("refreshMs", refreshIntervalMs)
        put("passThrough", touchPassThrough)
        put("fpsMode", fpsTargetMode.id)
        put("pinnedPkg", pinnedAppPackage)
        put("pinnedLabel", pinnedAppLabel)
        put("showSpecs", showDeviceSpecs)
        put("showFps", showFpsAndGraph)
        put("showCpu", showCpuCores)
        put("showGpu", showGpu)
        put("showTemp", showTemperatures)
        put("showMem", showMemory)
        put("showBat", showBatteryPower)
        put("showDdr", showDdrSpeed)
    }.toString()

    companion object {
        fun fromJsonString(raw: String?): PerformanceHudConfig {
            if (raw.isNullOrBlank()) return PerformanceHudConfig()
            return runCatching {
                val j = JSONObject(raw)
                PerformanceHudConfig(
                    enabled = j.optBoolean("enabled", false),
                    corner = HudCorner.fromId(j.optInt("corner", HudCorner.TOP_RIGHT.id)),
                    dragOffsetXdp = j.optDouble("dragX", 0.0).toFloat().coerceIn(-1200f, 1200f),
                    dragOffsetYdp = j.optDouble("dragY", 0.0).toFloat().coerceIn(-1200f, 1200f),
                    opacity = j.optDouble("opacity", 0.82).toFloat().coerceIn(0.35f, 0.96f),
                    scale = HudScale.fromId(j.optInt("scale", HudScale.STANDARD.id)),
                    refreshIntervalMs = j.optInt("refreshMs", 1000).let {
                        when {
                            it <= 500 -> 500
                            it >= 2000 -> 2000
                            else -> 1000
                        }
                    },
                    touchPassThrough = j.optBoolean("passThrough", false),
                    fpsTargetMode = FpsTargetMode.fromId(j.optInt("fpsMode", FpsTargetMode.FOCUSED_WINDOW.id)),
                    pinnedAppPackage = j.optString("pinnedPkg", ""),
                    pinnedAppLabel = j.optString("pinnedLabel", ""),
                    showDeviceSpecs = j.optBoolean("showSpecs", true),
                    showFpsAndGraph = j.optBoolean("showFps", true),
                    showCpuCores = j.optBoolean("showCpu", true),
                    showGpu = j.optBoolean("showGpu", true),
                    showTemperatures = j.optBoolean("showTemp", true),
                    showMemory = j.optBoolean("showMem", true),
                    showBatteryPower = j.optBoolean("showBat", true),
                    showDdrSpeed = j.optBoolean("showDdr", true),
                )
            }.getOrDefault(PerformanceHudConfig())
        }
    }
}

internal object PerformanceHudPrefs {
    private const val PREF_FILE = "opaldesk_prefs"
    private const val KEY_HUD_CONFIG = "performance_hud_config_v1"

    private val _configFlow = MutableStateFlow(PerformanceHudConfig())
    val configFlow: StateFlow<PerformanceHudConfig> = _configFlow.asStateFlow()

    @Volatile
    private var hydrated = false

    fun hydrate(ctx: Context?): PerformanceHudConfig {
        val prefs = prefs(ctx) ?: return _configFlow.value
        val parsed = PerformanceHudConfig.fromJsonString(prefs.getString(KEY_HUD_CONFIG, null))
        _configFlow.value = parsed
        hydrated = true
        return parsed
    }

    fun observe(ctx: Context): StateFlow<PerformanceHudConfig> {
        if (!hydrated) hydrate(ctx)
        return configFlow
    }

    fun update(ctx: Context?, transform: (PerformanceHudConfig) -> PerformanceHudConfig) {
        val current = if (!hydrated && ctx != null) hydrate(ctx) else _configFlow.value
        val next = transform(current)
        _configFlow.value = next
        hydrated = true
        prefs(ctx)?.edit()?.putString(KEY_HUD_CONFIG, next.toJsonString())?.apply()
    }

    private fun prefs(ctx: Context?): SharedPreferences? =
        ctx?.applicationContext?.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    private const val KEY = "performance_hud_apps"
    private val enabled = MutableStateFlow<Set<String>>(emptySet())
    val enabledApps = enabled.asStateFlow()

    fun hydrate(prefs: SharedPreferences) {
        enabled.value = prefs.getStringSet(KEY, emptySet()).orEmpty().toSet()
    }

    @Synchronized
    fun setEnabled(ctx: Context, pkg: String, value: Boolean) {
        val prefs = AppPrefs.sharedPrefs(ctx) ?: return
        val next = prefs.getStringSet(KEY, emptySet()).orEmpty().toMutableSet()
        if (value) {
            if (next.size >= 512 && pkg !in next) return
            next.add(pkg)
        } else next.remove(pkg)
        prefs.edit().putStringSet(KEY, next.toSet()).apply()
        enabled.value = next.toSet()
    }
}
