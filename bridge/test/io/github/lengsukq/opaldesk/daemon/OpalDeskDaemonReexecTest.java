package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.platform.ShellReexecArgv;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class OpalDeskDaemonReexecTest {
    private static final String DAEMON = "io.github.lengsukq.opaldesk.daemon.OpalDeskDaemon";

    @Test public void shellDomainReexecStartsAppProcessDirectly() {
        String[] argv = ShellReexecArgv.build(DAEMON, new String[]{"--root-enhance"}, false);
        assertEquals("/system/bin/app_process", argv[0]);
        assertEquals("/data/local/tmp", argv[1]);
        assertEquals(DAEMON, argv[2]);
        assertEquals("--root-enhance", argv[3]);
    }

    @Test public void nonShellDomainReexecGoesThroughRuncon() {
        String[] argv = ShellReexecArgv.build(DAEMON, new String[0], true);
        assertEquals("/system/bin/runcon", argv[0]);
        assertEquals("u:r:shell:s0", argv[1]);
        assertArrayEquals(
                ShellReexecArgv.build(DAEMON, new String[0], false),
                java.util.Arrays.copyOfRange(argv, 2, argv.length));
    }
}
