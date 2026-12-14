package io.github.lengsukq.opaldesk.daemon.input;

import android.os.Vibrator;
import android.view.InputDevice;
import android.view.MotionEvent;

import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;

import java.io.DataInputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Reads physical gamepad events as shell and maps them to touch injection inside each app's
 * VirtualDisplay. Profiles are pushed by the helper as a compact line format.
 */
public enum GamepadMappingEngine {
    INSTANCE;

    private static final int EV_KEY = 0x01;
    private static final int EV_ABS = 0x03;
    private static final int ABS_X = 0x00, ABS_Y = 0x01;
    private static final int ABS_RX = 0x03, ABS_RY = 0x04;
    private static final int ABS_Z = 0x09, ABS_RZ = 0x05;
    private static final int TRIGGER_THRESHOLD = 96;
    private static final long TAP_MS = 60L;

    private static final class CameraCfg {
        int mode, curve;
        float sx = 1f, sy = 1f, ads = .6f, recoilSpeed = 1f, gyroSens = 1f;
        boolean invertX, invertY, antiRecoil, gyro;
        String adsKey = "TRIGGER_R2";
    }

    private static final class JoyCfg {
        float dz = .08f, odz = .95f, radius = .12f, jiggleRandom = .35f, jiggleSpeed = 1f, sprint = .85f;
        boolean raa, jiggle, jigglePattern, jiggleHuman;
    }

    private static final class SettingsCfg {
        int hz = 120;
        boolean haptic = true, hapticFire = true, hapticReload = true;
        float intensity = .8f, aimRadius = .12f, aimDz = .15f;
    }

    private static final class Button {
        final String key;
        final float x, y, radius, jitter;
        final int mode, rapidHz, role;
        final String combo;
        final int type;
        boolean joystickActive;

        Button(String key, float x, float y, float radius, float jitter, int mode, int rapidHz,
               int role, String combo, int pointerId, int type) {
            this.key = key;
            this.x = x;
            this.y = y;
            this.radius = radius;
            this.jitter = jitter;
            this.mode = mode;
            this.rapidHz = rapidHz;
            this.role = role;
            this.combo = combo;
            this.pointerId = pointerId;
            this.type = type;
        }

        int pointerId;
        long downTime;
        boolean held;
        ScheduledExecutorService rapid;
    }

    private static final class Profile {
        final String pkg;
        final CameraCfg camera = new CameraCfg();
        final JoyCfg joy = new JoyCfg();
        final SettingsCfg settings = new SettingsCfg();
        final List<Button> buttons = new ArrayList<>();
        boolean adsHeld;
        float joyLeftX, joyLeftY, joyRightX, joyRightY;
        float gyroDx, gyroDy;
        long cameraDownTime, jiggleDownTime;
        boolean cameraActive, jiggleActive;
        int cameraPointer = 9;
        int jigglePointer = 10;

        Profile(String pkg) { this.pkg = pkg; }
    }

