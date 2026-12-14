package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.daemon.util.ShellCommand;

import java.io.DataInputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Privileged /dev/input reader: discovers gamepad nodes, decodes input_event and dispatches. */
final class GamepadInputReader {
    interface Events {
        void onButton(String key, boolean down);
        void onAxis(String axis, float normalized);
        void onReaderState(boolean alive, int nodeCount, String deviceNames);
    }

    enum Layout { PLAYSTATION_HID, PLAYSTATION, XBOX, NINTENDO, GENERIC }

    private static final class DeviceMeta {
        String name;
        final Map<Integer, long[]> ranges = new LinkedHashMap<>();
        DeviceMeta(String name) { this.name = name; }
    }

    private static final class NodeInfo {
        final String path;
        final String name;
        final Layout layout;
        final Map<Integer, long[]> absRanges;
        final int rangeMode;

        NodeInfo(String path, DeviceMeta meta) {
            this.path = path;
            this.name = meta == null ? "" : meta.name;
            this.absRanges = meta == null ? new LinkedHashMap<>() : meta.ranges;
            this.layout = classify(this.name);
            this.rangeMode = detectRangeMode(this.absRanges);
        }

        private static Layout classify(String name) {
            String n = name.toLowerCase(Locale.US);
            if (n.contains("dualshock") || n.contains("dualsense") || n.contains("wireless controller") ||
                    n.contains("sony") || n.contains("playstation")) {
                return n.contains("hid") || n.contains("wireless controller") ? Layout.PLAYSTATION_HID : Layout.PLAYSTATION;
            }
            if (n.contains("xbox") || n.contains("xinput")) return Layout.XBOX;
            if (n.contains("switch") || n.contains("nintendo") || n.contains("joy-con")) return Layout.NINTENDO;
            return Layout.GENERIC;
        }

        private static int detectRangeMode(Map<Integer, long[]> ranges) {
            long max = 0;
            for (long[] r : ranges.values()) max = Math.max(max, r[1]);
            if (max > 0 && max <= 255) return 1;
            if (max > 255 && max <= 65535) return 2;
            return 0;
        }

        float normalize(int code, long raw) {
            long[] range = absRanges.get(code);
            if (range != null && range[1] > range[0]) {
                float center = (range[0] + range[1]) / 2f;
                float half = Math.max(1f, (range[1] - range[0]) / 2f);
                return clamp((raw - center) / half);
            }
            switch (rangeMode) {
                case 1: {
                    float d = raw - 128f;
                    return clamp(d > 0f ? d / 127f : d / 128f);
                }
                case 2: {
                    if (raw < 0L) return clamp(raw / 32768f);
                    float d = raw - 32768L;
                    return clamp(d > 0f ? d / 32767f : d / 32768f);
                }
                default:
                    return clamp(raw / 32768f);
            }
        }

        private static float clamp(float v) {
            return Math.max(-1f, Math.min(1f, v));
        }
    }

    private final Events events;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final List<Process> processes = new ArrayList<>();
    private final List<Thread> threads = new ArrayList<>();

    GamepadInputReader(Events events) { this.events = events; }

    void start() {
        if (!running.compareAndSet(false, true)) return;
        List<NodeInfo> nodes = discover();
        StringBuilder names = new StringBuilder();
        for (NodeInfo n : nodes) {
            if (names.length() > 0) names.append(" | ");
            names.append(n.name);
        }
        events.onReaderState(true, nodes.size(), names.toString());
        for (NodeInfo node : nodes) {
            Process process = null;
            try {
                process = new ProcessBuilder("/system/bin/cat", node.path)
                        .redirectErrorStream(true).start();
                final Process nodeProcess = process;
                processes.add(process);
                Thread t = new Thread(() -> readNode(node, nodeProcess), "OpalPad-" + new File(node.path).getName());
                t.setDaemon(true);
                threads.add(t);
                t.start();
            } catch (Exception e) {
                if (process != null) process.destroy();
                System.err.println("OPALDESK_GAMEPAD_NODE_FAIL " + node.path + " " + e);
            }
        }
    }

    void stop() {
        running.set(false);
        for (Process p : processes) p.destroy();
        processes.clear();
        for (Thread t : threads) t.interrupt();
        threads.clear();
        events.onReaderState(false, 0, "");
    }

    boolean isRunning() { return running.get(); }

    private List<NodeInfo> discover() {
        Map<String, DeviceMeta> names = parseGetEventNames();
        File dir = new File("/dev/input");
        File[] files = dir.listFiles((d, name) -> name.startsWith("event"));
        List<NodeInfo> out = new ArrayList<>();
        if (files == null) return out;
        for (File f : files) {
            DeviceMeta meta = names.get(f.getAbsolutePath());
            String name = meta == null ? "" : meta.name;
            if (name.isEmpty()) continue;
            String lower = name.toLowerCase(Locale.US);
            if (!lower.contains("controller") && !lower.contains("gamepad") && !lower.contains("joystick") &&
                    !lower.contains("pad") && !lower.contains("xbox") && !lower.contains("switch")) continue;
            out.add(new NodeInfo(f.getAbsolutePath(), meta));
        }
        return out;
    }

