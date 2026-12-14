package io.github.lengsukq.opaldesk.daemon.input;

import java.util.ArrayList;
import java.util.List;

/** Parsed per-app gamepad profile. Mirrors OpenMapper's GameProfile fields used by the engine. */
final class GamepadProfile {
    final String pkg;
    final Camera camera = new Camera();
    final Joystick joystick = new Joystick();
    final Settings settings = new Settings();
    final List<Button> buttons = new ArrayList<>();

    static final class Camera {
        boolean enabled = true;
        int mode, curve, gyroActivation;
        float sx = 1f, sy = .9f, ads = .75f, dz = .08f, odz = .95f;
        float smoothing = .2f, acceleration = 1.25f, flickBoost = 2.5f, flickThreshold = .8f;
        float antiSpeed = 1f, maxStep = 55f, gyroSens = 1f, gyroSmooth = .3f;
        float x1 = .5f, y1 = .15f, x2 = .98f, y2 = .9f, joystickRadius = .12f;
        boolean adsOn = true, flickSafety = true, invertX, invertY, anti, antiAdsOnly, gyro;
    }

    static final class Joystick {
        boolean enabled = true, raa = true, jiggle, jiggleRandom, jiggleHuman;
        float cx = .18f, cy = .72f, radius = .12f, dz = .08f, odz = .95f;
        float sprint = .85f, jiggleRandomness = .35f, jiggleSpeed = 1f;
    }

    static final class Settings {
        int hz = 120;
        boolean haptic = true, hapticDevice = true, hapticController = true, hapticFire = true,
                hapticReload = true, exclusive;
        float intensity = .8f, cursor = 1f, aimRadius = .12f, aimDz = .15f;
    }

    static final class Button {
        final String id, key, label;
        final float x, y, radius, jitter;
        final int mode, rate, role, type;
        int pointerId;
        boolean held, joystickActive;
        long downTime;

        Button(String id, String key, String label, float x, float y, float radius, float jitter,
               int mode, int rate, int role, int type, int pointerId) {
            this.id = id; this.key = key; this.label = label; this.x = x; this.y = y; this.radius = radius;
            this.jitter = jitter; this.mode = mode; this.rate = rate; this.role = role;
            this.type = type; this.pointerId = pointerId;
        }
    }

    GamepadProfile(String pkg) { this.pkg = pkg; }

    static GamepadProfile parse(String pkg, String payload) {
        GamepadProfile p = new GamepadProfile(pkg);
        if (payload == null) return p;
        for (String line : payload.split("\\r?\\n")) {
            String[] f = line.split(",", -1);
            if (f.length == 0) continue;
            try {
                switch (f[0]) {
                    case "C": {
                        Camera c = p.camera;
                        c.mode = i(f, 1, 0); c.sx = fl(f, 2, 1f); c.sy = fl(f, 3, .9f);
                        c.ads = fl(f, 4, .75f); c.adsOn = i(f, 5, 1) != 0;
                        c.dz = fl(f, 6, .08f); c.odz = fl(f, 7, .95f);
                        c.smoothing = fl(f, 8, .2f); c.acceleration = fl(f, 9, 1.25f);
                        c.flickBoost = fl(f, 10, 2.5f); c.flickThreshold = fl(f, 11, .8f);
                        c.flickSafety = i(f, 12, 1) != 0; c.curve = i(f, 13, 3);
                        c.invertX = i(f, 14, 0) != 0; c.invertY = i(f, 15, 0) != 0;
                        c.anti = i(f, 16, 0) != 0; c.antiSpeed = fl(f, 17, 1f);
                        c.antiAdsOnly = i(f, 18, 0) != 0; c.maxStep = fl(f, 19, 55f);
                        c.gyro = i(f, 20, 0) != 0; c.gyroActivation = i(f, 21, 0);
                        c.gyroSens = fl(f, 22, 1f); c.gyroSmooth = fl(f, 23, .3f);
                        c.x1 = fl(f, 24, .5f); c.y1 = fl(f, 25, .15f);
                        c.x2 = fl(f, 26, .98f); c.y2 = fl(f, 27, .9f);
                        c.joystickRadius = fl(f, 28, .12f);
                        break;
                    }
                    case "J": {
                        Joystick j = p.joystick;
                        j.enabled = i(f, 1, 1) != 0; j.cx = fl(f, 2, .18f); j.cy = fl(f, 3, .72f);
                        j.radius = fl(f, 4, .12f); j.dz = fl(f, 5, .08f); j.odz = fl(f, 6, .95f);
                        j.sprint = fl(f, 7, .85f); j.raa = i(f, 8, 1) != 0;
                        j.jiggle = i(f, 9, 0) != 0; j.jiggleRandom = i(f, 10, 0) != 0;
                        j.jiggleHuman = i(f, 11, 0) != 0; j.jiggleRandomness = fl(f, 12, .35f);
                        j.jiggleSpeed = fl(f, 13, 1f);
                        break;
                    }
                    case "S": {
                        Settings s = p.settings;
                        s.hz = i(f, 1, 120); s.haptic = i(f, 2, 1) != 0;
                        s.hapticDevice = i(f, 3, 1) != 0; s.hapticController = i(f, 4, 1) != 0;
                        s.hapticFire = i(f, 5, 1) != 0; s.hapticReload = i(f, 6, 1) != 0;
                        s.intensity = fl(f, 7, .8f); s.cursor = fl(f, 8, 1f);
                        s.aimRadius = fl(f, 9, .12f); s.aimDz = fl(f, 10, .15f);
                        s.exclusive = i(f, 11, 0) != 0;
                        break;
                    }
                    case "B": {
                        if (f.length < 6) break;
                        int id = p.buttons.size();
                        p.buttons.add(new Button(
                                "btn" + id, f[1].replace(';', ','), s(f, 8, "Button"), fl(f, 2, .5f), fl(f, 3, .5f),
                                fl(f, 4, .04f), fl(f, 9, 0f), i(f, 5, 0), i(f, 6, 14),
                                i(f, 7, 0), i(f, 10, 0), id));
                        break;
                    }
                    default: break;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return p;
    }

    private static int i(String[] f, int idx, int def) {
        return f.length > idx ? Integer.parseInt(f[idx].trim()) : def;
    }

    private static float fl(String[] f, int idx, float def) {
        return f.length > idx ? Float.parseFloat(f[idx].trim()) : def;
    }

    private static String s(String[] f, int idx, String def) {
        return f.length > idx && !f[idx].isEmpty() ? f[idx] : def;
    }
}
