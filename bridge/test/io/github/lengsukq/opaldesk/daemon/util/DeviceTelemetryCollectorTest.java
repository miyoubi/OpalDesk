package io.github.lengsukq.opaldesk.daemon.util;

import static org.junit.Assert.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileWriter;
import java.util.Arrays;

public class DeviceTelemetryCollectorTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void parseCpuStatLineAndComputePercent() {
        DeviceTelemetryCollector.CpuTicks prev =
                DeviceTelemetryCollector.parseCpuStatLine("cpu0 100 0 50 850 0 0 0 0");
        DeviceTelemetryCollector.CpuTicks cur =
                DeviceTelemetryCollector.parseCpuStatLine("cpu0 160 0 90 900 0 0 0 0");
        assertEquals(67, DeviceTelemetryCollector.computeCpuPercent(prev, cur));
    }

    @Test
    public void parseMemInfoTotalAndAvailable() {
        DeviceTelemetryCollector.MemInfoSample sample = DeviceTelemetryCollector.parseMemInfo(Arrays.asList(
                "MemTotal:       12288000 kB",
                "MemFree:         1000000 kB",
                "MemAvailable:    5120000 kB"
        ));
        assertEquals(12288000L, sample.totalKb);
        assertEquals(5120000L, sample.availableKb);
    }

    @Test
    public void normalizeTempAndFreqUnits() {
        assertEquals(42.5f, DeviceTelemetryCollector.normalizeTempCelsius(42500L), 0.01f);
        assertEquals(36.2f, DeviceTelemetryCollector.normalizeTempCelsius(362L), 0.01f);
        assertEquals(65.0f, DeviceTelemetryCollector.normalizeTempCelsius(65L), 0.01f);
        assertEquals(2133, DeviceTelemetryCollector.normalizeFreqToMhz(2_133_000_000L));
        assertEquals(1800, DeviceTelemetryCollector.normalizeFreqToMhz(1_800_000L));
    }

    @Test
    public void collectJsonFromMockedProcAndSys() throws Exception {
        File proc = tmp.newFolder("proc");
        File sys = tmp.newFolder("sys");

        writeText(new File(proc, "stat"),
                "cpu  100 0 100 800 0 0 0 0\n"
                        + "cpu0 50 0 50 400 0 0 0 0\n"
                        + "cpu1 50 0 50 400 0 0 0 0\n");
        writeText(new File(proc, "meminfo"),
                "MemTotal:       8000000 kB\nMemAvailable:   3000000 kB\n");

        File cpu0Freq = new File(sys, "devices/system/cpu/cpu0/cpufreq");
        cpu0Freq.mkdirs();
        writeText(new File(cpu0Freq, "scaling_cur_freq"), "1800000\n");
        writeText(new File(cpu0Freq, "cpuinfo_max_freq"), "2400000\n");

        File kgsl = new File(sys, "class/kgsl/kgsl-3d0");
        kgsl.mkdirs();
        writeText(new File(kgsl, "gpubusy"), "25 100\n");
        writeText(new File(kgsl, "clock_mhz"), "680\n");

        File tz0 = new File(sys, "class/thermal/thermal_zone0");
        tz0.mkdirs();
        writeText(new File(tz0, "type"), "cpu-0-0\n");
        writeText(new File(tz0, "temp"), "54200\n");

        File tz1 = new File(sys, "class/thermal/thermal_zone1");
        tz1.mkdirs();
        writeText(new File(tz1, "type"), "gpuss-0\n");
        writeText(new File(tz1, "temp"), "49500\n");

        File tz2 = new File(sys, "class/thermal/thermal_zone2");
        tz2.mkdirs();
        writeText(new File(tz2, "type"), "ddr-usr\n");
        writeText(new File(tz2, "temp"), "47100\n");

        File tz3 = new File(sys, "class/thermal/thermal_zone3");
        tz3.mkdirs();
        writeText(new File(tz3, "type"), "cam-isp-0\n");
        writeText(new File(tz3, "temp"), "45200\n");

        DeviceTelemetryCollector collector = new DeviceTelemetryCollector(proc, sys);
        String json = collector.collectJson(false);
        assertTrue(json.contains("\"gpuPct\":25"));
        assertTrue(json.contains("\"gpuMhz\":680"));
        assertTrue(json.contains("\"ramTotalKb\":8000000"));
        assertTrue(json.contains("\"ramAvailKb\":3000000"));
        assertTrue(json.contains("\"cpuTempC\":54.2"));
        assertTrue(json.contains("\"gpuTempC\":49.5"));
        assertTrue(json.contains("\"ddrTempC\":47.1"));
        assertTrue(json.contains("\"camTempC\":45.2"));
        assertTrue(json.contains("\"f\":1800"));
    }

    private static void writeText(File file, String content) throws Exception {
        try (FileWriter fw = new FileWriter(file)) {
            fw.write(content);
        }
    }
}
