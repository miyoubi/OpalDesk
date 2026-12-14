package io.github.lengsukq.opaldesk.gamepad

import android.content.Context
import android.content.SharedPreferences
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.setGamepadMappingAsync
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
enum class GyroActivation { LT, ALWAYS }

data class GamepadButtonConfig(
    val id: String,
    var label: String,
    var gamepadButton: String,
    var x: Float,
    var y: Float,
    var radius: Float = 0.04f,
    var mode: GamepadButtonMode = GamepadButtonMode.HOLD,
    var role: GamepadButtonRole = GamepadButtonRole.NORMAL,
    var rapidFireRateHz: Int = 14,
    var rapidFireJitter: Float = 0f,
    var type: GamepadButtonType = GamepadButtonType.BUTTON,
) {
    val gamepadKey: String get() = gamepadButton

    fun toJson() = JSONObject().apply {
        put("id", id); put("label", label); put("key", gamepadButton)
        put("x", x.toDouble()); put("y", y.toDouble()); put("radius", radius.toDouble())
        put("mode", mode.name); put("role", role.name)
        put("rate", rapidFireRateHz); put("jitter", rapidFireJitter.toDouble())
        put("type", type.name)
    }

    companion object {
        fun fromJson(o: JSONObject) = GamepadButtonConfig(
            o.optString("id"), o.optString("label", "Button"), o.optString("key", "BUTTON_A"),
            o.optDouble("x", 0.5).toFloat(), o.optDouble("y", 0.5).toFloat(),
            o.optDouble("radius", 0.04).toFloat().coerceIn(0.01f, 1f),
            runCatching { GamepadButtonMode.valueOf(o.optString("mode", "HOLD")) }.getOrDefault(GamepadButtonMode.HOLD),
            runCatching { GamepadButtonRole.valueOf(o.optString("role", "NORMAL")) }.getOrDefault(GamepadButtonRole.NORMAL),
            o.optInt("rate", 14).coerceIn(4, 30),
            o.optDouble("jitter", 0.0).toFloat().coerceIn(0f, 1f),
            runCatching { GamepadButtonType.valueOf(o.optString("type", "BUTTON")) }.getOrDefault(GamepadButtonType.BUTTON),
        )
    }
}

