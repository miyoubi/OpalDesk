package io.github.lengsukq.opaldesk.daemon.input;

import android.content.Context;
import android.os.Vibrator;
import android.view.InputDevice;
import android.view.MotionEvent;

import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Faithful Android port of OpenMapper's gamepad engine, hosted in the OpalDesk shell daemon.
 * It reads /dev/input, runs a 120-240Hz processing loop and injects multi-touch into each
 * managed app's VirtualDisplay through PerDisplayInputRouter.
 */
public enum GamepadMappingEngine {
    INSTANCE;

    private static final int EV_ACTIVE_MIN = 3;
    private static final int ROLE_NORMAL = 0, ROLE_FIRE = 1, ROLE_RELOAD = 2, ROLE_ADS = 3,
            ROLE_AIM = 4, ROLE_TOGGLE_RECOIL = 5, ROLE_TOGGLE_STRAFE = 6, ROLE_SWITCH = 7;
    private static final int POINTER_JOYSTICK = 0;
    private static final int POINTER_CAM_A = 1, POINTER_CAM_B = 2;
    private static final int POINTER_BUTTON_START = 3, MAX_POINTERS = 10;
    private static final int TAP_MIN_MS = 42, TAP_RANGE_MS = 36;

    private static final class Runtime {
        final GamepadProfile profile;
        final AtomicBoolean firing = new AtomicBoolean(false);
        final AtomicBoolean ads = new AtomicBoolean(false);
        final Map<String, Integer> activePointers = new ConcurrentHashMap<>();
        final int[] freePointers = new int[MAX_POINTERS - POINTER_BUTTON_START];
        final Map<String, GamepadProfile.Button> rapidJobs = new ConcurrentHashMap<>();
        final GamepadProfile.Button[] taps = new GamepadProfile.Button[16];
        final long[] tapMove = new long[16], tapRelease = new long[16];
        final float[] tapX = new float[16], tapY = new float[16];
        final java.util.Set<String> rawHeld = ConcurrentHashMap.newKeySet();
        boolean cameraActive, cameraPointerB, joystickActive, jiggleActive;
        int cameraPointer = POINTER_CAM_A;
        float cameraX, cameraY, smoothDx, smoothDy, gyroDx, gyroDy, gyroSmoothX, gyroSmoothY;
        long cameraDown, joystickDown, jiggleDown, ditherPhase;
        int lastJiggleDirection = -1;
        long jiggleStart;
        float jiggleFromX, jiggleToX, jiggleFromY, jiggleToY, jiggleDuration;
        boolean jiggleStarted;
        final List<GamepadProfile.Button> aimStack = new ArrayList<>();

        Runtime(GamepadProfile profile) {
            this.profile = profile;
            resetFree();
        }

        void resetFree() {
            for (int i = 0; i < freePointers.length; i++) freePointers[i] = POINTER_BUTTON_START + i;
        }

        int alloc(String id) {
            Integer active = activePointers.get(id);
            if (active != null) return active;
            for (int i = 0; i < freePointers.length; i++) {
                int pid = freePointers[i];
                if (pid != 0) {
                    freePointers[i] = 0;
                    activePointers.put(id, pid);
                    return pid;
                }
            }
            return -1;
        }

        void release(String id) {
            Integer pid = activePointers.remove(id);
            if (pid == null) return;
            for (int i = 0; i < freePointers.length; i++) if (freePointers[i] == 0) { freePointers[i] = pid; break; }
        }
    }