    private static Map<String, DeviceMeta> parseGetEventNames() {
        Map<String, DeviceMeta> out = new LinkedHashMap<>();
        ShellCommand.Result r = ShellCommand.runWithTimeout(new String[]{"getevent", "-p"}, 2500L);
        if (!r.isSuccess()) return out;
        DeviceMeta meta = null;
        for (String raw : r.output.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.startsWith("add device") && line.contains("/dev/input/")) {
                int idx = line.indexOf("/dev/input/");
                int end = line.indexOf(' ', idx);
                String path = end > 0 ? line.substring(idx, end) : line.substring(idx);
                meta = new DeviceMeta("");
                out.put(path, meta);
            } else if (line.startsWith("name:") && meta != null) {
                meta.name = line.substring(5).trim().replace("\"", "");
            } else if (meta != null) {
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("^([0-9a-fA-F]{4})\\s*:.*min\\s+(-?\\d+),\\s*max\\s+(\\d+)")
                        .matcher(line);
                if (m.find()) {
                    try {
                        int code = Integer.parseInt(m.group(1), 16);
                        meta.ranges.put(code, new long[]{Long.parseLong(m.group(2)), Long.parseLong(m.group(3))});
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return out;
    }

    private void readNode(NodeInfo node, Process process) {
        try {
            DataInputStream in = new DataInputStream(process.getInputStream());
            while (running.get()) {
                in.readLong(); // tv_sec
                in.readLong(); // tv_usec
                int type = Short.toUnsignedInt(in.readShort());
                int code = Short.toUnsignedInt(in.readShort());
                int value = in.readInt();
                if (type == 0x01) {
                    String key = keyName(code, node.layout);
                    if (key != null) events.onButton(key, value != 0);
                } else if (type == 0x03) {
                    String axis = axisName(code);
                    if (axis != null) events.onAxis(axis, node.normalize(code, value));
                }
            }
        } catch (Exception ignored) {
        }
    }

    static String axisName(int code) {
        switch (code) {
            case 0x00: return "LEFT_X";
            case 0x01: return "LEFT_Y";
            case 0x03: return "RIGHT_X";
            case 0x04: return "RIGHT_Y";
            case 0x09: return "TRIGGER_L2";
            case 0x05: return "TRIGGER_R2";
            case 0x10: return "HAT_X";
            case 0x11: return "HAT_Y";
            default: return null;
        }
    }

    static String keyName(int code, Layout layout) {
        String mapped = null;
        switch (layout) {
            case PLAYSTATION_HID:
                switch (code) {
                    case 0x130: mapped = "BUTTON_A"; break;
                    case 0x131: mapped = "BUTTON_B"; break;
                    case 0x133: mapped = "BUTTON_Y"; break;
                    case 0x132: mapped = "BUTTON_X"; break;
                    case 0x136: mapped = "BUTTON_L1"; break;
                    case 0x137: mapped = "BUTTON_R1"; break;
                    case 0x138: mapped = "BUTTON_L2"; break;
                    case 0x139: mapped = "BUTTON_R2"; break;
                    case 0x13a: mapped = "BUTTON_SELECT"; break;
                    case 0x13b: mapped = "BUTTON_START"; break;
                    case 0x13d: mapped = "BUTTON_THUMBL"; break;
                    case 0x13e: mapped = "BUTTON_THUMBR"; break;
                    default: break;
                }
                break;
            case PLAYSTATION:
                switch (code) {
                    case 0x130: mapped = "BUTTON_A"; break;
                    case 0x131: mapped = "BUTTON_B"; break;
                    case 0x132: mapped = "BUTTON_X"; break;
                    case 0x133: mapped = "BUTTON_Y"; break;
                    case 0x134: mapped = "BUTTON_L1"; break;
                    case 0x135: mapped = "BUTTON_R1"; break;
                    case 0x136: mapped = "BUTTON_L2"; break;
                    case 0x137: mapped = "BUTTON_R2"; break;
                    case 0x138: mapped = "BUTTON_SELECT"; break;
                    case 0x139: mapped = "BUTTON_START"; break;
                    case 0x13b: mapped = "BUTTON_THUMBL"; break;
                    case 0x13c: mapped = "BUTTON_THUMBR"; break;
                    default: break;
                }
                break;
            case NINTENDO:
                switch (code) {
                    case 0x130: mapped = "BUTTON_B"; break;
                    case 0x131: mapped = "BUTTON_A"; break;
                    case 0x132: mapped = "BUTTON_Y"; break;
                    case 0x133: mapped = "BUTTON_X"; break;
                    case 0x134: mapped = "BUTTON_L1"; break;
                    case 0x135: mapped = "BUTTON_R1"; break;
                    case 0x136: mapped = "BUTTON_L2"; break;
                    case 0x137: mapped = "BUTTON_R2"; break;
                    default: break;
                }
                break;
            default:
                switch (code) {
                    case 0x130: mapped = "BUTTON_A"; break;
                    case 0x131: mapped = "BUTTON_B"; break;
                    case 0x132: case 0x133: mapped = "BUTTON_X"; break;
                    case 0x134: mapped = "BUTTON_Y"; break;
                    case 0x136: mapped = "BUTTON_L1"; break;
                    case 0x137: mapped = "BUTTON_R1"; break;
                    case 0x138: mapped = "BUTTON_L2"; break;
                    case 0x139: mapped = "BUTTON_R2"; break;
                    case 0x13a: mapped = "BUTTON_SELECT"; break;
                    case 0x13b: mapped = "BUTTON_START"; break;
                    case 0x13d: mapped = "BUTTON_THUMBL"; break;
                    case 0x13e: mapped = "BUTTON_THUMBR"; break;
                    default: break;
                }
                break;
        }
        if (mapped != null) return mapped;
        switch (code) {
            case 0x220: case 0x103: return "DPAD_UP";
            case 0x221: case 0x104: return "DPAD_DOWN";
            case 0x222: case 0x105: return "DPAD_LEFT";
            case 0x223: case 0x106: return "DPAD_RIGHT";
            case 0x13f: case 0x2c0: return "BUTTON_PADDLE1";
            case 0x140: case 0x2c1: return "BUTTON_PADDLE2";
            case 0x2c2: return "BUTTON_PADDLE3";
            case 0x2c3: return "BUTTON_PADDLE4";
            default: return null;
        }
    }
}