data class CameraConfig(
    var enabled: Boolean = true,
    var mode: CameraMode = CameraMode.SWIPE,
    var joystickRadius: Float = 0.12f,
    var rectX1: Float = 0.50f, var rectY1: Float = 0.15f,
    var rectX2: Float = 0.98f, var rectY2: Float = 0.90f,
    var sensitivityX: Float = 1f, var sensitivityY: Float = 0.9f,
    var deadzone: Float = 0.08f, var outerDeadzone: Float = 0.95f,
    var smoothing: Float = 0.20f, var acceleration: Float = 1.25f,
    var flickBoost: Float = 2.5f, var flickThreshold: Float = 0.80f,
    var flickAdsSafety: Boolean = true,
    var responseCurve: AimCurve = AimCurve.DYNAMIC_BOOST,
    var adsSensitivityMultiplier: Float = 0.75f,
    var adsSensitivityEnabled: Boolean = true,
    var invertX: Boolean = false, var invertY: Boolean = false,
    var antiRecoilEnabled: Boolean = false, var antiRecoilSpeed: Float = 1f,
    var antiRecoilAdsOnly: Boolean = false, var maxStepPixels: Float = 55f,
    var gyroEnabled: Boolean = false, var gyroActivation: GyroActivation = GyroActivation.LT,
    var gyroSensitivity: Float = 1f, var gyroSmoothing: Float = 0.3f,
) {
    val antiRecoil: Boolean get() = antiRecoilEnabled
    val gyro: Boolean get() = gyroEnabled
    val curve: AimCurve get() = responseCurve
    val adsSensitivity: Float get() = adsSensitivityMultiplier

    val gyroApplies: Boolean get() = enabled && gyroEnabled && mode == CameraMode.SWIPE

    fun toJson() = JSONObject().apply {
        put("enabled", enabled); put("mode", mode.name); put("joyR", joystickRadius.toDouble())
        put("x1", rectX1.toDouble()); put("y1", rectY1.toDouble())
        put("x2", rectX2.toDouble()); put("y2", rectY2.toDouble())
        put("sx", sensitivityX.toDouble()); put("sy", sensitivityY.toDouble())
        put("dz", deadzone.toDouble()); put("odz", outerDeadzone.toDouble())
        put("smooth", smoothing.toDouble()); put("accel", acceleration.toDouble())
        put("boost", flickBoost.toDouble()); put("flick", flickThreshold.toDouble())
        put("safety", flickAdsSafety); put("curve", responseCurve.name)
        put("ads", adsSensitivityMultiplier.toDouble()); put("adsOn", adsSensitivityEnabled)
        put("invX", invertX); put("invY", invertY)
        put("anti", antiRecoilEnabled); put("antiSpeed", antiRecoilSpeed.toDouble())
        put("antiAds", antiRecoilAdsOnly); put("maxStep", maxStepPixels.toDouble())
        put("gyro", gyroEnabled); put("gyroAct", gyroActivation.name)
        put("gyroSens", gyroSensitivity.toDouble()); put("gyroSmooth", gyroSmoothing.toDouble())
    }

    companion object {
        fun fromJson(o: JSONObject) = CameraConfig(
            o.optBoolean("enabled", true),
            runCatching { CameraMode.valueOf(o.optString("mode", "SWIPE")) }.getOrDefault(CameraMode.SWIPE),
            o.optDouble("joyR", .12).toFloat().coerceIn(.02f, 1f),
            o.optDouble("x1", .50).toFloat(), o.optDouble("y1", .15).toFloat(),
            o.optDouble("x2", .98).toFloat(), o.optDouble("y2", .90).toFloat(),
            o.optDouble("sx", 1.0).toFloat().coerceIn(.1f, 10f), o.optDouble("sy", .9).toFloat().coerceIn(.1f, 10f),
            o.optDouble("dz", .08).toFloat().coerceIn(0f, .9f), o.optDouble("odz", .95).toFloat().coerceIn(.1f, 1f),
            o.optDouble("smooth", .2).toFloat().coerceIn(0f, .9f), o.optDouble("accel", 1.25).toFloat().coerceIn(.1f, 5f),
            o.optDouble("boost", 2.5).toFloat().coerceIn(1f, 5f), o.optDouble("flick", .8).toFloat().coerceIn(.65f, .95f),
            o.optBoolean("safety", true),
            runCatching { AimCurve.valueOf(o.optString("curve", "DYNAMIC_BOOST")) }.getOrDefault(AimCurve.DYNAMIC_BOOST),
            o.optDouble("ads", .75).toFloat().coerceIn(.05f, 3f), o.optBoolean("adsOn", true),
            o.optBoolean("invX"), o.optBoolean("invY"),
            o.optBoolean("anti"), o.optDouble("antiSpeed", 1.0).toFloat().coerceIn(0f, 20f),
            o.optBoolean("antiAds"), o.optDouble("maxStep", 55.0).toFloat().coerceIn(1f, 200f),
            o.optBoolean("gyro"),
            runCatching { GyroActivation.valueOf(o.optString("gyroAct", "LT")) }.getOrDefault(GyroActivation.LT),
            o.optDouble("gyroSens", 1.0).toFloat().coerceIn(.1f, 10f),
            o.optDouble("gyroSmooth", .3).toFloat().coerceIn(0f, .95f),
        )
    }
}

