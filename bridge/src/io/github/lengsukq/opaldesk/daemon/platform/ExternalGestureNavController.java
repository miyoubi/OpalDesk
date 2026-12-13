package io.github.lengsukq.opaldesk.daemon.platform;

import io.github.lengsukq.opaldesk.daemon.util.ShellCommand;

/**
 * Switches AOSP gesture navigation to three-button mode while an external desktop is
 * active, so edge drags cannot trigger the system Back gesture. The daemon runs as
 * shell and can normally read/write secure settings; root is only a fallback.
 * The original mode is restored on session end, helper death or daemon shutdown.
 */
public enum ExternalGestureNavController {
    INSTANCE;

    private static final String SETTING = "navigation_mode";
    static final int MODE_THREE_BUTTON = 0;
    static final int MODE_GESTURE = 2;
    private static final long TIMEOUT_MS = 4000L;

    private static final String[] SU_PATHS = {
            "su", "/system/bin/su", "/system/xbin/su", "/sbin/su",
            "/data/adb/ksu/bin/su", "/data/adb/ap/bin/su",
    };

    private int depth;
    private int savedMode = -1;

    public synchronized boolean suppress() {
        if (depth++ > 0) return true;
        int mode = readMode();
        if (mode != MODE_GESTURE) return true;
        if (!writeMode(MODE_THREE_BUTTON)) {
            depth--;
            return false;
        }
        savedMode = mode;
        return true;
    }

    public synchronized void restore() {
        if (depth <= 0) return;
        if (--depth > 0) return;
        restoreSaved();
    }

    public synchronized void restoreAll() {
        depth = 0;
        restoreSaved();
    }

    private void restoreSaved() {
        if (savedMode < 0) return;
        writeMode(savedMode);
        savedMode = -1;
    }

    static int parseMode(String raw) {
        if (raw == null) return -1;
        String value = raw.trim();
        if (value.isEmpty()) return -1;
        try {
            int mode = Integer.parseInt(value);
            return mode >= 0 ? mode : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    static boolean needsSuppression(int mode) {
        return mode == MODE_GESTURE;
    }

    private static int readMode() {
        ShellCommand.Result shell = ShellCommand.runWithTimeout(TIMEOUT_MS,
                "settings", "get", "secure", SETTING);
        if (shell.exitCode == 0) return parseMode(shell.output);
        for (String su : SU_PATHS) {
            ShellCommand.Result root = ShellCommand.runWithTimeout(TIMEOUT_MS,
                    su, "-c", "settings get secure " + SETTING);
            int mode = parseMode(root.output);
            if (mode >= 0) return mode;
        }
        return -1;
    }

    private static boolean writeMode(int mode) {
        String value = Integer.toString(mode);
        ShellCommand.Result shell = ShellCommand.runWithTimeout(TIMEOUT_MS,
                "settings", "put", "secure", SETTING, value);
        if (shell.exitCode == 0 && readMode() == mode) return true;
        for (String su : SU_PATHS) {
            ShellCommand.Result root = ShellCommand.runWithTimeout(TIMEOUT_MS,
                    su, "-c", "settings put secure " + SETTING + " " + value);
            if (root.exitCode == 0 && readMode() == mode) return true;
        }
        return false;
    }
}
