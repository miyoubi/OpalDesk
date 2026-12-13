package io.github.lengsukq.opaldesk.daemon.platform;

/** Pure JVM helper for the post-privilege-drop app_process re-exec argv. */
public final class ShellReexecArgv {
    private ShellReexecArgv() {}

    public static String[] build(String daemonClass, String[] originalArgs, boolean useRuncon) {
        String[] appArgv = new String[originalArgs.length + 3];
        appArgv[0] = "/system/bin/app_process";
        appArgv[1] = "/data/local/tmp";
        appArgv[2] = daemonClass;
        System.arraycopy(originalArgs, 0, appArgv, 3, originalArgs.length);
        if (!useRuncon) return appArgv;
        // su/ksu domains often refuse a direct setcon write. runcon with uid already
        // dropped to 2000 is the only way to reach the real adb-shell SELinux domain.
        String[] argv = new String[appArgv.length + 2];
        argv[0] = "/system/bin/runcon";
        argv[1] = "u:r:shell:s0";
        System.arraycopy(appArgv, 0, argv, 2, appArgv.length);
        return argv;
    }
}
