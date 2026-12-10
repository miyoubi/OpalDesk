package io.github.lengsukq.opaldesk.daemon.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Samples the frame rate a managed app actually produces.
 *
 * <p>Counting TextureView updates in the host measures the host's own draw loop, not the
 * app's render loop, and can report roughly half the real rate. The daemon reads producer-side
 * data instead: SurfaceFlinger present timestamps first, then {@code gfxinfo} frame counters.
 */
public final class WindowFrameRateCollector {
    private static final long SAMPLE_WINDOW_NS = 1_200_000_000L;
    private static final int MAX_SAMPLES = 128;
    private static final long DUMP_TIMEOUT_MS = 700L;
    private static final long LAYER_CACHE_MS = 3000L;
    private static final int MAX_LAYER_PROBES = 3;
    private static final long FPS_HOLD_MS = 1200L;

    private static final class FpsHold {
        final float fps;
        final long atNs;

        FpsHold(float fps, long atNs) {
            this.fps = fps;
            this.atNs = atNs;
        }
    }

    private static final class LayerCache {
        final List<String> names;
        final long atMs;

        LayerCache(List<String> names, long atMs) {
            this.names = names;
            this.atMs = atMs;
        }
    }

    private static final class CountSample {
        final long frames;
        final long atNs;

        CountSample(long frames, long atNs) {
            this.frames = frames;
            this.atNs = atNs;
        }
    }

    private final Map<String, CountSample> lastGfxCounts = new HashMap<>();
    private final Map<String, LayerCache> layerCaches = new HashMap<>();
    private final Map<String, String> lastGoodLayers = new HashMap<>();
    private final Map<String, FpsHold> lastGoodFps = new HashMap<>();

    public synchronized String collectJson(int taskId, String pkg) {
        String key = taskId + ":" + (pkg == null ? "" : pkg);
        float fps = sampleSurfaceFlinger(taskId, pkg);
        String source = "surfaceflinger";
        if (fps <= 0f) {
            fps = sampleGfxinfo(pkg);
            source = "gfxinfo";
        }
        long nowNs = System.nanoTime();
        FpsHold hold = lastGoodFps.get(key);
        if (fps > 0f) {
            lastGoodFps.put(key, new FpsHold(fps, nowNs));
        } else if (hold != null && nowNs - hold.atNs <= FPS_HOLD_MS * 1_000_000L) {
            // Latency dumps intermittently return empty rows; bridge short gaps with the last sample.
            fps = hold.fps;
            source = "held";
        } else {
            source = "none";
        }
        double roundedFps = Math.round(fps * 10.0) / 10.0;
        double frameMs = fps > 0f ? Math.round((1000.0 / fps) * 100.0) / 100.0 : -1.0;
        return String.format(Locale.US,
                "{\"fps\":%.1f,\"frameMs\":%.2f,\"source\":\"%s\"}", roundedFps, frameMs, source);
    }

    private float sampleSurfaceFlinger(int taskId, String pkg) {
        List<String> candidates = new ArrayList<>();
        String key = taskId + ":" + (pkg == null ? "" : pkg);
        long nowMs = System.currentTimeMillis();
        LayerCache cached = layerCaches.get(key);
        if (cached == null || nowMs - cached.atMs > LAYER_CACHE_MS) {
            List<String> discovered = new ArrayList<>();
            if (taskId > 0) discovered.add("Task=" + taskId + "#0");
            ShellCommand.Result layers = ShellCommand.runWithTimeout(
                    new String[]{"dumpsys", "SurfaceFlinger", "--list"}, DUMP_TIMEOUT_MS);
            if (layers.isSuccess()) {
                for (String line : layers.output.split("\\r?\\n")) {
                    String name = line.trim();
                    boolean matches = taskId > 0 && name.startsWith("Task=" + taskId + "#");
                    if (!matches && pkg != null && !pkg.isEmpty() && name.contains(pkg)) matches = true;
                    if (matches) discovered.add(name);
                }
            }
            cached = new LayerCache(discovered, nowMs);
            layerCaches.put(key, cached);
        }
        candidates.addAll(cached.names);

        // Games render into SurfaceView/BLAST layers; other matching layers can hold stale rows.
        Collections.sort(candidates, (a, b) -> Integer.compare(layerPriority(b), layerPriority(a)));
        String knownGood = lastGoodLayers.get(key);
        if (knownGood != null && candidates.remove(knownGood)) candidates.add(0, knownGood);
        float best = -1f;
        String bestLayer = null;
        int probes = 0;
        for (String name : candidates) {
            if (probes++ >= MAX_LAYER_PROBES) break;
            float fps = sampleLayer(name);
            if (fps > best) {
                best = fps;
                bestLayer = name;
            }
        }
        if (bestLayer != null) lastGoodLayers.put(key, bestLayer);
        return best;
    }

