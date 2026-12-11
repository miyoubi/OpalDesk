package io.github.lengsukq.opaldesk.daemon.stream;

import android.hardware.display.VirtualDisplay;
import android.view.Surface;
import io.github.lengsukq.opaldesk.daemon.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.input.ImeDisplayPolicyResolver;
import io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;
import io.github.lengsukq.opaldesk.daemon.platform.VirtualDisplayFactory;
import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;
import io.github.lengsukq.opaldesk.daemon.sink.RemoteStreamSink;
import io.github.lengsukq.opaldesk.daemon.stream.gamestream.GameStreamSessionGate;
import io.github.lengsukq.opaldesk.daemon.stream.gamestream.GameStreamStreamConfig;
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime;
import io.github.lengsukq.opaldesk.daemon.util.ShellCommand;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * Exclusive access to the existing production DeX host, hardware encoder, and
 * virtual-display cleanup. Only an authenticated, explicitly enabled host may reserve.
 * Does not create an OpalCast session or replace the original encoder pipeline.
 */
public final class GameStreamDesktopResources implements AutoCloseable {
    private final RemoteStreamServer server;
    private final AndroidServices services;
    private final DaemonConfig config;
    private final OpalCastStandaloneSessionHandler handler;
    private final PerDisplayInputRouter input;
    private final BooleanSupplier bridgeImeActive;
    private final GameStreamSessionGate gate = new GameStreamSessionGate();
    private final long ownerLease, displayLease, desktopToken;
    private RemoteStreamSink sink;
    private VirtualDisplay display;
    private int displayId = -1, width, height;
    private String uniqueId = "";
    private boolean closed;
    private int currentBitrate;
    private int negotiatedBitrate;
    public static final class Geometry {
        public final int displayId, width, height, dpi, fps;
        Geometry(int displayId,int width,int height,int dpi,int fps) {
            this.displayId=displayId;this.width=width;this.height=height;this.dpi=dpi;this.fps=fps;
        }
    }

