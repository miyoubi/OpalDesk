package io.github.lengsukq.opaldesk.daemon.util;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Collects kernel/sysfs hardware telemetry from the shell daemon ({@code uid=2000}) where
 * {@code /proc/stat}, {@code cpufreq}, {@code thermal_zone*}, GPU, and DDR {@code devfreq} nodes
 * are readable without root on most Android 11-17 devices.
 */
public final class DeviceTelemetryCollector {

    public static final class CpuTicks {
        public final long idle;
        public final long total;

        public CpuTicks(long idle, long total) {
            this.idle = idle;
            this.total = total;
        }
    }

    public static final class CoreSample {
        public final int index;
        public final int usagePct;
        public final int curFreqMhz;
        public final int maxFreqMhz;
        public final boolean online;

        public CoreSample(int index, int usagePct, int curFreqMhz, int maxFreqMhz, boolean online) {
            this.index = index;
            this.usagePct = usagePct;
            this.curFreqMhz = curFreqMhz;
            this.maxFreqMhz = maxFreqMhz;
            this.online = online;
        }
    }

    public static final class MemInfoSample {
        public final long totalKb;
        public final long availableKb;

        public MemInfoSample(long totalKb, long availableKb) {
            this.totalKb = totalKb;
            this.availableKb = availableKb;
        }
    }

    public static final class GpuSample {
        public final int usagePct;
        public final int freqMhz;
        public final long memUsedBytes;

        public GpuSample(int usagePct, int freqMhz, long memUsedBytes) {
            this.usagePct = usagePct;
            this.freqMhz = freqMhz;
            this.memUsedBytes = memUsedBytes;
        }
    }

    public static final class ThermalSample {
        public final float cpuTempC;
        public final float gpuTempC;
        public final float batteryTempC;

        public ThermalSample(float cpuTempC, float gpuTempC, float batteryTempC) {
            this.cpuTempC = cpuTempC;
            this.gpuTempC = gpuTempC;
            this.batteryTempC = batteryTempC;
        }
    }

    private final File procRoot;
    private final File sysRoot;
    private final Map<Integer, CpuTicks> prevCoreTicks = new HashMap<>();
    private CpuTicks prevTotalTicks;

    public DeviceTelemetryCollector() {
        this(new File("/proc"), new File("/sys"));
    }

    DeviceTelemetryCollector(File procRoot, File sysRoot) {
        this.procRoot = procRoot;
        this.sysRoot = sysRoot;
    }

