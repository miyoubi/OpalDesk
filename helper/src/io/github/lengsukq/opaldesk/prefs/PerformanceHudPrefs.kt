package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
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

enum class HudTitlePrimary(val id: Int) {
    APP(0),
    CHIPSET(1);

    companion object {
        fun fromId(id: Int): HudTitlePrimary = entries.firstOrNull { it.id == id } ?: CHIPSET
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

data class PerformanceHudConfig(
    val enabled: Boolean = false,
    val corner: HudCorner = HudCorner.TOP_RIGHT,
    val dragOffsetXdp: Float = 0f,
    val dragOffsetYdp: Float = 0f,
    val opacity: Float = 0.82f,
    val scale: HudScale = HudScale.STANDARD,
    val refreshIntervalMs: Int = 250,
    val touchPassThrough: Boolean = false,
    val rootTelemetry: Boolean? = null, // null = follow daemon root-enhanced state
    val enabledApps: Set<String> = emptySet(),
    val showAppTitle: Boolean = true,
    val showChipsetTitle: Boolean = true,
    val titlePrimary: HudTitlePrimary = HudTitlePrimary.CHIPSET,
    val showDeviceSpecs: Boolean = true,
    val showFpsAndGraph: Boolean = true,
    val showCpuCores: Boolean = true,
    val clusterCores: Boolean = true,
    val showGpu: Boolean = true,
    val showTemperatures: Boolean = true,
    val showDdrTemp: Boolean = false,
    val showCamTemp: Boolean = false,
    val showMemory: Boolean = true,
    val showBatteryPower: Boolean = true,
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
        rootTelemetry?.let { put("rootTelemetry", it) }
        put("apps", JSONArray().apply { enabledApps.sorted().forEach { put(it) } })
        put("showAppTitle", showAppTitle)
        put("showChipset", showChipsetTitle)
        put("titlePrimary", titlePrimary.id)
        put("showSpecs", showDeviceSpecs)
        put("showFps", showFpsAndGraph)
        put("showCpu", showCpuCores)
        put("clusterCores", clusterCores)
        put("showGpu", showGpu)
        put("showTemp", showTemperatures)
        put("showDdrTemp", showDdrTemp)
        put("showCamTemp", showCamTemp)
        put("showMem", showMemory)
        put("showBat", showBatteryPower)
    }.toString()

    companion object {
        fun fromJsonString(raw: String?): PerformanceHudConfig {
            if (raw.isNullOrBlank()) return PerformanceHudConfig()
            return runCatching {
                val j = JSONObject(raw)
                val apps = j.optJSONArray("apps")
                // Old offsets were relative to the full compositor canvas; they are invalid inside a window.
                val legacyConfig = apps == null
                val monitoredApps = if (apps != null) {
                    (0 until apps.length()).mapNotNull { apps.optString(it, "").takeIf { s -> s.isNotBlank() } }.toSet()
                } else {
                    // Migrate the old single pinned app from the first HUD revision.
                    j.optString("pinnedPkg", "").takeIf { it.isNotBlank() }?.let(::setOf) ?: emptySet()
                }
                PerformanceHudConfig(
                    enabled = j.optBoolean("enabled", false),
                    corner = HudCorner.fromId(j.optInt("corner", HudCorner.TOP_RIGHT.id)),
                    dragOffsetXdp = if (legacyConfig) 0f else j.optDouble("dragX", 0.0).toFloat().coerceIn(-1200f, 1200f),
                    dragOffsetYdp = if (legacyConfig) 0f else j.optDouble("dragY", 0.0).toFloat().coerceIn(-1200f, 1200f),
                    opacity = j.optDouble("opacity", 0.82).toFloat().coerceIn(0.35f, 0.96f),
                    scale = HudScale.fromId(j.optInt("scale", HudScale.STANDARD.id)),
                    refreshIntervalMs = j.optInt("refreshMs", 250).let {
                        when {
                            it <= 250 -> 250
                            it <= 500 -> 500
                            it >= 2000 -> 2000
                            else -> 1000
                        }
                    },
                    touchPassThrough = j.optBoolean("passThrough", false),
                    rootTelemetry = if (j.has("rootTelemetry")) j.optBoolean("rootTelemetry", false) else null,
                    enabledApps = monitoredApps,
                    showAppTitle = j.optBoolean("showAppTitle", true),
                    showChipsetTitle = j.optBoolean("showChipset", true),
                    titlePrimary = HudTitlePrimary.fromId(j.optInt("titlePrimary", HudTitlePrimary.CHIPSET.id)),
                    showDeviceSpecs = j.optBoolean("showSpecs", true),
                    showFpsAndGraph = j.optBoolean("showFps", true),
                    showCpuCores = j.optBoolean("showCpu", true),
                    clusterCores = j.optBoolean("clusterCores", true),
                    showGpu = j.optBoolean("showGpu", true),
                    showTemperatures = j.optBoolean("showTemp", true),
                    showDdrTemp = j.optBoolean("showDdrTemp", false),
                    showCamTemp = j.optBoolean("showCamTemp", false),
                    showMemory = j.optBoolean("showMem", true),
                    showBatteryPower = j.optBoolean("showBat", true),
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
        _upstreamEnabled.value = parsed.enabledApps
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
        _upstreamEnabled.value = next.enabledApps
        hydrated = true
        prefs(ctx)?.edit()?.putString(KEY_HUD_CONFIG, next.toJsonString())?.apply()
    }

    private fun prefs(ctx: Context?): SharedPreferences? =
        ctx?.applicationContext?.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    private const val UPSTREAM_ENABLED_KEY = "performance_hud_apps"
    private val _upstreamEnabled = MutableStateFlow<Set<String>>(emptySet())
    val enabledApps: StateFlow<Set<String>> = _upstreamEnabled.asStateFlow()

    fun hydrate(prefs: SharedPreferences) {
        _upstreamEnabled.value = prefs.getStringSet(UPSTREAM_ENABLED_KEY, emptySet()).orEmpty().toSet()
    }

    fun setEnabled(ctx: Context, pkg: String, value: Boolean) {
        val prefs = AppPrefs.sharedPrefs(ctx) ?: return
        val next = prefs.getStringSet(UPSTREAM_ENABLED_KEY, emptySet()).orEmpty().toMutableSet()
        if (value) {
            if (next.size >= 512 && pkg !in next) return
            next.add(pkg)
        } else next.remove(pkg)
        prefs.edit().putStringSet(UPSTREAM_ENABLED_KEY, next.toSet()).apply()
        _upstreamEnabled.value = next.toSet()
        update(ctx) { it.copy(enabledApps = next.toSet()) }
    }
}