    private boolean matchesDisplayGeometry() {
        android.view.Display current=services.displayManager.getDisplay(displayId);
        if(current==null||!current.isValid())return false;
        android.graphics.Point real=new android.graphics.Point();
        current.getRealSize(real);
        android.view.Display.Mode mode=current.getMode();
        boolean exact=real.x==width&&real.y==height;
        if(!exact)System.err.println("OPALDESK_GAMESTREAM_GEOMETRY_MISMATCH requested="+width+"x"+height
                +" logical="+real.x+"x"+real.y+" mode="+(mode==null?"unknown":mode.getPhysicalWidth()+"x"+mode.getPhysicalHeight()));
        return exact;
    }
    private volatile Geometry geometry;
    public Geometry geometry(){return geometry;}
    private java.util.function.Supplier<OpalCastCompositorBridge.DirectImeTextCommitter> textCommitter;
    private java.util.function.Supplier<OpalCastCompositorBridge.MoonlightCursorReporter> cursorReporter =
            () -> (x, y, visible) -> {};
    private float lastCursorX = Float.NaN, lastCursorY = Float.NaN;
    private boolean lastCursorVisible;
    private long lastCursorPushNs;
    private final ExecutorService rootCursorExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "OpalRootCursor");
        t.setDaemon(true);
        return t;
    });
    private final AtomicReference<int[]> pendingRootCursor = new AtomicReference<>();

    GameStreamDesktopResources(RemoteStreamServer server, AndroidServices services,
            DaemonConfig config, OpalCastStandaloneSessionHandler handler,
            PerDisplayInputRouter input, BooleanSupplier bridgeImeActive, long lease, long desktopToken) {
        if (lease <= 0) throw new IllegalArgumentException("Exclusive resource lease required");
        this.server = server;
        this.services = services;
        this.config = config;
        this.handler = handler;
        this.input = input;
        this.bridgeImeActive = bridgeImeActive;
        this.ownerLease = lease;
        this.desktopToken = desktopToken;
        gate.setEnabled(true);
        displayLease = gate.begin();
    }
    public synchronized int currentBitrate() { return currentBitrate; }
    public synchronized void recoverBitrate() {
        if (closed || sink == null || currentBitrate >= negotiatedBitrate) return;
        currentBitrate = Math.min(negotiatedBitrate, currentBitrate + Math.max(250, currentBitrate / 10));
        sink.updateBitrateKbps(currentBitrate);
        System.out.println("OPALDESK_GAMESTREAM_VIDEO_RECOVER bitrate=" + currentBitrate);
    }

    public synchronized void reduceBitrate() {
        if (closed || sink == null) return;
        int next = Math.max(500, currentBitrate * 3 / 4);
        if (next < currentBitrate) {
            currentBitrate = next;
            sink.updateBitrateKbps(next);
            System.out.println("OPALDESK_GAMESTREAM_VIDEO_RECOVERY bitrate=" + next);
        }
    }

    public synchronized boolean prepare(GameStreamStreamConfig requested, RemoteStreamSink.FrameListener listener) {
        if (closed || sink != null || requested == null || listener == null) return false;
        try {
            width = requested.width;
            height = requested.height;
            System.out.println("OPALDESK_GAMESTREAM_GEOMETRY_REQUEST " + width + "x" + height + "@" + requested.fps);
            currentBitrate = requested.bitrateKbps;
            negotiatedBitrate = currentBitrate;
            int dpi = DisplayGeometryUtil.computeGameStreamDesktopDpi(width, height);
            sink = new RemoteStreamSink(DisplaySink.SINK_REMOTE_WIFI, listener);
            sink.setMaxBitrateKbps(OpalCastCompositorBridge.resolveMaxBitrateKbpsForSink(DisplaySink.SINK_REMOTE_WIFI));
            // Keep the client's reported FPS at the negotiated rate even when the UI is static.
            long repeatUs = (long) (1_000_000f / Math.max(1f, requested.fps));
            sink.setRepeatPreviousFrameAfterUs(Math.max(10_000L, Math.min(100_000L, repeatUs)));
            int codecPref = requested.codec == 0 ? RemoteStreamSink.CODEC_PREF_H264 : RemoteStreamSink.CODEC_PREF_AUTO_HEVC;
            Surface surface = sink.startOrReconfigure(width, height, dpi, requested.fps,
                    requested.bitrateKbps, codecPref, OpalCastProtocol.DISPLAY_MODE_DEX, 0);
            // GameStream clients expect negotiated geometry and codec; reject incompatible fallback.
            if (surface == null || sink.getWidth() != width || sink.getHeight() != height
                    || Math.abs(sink.getFps() - requested.fps) > 0.5f
                    || sink.getCodecId() != (requested.codec == 0
                            ? OpalCastProtocol.VIDEO_CODEC_H264 : OpalCastProtocol.VIDEO_CODEC_HEVC)) {
                return false;
            }
            int[] chosen = new int[1];
            display = VirtualDisplayFactory.createWithFlagFallback(services.displayManager,
                    "OpalDesk-Moonlight", width, height, sink.getDpi(),
                    OpalCastStandaloneSessionHandler.desktopVdCandidates(), requested.fps, surface, chosen);
            if (display == null || display.getDisplay() == null) {
                return false;
            }
            displayId = display.getDisplay().getDisplayId();
            if (displayId <= 0) {
                return false;
            }
            uniqueId = services.getDisplayUniqueId(displayId);
            if (uniqueId == null || uniqueId.isEmpty()) {
                return false;
            }
            boolean trusted = VirtualDisplayFactory.resolveTrusted(display,
                    (chosen[0] & BridgeProtocol.VD_FLAG_TRUSTED) != 0);
            int ime = ImeDisplayPolicyResolver.resolveRemoteOuterDisplayImePolicy(
                    config.getDexImeDisplayMode(), config.isMuteHostImeOnCast(), trusted,
                    bridgeImeActive.getAsBoolean(), ImeDisplayPolicyResolver.hasLockedSystemIme(config));
            services.configureVirtualDisplayWindowing(displayId, ime);
            if (!gate.attachDisplay(displayLease, displayId)
                    || !config.beginGameStreamCanvas(ownerLease, width, height, sink.getDpi())) {
                return false;
            }
            // The logical and encoded dimensions must agree, not merely the
            // requested VirtualDisplay constructor arguments.
            if (!matchesDisplayGeometry()) {
                display.resize(width,height,sink.getDpi());
                android.os.SystemClock.sleep(80);
                if (!matchesDisplayGeometry()) return false;
            }
            geometry = new Geometry(displayId,width,height,sink.getDpi(),requested.fps);
            if (!"software".equalsIgnoreCase(
                    OfficialPluginRuntime.moonlightSetting("cursor_mode", "client"))) {
                cursorReporter.get().report(0f, 0f, false);
            }
            if (!handler.launchMoonlightDesktopHost(displayId, desktopToken) || !sink.isActive()) return false;
            System.out.println("OPALDESK_GAMESTREAM_GEOMETRY_READY displayId=" + displayId
                    + " " + width + "x" + height + " dpi=" + sink.getDpi() + " fps=" + requested.fps);
            return true;
        } catch (RuntimeException failure) {
            return false;
        }
    }

    public synchronized boolean isReady() {
        return !closed && sink != null && sink.isActive() && ownsDisplay();
    }

    public synchronized int displayId() { return ownsDisplay() ? displayId : -1; }
    public synchronized int width() { return width; }
    public synchronized int height() { return height; }

    private boolean ownsDisplay() {
        return !closed && gate.acceptsInput(displayLease, displayId)
                && uniqueId.equals(services.getDisplayUniqueId(displayId));
    }

    public synchronized void requestIdr() {
        if (!closed && sink != null) sink.requestKeyFrame();
    }

    public synchronized boolean injectKey(int action, int keyCode, int metaState, boolean held) {
        return injectKey(action,keyCode,metaState,held,0);
    }
    public synchronized boolean injectKey(int action, int keyCode, int metaState, boolean held,int repeat) {
        if (!ownsDisplay()) return false;
        return held ? input.injectHeldKeyToDisplay(displayId, uniqueId, width, height, action, keyCode, metaState, repeat)
                : input.injectRawKeyToDisplay(displayId, uniqueId, width, height, action, keyCode, metaState);
    }
    void setTextCommitter(java.util.function.Supplier<OpalCastCompositorBridge.DirectImeTextCommitter> source) {
        textCommitter=source;
    }
    void setCursorReporter(java.util.function.Supplier<OpalCastCompositorBridge.MoonlightCursorReporter> source) {
        cursorReporter=source;
    }
    /** Pushes the pointer to the host cursor so it is composited into the encoded frame. */
    public synchronized void updateCursor(float x, float y, boolean visible) {
        if (!ownsDisplay() || !Float.isFinite(x) || !Float.isFinite(y)) return;
        x = Math.max(0f, Math.min(width - 1f, x));
        y = Math.max(0f, Math.min(height - 1f, y));
        String cursorMode = OfficialPluginRuntime.moonlightSetting("cursor_mode", "client");
        if (!"software".equalsIgnoreCase(cursorMode)) {
            if (lastCursorVisible) {
                cursorReporter.get().report(x, y, false);
                lastCursorVisible = false;
            }
            return;
        }
        long now = System.nanoTime();
        boolean same = visible == lastCursorVisible && !Float.isNaN(lastCursorX)
                && Math.abs(x - lastCursorX) < 3f && Math.abs(y - lastCursorY) < 3f;
        // 20 Hz is enough for a pointer and avoids starving the game under CPU load.
        if (same || (visible && lastCursorVisible && now - lastCursorPushNs < 50_000_000L)) return;
        lastCursorX = x;
        lastCursorY = y;
        lastCursorVisible = visible;
        lastCursorPushNs = now;
        cursorReporter.get().report(x, y, visible);
    }

    /** Optional root method: inject a real mouse event so Android draws its own pointer. */
    private void reportRootCursor(int x, int y) {
        pendingRootCursor.set(new int[]{x, y});
        rootCursorExec.execute(() -> {
            int[] point = pendingRootCursor.getAndSet(null);
            if (point == null || !ownsDisplay()) return;
            String command = "input mouse -d " + displayId + " motionevent MOVE " + point[0] + " " + point[1];
            ShellCommand.Result result = ShellCommand.runWithTimeout(
                    new String[]{"su", "-c", command}, 750L);
            String output = result.output == null ? "" : result.output.trim();
            if (!result.isSuccess() || output.startsWith("Unknown") || output.startsWith("Exception")) {
                System.err.println("OPALDESK_ROOT_CURSOR_FAILED display=" + displayId
                        + " " + output.substring(0, Math.min(160, output.length())));
            }
        });
    }

    public synchronized boolean commitText(String text) {
        if(!ownsDisplay()||textCommitter==null)return false;
        var committer=textCommitter.get();
        return committer!=null&&committer.tryCommitText(text,displayId,"",false);
    }

    public synchronized boolean injectMotion(android.view.MotionEvent event) {
        return injectInput(event);
    }
    public synchronized boolean injectInput(android.view.InputEvent event) {
        return ownsDisplay() && input.injectRawEventToDisplay(event, displayId, uniqueId, width, height);
    }

    @Override public synchronized void close() {
        if (closed) return;
        // Revoke input before removing tasks and the display; release shared lease last.
        gate.beginDrain(displayLease);
        closed = true;
        geometry = null;
        try {
            boolean owned = displayId > 0 && uniqueId != null && !uniqueId.isEmpty()
                    && uniqueId.equals(services.getDisplayUniqueId(displayId));
            if (owned) {
                try { input.releaseHeldKeysOnDisplay(displayId); } catch (RuntimeException ignored) {}
            }
            if (display != null) {
                handler.releaseVirtualDisplayResources(display, owned ? displayId : -1, false, "", owned);
            }
        } finally {
            try {
                if (sink != null) sink.stop();
            } finally {
                // Match the normal desktop disconnect path while the exclusive lease is held.
                if (displayId > 0 && services.isHostScreenOff()) {
                    try { services.setPrimaryPhysicalDisplayPower(true); }
                    catch (RuntimeException ignored) {}
                }
                display = null;
                sink = null;
                displayId = -1;
                uniqueId = "";
                rootCursorExec.shutdownNow();
                gate.finishDrain(displayLease);
                config.endGameStreamCanvas(ownerLease);
                server.releaseGameStreamLease(ownerLease);
                io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership.INSTANCE.releaseMoonlight(desktopToken);
            }
        }
    }
}