    public synchronized String collectJson() {
        Map<Integer, CpuTicks> curCores = new HashMap<>();
        CpuTicks curTotal = readProcStat(new File(procRoot, "stat"), curCores);

        int totalCpuPct = computeCpuPercent(prevTotalTicks, curTotal);
        if (curTotal != null) prevTotalTicks = curTotal;

        int cpuCount = discoverCpuCount(curCores);
        List<CoreSample> cores = new ArrayList<>(cpuCount);
        for (int i = 0; i < cpuCount; i++) {
            CpuTicks cur = curCores.get(i);
            CpuTicks prev = prevCoreTicks.get(i);
            int usage = computeCpuPercent(prev, cur);
            if (cur != null) prevCoreTicks.put(i, cur);

            boolean online = readCoreOnline(i);
            int curMhz = online ? readCpuFreqMhz(i, "scaling_cur_freq") : 0;
            int maxMhz = readCpuFreqMhz(i, "cpuinfo_max_freq");
            cores.add(new CoreSample(i, usage, curMhz, maxMhz, online));
        }

        MemInfoSample mem = readMemInfo(new File(procRoot, "meminfo"));
        GpuSample gpu = readGpuSample();
        ThermalSample thermal = readThermalSample();
        int ddrCurMhz = readDdrFreqMhz(false);
        int ddrMaxMhz = readDdrFreqMhz(true);

        StringBuilder sb = new StringBuilder(1024);
        sb.append('{');
        sb.append("\"cpuPct\":").append(totalCpuPct);
        sb.append(",\"cores\":[");
        for (int i = 0; i < cores.size(); i++) {
            CoreSample c = cores.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"i\":").append(c.index)
                    .append(",\"u\":").append(c.usagePct)
                    .append(",\"f\":").append(c.curFreqMhz)
                    .append(",\"m\":").append(c.maxFreqMhz)
                    .append(",\"o\":").append(c.online ? 1 : 0)
                    .append('}');
        }
        sb.append(']');
        sb.append(",\"gpuPct\":").append(gpu.usagePct);
        sb.append(",\"gpuMhz\":").append(gpu.freqMhz);
        sb.append(",\"gpuMemBytes\":").append(gpu.memUsedBytes);
        sb.append(",\"ramTotalKb\":").append(mem.totalKb);
        sb.append(",\"ramAvailKb\":").append(mem.availableKb);
        sb.append(",\"cpuTempC\":").append(formatFloatOrNeg(thermal.cpuTempC));
        sb.append(",\"gpuTempC\":").append(formatFloatOrNeg(thermal.gpuTempC));
        sb.append(",\"batTempC\":").append(formatFloatOrNeg(thermal.batteryTempC));
        sb.append(",\"ddrMhz\":").append(ddrCurMhz);
        sb.append(",\"ddrMaxMhz\":").append(ddrMaxMhz);
        sb.append('}');
        return sb.toString();
    }

    private static String formatFloatOrNeg(float value) {
        if (!Float.isFinite(value) || value < 0f) return "-1";
        return String.format(Locale.US, "%.1f", value);
    }

    static CpuTicks parseCpuStatLine(String line) {
        if (line == null) return null;
        String trimmed = line.trim();
        if (!trimmed.startsWith("cpu")) return null;
        String[] parts = trimmed.split("\\s+");
        if (parts.length < 5) return null;
        long total = 0L;
        long idle = 0L;
        for (int i = 1; i < parts.length; i++) {
            long v = parseLongSafe(parts[i], -1L);
            if (v < 0L) return null;
            total += v;
            if (i == 4 || i == 5) idle += v;
        }
        return total > 0L ? new CpuTicks(idle, total) : null;
    }

    static int computeCpuPercent(CpuTicks prev, CpuTicks cur) {
        if (prev == null || cur == null) return -1;
        long dTotal = cur.total - prev.total;
        long dIdle = cur.idle - prev.idle;
        if (dTotal <= 0L) return -1;
        long busy = Math.max(0L, dTotal - dIdle);
        int pct = (int) Math.round((busy * 100.0) / dTotal);
        return Math.max(0, Math.min(100, pct));
    }

    private static CpuTicks readProcStat(File statFile, Map<Integer, CpuTicks> outCores) {
        if (statFile == null || !statFile.canRead()) return null;
        CpuTicks total = null;
        try (BufferedReader br = new BufferedReader(new FileReader(statFile))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("cpu ")) {
                    total = parseCpuStatLine(line);
                } else if (line.startsWith("cpu")) {
                    int space = line.indexOf(' ');
                    if (space > 3) {
                        int coreIdx = (int) parseLongSafe(line.substring(3, space), -1L);
                        if (coreIdx >= 0) {
                            CpuTicks t = parseCpuStatLine(line);
                            if (t != null) outCores.put(coreIdx, t);
                        }
                    }
                } else if (total != null && !outCores.isEmpty()) {
                    break;
                }
            }
        } catch (IOException ignored) {
        }
        return total;
    }

    private int discoverCpuCount(Map<Integer, CpuTicks> statCores) {
        int maxIdx = -1;
        for (Integer idx : statCores.keySet()) {
            if (idx > maxIdx) maxIdx = idx;
        }
        File cpuDir = new File(sysRoot, "devices/system/cpu");
        File[] children = cpuDir.listFiles();
        if (children != null) {
            for (File f : children) {
                String name = f.getName();
                if (name.startsWith("cpu") && name.length() > 3) {
                    int idx = (int) parseLongSafe(name.substring(3), -1L);
                    if (idx > maxIdx) maxIdx = idx;
                }
            }
        }
        return Math.max(0, Math.min(32, maxIdx + 1));
    }

    private boolean readCoreOnline(int index) {
        if (index == 0) return true;
        File f = new File(sysRoot, "devices/system/cpu/cpu" + index + "/online");
        if (!f.canRead()) return true;
        String raw = readFirstLine(f);
        if (raw == null) return true;
        return parseLongSafe(raw.trim(), 1L) != 0L;
    }

    private int readCpuFreqMhz(int index, String node) {
        File f = new File(sysRoot, "devices/system/cpu/cpu" + index + "/cpufreq/" + node);
        String raw = readFirstLine(f);
        if (raw == null) return 0;
        long khz = parseLongSafe(raw.trim(), 0L);
        return khz > 0L ? (int) Math.round(khz / 1000.0) : 0;
    }

    static MemInfoSample parseMemInfo(List<String> lines) {
        long totalKb = -1L;
        long availKb = -1L;
        long freeKb = 0L;
        long buffersKb = 0L;
        long cachedKb = 0L;
        for (String line : lines) {
            if (line == null) continue;
            if (line.startsWith("MemTotal:")) totalKb = extractMemKb(line);
            else if (line.startsWith("MemAvailable:")) availKb = extractMemKb(line);
            else if (line.startsWith("MemFree:")) freeKb = extractMemKb(line);
            else if (line.startsWith("Buffers:")) buffersKb = extractMemKb(line);
            else if (line.startsWith("Cached:")) cachedKb = extractMemKb(line);
        }
        if (availKb < 0L && totalKb > 0L) {
            availKb = Math.max(0L, freeKb + buffersKb + cachedKb);
        }
        return new MemInfoSample(totalKb, availKb);
    }

    private static MemInfoSample readMemInfo(File file) {
        if (file == null || !file.canRead()) return new MemInfoSample(-1L, -1L);
        List<String> lines = new ArrayList<>(12);
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null && lines.size() < 24) {
                lines.add(line);
            }
        } catch (IOException ignored) {
        }
        return parseMemInfo(lines);
    }

    private static long extractMemKb(String line) {
        int colon = line.indexOf(':');
        if (colon < 0) return -1L;
        String rest = line.substring(colon + 1).trim();
        int sp = rest.indexOf(' ');
        String num = sp > 0 ? rest.substring(0, sp) : rest;
        return parseLongSafe(num, -1L);
    }

    private GpuSample readGpuSample() {
        int usage = readGpuUsagePct();
        int freqMhz = readGpuFreqMhz();
        long memBytes = readGpuMemBytes();
        return new GpuSample(usage, freqMhz, memBytes);
    }

    private int readGpuUsagePct() {
        String[] paths = {
                "class/kgsl/kgsl-3d0/gpubusy",
                "class/kgsl/kgsl-3d0/gpu_busy_percentage",
                "class/misc/mali0/device/utilization",
                "devices/platform/gpu/utilization"
        };
        for (String rel : paths) {
            String raw = readFirstLine(new File(sysRoot, rel));
            int pct = parseGpuBusyPercent(raw);
            if (pct >= 0) return pct;
        }
        return -1;
    }

    static int parseGpuBusyPercent(String raw) {
        if (raw == null) return -1;
        String trimmed = raw.trim().replace("%", "");
        if (trimmed.isEmpty()) return -1;
        String[] parts = trimmed.split("\\s+");
        if (parts.length >= 2) {
            long busy = parseLongSafe(parts[0], -1L);
            long total = parseLongSafe(parts[1], -1L);
            if (busy >= 0L && total > 0L) {
                int pct = (int) Math.round((busy * 100.0) / total);
                return Math.max(0, Math.min(100, pct));
            }
        }
        if (parts.length == 1) {
            long pct = parseLongSafe(parts[0], -1L);
            if (pct >= 0L) return (int) Math.min(100L, pct);
        }
        return -1;
    }

    private int readGpuFreqMhz() {
        String mhzRaw = readFirstLine(new File(sysRoot, "class/kgsl/kgsl-3d0/clock_mhz"));
        if (mhzRaw != null) {
            long mhz = parseLongSafe(mhzRaw.trim(), -1L);
            if (mhz > 0L) return (int) mhz;
        }
        String hzRaw = readFirstLine(new File(sysRoot, "class/kgsl/kgsl-3d0/gpuclk"));
        if (hzRaw != null) {
            int mhz = normalizeFreqToMhz(parseLongSafe(hzRaw.trim(), -1L));
            if (mhz > 0) return mhz;
        }
        File devfreqDir = new File(sysRoot, "class/devfreq");
        File[] nodes = devfreqDir.listFiles();
        if (nodes != null) {
            for (File n : nodes) {
                String name = n.getName().toLowerCase(Locale.US);
                if (name.contains("gpu") || name.contains("kgsl") || name.contains("mali") || name.contains("g3d")) {
                    String cur = readFirstLine(new File(n, "cur_freq"));
                    int mhz = normalizeFreqToMhz(parseLongSafe(cur == null ? "" : cur.trim(), -1L));
                    if (mhz > 0) return mhz;
                }
            }
        }
        return -1;
    }

    private long readGpuMemBytes() {
        String kgslAlloc = readFirstLine(new File(sysRoot, "class/kgsl/kgsl-3d0/page_alloc"));
        if (kgslAlloc != null) {
            long bytes = parseLongSafe(kgslAlloc.trim(), -1L);
            if (bytes >= 0L) return bytes;
        }
        String maliPages = readFirstLine(new File(sysRoot, "class/misc/mali0/device/mem_pool_used_pages"));
        if (maliPages != null) {
            long pages = parseLongSafe(maliPages.trim(), -1L);
            if (pages >= 0L) return pages * 4096L;
        }
        return -1L;
    }

    private ThermalSample readThermalSample() {
        float cpuMax = -1f;
        float gpuMax = -1f;
        float batMax = -1f;
        File thermalDir = new File(sysRoot, "class/thermal");
        File[] zones = thermalDir.listFiles();
        if (zones == null) return new ThermalSample(-1f, -1f, -1f);
        for (File z : zones) {
            if (!z.getName().startsWith("thermal_zone")) continue;
            String type = readFirstLine(new File(z, "type"));
            String tempRaw = readFirstLine(new File(z, "temp"));
            if (type == null || tempRaw == null) continue;
            float tempC = normalizeTempCelsius(parseLongSafe(tempRaw.trim(), Long.MIN_VALUE));
            if (tempC < 0f) continue;
            String t = type.trim().toLowerCase(Locale.US);
            if (t.contains("gpu") || t.contains("g3d") || t.contains("kgsl") || t.contains("mali")) {
                if (tempC > gpuMax) gpuMax = tempC;
            } else if (t.contains("batt") || t.contains("battery") || t.contains("bms")) {
                if (tempC > batMax) batMax = tempC;
            } else if (t.contains("cpu") || t.contains("tsens") || t.contains("soc")
                    || t.contains("ap") || t.contains("cluster") || t.contains("prime")
                    || t.contains("big") || t.contains("little")) {
                if (tempC > cpuMax) cpuMax = tempC;
            }
        }
        return new ThermalSample(cpuMax, gpuMax, batMax);
    }

    static float normalizeTempCelsius(long raw) {
        if (raw == Long.MIN_VALUE || raw <= 0L) return -1f;
        float c;
        if (raw > 1000L) c = raw / 1000f;
        else if (raw > 200L) c = raw / 10f;
        else c = (float) raw;
        return (c >= 1f && c <= 130f) ? c : -1f;
    }

    private int readDdrFreqMhz(boolean max) {
        String node = max ? "max_freq" : "cur_freq";
        File busDcvs = new File(sysRoot, "devices/system/cpu/bus_dcvs/DDR");
        int fromBus = scanSubdirsForFreqMhz(busDcvs, node);
        if (fromBus > 0) return fromBus;

        File devfreqDir = new File(sysRoot, "class/devfreq");
        File[] nodes = devfreqDir.listFiles();
        if (nodes == null) return -1;
        String[] priority = {"ddr", "dram", "emc", "mif", "bimc", "llcc", "memlat", "bwmon"};
        for (String key : priority) {
            for (File n : nodes) {
                String name = n.getName().toLowerCase(Locale.US);
                if (name.contains(key)) {
                    String raw = readFirstLine(new File(n, node));
                    int mhz = normalizeFreqToMhz(parseLongSafe(raw == null ? "" : raw.trim(), -1L));
                    if (mhz > 0) return mhz;
                }
            }
        }
        return -1;
    }

    private int scanSubdirsForFreqMhz(File dir, String node) {
        File[] children = dir.listFiles();
        if (children == null) return -1;
        int best = -1;
        for (File child : children) {
            String raw = readFirstLine(new File(child, node));
            int mhz = normalizeFreqToMhz(parseLongSafe(raw == null ? "" : raw.trim(), -1L));
            if (mhz > best) best = mhz;
        }
        return best;
    }

    static int normalizeFreqToMhz(long raw) {
        if (raw <= 0L) return -1;
        if (raw > 10_000_000L) return (int) Math.round(raw / 1_000_000.0);
        if (raw > 10_000L) return (int) Math.round(raw / 1_000.0);
        return (int) raw;
    }

    private static String readFirstLine(File f) {
        if (f == null || !f.canRead()) return null;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            return br.readLine();
        } catch (IOException ignored) {
            return null;
        }
    }

    private static long parseLongSafe(String s, long fallback) {
        if (s == null || s.isEmpty()) return fallback;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
