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
enum class GamepadButtonRole { NORMAL, FIRE, RELOAD, ADS, AIM_JOYSTICK, TOGGLE_RECOIL, TOGGLE_STRAFE, SWITCH_PROFILE }
enum class GamepadButtonType { BUTTON, MOVEMENT_JOYSTICK, CAMERA_JOYSTICK }
enum class CameraMode { SWIPE, JOYSTICK }
enum class AimCurve { LINEAR, STANDARD, DYNAMIC, DYNAMIC_BOOST }

data class CameraConfig(
    var mode: CameraMode = CameraMode.SWIPE,
    var sensitivityX: Float = 1f,
    var sensitivityY: Float = 1f,
    var adsSensitivity: Float = 0.6f,
    var curve: AimCurve = AimCurve.STANDARD,
    var invertX: Boolean = false,
    var invertY: Boolean = false,
    var antiRecoil: Boolean = false,
    var antiRecoilSpeed: Float = 1f,
    var gyro: Boolean = false,
    var gyroSensitivity: Float = 1f,
    var adsKey: String = "TRIGGER_R2",
) {
    fun toJson() = JSONObject().apply {
        put("mode", mode.name); put("sx", sensitivityX.toDouble()); put("sy", sensitivityY.toDouble())
        put("ads", adsSensitivity.toDouble()); put("curve", curve.name)
        put("invX", invertX); put("invY", invertY)
        put("anti", antiRecoil); put("antiSpeed", antiRecoilSpeed.toDouble())
        put("gyro", gyro); put("gyroSens", gyroSensitivity.toDouble()); put("adsKey", adsKey)
    }
    companion object {
        fun fromJson(o: JSONObject) = CameraConfig(
            runCatching { CameraMode.valueOf(o.optString("mode", "SWIPE")) }.getOrDefault(CameraMode.SWIPE),
            o.optDouble("sx", 1.0).toFloat().coerceIn(.1f, 10f),
            o.optDouble("sy", 1.0).toFloat().coerceIn(.1f, 10f),
            o.optDouble("ads", 0.6).toFloat().coerceIn(.1f, 10f),
            runCatching { AimCurve.valueOf(o.optString("curve", "STANDARD")) }.getOrDefault(AimCurve.STANDARD),
            o.optBoolean("invX"), o.optBoolean("invY"),
            o.optBoolean("anti"), o.optDouble("antiSpeed", 1.0).toFloat().coerceIn(.1f, 20f),
            o.optBoolean("gyro"), o.optDouble("gyroSens", 1.0).toFloat().coerceIn(.1f, 10f),
            o.optString("adsKey", "TRIGGER_R2"),
        )
    }
}

data class JoystickConfig(
    var deadzone: Float = 0.08f,
    var outerDeadzone: Float = 0.95f,
    var radius: Float = 0.12f,
    var raaKeepAlive: Boolean = true,
    var jiggleStrafe: Boolean = false,
    var jiggleRandomPattern: Boolean = false,
    var jiggleHumanize: Boolean = false,
    var jiggleRandomness: Float = 0.35f,
    var jiggleSpeed: Float = 1f,
    var sprintThreshold: Float = 0.85f,
) {
    fun toJson() = JSONObject().apply {
        put("dz", deadzone.toDouble()); put("odz", outerDeadzone.toDouble()); put("radius", radius.toDouble())
        put("raa", raaKeepAlive); put("jiggle", jiggleStrafe)
        put("jiggleRandom", jiggleRandomPattern); put("jiggleHuman", jiggleHumanize)
        put("jiggleRnd", jiggleRandomness.toDouble()); put("jiggleSpeed", jiggleSpeed.toDouble())
        put("sprint", sprintThreshold.toDouble())
    }
    companion object {
        fun fromJson(o: JSONObject) = JoystickConfig(
            o.optDouble("dz", 0.08).toFloat().coerceIn(0f, 0.9f),
            o.optDouble("odz", 0.95).toFloat().coerceIn(0.1f, 1f),
            o.optDouble("radius", 0.12).toFloat().coerceIn(.02f, 1f),
            o.optBoolean("raa", true), o.optBoolean("jiggle"),
            o.optBoolean("jiggleRandom"), o.optBoolean("jiggleHuman"),
            o.optDouble("jiggleRnd", 0.35).toFloat().coerceIn(0f, 1f),
            o.optDouble("jiggleSpeed", 1.0).toFloat().coerceIn(.1f, 10f),
            o.optDouble("sprint", 0.85).toFloat().coerceIn(.1f, 1f),
        )
    }
}