    private final Object lock = new Object();
    private final Map<String, GamepadProfile> profiles = new LinkedHashMap<>();
    private final Map<String, Runtime> runtimes = new LinkedHashMap<>();
    private final ScheduledExecutorService loopExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "OpalGamepadLoop");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean loopRunning = new AtomicBoolean(false);
    private final AtomicBoolean suspended = new AtomicBoolean(false);
    private volatile boolean readerAlive;
    private volatile int readerNodes;
    private volatile String readerNames = "";
    private volatile long eventCount;
    private volatile String lastEvent = "none";
    private final List<String> heldKeys = new ArrayList<>();
    private GamepadInputReader reader;
    private CompositorEngine compositor;
    private PerDisplayInputRouter inputRouter;
    private Vibrator vibrator;
    private android.hardware.input.InputManager inputManager;
    private boolean hotplugRegistered;
    private final android.hardware.input.InputManager.InputDeviceListener hotplugListener =
            new android.hardware.input.InputManager.InputDeviceListener() {
                @Override public void onInputDeviceAdded(int id) { restartReader(); }
                @Override public void onInputDeviceRemoved(int id) { restartReader(); }
                @Override public void onInputDeviceChanged(int id) { }
            };

    private volatile float lx, ly, rx, ry;
    private volatile boolean lt, rt, hatUp, hatDown, hatLeft, hatRight;
    private volatile boolean cursorMode;
    private volatile float cursorX = .5f, cursorY = .5f, cursorSpeed = 1f;
    private boolean cursorDownSent, cursorPrepared;
    private long lastCursorNs;
    private boolean prevLt, prevRt, prevHatUp, prevHatDown, prevHatLeft, prevHatRight;
    private volatile long lastLoopNs;
    private volatile long lastRecoilNs;

    public void attach(AndroidServices services, CompositorEngine compositor, PerDisplayInputRouter inputRouter) {
        this.compositor = compositor;
        this.inputRouter = inputRouter;
        this.inputManager = services != null ? services.inputManager : null;
        if (inputManager != null && !hotplugRegistered) {
            try {
                inputManager.registerInputDeviceListener(hotplugListener, null);
                hotplugRegistered = true;
            } catch (RuntimeException ignored) {
            }
        }
        if (services != null && services.context != null) {
            this.vibrator = (Vibrator) services.context.getSystemService(Context.VIBRATOR_SERVICE);
        }
        startIfNeeded();
    }

    public void setInjectionSuspended(boolean value) {
        suspended.set(value);
        if (value) releaseAll();
    }

    public void pushGyro(float dx, float dy) {
        synchronized (lock) {
            for (Runtime rt : runtimes.values()) {
                rt.gyroDx += dx;
                rt.gyroDy += dy;
            }
        }
    }

    public synchronized void setProfile(String pkg, String payload) {
        if (pkg == null || pkg.isEmpty()) return;
        GamepadProfile parsed = GamepadProfile.parse(pkg, payload);
        profiles.put(pkg, parsed.buttons.isEmpty() || !parsed.joystick.enabled ? null : parsed);
        Runtime old = runtimes.put(pkg, new Runtime(parsed));
        if (old != null) releaseRuntime(old);
        startIfNeeded();
        if (profiles.isEmpty()) stop();
    }

    public String stateJson() {
        return String.format(Locale.US,
                "{\"reader\":%s,\"nodes\":%d,\"events\":%d,\"last\":\"%s\",\"profiles\":%d,\"held\":\"%s\"," +
                        "\"lx\":%.2f,\"ly\":%.2f,\"rx\":%.2f,\"ry\":%.2f,\"lt\":%s,\"rt\":%s,\"cursor\":%s}",
                readerAlive ? "true" : "false", readerNodes, eventCount,
                lastEvent.replace('"', '\''), profiles.size(), String.join(",", heldKeys),
                lx, ly, rx, ry, lt ? "true" : "false", rt ? "true" : "false",
                cursorMode ? "true" : "false");
    }

    private void restartReader() {
        if (!loopRunning.get()) return;
        if (reader != null) reader.stop();
        reader = new GamepadInputReader(new GamepadInputReader.Events() {
            @Override public void onButton(String key, boolean down) { onGamepadButton(key, down); }
            @Override public void onAxis(String axis, float value) { onGamepadAxis(axis, value); }
            @Override public void onReaderState(boolean alive, int count, String names) {
                readerAlive = alive; readerNodes = count; readerNames = names;
                System.out.println("OPALDESK_GAMEPAD_READER alive=" + alive + " nodes=" + count + " devices=" + names);
            }
        });
        reader.start();
    }

    public synchronized void stop() {
        readerAlive = false;
        if (reader != null) reader.stop();
        reader = null;
        loopRunning.set(false);
        if (inputManager != null && hotplugRegistered) {
            try { inputManager.unregisterInputDeviceListener(hotplugListener); } catch (RuntimeException ignored) { }
            hotplugRegistered = false;
        }
        for (Runtime rt : runtimes.values()) releaseRuntime(rt);
        runtimes.clear();
        profiles.clear();
        resetStates();
    }

    private void startIfNeeded() {
        if (loopRunning.get() || profiles.isEmpty()) return;
        loopRunning.set(true);
        System.out.println("OPALDESK_GAMEPAD_ENGINE_START profiles=" + profiles.size());
        lastLoopNs = System.nanoTime();
        reader = new GamepadInputReader(new GamepadInputReader.Events() {
            @Override public void onButton(String key, boolean down) { onGamepadButton(key, down); }
            @Override public void onAxis(String axis, float value) { onGamepadAxis(axis, value); }
            @Override public void onReaderState(boolean alive, int count, String names) {
                readerAlive = alive; readerNodes = count; readerNames = names;
                System.out.println("OPALDESK_GAMEPAD_READER alive=" + alive + " nodes=" + count + " devices=" + names);
            }
        });
        reader.start();
        loopExecutor.scheduleAtFixedRate(this::loop, 0L, 4L, TimeUnit.MILLISECONDS);
    }

    private void loop() {
        long now = System.nanoTime();
        long dtNs = now - lastLoopNs;
        lastLoopNs = now;
        float dt = Math.min(.05f, dtNs / 1_000_000_000f);
        synchronized (lock) {
            for (Map.Entry<String, GamepadProfile> e : profiles.entrySet()) {
                if (e.getValue() == null) continue;
                Runtime rt = runtimes.get(e.getKey());
                if (rt != null) frame(e.getValue(), rt, dt, now);
            }
        }
    }

    /** L3+R3 virtual cursor: sticks move a pointer, A taps, B exits, D-pad adjusts speed. */
    private void processCursorFrame(GamepadProfile p, float dt) {
        long now = System.nanoTime();
        if (!cursorPrepared) {
            for (Runtime r : runtimes.values()) releaseRuntime(r);
            cursorPrepared = true;
            cursorDownSent = false;
            lastCursorNs = now;
            return;
        }
        float stepDt = Math.min(.05f, (now - lastCursorNs) / 1_000_000_000f);
        lastCursorNs = now;
        float leftMag = (float) Math.sqrt(lx * lx + ly * ly);
        float rightMag = (float) Math.sqrt(rx * rx + ry * ry);
        boolean useLeft = leftMag >= rightMag;
        float sx = useLeft ? lx : rx, sy = useLeft ? ly : ry;
        float mag = useLeft ? leftMag : rightMag;
        if (mag < .15f) return;
        float norm = (mag - .15f) / .85f;
        float step = 1.4f * cursorSpeed * norm * norm * stepDt;
        cursorX = Math.max(0f, Math.min(1f, cursorX + sx / mag * step));
        cursorY = Math.max(0f, Math.min(1f, cursorY + sy / mag * step));
        if (cursorDownSent) inject(p.pkg, POINTER_JOYSTICK, MotionEvent.ACTION_MOVE, cursorX, cursorY, lastCursorNs);
    }

    private void toggleCursor(GamepadProfile p) {
        cursorMode = !cursorMode;
        cursorX = .5f; cursorY = .5f;
        cursorSpeed = Math.max(.25f, Math.min(5f, p.settings.cursor));
        cursorPrepared = false;
        cursorDownSent = false;
        for (Runtime r : runtimes.values()) releaseRuntime(r);
    }

    private void handleCursorButton(GamepadProfile p, String key, boolean down) {
        switch (key) {
            case "BUTTON_A":
                if (down && !cursorDownSent) {
                    inject(p.pkg, POINTER_JOYSTICK, MotionEvent.ACTION_DOWN, cursorX, cursorY, System.currentTimeMillis());
                    cursorDownSent = true;
                } else if (!down && cursorDownSent) {
                    inject(p.pkg, POINTER_JOYSTICK, MotionEvent.ACTION_UP, cursorX, cursorY, System.currentTimeMillis());
                    cursorDownSent = false;
                }
                break;
            case "BUTTON_B":
                if (down) {
                    if (cursorDownSent) inject(p.pkg, POINTER_JOYSTICK, MotionEvent.ACTION_UP, cursorX, cursorY, System.currentTimeMillis());
                    cursorMode = false;
                    cursorPrepared = false;
                }
                break;
            case "DPAD_UP": case "DPAD_RIGHT":
                if (down) cursorSpeed = Math.max(.25f, Math.min(5f, cursorSpeed + .25f));
                break;
            case "DPAD_DOWN": case "DPAD_LEFT":
                if (down) cursorSpeed = Math.max(.25f, Math.min(5f, cursorSpeed - .25f));
                break;
            default: break;
        }
    }

    private void frame(GamepadProfile p, Runtime rt, float dt, long nowNs) {
        if (suspended.get()) return;
        if (cursorMode) {
            processCursorFrame(p, dt);
            return;
        }
        int hz = Math.max(30, Math.min(240, p.settings.hz));
        if (nowNs - lastRecoilNs < 1_000_000_000L / hz) return;
        lastRecoilNs = nowNs;

        boolean hasAim = hasRole(p, ROLE_AIM);
        boolean fire = rt.firing.get() || rt.rawHeld.contains("TRIGGER_R2") || rt.rawHeld.contains("BUTTON_R2");
        boolean ads = rt.ads.get() || rt.rawHeld.contains("TRIGGER_L2") || rt.rawHeld.contains("BUTTON_L2");

        processTaps(rt, nowNs);
        if (hasAim) {
            releaseCamera(rt);
            processMovement(p, rt, lx, ly, false, false);
            processAim(rt, rx, ry, p.settings.aimDz, p.settings.aimRadius);
        } else {
            processMovement(p, rt, lx, ly, ads || fire || rx * rx + ry * ry > p.camera.dz * p.camera.dz, fire);
            processCamera(p, rt, rx, ry, ads, fire);
        }
        updateHaptics(p, fire, nowNs);
    }

    private static boolean hasRole(GamepadProfile p, int role) {
        for (GamepadProfile.Button b : p.buttons) if (b.role == role) return true;
        return false;
    }

    private void processMovement(GamepadProfile p, Runtime rt, float mx, float my,
                                 boolean aimingOrCamera, boolean firing) {
        GamepadProfile.Joystick j = p.joystick;
        boolean jiggling = j.jiggle && firing;
        if (jiggling) {
            long now = System.currentTimeMillis();
            long half = (long) (180L / Math.max(.5f, Math.min(2f, j.jiggleSpeed)));
            if (!rt.jiggleStarted) {
                rt.jiggleStarted = true;
                rt.jiggleStart = now;
                rt.lastJiggleDirection = j.jiggleRandom && Math.random() < .5 ? -1 :
                        (rt.lastJiggleDirection == 1 ? -1 : 1);
                float amp = rt.lastJiggleDirection * (.75f + noise(j.jiggleRandomness, .25f));
                rt.jiggleFromX = 0f; rt.jiggleToX = amp;
                rt.jiggleFromY = 0f; rt.jiggleToY = noise(j.jiggleRandomness, .10f);
                rt.jiggleDuration = j.jiggleHuman ? half * (1f + noise(j.jiggleRandomness, .4f)) : half;
            }
            if (now - rt.jiggleStart >= rt.jiggleDuration) {
                rt.jiggleStart = now;
                rt.jiggleFromX = rt.jiggleToX; rt.jiggleFromY = rt.jiggleToY;
                rt.lastJiggleDirection = j.jiggleRandom && Math.random() < .25
                        ? rt.lastJiggleDirection : -rt.lastJiggleDirection;
                rt.jiggleToX = rt.lastJiggleDirection * (.75f + noise(j.jiggleRandomness, .25f));
                rt.jiggleToY = noise(j.jiggleRandomness, .10f);
                rt.jiggleDuration = j.jiggleHuman ? half * (1f + noise(j.jiggleRandomness, .4f)) : half;
            }
            float progress = Math.min(1f, (now - rt.jiggleStart) / Math.max(1f, rt.jiggleDuration));
            float smooth = .5f * (1f - (float) Math.cos(progress * Math.PI));
            if (Math.sqrt(mx * mx + my * my) <= j.dz) {
                mx = rt.jiggleFromX + (rt.jiggleToX - rt.jiggleFromX) * smooth;
                my = rt.jiggleFromY + (rt.jiggleToY - rt.jiggleFromY) * smooth;
            }
        } else if (rt.jiggleStarted) {
            rt.jiggleStarted = false;
        }

        float mag = (float) Math.sqrt(mx * mx + my * my);
        float cx = j.cx, cy = j.cy;
        float radius = j.radius;
        if (mag > j.dz) {
            float norm = (mag - j.dz) / Math.max(.01f, j.odz - j.dz);
            float sprint = mag >= j.sprint ? 1.25f : 1f;
            float dist = norm * radius * sprint;
            float x = cx + mx / mag * dist;
            float y = cy + my / mag * dist;
            if (!rt.joystickActive) {
                rt.joystickActive = true;
                rt.joystickDown = System.currentTimeMillis();
                inject(p.pkg, POINTER_JOYSTICK, MotionEvent.ACTION_DOWN, cx, cy, rt.joystickDown);
            }
            inject(p.pkg, POINTER_JOYSTICK, MotionEvent.ACTION_MOVE, x, y, rt.joystickDown);
        } else if (j.raa && aimingOrCamera) {
            rt.ditherPhase += .4f;
            float x = cx + (float) Math.sin(rt.ditherPhase) * radius * .035f;
            if (!rt.joystickActive) {
                rt.joystickActive = true;
                rt.joystickDown = System.currentTimeMillis();
                inject(p.pkg, POINTER_JOYSTICK, MotionEvent.ACTION_DOWN, cx, cy, rt.joystickDown);
            }
            inject(p.pkg, POINTER_JOYSTICK, MotionEvent.ACTION_MOVE, x, cy, rt.joystickDown);
        } else if (rt.joystickActive) {
            rt.joystickActive = false;
            inject(p.pkg, POINTER_JOYSTICK, MotionEvent.ACTION_UP, cx, cy, rt.joystickDown);
        }
    }

    private static float noise(float randomness, float fraction) {
        if (randomness <= 0f) return 0f;
        return (float) (Math.random() * 2 - 1) * fraction * randomness;
    }

    private void processCamera(GamepadProfile p, Runtime rt, float rx, float ry,
                               boolean ads, boolean fire) {
        GamepadProfile.Camera c = p.camera;
        if (!c.enabled) { releaseCamera(rt); return; }
        if (c.mode == 1) {
            float mag = (float) Math.sqrt(rx * rx + ry * ry);
            if (mag <= c.dz) { releaseCamera(rt); return; }
            float norm = (mag - c.dz) / Math.max(.01f, c.odz - c.dz);
            float cx = (c.x1 + c.x2) / 2f, cy = (c.y1 + c.y2) / 2f;
            float radius = c.joystickRadius;
            float dx = c.invertX ? -rx / mag : rx / mag;
            float dy = c.invertY ? -ry / mag : ry / mag;
            if (!rt.cameraActive) {
                rt.cameraActive = true; rt.cameraPointer = POINTER_CAM_A;
                rt.cameraDown = System.currentTimeMillis();
                inject(p.pkg, rt.cameraPointer, MotionEvent.ACTION_DOWN, cx, cy, rt.cameraDown);
            }
            inject(p.pkg, rt.cameraPointer, MotionEvent.ACTION_MOVE,
                    cx + dx * norm * radius, cy + dy * norm * radius, rt.cameraDown);
            return;
        }
        float mag = (float) Math.sqrt(rx * rx + ry * ry);
        boolean recoil = c.anti && fire && (!c.antiAdsOnly || ads);
        boolean gyroActive = rt.gyroDx != 0f || rt.gyroDy != 0f;
        if (mag <= c.dz && !recoil && !gyroActive) {
            rt.smoothDx = 0f; rt.smoothDy = 0f;
            releaseCamera(rt);
            return;
        }
        float step = c.maxStep;
        float adsFactor = c.adsOn && ads ? c.ads : 1f;
        float targetDx = rt.gyroDx * adsFactor;
        float targetDy = (recoil ? c.antiSpeed * step * .012f : 0f) + rt.gyroDy * adsFactor;
        rt.gyroDx = 0f; rt.gyroDy = 0f;
        if (mag > c.dz) {
            float norm = (mag - c.dz) / Math.max(.01f, c.odz - c.dz);
            float dx = c.invertX ? -rx / mag : rx / mag;
            float dy = c.invertY ? -ry / mag : ry / mag;
            float curveX = curve(norm, c.curve, c.flickThreshold, c.flickBoost, adsFactor > 1f ? 1.2f : c.flickBoost, false);
            float curveY = curve(norm, c.curve, c.flickThreshold, c.flickBoost, c.flickBoost, true);
            targetDx += dx * curveX * c.sx * adsFactor * step;
            targetDy += dy * curveY * c.sy * adsFactor * step;
        }
        float alpha = 1f - Math.max(0f, Math.min(.8f, c.smoothing));
        rt.smoothDx = alpha * targetDx + (1f - alpha) * rt.smoothDx;
        rt.smoothDy = alpha * targetDy + (1f - alpha) * rt.smoothDy;
        float cx = (c.x1 + c.x2) / 2f, cy = (c.y1 + c.y2) / 2f;
        if (!rt.cameraActive) {
            rt.cameraActive = true; rt.cameraPointer = POINTER_CAM_A;
            rt.cameraX = cx; rt.cameraY = cy; rt.cameraDown = System.currentTimeMillis();
            inject(p.pkg, rt.cameraPointer, MotionEvent.ACTION_DOWN, cx, cy, rt.cameraDown);
        }
        rt.cameraX += rt.smoothDx;
        rt.cameraY += rt.smoothDy;
        float marginX = (c.x2 - c.x1) * .15f, marginY = (c.y2 - c.y1) * .15f;
        boolean edge = rt.cameraX <= c.x1 + marginX || rt.cameraX >= c.x2 - marginX ||
                rt.cameraY <= c.y1 + marginY || rt.cameraY >= c.y2 - marginY;
        if (edge) {
            int next = rt.cameraPointer == POINTER_CAM_A ? POINTER_CAM_B : POINTER_CAM_A;
            inject(p.pkg, next, MotionEvent.ACTION_DOWN, cx, cy, System.currentTimeMillis());
            inject(p.pkg, rt.cameraPointer, MotionEvent.ACTION_UP, rt.cameraX, rt.cameraY, rt.cameraDown);
            rt.cameraPointer = next;
            rt.cameraX = cx; rt.cameraY = cy; rt.cameraDown = System.currentTimeMillis();
        } else {
            inject(p.pkg, rt.cameraPointer, MotionEvent.ACTION_MOVE, rt.cameraX, rt.cameraY, rt.cameraDown);
        }
    }

    private static float curve(float mag, int mode, float threshold, float boost, float effectiveBoost, boolean vertical) {
        switch (mode) {
            case 0: return mag;
            case 1: return (float) Math.pow(mag, 1.25);
            case 2: return .30f * mag + .70f * (float) Math.pow(mag, 2.2);
            case 3:
                if (mag <= threshold) {
                    float scale = mag / threshold;
                    return (.25f * scale + .75f * (float) Math.pow(scale, 2.2)) * .85f;
                }
                float t = (mag - threshold) / Math.max(.01f, 1f - threshold);
                if (vertical) return .85f + t * .15f;
                return .85f + t * (effectiveBoost - .85f);
            default: return mag;
        }
    }

    private void releaseCamera(Runtime rt) {
        if (!rt.cameraActive) return;
        inject(rt.profile.pkg, rt.cameraPointer, MotionEvent.ACTION_UP, rt.cameraX, rt.cameraY, rt.cameraDown);
        rt.cameraActive = false;
        rt.smoothDx = 0f; rt.smoothDy = 0f;
    }

    private void processAim(Runtime rt, float ax, float ay, float dz, float radius) {
        if (rt.aimStack.isEmpty()) return;
        GamepadProfile.Button entry = rt.aimStack.get(rt.aimStack.size() - 1);
        float mag = (float) Math.sqrt(ax * ax + ay * ay);
        float x = entry.x, y = entry.y;
        if (mag >= dz) {
            float norm = (mag - dz) / Math.max(.01f, 1f - dz);
            x += ax / mag * norm * radius;
            y += ay / mag * norm * radius;
        }
        inject(rt.profile.pkg, entry.pointerId, MotionEvent.ACTION_MOVE, x, y, entry.downTime);
    }

    private void updateHaptics(GamepadProfile p, boolean firing, long nowNs) {
        if (!p.settings.haptic || !p.settings.hapticFire || !firing || vibrator == null) return;
        if (nowNs - lastRecoilNs < 110_000_000L) return;
        try { vibrator.vibrate(18L); } catch (RuntimeException ignored) { }
    }

    private void onGamepadButton(String key, boolean down) {
        eventCount++;
        lastEvent = key + (down ? " down" : " up");
        if (eventCount <= 12) System.out.println("OPALDESK_GAMEPAD_EVENT " + lastEvent);
        if (down && !heldKeys.contains(key)) heldKeys.add(key);
        if (!down) heldKeys.remove(key);
        synchronized (lock) {
            for (Map.Entry<String, GamepadProfile> e : profiles.entrySet()) {
                if (e.getValue() == null) continue;
                Runtime rt = runtimes.get(e.getKey());
                if (rt == null) continue;
                if (down && !rt.rawHeld.add(key)) continue;
                if (!down && !rt.rawHeld.remove(key)) continue;
                if (down && (key.equals("BUTTON_THUMBL") || key.equals("BUTTON_THUMBR"))) {
                    String other = key.equals("BUTTON_THUMBL") ? "BUTTON_THUMBR" : "BUTTON_THUMBL";
                    if (rt.rawHeld.contains(other)) {
                        handleButton(e.getValue(), rt, other, false);
                        toggleCursor(e.getValue());
                        continue;
                    }
                }
                if (cursorMode) {
                    handleCursorButton(e.getValue(), key, down);
                    continue;
                }
                handleButton(e.getValue(), rt, key, down);
            }
        }
    }

    private void handleButton(GamepadProfile p, Runtime rt, String key, boolean down) {
        String combo = findCombo(p, key, rt.rawHeld);
        String effective = combo != null ? combo : key;
        for (GamepadProfile.Button b : p.buttons) {
            if (!canonical(b.key).equals(canonical(effective))) continue;
            switch (b.role) {
                case 5: if (down) p.camera.anti = !p.camera.anti; continue;
                case 6: if (down) p.joystick.jiggle = !p.joystick.jiggle; continue;
                case 7: continue;
                default: break;
            }
            if (b.role == 4) {
                if (down) {
                    int pid = rt.alloc(b.id);
                    if (pid < 0) continue;
                    b.pointerId = pid; b.downTime = System.currentTimeMillis();
                    rt.aimStack.add(b);
                    inject(p.pkg, pid, MotionEvent.ACTION_DOWN, b.x, b.y, b.downTime);
                } else {
                    rt.aimStack.remove(b);
                    rt.release(b.id);
                    inject(p.pkg, b.pointerId, MotionEvent.ACTION_UP, b.x, b.y, b.downTime);
                }
                continue;
            }
            if (b.role == 2) rt.firing.set(down);
            if (b.role == 3) rt.ads.set(down);
            if (down) pressButton(p, rt, b);
            else liftButton(p, rt, b);
        }
    }

    private static String canonical(String key) {
        if (key == null) return "";
        String[] parts = key.toUpperCase(Locale.US).split("\\+");
        List<String> out = new ArrayList<>();
        for (String part : parts) if (!part.trim().isEmpty()) out.add(part.trim());
        return String.join("+", out);
    }

    private static String findCombo(GamepadProfile p, String trigger, java.util.Set<String> held) {
        for (GamepadProfile.Button b : p.buttons) {
            String key = canonical(b.key);
            if (!key.contains("+")) continue;
            String[] parts = key.split("\\+");
            if (parts.length != 2 || !parts[1].equals(canonical(trigger))) continue;
            if (held.contains(parts[0])) return key;
        }
        return null;
    }

    private void pressButton(GamepadProfile p, Runtime rt, GamepadProfile.Button b) {
        if (b.held) return;
        b.held = true;
        b.downTime = System.currentTimeMillis();
        int pid = rt.alloc(b.id);
        if (pid < 0) return;
        b.pointerId = pid;
        if (b.mode == 2) {
            final int pointer = pid;
            long period = Math.max(20L, 1000L / Math.max(4, Math.min(30, b.rate)));
            java.util.concurrent.ScheduledFuture<?> job = loopExecutor.scheduleAtFixedRate(() -> {
                synchronized (lock) {
                    if (!b.held) return;
                    float dx = (float) (Math.random() * 2 - 1) * 2.5f + noise(b.jitter, b.radius);
                    float dy = (float) (Math.random() * 2 - 1) * 2.5f + noise(b.jitter, b.radius);
                    inject(p.pkg, pointer, MotionEvent.ACTION_DOWN, b.x + dx, b.y + dy, System.currentTimeMillis());
                    inject(p.pkg, pointer, MotionEvent.ACTION_UP, b.x + dx, b.y + dy, System.currentTimeMillis());
                }
            }, 0L, period, TimeUnit.MILLISECONDS);
            rt.rapidJobs.put(b.id, b);
        } else if (b.mode == 1) {
            inject(p.pkg, pid, MotionEvent.ACTION_DOWN, b.x, b.y, b.downTime);
            for (int i = 0; i < rt.taps.length; i++) {
                if (rt.taps[i] == null) {
                    long now = System.nanoTime();
                    long duration = TAP_MIN_MS + (long) (Math.random() * TAP_RANGE_MS);
                    rt.taps[i] = b;
                    rt.tapX[i] = b.x + (float) (Math.random() * 2 - 1) * 2.5f;
                    rt.tapY[i] = b.y + (float) (Math.random() * 2 - 1) * 2.5f;
                    rt.tapMove[i] = now + duration * 500_000L;
                    rt.tapRelease[i] = now + duration * 1_000_000L;
                    break;
                }
            }
        } else {
            inject(p.pkg, pid, MotionEvent.ACTION_DOWN, b.x, b.y, b.downTime);
        }
    }

    private void liftButton(GamepadProfile p, Runtime rt, GamepadProfile.Button b) {
        if (!b.held) return;
        b.held = false;
        if (b.mode == 2) rt.rapidJobs.remove(b.id);
        if (b.mode == 1) return;
        inject(p.pkg, b.pointerId, MotionEvent.ACTION_UP, b.x, b.y, System.currentTimeMillis());
        rt.release(b.id);
    }

    private void processTaps(Runtime rt, long nowNs) {
        for (int i = 0; i < rt.taps.length; i++) {
            GamepadProfile.Button b = rt.taps[i];
            if (b == null) continue;
            if (nowNs >= rt.tapRelease[i]) {
                inject(rt.profile.pkg, b.pointerId, MotionEvent.ACTION_UP, rt.tapX[i], rt.tapY[i], b.downTime);
                rt.taps[i] = null;
                rt.release(b.id);
            } else if (nowNs >= rt.tapMove[i]) {
                inject(rt.profile.pkg, b.pointerId, MotionEvent.ACTION_MOVE, rt.tapX[i], rt.tapY[i], b.downTime);
                rt.tapMove[i] = Long.MAX_VALUE;
            }
        }
    }

    private void onGamepadAxis(String axis, float value) {
        eventCount++;
        lastEvent = axis + "=" + String.format(Locale.US, "%.2f", value);
        if (eventCount <= 12) System.out.println("OPALDESK_GAMEPAD_EVENT " + lastEvent);
        synchronized (lock) {
            switch (axis) {
                case "LEFT_X": lx = value; break;
                case "LEFT_Y": ly = value; break;
                case "RIGHT_X": rx = value; break;
                case "RIGHT_Y": ry = value; break;
                case "TRIGGER_L2": lt = value > .30f; break;
                case "TRIGGER_R2": rt = value > .30f; break;
                case "HAT_X": hatLeft = value < -.5f; hatRight = value > .5f; break;
                case "HAT_Y": hatUp = value < -.5f; hatDown = value > .5f; break;
                default: break;
            }
            for (Runtime r : runtimes.values()) {
                if (lt) r.rawHeld.add("BUTTON_L2"); else r.rawHeld.remove("BUTTON_L2");
                if (rt) r.rawHeld.add("BUTTON_R2"); else r.rawHeld.remove("BUTTON_R2");
                if (hatUp) r.rawHeld.add("DPAD_UP"); else r.rawHeld.remove("DPAD_UP");
                if (hatDown) r.rawHeld.add("DPAD_DOWN"); else r.rawHeld.remove("DPAD_DOWN");
                if (hatLeft) r.rawHeld.add("DPAD_LEFT"); else r.rawHeld.remove("DPAD_LEFT");
                if (hatRight) r.rawHeld.add("DPAD_RIGHT"); else r.rawHeld.remove("DPAD_RIGHT");
            }
            if (lt != prevLt) { prevLt = lt; dispatchMapped("TRIGGER_L2", lt); }
            if (rt != prevRt) { prevRt = rt; dispatchMapped("TRIGGER_R2", rt); }
            if (hatUp != prevHatUp) { prevHatUp = hatUp; dispatchMapped("DPAD_UP", hatUp); }
            if (hatDown != prevHatDown) { prevHatDown = hatDown; dispatchMapped("DPAD_DOWN", hatDown); }
            if (hatLeft != prevHatLeft) { prevHatLeft = hatLeft; dispatchMapped("DPAD_LEFT", hatLeft); }
            if (hatRight != prevHatRight) { prevHatRight = hatRight; dispatchMapped("DPAD_RIGHT", hatRight); }
        }
    }

    private void dispatchMapped(String key, boolean down) {
        for (Map.Entry<String, GamepadProfile> e : profiles.entrySet()) {
            if (e.getValue() == null) continue;
            Runtime rt = runtimes.get(e.getKey());
            if (rt != null) handleButton(e.getValue(), rt, key, down);
        }
    }

    private void inject(String pkg, int pointerId, int action, float nx, float ny, long down) {
        if (suspended.get() || compositor == null || inputRouter == null) return;
        WindowSession ws = compositor.findWindowByPackage(pkg);
        if (ws == null) return;
        float x = Math.max(0f, Math.min(1f, nx)) * ws.contentWidth;
        float y = Math.max(0f, Math.min(1f, ny)) * ws.contentHeight;
        float pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        inputRouter.injectWindowMotion(ws, action, down, System.currentTimeMillis(),
                InputDevice.SOURCE_TOUCHSCREEN, 0, 0, 0f, 0f,
                new int[]{pointerId}, new int[]{MotionEvent.TOOL_TYPE_FINGER},
                new float[]{x}, new float[]{y}, new float[]{pressure}, 0,
                new float[]{24f}, new float[]{20f});
    }

    private void releaseAll() {
        synchronized (lock) {
            for (Runtime rt : runtimes.values()) releaseRuntime(rt);
            resetStates();
        }
    }

    private void releaseRuntime(Runtime rt) {
        releaseCamera(rt);
        if (rt.joystickActive) {
            inject(rt.profile.pkg, POINTER_JOYSTICK, MotionEvent.ACTION_UP,
                    rt.profile.joystick.cx, rt.profile.joystick.cy, rt.joystickDown);
            rt.joystickActive = false;
        }
        for (GamepadProfile.Button b : rt.profile.buttons) {
            if (b.held) inject(rt.profile.pkg, b.pointerId, MotionEvent.ACTION_UP, b.x, b.y, b.downTime);
            b.held = false;
            rt.release(b.id);
        }
        for (GamepadProfile.Button b : rt.taps) if (b != null) rt.release(b.id);
        java.util.Arrays.fill(rt.taps, null);
        rt.rapidJobs.clear();
        rt.aimStack.clear();
        rt.firing.set(false); rt.ads.set(false);
        rt.rawHeld.clear();
    }

    private void resetStates() {
        lx = 0f; ly = 0f; rx = 0f; ry = 0f;
        lt = false; rt = false; hatUp = false; hatDown = false; hatLeft = false; hatRight = false;
        heldKeys.clear();
    }
}