    private final Object lock = new Object();
    private final Map<String, Profile> profiles = new LinkedHashMap<>();
    private final ScheduledExecutorService tickExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "OpalGamepadTick");
        t.setDaemon(true);
        return t;
    });
    private CompositorEngine compositor;
    private PerDisplayInputRouter inputRouter;
    private Vibrator vibrator;
    private volatile boolean running;
    private volatile boolean readerAlive;
    private volatile long eventCount;
    private volatile String lastEvent = "none";
    private Thread readerThread;
    private Process readerProcess;
    private long lastTickNs;

    public void attach(AndroidServices services, CompositorEngine compositor, PerDisplayInputRouter inputRouter) {
        this.compositor = compositor;
        this.inputRouter = inputRouter;
        if (services != null && services.context != null) {
            this.vibrator = (Vibrator) services.context.getSystemService(android.content.Context.VIBRATOR_SERVICE);
        }
        if (!running && !profiles.isEmpty()) start();
    }

    /** Pushes gyro deltas from the helper (radians) into the active camera controller. */
    public void pushGyro(float dx, float dy) {
        synchronized (lock) {
            for (Profile p : profiles.values()) {
                p.gyroDx += dx;
                p.gyroDy += dy;
            }
        }
    }

    /** payload: C,... / J,... / S,... / B,... lines as produced by the helper. */
    public synchronized void setProfile(String pkg, String payload) {
        if (pkg == null || pkg.isEmpty()) return;
        Profile next = new Profile(pkg);
        if (payload != null && !payload.isEmpty()) {
            for (String line : payload.split("\\r?\\n")) {
                String[] p = line.split(",");
                if (p.length == 0) continue;
                try {
                    switch (p[0]) {
                        case "C": {
                            CameraCfg c = next.camera;
                            c.mode = intAt(p, 1, 0);
                            c.sx = floatAt(p, 2, 1f); c.sy = floatAt(p, 3, 1f);
                            c.ads = floatAt(p, 4, .6f); c.curve = intAt(p, 5, 1);
                            c.invertX = intAt(p, 6, 0) != 0; c.invertY = intAt(p, 7, 0) != 0;
                            c.antiRecoil = intAt(p, 8, 0) != 0; c.recoilSpeed = floatAt(p, 9, 1f);
                            c.gyro = intAt(p, 10, 0) != 0; c.gyroSens = floatAt(p, 11, 1f);
                            c.adsKey = p.length > 12 ? p[12] : "TRIGGER_R2";
                            break;
                        }
                        case "J": {
                            JoyCfg j = next.joy;
                            j.dz = floatAt(p, 1, .08f); j.odz = floatAt(p, 2, .95f);
                            j.radius = floatAt(p, 3, .12f);
                            j.raa = intAt(p, 4, 1) != 0; j.jiggle = intAt(p, 5, 0) != 0;
                            j.jigglePattern = intAt(p, 6, 0) != 0; j.jiggleHuman = intAt(p, 7, 0) != 0;
                            j.jiggleRandom = floatAt(p, 8, .35f); j.jiggleSpeed = floatAt(p, 9, 1f);
                            j.sprint = floatAt(p, 10, .85f);
                            break;
                        }
                        case "S": {
                            SettingsCfg s = next.settings;
                            s.hz = intAt(p, 1, 120);
                            s.haptic = intAt(p, 2, 1) != 0;
                            s.hapticFire = intAt(p, 3, 1) != 0; s.hapticReload = intAt(p, 4, 1) != 0;
                            s.intensity = floatAt(p, 5, .8f);
                            s.aimRadius = floatAt(p, 7, .12f); s.aimDz = floatAt(p, 8, .15f);
                            break;
                        }
                        case "B": {
                            if (p.length < 6) break;
                            int id = next.buttons.size() + 1;
                            next.buttons.add(new Button(p[1], floatAt(p, 2, .5f), floatAt(p, 3, .5f),
                                    floatAt(p, 4, .05f), floatAt(p, 7, 0f), intAt(p, 5, 0),
                                    intAt(p, 6, 14), intAt(p, 8, 0),
                                    p.length > 9 ? p[9].replace(';', ',') : "", id,
                                    intAt(p, 10, 0)));
                            break;
                        }
                        default: break;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        Profile old = profiles.put(pkg, next.buttons.isEmpty() ? null : next);
        if (old != null) releaseProfile(old);
        if (profiles.isEmpty()) stop();
        else if (!running) start();
    }

    private static int intAt(String[] p, int i, int fallback) {
        return i < p.length ? Integer.parseInt(p[i].trim()) : fallback;
    }

    private static float floatAt(String[] p, int i, float fallback) {
        return i < p.length ? Float.parseFloat(p[i].trim()) : fallback;
    }

    private void releaseProfile(Profile p) {
        for (Button b : p.buttons) {
            if (b.rapid != null) { b.rapid.shutdownNow(); b.rapid = null; }
        }
        if (p.cameraActive) inject(p, p.cameraPointer, MotionEvent.ACTION_UP, 0f, 0f);
        if (p.jiggleActive) inject(p, p.jigglePointer, MotionEvent.ACTION_UP, 0f, 0f);
    }

    public String stateJson() {
        return String.format(Locale.US,
                "{\"reader\":%s,\"events\":%d,\"last\":\"%s\"}",
                readerAlive ? "true" : "false", eventCount, lastEvent.replace('"', '\''));
    }

    public synchronized void stop() {
        running = false;
        readerAlive = false;
        if (readerProcess != null) readerProcess.destroy();
        readerProcess = null;
        readerThread = null;
        for (Profile p : profiles.values()) releaseProfile(p);
    }

    private void start() {
        if (running) return;
        running = true;
        readerThread = new Thread(this::readLoop, "OpalGamepadReader");
        readerThread.setDaemon(true);
        readerThread.start();
        tickExecutor.scheduleAtFixedRate(this::tick, 0L, 8L, TimeUnit.MILLISECONDS);
    }

    private void readLoop() {
        File dir = new File("/dev/input");
        File[] files = dir.listFiles((d, name) -> name.startsWith("event"));
        if (files == null || files.length == 0) return;
        Arrays.sort(files);
        List<String> cmd = new ArrayList<>();
        cmd.add("/system/bin/cat");
        for (File f : files) cmd.add(f.getAbsolutePath());
        try {
            readerProcess = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            readerAlive = true;
            DataInputStream stream = new DataInputStream(readerProcess.getInputStream());
            while (running) {
                stream.readLong();
                stream.readLong();
                int type = Short.toUnsignedInt(stream.readShort());
                int code = Short.toUnsignedInt(stream.readShort());
                int value = stream.readInt();
                eventCount++;
                lastEvent = "type=" + type + " code=" + code + " value=" + value;
                if (type == EV_KEY) {
                    String key = keyName(code);
                    if (key != null) handleKey(key, value == 1);
                } else if (type == EV_ABS) {
                    handleAxis(code, value);
                }
            }
        } catch (Exception e) {
            System.err.println("OPALDESK_GAMEPAD_READER_END " + e);
        } finally {
            readerAlive = false;
            readerProcess = null;
        }
    }

    private static String keyName(int code) {
        switch (code) {
            case 0x130: return "BUTTON_A";
            case 0x131: return "BUTTON_B";
            case 0x132: return "BUTTON_X";
            case 0x133: return "BUTTON_Y";
            case 0x136: return "BUTTON_L1";
            case 0x137: return "BUTTON_R1";
            case 0x13a: return "BUTTON_SELECT";
            case 0x13b: return "BUTTON_START";
            case 0x13d: return "BUTTON_L3";
            case 0x13e: return "BUTTON_R3";
            case 0x2c0: return "BUTTON_PADDLE1";
            case 0x2c1: return "BUTTON_PADDLE2";
            case 0x2c2: return "BUTTON_PADDLE3";
            case 0x2c3: return "BUTTON_PADDLE4";
            default: return null;
        }
    }

    private static float normalizeAxis(int raw) {
        float center = raw > 32767 ? 32768f : 0f;
        float scale = raw > 32767 ? 32768f : 32768f;
        return ((raw - center) / scale);
    }

    private void handleAxis(int code, int value) {
        synchronized (lock) {
            for (Profile p : profiles.values()) {
                switch (code) {
                    case ABS_Z:
                        handleKey("TRIGGER_L2", value > TRIGGER_THRESHOLD);
                        break;
                    case ABS_RZ:
                        handleKey("TRIGGER_R2", value > TRIGGER_THRESHOLD);
                        break;
                    case ABS_X:
                        p.joyLeftX = normalizeAxis(value);
                        for (Button b : p.buttons) if (b.type == 1) joystick(p, b, p.joyLeftX, p.joyLeftY);
                        break;
                    case ABS_Y:
                        p.joyLeftY = normalizeAxis(value);
                        for (Button b : p.buttons) if (b.type == 1) joystick(p, b, p.joyLeftX, p.joyLeftY);
                        break;
                    case ABS_RX:
                        p.joyRightX = normalizeAxis(value);
                        for (Button b : p.buttons) if (b.type == 2) joystick(p, b, p.joyRightX, p.joyRightY);
                        break;
                    case ABS_RY:
                        p.joyRightY = normalizeAxis(value);
                        for (Button b : p.buttons) if (b.type == 2) joystick(p, b, p.joyRightX, p.joyRightY);
                        break;
                    default: break;
                }
            }
        }
    }

    private void handleKey(String key, boolean down) {
        synchronized (lock) {
            for (Profile p : profiles.values()) {
                if (key.equals(p.camera.adsKey)) p.adsHeld = down;
                for (Button b : p.buttons) {
                    if (!matches(p, b, key, down)) continue;
                    if (down) {
                        if (b.held) continue;
                        b.held = true;
                        b.downTime = System.currentTimeMillis();
                        if (b.role == 3) vibrate(p, 28L);
                        if (b.mode == 0) inject(p, b.pointerId, MotionEvent.ACTION_DOWN, b.x, b.y);
                        else if (b.mode == 1) scheduleTap(p, b);
                        else startRapid(p, b);
                    } else {
                        if (!b.held) continue;
                        b.held = false;
                        if (b.rapid != null) { b.rapid.shutdownNow(); b.rapid = null; }
                        if (b.mode == 0) inject(p, b.pointerId, MotionEvent.ACTION_UP, b.x, b.y);
                    }
                }
            }
        }
    }

    private boolean matches(Profile p, Button b, String key, boolean down) {
        if (b.combo == null || b.combo.isEmpty()) return key.equals(b.key);
        String[] parts = b.combo.split("\\+");
        if (parts.length != 2) return key.equals(b.key);
        String modifier = parts[0].trim(), trigger = parts[1].trim();
        if (!key.equals(trigger)) return false;
        if (!down) return true;
        for (Button other : p.buttons) if (other.held && other.key.equals(modifier)) return true;
        return false;
    }

    private void scheduleTap(Profile p, Button b) {
        tickExecutor.schedule(() -> {
            synchronized (lock) { inject(p, b.pointerId, MotionEvent.ACTION_DOWN, b.x, b.y); }
            tickExecutor.schedule(() -> {
                synchronized (lock) { inject(p, b.pointerId, MotionEvent.ACTION_UP, b.x, b.y); }
            }, TAP_MS, TimeUnit.MILLISECONDS);
        }, 0L, TimeUnit.MILLISECONDS);
    }

    private void startRapid(Profile p, Button b) {
        b.rapid = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "OpalGamepadRapid");
            t.setDaemon(true);
            return t;
        });
        long period = Math.max(20L, 1000L / Math.max(4, b.rapidHz));
        b.rapid.scheduleAtFixedRate(() -> {
            synchronized (lock) {
                if (b.held) {
                    float jitter = b.jitter;
                    float dx = 0f, dy = 0f;
                    if (jitter > 0f) {
                        dx = (float) (Math.random() - .5) * jitter * b.radius;
                        dy = (float) (Math.random() - .5) * jitter * b.radius;
                    }
                    inject(p, b.pointerId, MotionEvent.ACTION_DOWN, b.x + dx, b.y + dy);
                    inject(p, b.pointerId, MotionEvent.ACTION_UP, b.x + dx, b.y + dy);
                    vibrate(p, 12L);
                }
            }
        }, 0L, period, TimeUnit.MILLISECONDS);
    }

    private void vibrate(Profile p, long ms) {
        if (vibrator == null || !p.settings.haptic || !p.settings.hapticFire) return;
        try { vibrator.vibrate(ms); } catch (RuntimeException ignored) { }
    }

    private void tick() {
        long now = System.nanoTime();
        if (lastTickNs == 0L) { lastTickNs = now; return; }
        float dt = Math.min(0.05f, (now - lastTickNs) / 1_000_000_000f);
        lastTickNs = now;
        synchronized (lock) {
            for (Profile p : profiles.values()) updateContinuous(p, dt);
        }
    }

    private void updateContinuous(Profile p, float dt) {
        float rx = deadzoned(p.joyRightX, p.joy.dz, p.joy.odz);
        float ry = deadzoned(p.joyRightY, p.joy.dz, p.joy.odz);
        float lx = deadzoned(p.joyLeftX, p.joy.dz, p.joy.odz);
        float ly = deadzoned(p.joyLeftY, p.joy.dz, p.joy.odz);
        boolean firing = false;
        boolean reloading = false;
        for (Button b : p.buttons) {
            if (!b.held) continue;
            if (b.role == 2) firing = true;
            if (b.role == 1) reloading = true;
            if (b.role == 5) { p.camera.antiRecoil = !p.camera.antiRecoil; b.held = false; }
            if (b.role == 6) { p.joy.jiggle = !p.joy.jiggle; b.held = false; }
        }
        if (reloading) vibrate(p, 24L);
        float sens = p.adsHeld ? p.camera.ads : 1f;
        float dx = curve(rx * p.camera.sx * sens * p.camera.gyroSens, p.camera.curve);
        float dy = curve(ry * p.camera.sy * sens * p.camera.gyroSens, p.camera.curve);
        if (p.camera.invertX) dx = -dx;
        if (p.camera.invertY) dy = -dy;
        dx += p.gyroDx * p.camera.gyroSens;
        dy += p.gyroDy * p.camera.gyroSens;
        p.gyroDx = 0f; p.gyroDy = 0f;
        if (p.camera.antiRecoil && firing) dy += 0.35f * p.camera.recoilSpeed * dt;
        boolean hasCameraStick = false;
        for (Button b : p.buttons) if (b.type == 2) hasCameraStick = true;
        if (!hasCameraStick && p.camera.mode == 1) {
            if (dx * dx + dy * dy > 0.002f) {
                if (!p.cameraActive) {
                    p.cameraActive = true;
                    p.cameraDownTime = System.currentTimeMillis();
                    inject(p, p.cameraPointer, MotionEvent.ACTION_DOWN, 0.5f, 0.5f);
                }
                inject(p, p.cameraPointer, MotionEvent.ACTION_MOVE,
                        0.5f + dx * p.settings.aimRadius, 0.5f + dy * p.settings.aimRadius);
            } else if (p.cameraActive) {
                p.cameraActive = false;
                inject(p, p.cameraPointer, MotionEvent.ACTION_UP, 0.5f, 0.5f);
            }
        } else if (dx * dx + dy * dy > 0.0001f) {
            if (!p.cameraActive) {
                p.cameraActive = true;
                p.cameraDownTime = System.currentTimeMillis();
                inject(p, p.cameraPointer, MotionEvent.ACTION_DOWN, 0.5f, 0.5f);
            }
            inject(p, p.cameraPointer, MotionEvent.ACTION_MOVE,
                    0.5f + dx * p.settings.aimRadius, 0.5f + dy * p.settings.aimRadius);
        } else if (p.cameraActive && !p.camera.gyro) {
            p.cameraActive = false;
            inject(p, p.cameraPointer, MotionEvent.ACTION_UP, 0.5f, 0.5f);
        }
        if (p.joy.raa && (firing || p.adsHeld)) {
            float micro = (float) (Math.sin(System.nanoTime() / 40_000_000.0) * p.joy.radius * 0.035f);
            inject(p, p.jigglePointer, MotionEvent.ACTION_MOVE, 0.5f + micro, 0.5f);
        }
        if (p.joy.jiggle && firing) {
            float phase = (float) (System.nanoTime() / 1_000_000_000.0 * p.joy.jiggleSpeed);
            float amount = p.joy.radius * (0.5f + p.joy.jiggleRandom * 0.5f);
            float x = 0.5f + (float) Math.sin(phase) * amount;
            if (p.joy.jigglePattern) x += (float) (Math.random() - .5) * 0.01f;
            if (!p.jiggleActive) {
                p.jiggleActive = true;
                p.jiggleDownTime = System.currentTimeMillis();
                inject(p, p.jigglePointer, MotionEvent.ACTION_DOWN, x, 0.5f);
            } else inject(p, p.jigglePointer, MotionEvent.ACTION_MOVE, x, 0.5f);
        } else if (p.jiggleActive) {
            p.jiggleActive = false;
            inject(p, p.jigglePointer, MotionEvent.ACTION_UP, 0.5f, 0.5f);
        }
    }

    private static float deadzoned(float v, float dz, float odz) {
        float a = Math.abs(v);
        if (a <= dz) return 0f;
        if (a >= odz) return Math.signum(v);
        return (v - Math.signum(v) * dz) / (odz - dz);
    }

    private static float curve(float v, int mode) {
        float a = Math.abs(v);
        switch (mode) {
            case 0: return v;
            case 1: return (float) Math.pow(a, 1.6) * Math.signum(v);
            case 2: return (float) (a * a * (3 - 2 * a)) * Math.signum(v);
            case 3: return a > .8f ? v * 2.2f : (float) Math.pow(a, 1.25) * Math.signum(v);
            default: return v;
        }
    }

    private void joystick(Profile p, Button b, float ax, float ay) {
        float dz = p.joy.dz;
        float magnitude = (float) Math.sqrt(ax * ax + ay * ay);
        if (magnitude > dz) {
            if (!b.joystickActive) {
                b.joystickActive = true;
                b.downTime = System.currentTimeMillis();
                inject(p, b.pointerId, MotionEvent.ACTION_DOWN, b.x, b.y);
            }
            inject(p, b.pointerId, MotionEvent.ACTION_MOVE,
                    b.x + ax * b.radius, b.y + ay * b.radius);
        } else if (b.joystickActive) {
            b.joystickActive = false;
            inject(p, b.pointerId, MotionEvent.ACTION_UP, b.x, b.y);
        }
    }

    private void inject(Profile p, int pointerId, int action, float nx, float ny) {
        if (compositor == null || inputRouter == null) return;
        WindowSession ws = compositor.findWindowByPackage(p.pkg);
        if (ws == null) return;
        float x = nx * ws.contentWidth;
        float y = ny * ws.contentHeight;
        long now = System.currentTimeMillis();
        long down = action == MotionEvent.ACTION_DOWN ? now :
                (pointerId == p.cameraPointer ? p.cameraDownTime :
                    pointerId == p.jigglePointer ? p.jiggleDownTime : now);
        float pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        inputRouter.injectWindowMotion(ws, action, down, now, InputDevice.SOURCE_TOUCHSCREEN,
                0, 0, 0f, 0f,
                new int[]{pointerId}, new int[]{MotionEvent.TOOL_TYPE_FINGER},
                new float[]{x}, new float[]{y}, new float[]{pressure}, 0,
                new float[]{24f}, new float[]{20f});
    }
}