data class JoystickConfig(
    var enabled: Boolean = true,
    var centerX: Float = 0.18f, var centerY: Float = 0.72f,
    var radius: Float = 0.12f, var deadzone: Float = 0.08f, var outerDeadzone: Float = 0.95f,
    var sprintThreshold: Float = 0.85f, var raaKeepAlive: Boolean = true,
    var jiggleStrafe: Boolean = false, var jiggleRandomPattern: Boolean = false,
    var jiggleHumanize: Boolean = false, var jiggleRandomness: Float = 0.35f,
    var jiggleSpeed: Float = 1f,
) {
    fun toJson() = JSONObject().apply {
        put("enabled", enabled); put("cx", centerX.toDouble()); put("cy", centerY.toDouble())
        put("radius", radius.toDouble()); put("dz", deadzone.toDouble()); put("odz", outerDeadzone.toDouble())
        put("sprint", sprintThreshold.toDouble()); put("raa", raaKeepAlive)
        put("jiggle", jiggleStrafe); put("jiggleRandom", jiggleRandomPattern)
        put("jiggleHuman", jiggleHumanize); put("jiggleRnd", jiggleRandomness.toDouble())
        put("jiggleSpeed", jiggleSpeed.toDouble())
    }

    companion object {
        fun fromJson(o: JSONObject) = JoystickConfig(
            o.optBoolean("enabled", true),
            o.optDouble("cx", .18).toFloat(), o.optDouble("cy", .72).toFloat(),
            o.optDouble("radius", .12).toFloat().coerceIn(.02f, 1f),
            o.optDouble("dz", .08).toFloat().coerceIn(0f, .9f),
            o.optDouble("odz", .95).toFloat().coerceIn(.1f, 1f),
            o.optDouble("sprint", .85).toFloat().coerceIn(.1f, 1f),
            o.optBoolean("raa", true), o.optBoolean("jiggle"), o.optBoolean("jiggleRandom"),
            o.optBoolean("jiggleHuman"), o.optDouble("jiggleRnd", .35).toFloat().coerceIn(0f, 1f),
            o.optDouble("jiggleSpeed", 1.0).toFloat().coerceIn(.1f, 10f),
        )
    }
}

