package io.github.lengsukq.opaldesk.daemon.input;

import android.view.MotionEvent;

import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;

import java.io.DataInputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Reads physical gamepad events from /dev/input as shell and maps them to touch presses inside
 * each app's VirtualDisplay. Profiles are pushed by the helper as a compact text format.
 */
public enum GamepadMappingEngine {
    INSTANCE;

    private static final int EV_KEY = 0x01;
    private static final int EV_ABS = 0x03;
    private static final int ABS_RX = 0x05;
    private static final int ABS_Z = 0x09;
    private static final int TRIGGER_THRESHOLD = 96;
    private static final long TAP_MS = 60L;

    private static final class Button {
        final String key;
        final float x, y, radius;
        final int mode; // 0 hold, 1 tap, 2 rapid fire
        final int rapidHz;
        int pointerId;
        long downTime;
        boolean held;
        ScheduledExecutorService rapid;

        Button(String key, float x, float y, float radius, int mode, int rapidHz, int pointerId) {
            this.key = key;
            this.x = x;
            this.y = y;
            this.radius = radius;
            this.mode = mode;
            this.rapidHz = rapidHz;
            this.pointerId = pointerId;
        }
    }

    private final Object lock = new Object();
    private final Map<String, List<Button>> profiles = new LinkedHashMap<>();
    private final ScheduledExecutorService tapExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "OpalGamepadTap");
        t.setDaemon(true);
        return t;
    });
    private CompositorEngine compositor;
    private PerDisplayInputRouter inputRouter;
    private volatile boolean running;
    private Thread readerThread;
    private Process readerProcess;

    public void attach(CompositorEngine compositor, PerDisplayInputRouter inputRouter) {
        this.compositor = compositor;
        this.inputRouter = inputRouter;
    }

    /** payload lines: key,x,y,radius,mode,rapidHz */
    public synchronized void setProfile(String pkg, String payload) {
        if (pkg == null || pkg.isEmpty()) return;
        List<Button> buttons = new ArrayList<>();
        if (payload != null && !payload.isEmpty()) {
            int id = 1;
            for (String line : payload.split("\\r?\\n")) {
                String[] p = line.split(",");
                if (p.length < 4) continue;
                try {
                    String key = p[0].trim();
                    float x = Float.parseFloat(p[1]);
                    float y = Float.parseFloat(p[2]);
                    float radius = Float.parseFloat(p[3]);
                    int mode = p.length > 4 ? Integer.parseInt(p[4]) : 0;
                    int hz = p.length > 5 ? Integer.parseInt(p[5]) : 14;
                    buttons.add(new Button(key, x, y, radius, mode, hz, id++));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (buttons.isEmpty()) profiles.remove(pkg);
        else profiles.put(pkg, buttons);
        if (!profiles.isEmpty() && !running) start();
        if (profiles.isEmpty()) stop();
    }

    public synchronized void stop() {
        running = false;
        if (readerProcess != null) readerProcess.destroy();
        readerProcess = null;
        readerThread = null;
        synchronized (lock) {
            for (List<Button> list : profiles.values()) {
                for (Button b : list) {
                    if (b.rapid != null) {
                        b.rapid.shutdownNow();
                        b.rapid = null;
                    }
                    b.held = false;
                }
            }
        }
    }

    private void start() {
        if (running) return;
        running = true;
        readerThread = new Thread(this::readLoop, "OpalGamepadReader");
        readerThread.setDaemon(true);
        readerThread.start();
    }

    private void readLoop() {
        File dir = new File("/dev/input");
        File[] files = dir.listFiles((d, name) -> name.startsWith("event"));
        if (files == null || files.length == 0) return;
        Arrays.sort(files);
        List<String> paths = new ArrayList<>();
        for (File f : files) paths.add(f.getAbsolutePath());
        List<String> cmd = new ArrayList<>();
        cmd.add("/system/bin/cat");
        cmd.addAll(paths);
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            readerProcess = pb.start();
            InputStream raw = readerProcess.getInputStream();
            DataInputStream stream = new DataInputStream(raw);
            while (running) {
                // struct input_event on 64-bit Android: tv_sec, tv_usec, type, code, value
                stream.readLong();
                stream.readLong();
                int type = Short.toUnsignedInt(stream.readShort());
                int code = Short.toUnsignedInt(stream.readShort());
                int value = stream.readInt();
                if (type == EV_KEY) {
                    String key = keyName(code);
                    if (key != null) handleKey(key, value == 1);
                } else if (type == EV_ABS && (code == ABS_RX || code == ABS_Z)) {
                    String key = code == ABS_RX ? "TRIGGER_L2" : "TRIGGER_R2";
                    handleKey(key, value > TRIGGER_THRESHOLD);
                }
            }
        } catch (Exception e) {
            System.err.println("OPALDESK_GAMEPAD_READER_END " + e);
        } finally {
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

    private void handleKey(String key, boolean down) {
        synchronized (lock) {
            for (Map.Entry<String, List<Button>> e : profiles.entrySet()) {
                for (Button b : e.getValue()) {
                    if (!key.equals(b.key)) continue;
                    String pkg = e.getKey();
                    if (down) {
                        if (b.held) continue;
                        b.held = true;
                        b.downTime = System.currentTimeMillis();
                        if (b.mode == 0) inject(pkg, b, MotionEvent.ACTION_DOWN);
                        else if (b.mode == 1) scheduleTap(pkg, b);
                        else startRapid(pkg, b);
                    } else {
                        if (!b.held) continue;
                        b.held = false;
                        if (b.rapid != null) {
                            b.rapid.shutdownNow();
                            b.rapid = null;
                        }
                        if (b.mode == 0) inject(pkg, b, MotionEvent.ACTION_UP);
                    }
                }
            }
        }
    }

    private void scheduleTap(String pkg, Button b) {
        tapExecutor.schedule(() -> {
            inject(pkg, b, MotionEvent.ACTION_DOWN);
            tapExecutor.schedule(() -> inject(pkg, b, MotionEvent.ACTION_UP), TAP_MS, TimeUnit.MILLISECONDS);
        }, 0L, TimeUnit.MILLISECONDS);
    }

    private void startRapid(String pkg, Button b) {
        b.rapid = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "OpalGamepadRapid");
            t.setDaemon(true);
            return t;
        });
        long period = Math.max(20L, 1000L / Math.max(4, b.rapidHz));
        b.rapid.scheduleAtFixedRate(() -> scheduleTap(pkg, b), 0L, period, TimeUnit.MILLISECONDS);
    }

    private void inject(String pkg, Button b, int action) {
        if (compositor == null || inputRouter == null) return;
        WindowSession ws = compositor.findWindowByPackage(pkg);
        if (ws == null) return;
        float x = b.x * ws.contentWidth;
        float y = b.y * ws.contentHeight;
        long now = System.currentTimeMillis();
        float pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        inputRouter.injectWindowMotion(
                ws, action, b.downTime, now, android.view.InputDevice.SOURCE_TOUCHSCREEN,
                0, 0, 0f, 0f,
                new int[]{b.pointerId}, new int[]{MotionEvent.TOOL_TYPE_FINGER},
                new float[]{x}, new float[]{y}, new float[]{pressure}, 0,
                new float[]{24f}, new float[]{20f});
    }
}