    private static int layerPriority(String name) {
        if (name.contains("(BLAST)")) return 3;
        if (name.contains("SurfaceView")) return 2;
        if (name.startsWith("Task=")) return 1;
        return 0;
    }

    private static float sampleLayer(String layerName) {
        ShellCommand.Result result = ShellCommand.runWithTimeout(
                new String[]{"dumpsys", "SurfaceFlinger", "--latency", layerName}, DUMP_TIMEOUT_MS);
        if (!result.isSuccess()) return -1f;
        return parseLatency(result.output);
    }

    private float sampleGfxinfo(String pkg) {
        if (pkg == null || pkg.isEmpty()) return -1f;
        ShellCommand.Result result = ShellCommand.runWithTimeout(
                new String[]{"dumpsys", "gfxinfo", pkg}, DUMP_TIMEOUT_MS);
        if (!result.isSuccess()) return -1f;
        long frames = parseGfxFrameCount(result.output);
        if (frames < 0L) return -1f;
        long now = System.nanoTime();
        CountSample prev = lastGfxCounts.get(pkg);
        lastGfxCounts.put(pkg, new CountSample(frames, now));
        if (prev == null || frames < prev.frames || now <= prev.atNs) return -1f;
        return normalizeFps(((frames - prev.frames) * 1_000_000_000.0) / (now - prev.atNs));
    }

    static long parseGfxFrameCount(String raw) {
        if (raw == null) return -1L;
        for (String line : raw.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("Total frames rendered:")) continue;
            try {
                return Long.parseLong(trimmed.substring("Total frames rendered:".length()).trim());
            } catch (NumberFormatException ignored) {
                return -1L;
            }
        }
        return -1L;
    }

    /** First non-empty line is the refresh period; later rows are desired/present/retired timestamps. */
    static float parseLatency(String raw) {
        if (raw == null || raw.trim().isEmpty()) return -1f;
        long[] presents = new long[MAX_SAMPLES];
        int count = 0;
        boolean periodSeen = false;
        for (String line : raw.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (!periodSeen) {
                periodSeen = true;
                continue;
            }
            String[] parts = trimmed.split("\\s+");
            if (parts.length < 2) continue;
            long presentNs = parseLongSafe(parts[1]);
            if (presentNs <= 0L) continue;
            presents[count++] = presentNs;
            if (count == presents.length) break;
        }
        if (count < 2) return -1f;

        // SurfaceFlinger timestamps and System.nanoTime() can use different epochs;
        // filter relative to the newest row instead of the host clock.
        long newest = presents[0];
        for (int i = 1; i < count; i++) newest = Math.max(newest, presents[i]);
        long cutoff = newest - SAMPLE_WINDOW_NS;
        int recentCount = 0;
        for (int i = 0; i < count; i++) {
            if (presents[i] >= cutoff) presents[recentCount++] = presents[i];
        }
        if (recentCount < 2) return -1f;
        Arrays.sort(presents, 0, recentCount);
        long span = presents[recentCount - 1] - presents[0];
        if (span <= 0L) return -1f;
        return normalizeFps(((recentCount - 1) * 1_000_000_000.0) / span);
    }

    private static float normalizeFps(double fps) {
        if (!Double.isFinite(fps) || fps < 1.0 || fps > 240.0) return -1f;
        return (float) fps;
    }

    private static long parseLongSafe(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }
}
