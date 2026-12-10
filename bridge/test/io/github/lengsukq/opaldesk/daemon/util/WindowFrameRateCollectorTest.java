package io.github.lengsukq.opaldesk.daemon.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WindowFrameRateCollectorTest {

    @Test
    public void parsesPresentTimestampsIntoAppFps() {
        long nowNs = 50_000_000_000L;
        StringBuilder raw = new StringBuilder("16666666\n");
        for (int i = 60; i >= 1; i--) {
            long t = nowNs - i * 16_666_667L;
            raw.append(t - 2_000_000L).append(' ').append(t).append(' ').append(t + 500_000L).append('\n');
        }
        float fps = WindowFrameRateCollector.parseLatency(raw.toString(), nowNs);
        assertEquals(60f, fps, 1.5f);
    }

    @Test
    public void parsesGfxinfoFrameCounter() {
        String raw = "Graphics info for pid 123 [com.example.game]\n"
                + "Total frames rendered: 4821\n"
                + "Janky frames: 12\n";
        assertEquals(4821L, WindowFrameRateCollector.parseGfxFrameCount(raw));
    }

    @Test
    public void ignoresStaleAndZeroRows() {
        long nowNs = 50_000_000_000L;
        String raw = "16666666\n"
                + "0 0 0\n"
                + "100 1000 2000\n"
                + (nowNs - 10_000_000L) + " " + (nowNs - 10_000_000L) + " 0\n";
        assertTrue(WindowFrameRateCollector.parseLatency(raw, nowNs) <= 0f);
    }
}