data class GameSettings(
    var pollingRateHz: Int = 120,
    var hapticFeedback: Boolean = true,
    var hapticFire: Boolean = true,
    var hapticReload: Boolean = true,
    var hapticIntensity: Float = 0.8f,
    var cursorSpeed: Float = 1f,
    var aimRadius: Float = 0.12f,
    var aimDeadzone: Float = 0.15f,
) {
    fun toJson() = JSONObject().apply {
        put("hz", pollingRateHz); put("haptic", hapticFeedback)
        put("hFire", hapticFire); put("hReload", hapticReload)
        put("hIntensity", hapticIntensity.toDouble()); put("cursor", cursorSpeed.toDouble())
        put("aimR", aimRadius.toDouble()); put("aimDz", aimDeadzone.toDouble())
    }
    companion object {
        fun fromJson(o: JSONObject) = GameSettings(
            o.optInt("hz", 120).coerceIn(30, 500),
            o.optBoolean("haptic", true), o.optBoolean("hFire", true), o.optBoolean("hReload", true),
            o.optDouble("hIntensity", 0.8).toFloat().coerceIn(0f, 1f),
            o.optDouble("cursor", 1.0).toFloat().coerceIn(.25f, 5f),
            o.optDouble("aimR", 0.12).toFloat().coerceIn(.02f, 1f),
            o.optDouble("aimDz", 0.15).toFloat().coerceIn(0f, 1f),
        )
    }
}

data class GamepadButtonConfig(
    val id: String,
    var label: String,
    var gamepadKey: String,
    var x: Float,
    var y: Float,
    var radius: Float = 0.05f,
    var mode: GamepadButtonMode = GamepadButtonMode.HOLD,
    var rapidHz: Int = 14,
    var role: GamepadButtonRole = GamepadButtonRole.NORMAL,
    var comboKey: String = "",
    var rapidJitter: Float = 0f,
    var type: GamepadButtonType = GamepadButtonType.BUTTON,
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
        put("role", role.name)
        put("combo", comboKey)
        put("jitter", rapidJitter.toDouble())
        put("type", type.name)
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
            role = runCatching { GamepadButtonRole.valueOf(o.optString("role", "NORMAL")) }
                .getOrDefault(GamepadButtonRole.NORMAL),
            comboKey = o.optString("combo", ""),
            rapidJitter = o.optDouble("jitter", 0.0).toFloat().coerceIn(0f, 1f),
            type = runCatching { GamepadButtonType.valueOf(o.optString("type", "BUTTON")) }
                .getOrDefault(GamepadButtonType.BUTTON),
        )
    }
}

