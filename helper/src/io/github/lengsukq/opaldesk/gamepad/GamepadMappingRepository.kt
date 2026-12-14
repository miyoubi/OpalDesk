package io.github.lengsukq.opaldesk.gamepad

import android.content.Context
import android.content.SharedPreferences
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.setGamepadMappingAsync
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class GamepadButtonMode { HOLD, TAP, RAPID_FIRE }

data class GamepadButtonConfig(
    val id: String,
    var label: String,
    var gamepadKey: String,
    var x: Float,
    var y: Float,
    var radius: Float = 0.05f,
    var mode: GamepadButtonMode = GamepadButtonMode.HOLD,
    var rapidHz: Int = 14,
) {
    fun toJson() = JSONObject().apply {
        put("id", id)
        put("label", label)
        put("key", gamepadKey)
        put("x", x.toDouble())
        put("y", y.toDouble())
        put("radius", radius.toDouble())
        put("mode", mode.name)
        put("rapidHz", rapidHz)
    }

    companion object {
        fun fromJson(o: JSONObject) = GamepadButtonConfig(
            id = o.optString("id"),
            label = o.optString("label", "Button"),
            gamepadKey = o.optString("key", "BUTTON_A"),
            x = o.optDouble("x", 0.5).toFloat(),
            y = o.optDouble("y", 0.5).toFloat(),
            radius = o.optDouble("radius", 0.05).toFloat().coerceIn(0.02f, 0.2f),
            mode = runCatching { GamepadButtonMode.valueOf(o.optString("mode", "HOLD")) }
                .getOrDefault(GamepadButtonMode.HOLD),
            rapidHz = o.optInt("rapidHz", 14).coerceIn(4, 30),
        )
    }
}

data class GamepadAppProfile(
    val packageName: String,
    var label: String = packageName,
    var enabled: Boolean = true,
    val buttons: MutableList<GamepadButtonConfig> = mutableListOf(),
) {
    fun deepCopy() = GamepadAppProfile(packageName, label, enabled, buttons.map { it.copy() }.toMutableList())

    fun toJson() = JSONObject().apply {
        put("package", packageName)
        put("label", label)
        put("enabled", enabled)
        put("buttons", JSONArray().apply { buttons.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JSONObject): GamepadAppProfile? {
            val pkg = o.optString("package").takeIf { it.isNotEmpty() } ?: return null
            val buttons = JSONArray().run {
                val arr = o.optJSONArray("buttons") ?: JSONArray()
                (0 until arr.length()).mapNotNull { runCatching { arr.getJSONObject(it) }.getOrNull() }
                    .map { GamepadButtonConfig.fromJson(it) }
            }
            return GamepadAppProfile(pkg, o.optString("label", pkg), o.optBoolean("enabled", true),
                buttons.toMutableList())
        }
    }
}

/** Per-app gamepad mappings, persisted in the shared OpalDesk preferences. */
object GamepadMappingRepository {
    private const val KEY_PROFILES = "gamepad_app_profiles_v1"
    private val mutableProfiles = MutableStateFlow<Map<String, GamepadAppProfile>>(emptyMap())
    val profiles: StateFlow<Map<String, GamepadAppProfile>> = mutableProfiles.asStateFlow()

    fun hydrate(p: SharedPreferences) {
        val raw = p.getString(KEY_PROFILES, null) ?: return
        val parsed = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                runCatching { arr.getJSONObject(i) }.getOrNull()?.let { GamepadAppProfile.fromJson(it) }
            }.associateBy { it.packageName }
        }.getOrDefault(emptyMap())
        mutableProfiles.value = parsed
    }

    private fun persist(ctx: Context?) {
        val json = JSONArray().apply { mutableProfiles.value.values.forEach { put(it.toJson()) } }.toString()
        AppPrefs.sharedPrefs(ctx)?.edit()?.putString(KEY_PROFILES, json)?.apply()
    }

    private fun payload(profile: GamepadAppProfile): String = profile.buttons.joinToString("\n") { b ->
        listOf(b.gamepadKey, b.x, b.y, b.radius, b.mode.ordinal, b.rapidHz).joinToString(",")
    }

    private fun push(ctx: Context?, pkg: String) {
        io.github.lengsukq.opaldesk.BridgeClient.setGamepadMappingAsync(
            pkg, mutableProfiles.value[pkg]?.let(::payload).orEmpty())
    }

    fun addApp(ctx: Context?, pkg: String, label: String): GamepadAppProfile {
        val existing = mutableProfiles.value[pkg]
        if (existing != null) return existing
        val profile = GamepadAppProfile(pkg, label.ifEmpty { pkg })
        mutableProfiles.value = mutableProfiles.value + (pkg to profile)
        persist(ctx)
        push(ctx, pkg)
        return profile
    }

    fun removeApp(ctx: Context?, pkg: String) {
        mutableProfiles.value = mutableProfiles.value - pkg
        persist(ctx)
        push(ctx, pkg)
    }

    fun update(ctx: Context?, pkg: String, transform: (GamepadAppProfile) -> GamepadAppProfile) {
        val current = mutableProfiles.value[pkg] ?: return
        mutableProfiles.value = mutableProfiles.value + (pkg to transform(current.deepCopy()).copy(packageName = pkg))
        persist(ctx)
        push(ctx, pkg)
    }

    operator fun get(pkg: String): GamepadAppProfile? = mutableProfiles.value[pkg]
}
