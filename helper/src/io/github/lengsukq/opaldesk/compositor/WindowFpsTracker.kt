package io.github.lengsukq.opaldesk.compositor

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

data class FpsSampleStats(
    val fps: Float = 0f,
    val minFps: Float = 0f,
    val maxFps: Float = 0f,
    val frameTimeMs: Float = 0f,
    val hasRecentFrames: Boolean = false,
)

/**
 * Lock-free ring-buffer frame timestamp tracker for individual VirtualDisplay windows
 * (hooked into [WindowSurfaceHost]'s `onSurfaceTextureUpdated`) as well as the global
 * compositor `Choreographer`.
 */
object WindowFpsTracker {
    private const val RING_SIZE = 180
    private const val WINDOW_NS = 1_000_000_000L

    private class RingBuffer {
        private val timestamps = LongArray(RING_SIZE)
        private var writeIdx = 0
        private var minFps = Float.MAX_VALUE
        private var maxFps = 0f

        @Synchronized
        fun record(nowNanos: Long) {
            timestamps[writeIdx] = nowNanos
            writeIdx = (writeIdx + 1) % RING_SIZE
        }

        @Synchronized
        fun sample(nowNanos: Long): FpsSampleStats {
            val cutoff = nowNanos - WINDOW_NS
            var count = 0
            var oldest = Long.MAX_VALUE
            var newest = 0L
            for (t in timestamps) {
                if (t > cutoff && t <= nowNanos) {
                    count++
                    if (t < oldest) oldest = t
                    if (t > newest) newest = t
                }
            }
            if (count == 0 || newest == 0L) {
                return FpsSampleStats(
                    fps = 0f,
                    minFps = if (minFps == Float.MAX_VALUE) 0f else minFps,
                    maxFps = maxFps,
                    frameTimeMs = 0f,
                    hasRecentFrames = false,
                )
            }
            val spanNs = (newest - oldest).coerceAtLeast(1L)
            val fps = if (count >= 2) {
                ((count - 1) * 1_000_000_000.0 / spanNs).toFloat().coerceIn(0f, 240f)
            } else {
                1f
            }
            val frameMs = if (fps > 0.1f) 1000f / fps else 0f
            if (fps >= 1f) {
                if (fps < minFps) minFps = fps
                if (fps > maxFps) maxFps = fps
            }
            return FpsSampleStats(
                fps = fps,
                minFps = if (minFps == Float.MAX_VALUE) fps else minFps,
                maxFps = maxFps.coerceAtLeast(fps),
                frameTimeMs = frameMs,
                hasRecentFrames = true,
            )
        }

        @Synchronized
        fun resetMinMax() {
            minFps = Float.MAX_VALUE
            maxFps = 0f
        }
    }

    private val windowRings = ConcurrentHashMap<Int, RingBuffer>()
    private val compositorRing = RingBuffer()

    fun recordWindowFrame(windowId: Int, nowNanos: Long = SystemClock.elapsedRealtimeNanos()) {
        if (windowId <= 0) return
        windowRings.computeIfAbsent(windowId) { RingBuffer() }.record(nowNanos)
    }

    fun unregisterWindow(windowId: Int) {
        windowRings.remove(windowId)
    }

    fun recordCompositorFrame(nowNanos: Long = SystemClock.elapsedRealtimeNanos()) {
        compositorRing.record(nowNanos)
    }

    fun sampleWindow(windowId: Int, nowNanos: Long = SystemClock.elapsedRealtimeNanos()): FpsSampleStats =
        windowRings[windowId]?.sample(nowNanos) ?: FpsSampleStats()

    fun sampleCompositor(nowNanos: Long = SystemClock.elapsedRealtimeNanos()): FpsSampleStats =
        compositorRing.sample(nowNanos)

    fun resetAllMinMax() {
        compositorRing.resetMinMax()
        windowRings.values.forEach { it.resetMinMax() }
    }
}