data class GameSettings(
    var pollingRateHz: Int = 120,
    var hapticFeedback: Boolean = true,
    var hapticDevice: Boolean = true,
    var hapticController: Boolean = true,
    var hapticFire: Boolean = true,
    var hapticReload: Boolean = true,
    var hapticIntensity: Float = 0.8f,
    var cursorSpeed: Float = 1f,
    var aimRadius: Float = 0.12f,
    var aimDeadzone: Float = 0.15f,
    var exclusiveController: Boolean = false,
) {
    fun toJson() = JSONObject().apply {
        put("hz", pollingRateHz); put("haptic", hapticFeedback)
        put("hDevice", hapticDevice); put("hPad", hapticController)
        put("hFire", hapticFire); put("hReload", hapticReload)
        put("intensity", hapticIntensity.toDouble()); put("cursor", cursorSpeed.toDouble())
        put("aimR", aimRadius.toDouble()); put("aimDz", aimDeadzone.toDouble())
        put("exclusive", exclusiveController)
    }

    companion object {
        fun fromJson(o: JSONObject) = GameSettings(
            o.optInt("hz", 120).coerceIn(30, 240), o.optBoolean("haptic", true),
            o.optBoolean("hDevice", true), o.optBoolean("hPad", true),
            o.optBoolean("hFire", true), o.optBoolean("hReload", true),
            o.optDouble("intensity", .8).toFloat().coerceIn(0f, 1f),
            o.optDouble("cursor", 1.0).toFloat().coerceIn(.25f, 5f),
            o.optDouble("aimR", .12).toFloat().coerceIn(.02f, 1f),
            o.optDouble("aimDz", .15).toFloat().coerceIn(0f, 1f),
            o.optBoolean("exclusive"),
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
        put("package", packageName); put("label", label); put("enabled", enabled)
        put("buttons", JSONArray().apply { buttons.forEach { put(it.toJson()) } })
        put("camera", camera.toJson()); put("joystick", joystick.toJson()); put("settings", settings.toJson())
    }

    companion object {
        fun fromJson(o: JSONObject): GamepadAppProfile? {
            val pkg = o.optString("package").takeIf { it.isNotEmpty() } ?: return null
            val arr = o.optJSONArray("buttons") ?: JSONArray()
            val buttons = (0 until arr.length()).mapNotNull { runCatching { arr.getJSONObject(it) }.getOrNull() }
                .map { GamepadButtonConfig.fromJson(it) }
            return GamepadAppProfile(pkg, o.optString("label", pkg), o.optBoolean("enabled", true),
                buttons.toMutableList(),
                CameraConfig.fromJson(o.optJSONObject("camera") ?: JSONObject()),
                JoystickConfig.fromJson(o.optJSONObject("joystick") ?: JSONObject()),
                GameSettings.fromJson(o.optJSONObject("settings") ?: JSONObject()))
        }
    }
}

/** Per-app gamepad profiles persisted in the shared OpalDesk preferences. */
object GamepadMappingRepository {
    private const val KEY_PROFILES = "gamepad_app_profiles_v2"
    private val mutableProfiles = MutableStateFlow<Map<String, GamepadAppProfile>>(emptyMap())
    val profiles: StateFlow<Map<String, GamepadAppProfile>> = mutableProfiles.asStateFlow()

    fun hydrate(p: SharedPreferences) {
        val raw = p.getString(KEY_PROFILES, null) ?: p.getString("gamepad_app_profiles_v1", null) ?: return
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

    /** Full line format consumed by the daemon engine. */
    fun payload(p: GamepadAppProfile): String = buildString {
        val c = p.camera
        append("C,${c.mode.ordinal},${c.sensitivityX},${c.sensitivityY},${c.adsSensitivityMultiplier},")
        append("${if (c.adsSensitivityEnabled) 1 else 0},${c.deadzone},${c.outerDeadzone},${c.smoothing},")
        append("${c.acceleration},${c.flickBoost},${c.flickThreshold},${if (c.flickAdsSafety) 1 else 0},")
        append("${c.responseCurve.ordinal},${if (c.invertX) 1 else 0},${if (c.invertY) 1 else 0},")
        append("${if (c.antiRecoilEnabled) 1 else 0},${c.antiRecoilSpeed},${if (c.antiRecoilAdsOnly) 1 else 0},")
        append("${c.maxStepPixels},${if (c.gyroEnabled) 1 else 0},${c.gyroActivation.ordinal},")
        append("${c.gyroSensitivity},${c.gyroSmoothing},${c.rectX1},${c.rectY1},${c.rectX2},${c.rectY2},${c.joystickRadius}\n")
        val j = p.joystick
        append("J,${if (j.enabled) 1 else 0},${j.centerX},${j.centerY},${j.radius},${j.deadzone},")
        append("${j.outerDeadzone},${j.sprintThreshold},${if (j.raaKeepAlive) 1 else 0},")
        append("${if (j.jiggleStrafe) 1 else 0},${if (j.jiggleRandomPattern) 1 else 0},")
        append("${if (j.jiggleHumanize) 1 else 0},${j.jiggleRandomness},${j.jiggleSpeed}\n")
        val s = p.settings
        append("S,${s.pollingRateHz},${if (s.hapticFeedback) 1 else 0},${if (s.hapticDevice) 1 else 0},")
        append("${if (s.hapticController) 1 else 0},${if (s.hapticFire) 1 else 0},${if (s.hapticReload) 1 else 0},")
        append("${s.hapticIntensity},${s.cursorSpeed},${s.aimRadius},${s.aimDeadzone},${if (s.exclusiveController) 1 else 0}\n")
        p.buttons.forEach { b ->
            append("B,${b.gamepadButton},${b.x},${b.y},${b.radius},${b.mode.ordinal},${b.rapidFireRateHz},")
            append("${b.role.ordinal},${b.label.replace(',', ';')},${b.rapidFireJitter},${b.type.ordinal}\n")
        }
    }

    private fun push(ctx: Context?, pkg: String) {
        if (ctx != null && mutableProfiles.value.values.any { it.camera.gyroApplies }) {
            GamepadGyroBridge.ensureStarted(ctx)
        }
        BridgeClient.setGamepadMappingAsync(pkg, mutableProfiles.value[pkg]?.let(::payload).orEmpty())
    }

    fun pushAll(ctx: Context?) {
        io.github.lengsukq.opaldesk.diagnostics.OpalLogStore.i(
            "Gamepad", "pushAll ctx=${ctx != null} profiles=${mutableProfiles.value.size}")
        mutableProfiles.value.keys.forEach { push(ctx, it) }
    }

    /** Default PS4/DualShock layout: face buttons, shoulders, triggers, D-pad, sticks, paddles. */
    private fun defaultButtons(): MutableList<GamepadButtonConfig> {
        val keys = listOf(
            "BUTTON_A" to (0.74f to 0.66f), "BUTTON_B" to (0.82f to 0.58f),
            "BUTTON_X" to (0.66f to 0.58f), "BUTTON_Y" to (0.74f to 0.50f),
            "BUTTON_L1" to (0.14f to 0.14f), "BUTTON_R1" to (0.86f to 0.14f),
            "TRIGGER_L2" to (0.14f to 0.06f), "TRIGGER_R2" to (0.86f to 0.06f),
            "DPAD_UP" to (0.24f to 0.50f), "DPAD_DOWN" to (0.24f to 0.66f),
            "DPAD_LEFT" to (0.16f to 0.58f), "DPAD_RIGHT" to (0.32f to 0.58f),
            "BUTTON_START" to (0.56f to 0.90f), "BUTTON_SELECT" to (0.44f to 0.90f),
            "BUTTON_PADDLE1" to (0.10f to 0.80f), "BUTTON_PADDLE2" to (0.20f to 0.86f),
            "BUTTON_PADDLE3" to (0.80f to 0.86f), "BUTTON_PADDLE4" to (0.90f to 0.80f),
        )
        val out = keys.mapIndexed { i, (key, pos) ->
            GamepadButtonConfig("default_$i", key.removePrefix("BUTTON_"), key, pos.first, pos.second)
        }.toMutableList()
        out.add(GamepadButtonConfig("movement_stick", "Movement stick", "LEFT_STICK", 0.20f, 0.72f,
            radius = 0.10f, type = GamepadButtonType.MOVEMENT_JOYSTICK))
        out.add(GamepadButtonConfig("camera_stick", "Camera stick", "RIGHT_STICK", 0.74f, 0.70f,
            radius = 0.12f, type = GamepadButtonType.CAMERA_JOYSTICK))
        return out
    }

    fun addApp(ctx: Context?, pkg: String, label: String): GamepadAppProfile {
        mutableProfiles.value[pkg]?.let { return it }
        val profile = GamepadAppProfile(pkg, label.ifEmpty { pkg }, buttons = defaultButtons())
        mutableProfiles.value = mutableProfiles.value + (pkg to profile)
        persist(ctx); push(ctx, pkg)
        return profile
    }

    fun removeApp(ctx: Context?, pkg: String) {
        mutableProfiles.value = mutableProfiles.value - pkg
        persist(ctx); push(ctx, pkg)
    }

    fun update(ctx: Context?, pkg: String, transform: (GamepadAppProfile) -> GamepadAppProfile) {
        val current = mutableProfiles.value[pkg] ?: return
        mutableProfiles.value = mutableProfiles.value + (pkg to transform(current.deepCopy()).copy(packageName = pkg))
        persist(ctx); push(ctx, pkg)
    }

    operator fun get(pkg: String): GamepadAppProfile? = mutableProfiles.value[pkg]
}