data class GamepadAppProfile(
    val packageName: String,
    var label: String = packageName,
    var enabled: Boolean = true,
    val buttons: MutableList<GamepadButtonConfig> = mutableListOf(),
    var camera: CameraConfig = CameraConfig(),
    var joystick: JoystickConfig = JoystickConfig(),
    var settings: GameSettings = GameSettings(),
) {
    fun deepCopy() = GamepadAppProfile(packageName, label, enabled,
        buttons.map { it.copy() }.toMutableList(), camera.copy(), joystick.copy(), settings.copy())

    fun toJson() = JSONObject().apply {
        put("package", packageName)
        put("label", label)
        put("enabled", enabled)
        put("buttons", JSONArray().apply { buttons.forEach { put(it.toJson()) } })
        put("camera", camera.toJson())
        put("joystick", joystick.toJson())
        put("settings", settings.toJson())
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
                buttons.toMutableList(),
                CameraConfig.fromJson(o.optJSONObject("camera") ?: JSONObject()),
                JoystickConfig.fromJson(o.optJSONObject("joystick") ?: JSONObject()),
                GameSettings.fromJson(o.optJSONObject("settings") ?: JSONObject()))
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

    private fun payload(profile: GamepadAppProfile): String = buildString {
        val c = profile.camera
        append("C,${c.mode.ordinal},${c.sensitivityX},${c.sensitivityY},${c.adsSensitivity},${c.curve.ordinal},")
        append("${if (c.invertX) 1 else 0},${if (c.invertY) 1 else 0},")
        append("${if (c.antiRecoil) 1 else 0},${c.antiRecoilSpeed},")
        append("${if (c.gyro) 1 else 0},${c.gyroSensitivity},${c.adsKey}\n")
        val j = profile.joystick
        append("J,${j.deadzone},${j.outerDeadzone},${j.radius},")
        append("${if (j.raaKeepAlive) 1 else 0},${if (j.jiggleStrafe) 1 else 0},")
        append("${if (j.jiggleRandomPattern) 1 else 0},${if (j.jiggleHumanize) 1 else 0},")
        append("${j.jiggleRandomness},${j.jiggleSpeed},${j.sprintThreshold}\n")
        val s = profile.settings
        append("S,${s.pollingRateHz},${if (s.hapticFeedback) 1 else 0},")
        append("${if (s.hapticFire) 1 else 0},${if (s.hapticReload) 1 else 0},${s.hapticIntensity},")
        append("${s.cursorSpeed},${s.aimRadius},${s.aimDeadzone}\n")
        profile.buttons.forEach { b ->
            append("B,${b.gamepadKey},${b.x},${b.y},${b.radius},${b.mode.ordinal},${b.rapidHz},")
            append("${b.role.ordinal},${b.comboKey.replace(',', ';')},${b.rapidJitter},${b.type.ordinal}\n")
        }
    }

    private fun push(ctx: Context?, pkg: String) {
        if (ctx != null && mutableProfiles.value.values.any { it.camera.gyro }) {
            GamepadGyroBridge.ensureStarted(ctx)
        }
        io.github.lengsukq.opaldesk.BridgeClient.setGamepadMappingAsync(
            pkg, mutableProfiles.value[pkg]?.let(::payload).orEmpty())
    }

    /** Sensible PS4/DualShock layout: face buttons, shoulders, triggers, D-pad and both sticks. */
    private fun defaultButtons(): MutableList<GamepadButtonConfig> {
        val keys = listOf(
            "BUTTON_A" to (0.74f to 0.66f),
            "BUTTON_B" to (0.82f to 0.58f),
            "BUTTON_X" to (0.66f to 0.58f),
            "BUTTON_Y" to (0.74f to 0.50f),
            "BUTTON_L1" to (0.14f to 0.14f),
            "BUTTON_R1" to (0.86f to 0.14f),
            "TRIGGER_L2" to (0.14f to 0.06f),
            "TRIGGER_R2" to (0.86f to 0.06f),
            "HAT_UP" to (0.24f to 0.50f),
            "HAT_DOWN" to (0.24f to 0.66f),
            "HAT_LEFT" to (0.16f to 0.58f),
            "HAT_RIGHT" to (0.32f to 0.58f),
            "BUTTON_START" to (0.56f to 0.90f),
            "BUTTON_SELECT" to (0.44f to 0.90f),
            "BUTTON_PADDLE1" to (0.10f to 0.80f),
            "BUTTON_PADDLE2" to (0.20f to 0.86f),
            "BUTTON_PADDLE3" to (0.80f to 0.86f),
            "BUTTON_PADDLE4" to (0.90f to 0.80f),
        )
        val out = keys.mapIndexed { i, (key, pos) ->
            GamepadButtonConfig("default_$i", key.removePrefix("BUTTON_"), key, pos.first, pos.second)
        }.toMutableList()
        out.add(GamepadButtonConfig("movement_stick", "Movement stick", "LEFT_STICK", 0.20f, 0.72f,
            radius = 0.10f, role = GamepadButtonRole.AIM_JOYSTICK,
            type = GamepadButtonType.MOVEMENT_JOYSTICK))
        out.add(GamepadButtonConfig("camera_stick", "Camera stick", "RIGHT_STICK", 0.74f, 0.68f,
            radius = 0.12f, type = GamepadButtonType.CAMERA_JOYSTICK))
        return out
    }

    fun addApp(ctx: Context?, pkg: String, label: String): GamepadAppProfile {
        val existing = mutableProfiles.value[pkg]
        if (existing != null) return existing
        val profile = GamepadAppProfile(pkg, label.ifEmpty { pkg }, buttons = defaultButtons())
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
