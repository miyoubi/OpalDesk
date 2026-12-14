package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.Surface;

import io.github.lengsukq.opaldesk.daemon.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.input.DexImeManager;
import io.github.lengsukq.opaldesk.daemon.input.BetaPeripheralRouter;
import io.github.lengsukq.opaldesk.daemon.input.ExternalMouseRouter;
import io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidDisplayDriver;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;
import io.github.lengsukq.opaldesk.daemon.platform.TaskApiAdapter;
import io.github.lengsukq.opaldesk.daemon.stream.OpalCastCompositorBridge;
import io.github.lengsukq.opaldesk.daemon.stream.RemoteStreamServer;
import io.github.lengsukq.opaldesk.daemon.util.DaemonLogBuffer;

/**
 * Binder IPC dispatcher for the OpalDesk Universal Compositor, External Display EDID controls,
 * physical mouse display routing, and MacOS OpalCast v1.1 remote streaming.
 */
public final class BridgeBinderService extends Binder {
    private final AndroidServices services;
    private final DaemonConfig config;
    private final HelperClientBridge helperBridge;
    private final CompositorEngine compositor;
    private final PerDisplayInputRouter inputRouter;
    private final ExternalMouseRouter mouseRouter;
    private final TaskApiAdapter taskApi;
    private final OpalCastCompositorBridge remoteBridge;
    private final Runnable shutdownTrigger;
    private final PeerControlTransactions peers;
    private final WindowProfileTransactions profiles;
    private final io.github.lengsukq.opaldesk.daemon.util.DeviceTelemetryCollector telemetryCollector =
            new io.github.lengsukq.opaldesk.daemon.util.DeviceTelemetryCollector();
    private final io.github.lengsukq.opaldesk.daemon.util.WindowFrameRateCollector windowFrameRateCollector =
            new io.github.lengsukq.opaldesk.daemon.util.WindowFrameRateCollector();
    private volatile AndroidDisplayDriver displayDriver;
    private volatile DexImeManager imeManager;
    private volatile Runnable imePolicySyncTrigger;
    private volatile BetaPeripheralRouter betaPeripheralRouter;

    public void bindBetaPeripheralRouter(BetaPeripheralRouter router) {
        this.betaPeripheralRouter = router;
    }

    public BridgeBinderService(
            AndroidServices services,
            DaemonConfig config,
            HelperClientBridge helperBridge,
            CompositorEngine compositor,
            PerDisplayInputRouter inputRouter,
            ExternalMouseRouter mouseRouter,
            TaskApiAdapter taskApi,
            OpalCastCompositorBridge remoteBridge,
            Runnable shutdownTrigger) {
        this.services = services;
        this.config = config;
        this.helperBridge = helperBridge;
        this.compositor = compositor;
        this.inputRouter = inputRouter;
        this.mouseRouter = mouseRouter;
        this.taskApi = taskApi;
        this.remoteBridge = remoteBridge;
        this.shutdownTrigger = shutdownTrigger;
        peers = new PeerControlTransactions(remoteBridge);
        profiles = new WindowProfileTransactions(config, compositor);
        attachInterface(null, BridgeProtocol.BINDER_DESC);
    }

    public void bindImeControls(
            AndroidDisplayDriver displayDriver,
            DexImeManager imeManager,
            Runnable imePolicySyncTrigger) {
        this.displayDriver = displayDriver;
        this.imeManager = imeManager;
        this.imePolicySyncTrigger = imePolicySyncTrigger;
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == IBinder.INTERFACE_TRANSACTION) {
            if (reply != null) reply.writeString(BridgeProtocol.BINDER_DESC);
            return true;
        }
        if (!helperBridge.isTrustedCaller(Binder.getCallingUid())) {
            int callerUid = Binder.getCallingUid();
            System.err.println("OPALDESK_BINDER_REJECTED uid=" + callerUid + " code=" + code);
            throw new SecurityException("Untrusted OpalDesk caller uid=" + callerUid);
        }
        BridgeTransactionPolicy policy = BridgeTransactionPolicy.forCode(code);
        if (policy != null || (code >= 10 && code <= BridgeProtocol.TX_HOST_LINK_PERMISSION)) {
            if (data == null) return false;
            data.enforceInterface(BridgeProtocol.BINDER_DESC);
        }
        if (policy == null) return super.onTransact(code, data, reply, flags);
        if (policy == BridgeTransactionPolicy.PEER) return peers.dispatch(code, data, reply);
        if (policy == BridgeTransactionPolicy.PROFILE) return profiles.dispatch(code, data, reply);

        long windowGrantGeneration = 0L;
        if (policy.requiresGrant) {
            IBinder owner = data.readStrongBinder();
            windowGrantGeneration = data.readLong();
            if (!policy.beginWindow(DesktopOwnership.INSTANCE, owner, windowGrantGeneration)) {
                if (reply != null) reply.writeInt(policy.deniedReply);
                return true;
            }
        }
        try {
        switch (code) {
            case BridgeProtocol.TX_REMOTE_INPUT_HIT_MAP: {
                int source = data.readInt();
                boolean enabled = data.readInt() != 0;
                if (!enabled) {
                    inputRouter.clearRemoteInputHitMap(windowGrantGeneration);
                } else {
                    int sw = data.readInt(), sh = data.readInt(), wid = data.readInt(), display = data.readInt(), task = data.readInt();
                    String unique = data.readString();
                    int width = data.readInt(), height = data.readInt();
                    String presentation = data.readString();
                    var frame = new io.github.lengsukq.opaldesk.daemon.DisplayGeometryUtil.IntRect(data.readInt(), data.readInt(), data.readInt(), data.readInt());
                    var surface = new io.github.lengsukq.opaldesk.daemon.DisplayGeometryUtil.IntRect(data.readInt(), data.readInt(), data.readInt(), data.readInt());
                    var safe = new io.github.lengsukq.opaldesk.daemon.DisplayGeometryUtil.IntRect(data.readInt(), data.readInt(), data.readInt(), data.readInt());
                    int targetZ = data.readInt();
                    int count = data.readInt();
                    if (count < 0 || count > 64 || data.dataAvail() < count * 28 + 8) {
                        inputRouter.clearRemoteInputHitMap(windowGrantGeneration);
                        if (reply != null) reply.writeInt(0);
                        return true;
                    }
                    var blockers = new java.util.HashMap<Integer, io.github.lengsukq.opaldesk.daemon.DisplayGeometryUtil.IntRect>();
                    var orders = new java.util.HashMap<Integer, Integer>();
                    var occluders = new java.util.HashSet<Integer>();
                    orders.put(wid, targetZ);
                    for (int i = 0; i < count; i++) {
                        int id = data.readInt();
                        blockers.put(id, new io.github.lengsukq.opaldesk.daemon.DisplayGeometryUtil.IntRect(data.readInt(), data.readInt(), data.readInt(), data.readInt()));
                        orders.put(id, data.readInt());
                        if (data.readInt() != 0) occluders.add(id);
                    }
                    long sampled = data.readLong();
                    long age = android.os.SystemClock.uptimeMillis() - sampled;
                    if (source > 0 && sw > 0 && sh > 0 && display > 0 && display != source && task > 0
                            && unique != null && !unique.isEmpty() && width > 1 && height > 1
                            && age >= 0 && age < 500 && data.dataAvail() == 0 && blockers.size() == count) {
                        inputRouter.publishRemoteInputHitMap(compositor,
                                new io.github.lengsukq.opaldesk.daemon.input.RemoteInputHitMap(windowGrantGeneration,
                                        System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(500 - age),
                                        source, sw, sh, wid, display, task, unique, width, height, presentation, frame, surface, safe, blockers, orders, occluders));
                    } else inputRouter.clearRemoteInputHitMap(windowGrantGeneration);
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_RESERVE_PHYSICAL_LAUNCH: {
                long reservation = helperBridge.reservePhysicalLaunch(data.readStrongBinder(), data.readInt());
                if (reply != null) reply.writeLong(reservation);
                return true;
            }
            case BridgeProtocol.TX_CANCEL_PHYSICAL_LAUNCH: {
                DesktopOwnership.INSTANCE.cancelPhysicalLaunch(data.readLong());
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_ACQUIRE_DESKTOP_OWNERSHIP: {
                IBinder process = data.readStrongBinder();
                IBinder owner = data.readStrongBinder();
                int remoteDisplayId = data.readInt();
                long reservation = data.readLong();
                int physicalDisplay = data.readInt();
                long token = helperBridge.acquireDesktopOwnership(process, owner, remoteDisplayId, reservation, physicalDisplay);
                if (reply != null) reply.writeLong(token);
                return true;
            }
            case BridgeProtocol.TX_RELEASE_DESKTOP_OWNERSHIP: {
                IBinder owner = data.readStrongBinder();
                long token = data.readLong();
                boolean ok = DesktopOwnership.INSTANCE.releaseConfirmed(owner, token, () -> {
                    inputRouter.clearRemoteInputHitMap(token);
                    compositor.detachAllClientSurfaces();
                });
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_DESKTOP_RENDERER_READY: {
                IBinder owner = data.readStrongBinder();
                long token = data.readLong();
                int actualDisplayId = data.dataAvail() >= 4 ? data.readInt() : -1;
                boolean ok = DesktopOwnership.INSTANCE.rendererReady(owner, token, actualDisplayId);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_GET_DAEMON_STATUS: {
                if (reply != null) {
                    reply.writeInt(BridgeProtocol.PROTOCOL_VERSION);
                    reply.writeInt(android.os.Process.myUid());
                    reply.writeInt(inputRouter.getLastInjectStatus());
                    reply.writeInt(config.getInputBackendMode());
                    reply.writeInt(compositor.getActiveDisplayCount());
                    reply.writeInt(compositor.getEffectiveMaxDisplays());
                    reply.writeInt(compositor.getWindowCount());
                    reply.writeInt(config.isRootEnhanced() ? 1 : 0);
                    reply.writeInt(config.getCanvasWidth());
                    reply.writeInt(config.getCanvasHeight());
                    reply.writeInt(config.getCanvasDpi());
                    reply.writeInt(config.getTargetFps());
                    reply.writeInt(config.getWindowDpiScalePct());
                    reply.writeInt(mouseRouter != null ? mouseRouter.getEffectiveMouseTargetMode() : config.getMouseTargetMode());
                    reply.writeInt(mouseRouter != null ? mouseRouter.getBoundMouseCount() : 0);
                    reply.writeInt(mouseRouter != null ? mouseRouter.getConnectedMouseCount() : 0);
                    reply.writeInt(mouseRouter != null ? mouseRouter.getBoundDisplayId() : -1);
                    reply.writeInt(services != null && services.isHostScreenOff() ? 1 : 0);
                    reply.writeInt(config.getGlobalCustomDpi());
                    reply.writeInt(config.isRemoteMicEnabled() ? 1 : 0);
                    reply.writeInt(config.isRemoteCameraEnabled() ? 1 : 0);
                    reply.writeInt(config.getAudioRouteMode());
                    reply.writeInt(config.getWindowSupersampleMode());
                    reply.writeInt(config.isForcePhoneSpeaker() ? 1 : 0);
                    // Required by the current IPC version.
                    reply.writeString(io.github.lengsukq.opaldesk.daemon.util.DaemonBuildIdentity.sha256());
                    reply.writeInt(config.getDefaultWindowPreset());
                    reply.writeInt(config.isFollowAppOrientation() ? 1 : 0);
                    reply.writeInt(config.isMouseTouchCompatibility() ? 1 : 0);
                    reply.writeInt(inputRouter.supportsNativeWindowMotion() ? 1 : 0);
                    reply.writeInt(inputRouter.supportsNativeWindowMotion() ? 1 : 0);
                }
                return true;
            }
            case BridgeProtocol.TX_PROJECTION_CONNECTOR:
            case BridgeProtocol.TX_PROJECTION_START:
                if (reply != null) OfficialPluginTransactions.projection(code, data, reply, remoteBridge);
                return true;
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_SETTINGS: {
                String id = data.readString();
                long version = data.readLong();
                try {
                    var snapshot = io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.settingsSnapshot(id, version);
                    var settings = snapshot.schema;
                    var values = snapshot.values;
                    if (reply != null) {
                        reply.writeInt(settings.options.size());
                        for (var option : settings.options) {
                            reply.writeString(option.id);
                            reply.writeString(option.kind.name());
                            reply.writeString(option.titleZh);
                            reply.writeString(option.titleEn);
                            reply.writeString(option.descriptionZh);
                            reply.writeString(option.descriptionEn);
                            reply.writeString(values.getOrDefault(option.id, ""));
                            reply.writeInt(option.min);
                            reply.writeInt(option.max);
                            reply.writeInt(option.step);
                            reply.writeInt(option.choices.size());
                            for (var choice : option.choices) {
                                reply.writeString(choice.value);
                                reply.writeString(choice.titleZh);
                                reply.writeString(choice.titleEn);
                            }
                        }
                    }
                } catch (Exception | LinkageError e) { if (reply != null) reply.writeInt(-1); }
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_SETTING_CHANGE: {
                String id = data.readString();
                long version = data.readLong();
                String option = data.readString();
                String value = data.readString();
                String result = "invalid_setting";
                try {
                    if (id != null && option != null && value != null && value.length() <= 256) {
                        io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.changeSetting(id, version, option, value);
                        result = "";
                    }
                } catch (Exception | LinkageError e) { System.err.println("OPALDESK_PLUGIN_SETTING_REJECTED " + e.getClass().getSimpleName()); }
                if (reply != null) reply.writeString(result);
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_EXPORT_IPV6: {
                byte[] bytes = null;
                try {
                    if (data.dataAvail() == 8)
                        bytes = io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.exportIpv6(data.readLong());
                } catch (Exception | LinkageError ignored) {}
                if (reply != null) reply.writeByteArray(bytes);
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_VERIFY_MANIFEST: {
                long version = -1;
                try {
                    String id = data.readString();
                    if (data.dataAvail() <= 2052) {
                        byte[] header = data.createByteArray();
                        version = io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.verifyReleaseManifest(id, header);
                    }
                } catch (Exception e) {
                    System.err.println("OPALDESK_PLUGIN_MANIFEST_REJECTED " + e.getClass().getSimpleName());
                }
                if (reply != null) reply.writeLong(version);
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_STATE: {
                if (reply != null) OfficialPluginTransactions.writeState(data, reply);
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_INSTALL: {
                String result = "invalid_package";
                String pluginId = data.readString();
                byte[] expectedHeader = data.createByteArray();
                long maximumBytes = io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.maxPackageBytes(pluginId);
                // Only the already authenticated helper may submit a bounded, read-only regular file.
                try (android.os.ParcelFileDescriptor descriptor = data.readFileDescriptor()) {
                    if (descriptor != null) {
                        java.io.FileDescriptor fd = descriptor.getFileDescriptor();
                        android.system.StructStat stat = android.system.Os.fstat(fd);
                        int mode = android.system.Os.fcntlInt(fd, android.system.OsConstants.F_GETFL, 0);
                        if (android.system.OsConstants.S_ISREG(stat.st_mode)
                                && (mode & android.system.OsConstants.O_ACCMODE) == android.system.OsConstants.O_RDONLY
                                && stat.st_size > 0 && stat.st_size <= maximumBytes) {
                            android.system.Os.lseek(fd, 0, android.system.OsConstants.SEEK_SET);
                            try (java.io.InputStream input = new android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
                                io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.verifyReleaseManifest(pluginId, expectedHeader);
                                byte[] actualHeader = io.github.lengsukq.opaldesk.daemon.util.BoundedInput.readUpTo(input, expectedHeader.length);
                                if (!java.security.MessageDigest.isEqual(expectedHeader, actualHeader)) {
                                    if (reply != null) reply.writeString("release_changed");
                                    return true;
                                }
                                java.io.InputStream verifiedSource = new java.io.SequenceInputStream(
                                        new java.io.ByteArrayInputStream(actualHeader), input);
                                result = OfficialPluginTransactions.install(pluginId, verifiedSource, remoteBridge);
                            }
                        }
                    }
                } catch (IllegalStateException e) { result = "disable_required".equals(e.getMessage()) ? "disable_required" : "restart_required"; }
                catch (Exception e) { System.err.println("OPALDESK_PLUGIN_INSTALL_REJECTED " + e.getClass().getSimpleName()); }
                if (reply != null) reply.writeString(result);
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_UNINSTALL: {
                String result = "unavailable";
                String pluginId = data.readString();
                try {
                    result = OfficialPluginTransactions.uninstall(pluginId, remoteBridge);
                } catch (IllegalStateException e) { result = "restart_required"; }
                catch (Exception e) { System.err.println("OPALDESK_PLUGIN_REMOVE_FAILED " + e.getClass().getSimpleName()); }
                if (reply != null) reply.writeString(result);
                return true;
            }
            case BridgeProtocol.TX_GET_GAMESTREAM_STATE: {
                if (reply != null) reply.writeString(remoteBridge == null ? "{}" : remoteBridge.gameStreamStateJson());
                return true;
            }
            case BridgeProtocol.TX_GAMESTREAM_COMMAND: {
                int op = data.readInt();
                String id = data.readString();
                String pin = data.readString();
                String result = remoteBridge == null ? "unavailable" : remoteBridge.gameStreamCommand(op, id, pin);
                if (reply != null) reply.writeString(result);
                return true;
            }
            case BridgeProtocol.TX_HOST_BLACKOUT_DISMISSED: {
                boolean ok = services != null && services.notifyHostBlackoutDismissed(data.readString());
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_PSEUDO_BLACKOUT_MODE: {
                config.setPseudoBlackoutPreferred(data.readInt() != 0);
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_SET_CAST_AUDIO_BITRATE: {
                config.setCastAudioBitrate(data.readInt());
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_RELEASE_LOCAL_INPUT: {
                boolean keysOnly = data.dataAvail() >= 4 && data.readInt() != 0;
                if (keysOnly) inputRouter.releaseAllHeldKeys();
                else inputRouter.releaseLocalInputSequences();
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_PREPARE_WIDGET_ACTION: {
                String provider = data.readString();
                android.content.IntentSender sender = data.readInt() != 0
                        ? android.content.IntentSender.CREATOR.createFromParcel(data) : null;
                int windowId = -1;
                int callerUser = HelperPackageResolver.extractUserIdFromUid(Binder.getCallingUid());
                long identity = Binder.clearCallingIdentity();
                try {
                    if (callerUser >= 0 && sender != null && !DaemonConfig.PackagePolicy.isBlockedWindowPkg(provider)
                            && provider.equals(sender.getCreatorPackage())
                            && HelperPackageResolver.extractUserIdFromUid(sender.getCreatorUid()) == callerUser
                            && io.github.lengsukq.opaldesk.daemon.platform.WidgetIntentKind.isActivity(
                                    services == null ? null : services.iActivityManager, sender)) {
                        windowId = compositor.prepareWidgetActionWindow(provider, callerUser);
                    }
                } catch (RuntimeException unavailable) {
                    // The provider or the original token may have become unavailable.
                } finally {
                    Binder.restoreCallingIdentity(identity);
                }
                if (reply != null) reply.writeInt(windowId);
                return true;
            }
            case BridgeProtocol.TX_GET_SCENE_SNAPSHOT: {
                if (reply != null) {
                    reply.writeString(compositor.toSceneJson());
                }
                return true;
            }
            case BridgeProtocol.TX_RESTORE_WINDOW_INSTANCE:
            case BridgeProtocol.TX_OPEN_INDEPENDENT_WINDOW:
            case BridgeProtocol.TX_OPEN_WINDOW: {
                String pkg = data.readString();
                String cls = data.readString();
                boolean restoring = code == BridgeProtocol.TX_RESTORE_WINDOW_INSTANCE;
                if (data.dataAvail() != (restoring ? 28 : 20)) return false;
                int left = data.readInt();
                int top = data.readInt();
                int right = data.readInt();
                int bottom = data.readInt();
                int userId = Math.max(0, data.readInt());
                int winId = restoring ? compositor.restoreWindowInstance(pkg, cls, userId, left, top, right, bottom,
                        data.readInt(), data.readInt() != 0)
                        : compositor.openOrFocusWindow(pkg, cls, userId, left, top, right, bottom, code == BridgeProtocol.TX_OPEN_INDEPENDENT_WINDOW);
                if (reply != null) reply.writeInt(winId);
                return true;
            }
            case BridgeProtocol.TX_ATTACH_WINDOW_SURFACE: {
                int winId = data.readInt();
                int cw = data.readInt();
                int ch = data.readInt();
                int dpi = data.readInt();
                int fpsX100 = data.readInt();
                Surface surf = (data.readInt() != 0) ? Surface.CREATOR.createFromParcel(data) : null;
                float fps = (fpsX100 > 0) ? (fpsX100 / 100.0f) : 60.0f;
                int displayId = compositor.attachWindowSurface(winId, surf, cw, ch, dpi, fps);
                if (reply != null) reply.writeInt(displayId);
                return true;
            }
            case BridgeProtocol.TX_DETACH_WINDOW_SURFACE: {
                int winId = data.readInt();
                boolean releaseDisplay = data.readInt() != 0;
                if (releaseDisplay) {
                    WindowSession ws = compositor.getWindowSnapshot(winId);
                    if (ws != null && ws.taskId > 0) {
                        byte[] snap = taskApi.captureTaskSnapshotJpeg(ws.taskId);
                        compositor.updateCachedSnapshot(winId, snap);
                    }
                }
                boolean ok = compositor.detachWindowSurface(winId, releaseDisplay);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_UPDATE_WINDOW_FRAME: {
                int winId = data.readInt();
                int left = data.readInt();
                int top = data.readInt();
                int right = data.readInt();
                int bottom = data.readInt();
                String pres = data.readString();
                boolean ok = compositor.updateWindowFrame(winId, left, top, right, bottom, pres);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_RESIZE_WINDOW_DISPLAY: {
                int winId = data.readInt();
                int cw = data.readInt();
                int ch = data.readInt();
                int dpi = data.readInt();
                boolean ok = compositor.resizeWindowDisplay(winId, cw, ch, dpi);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_WINDOW_ACTION: {
                int winId = data.readInt();
                int action = data.readInt();
                WindowSession ws = compositor.getWindowSnapshot(winId);
                if (action == BridgeProtocol.WIN_ACTION_SEND_BACK) {
                    boolean ok = inputRouter.sendBackToWindow(ws);
                    if (ok && ws != null) {
                        compositor.notifyBackSent(ws.windowId);
                    }
                    if (reply != null) reply.writeInt(ok ? 1 : 0);
                    return true;
                }
                if (action == BridgeProtocol.WIN_ACTION_FOCUS
                        || action == BridgeProtocol.WIN_ACTION_MINIMIZE
                        || action == BridgeProtocol.WIN_ACTION_STAGE_PARK
                        || action == BridgeProtocol.WIN_ACTION_CLOSE) {
                    inputRouter.releaseAllHeldKeys();
                }
                byte[] preSnap = null;
                if (action == BridgeProtocol.WIN_ACTION_MINIMIZE && ws != null && ws.taskId > 0) {
                    preSnap = taskApi.captureTaskSnapshotJpeg(ws.taskId);
                }
                boolean ok = compositor.performWindowAction(winId, action, preSnap);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_AUTOMATION_TAP: {
                int windowId = data.readInt();
                int displayId = data.readInt();
                int taskId = data.readInt();
                String uniqueId = data.readString();
                int width = data.readInt();
                int height = data.readInt();
                float x = data.readFloat();
                float y = data.readFloat();
                boolean ok = inputRouter.injectAutomationTap(compositor.getWindowSnapshot(windowId),
                        displayId, taskId, uniqueId, width, height, x, y);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_INJECT_NATIVE_WINDOW_MOTION: {
                int winId = data.readInt();
                int displayId = data.readInt(), taskId = data.readInt();
                String uniqueId = data.readString();
                int width = data.readInt(), height = data.readInt();
                int viewWidth = data.readInt(), viewHeight = data.readInt(), cropTop = data.readInt();
                WindowSession ws = compositor.getWindowSnapshot(winId);
                boolean ok = false;
                // Binder calls are already UID/interface/desktop-grant checked above.
                // Reject oversized parcels and stale/replaced window targets before decoding.
                if (ws != null && ws.isLive() && displayId > 0 && ws.displayId == displayId
                        && ws.taskId == taskId && java.util.Objects.equals(ws.vdUniqueId, uniqueId)
                        && ws.contentWidth == width && ws.contentHeight == height
                        && viewWidth > 1 && viewHeight > 1 && viewWidth <= 32768 && viewHeight <= 32768
                        && data.dataAvail() > 0 && data.dataAvail() <= 262144) {
                    android.view.MotionEvent event = null;
                    try {
                        event = android.view.MotionEvent.CREATOR.createFromParcel(data);
                        if (data.dataAvail() == 0 && inputRouter.isValidNativeWindowMotion(event)) {
                            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN && !ws.focused) {
                                inputRouter.releaseAllHeldKeys();
                                compositor.performWindowAction(winId, BridgeProtocol.WIN_ACTION_FOCUS, null);
                                ws = compositor.getWindowSnapshot(winId);
                            }
                            if (ws != null && ws.displayId == displayId && ws.taskId == taskId
                                    && java.util.Objects.equals(ws.vdUniqueId, uniqueId)
                                    && ws.contentWidth == width && ws.contentHeight == height) {
                                ok = inputRouter.injectNativeWindowMotion(ws, event, viewWidth, viewHeight, cropTop);
                            }
                        }
                    } catch (RuntimeException malformed) {
                        // Never reinterpret an invalid raw event as a different click.
                    } finally {
                        if (event != null) event.recycle();
                    }
                }
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_INJECT_WINDOW_MOTION: {
                int winId = data.readInt();
                int action = data.readInt();
                long downTime = data.readLong();
                long eventTime = data.readLong();
                int source = data.readInt();
                int buttonState = data.readInt();
                int actionButton = data.readInt();
                float hScroll = data.readFloat();
                float vScroll = data.readFloat();
                int count = Math.max(0, Math.min(10, data.readInt()));
                if (count <= 0) {
                    if (reply != null) reply.writeInt(0);
                    return true;
                }
                int[] ids = new int[count];
                int[] toolTypes = new int[count];
                float[] xs = new float[count];
                float[] ys = new float[count];
                float[] pressures = new float[count];
                for (int i = 0; i < count; i++) {
                    ids[i] = data.readInt();
                    toolTypes[i] = data.readInt();
                    xs[i] = data.readFloat();
                    ys[i] = data.readFloat();
                    pressures[i] = data.readFloat();
                }
                int motionFlags = (data.dataAvail() >= 4) ? data.readInt() : 0;
                float[] touchMajors = null;
                float[] touchMinors = null;
                if (data.dataAvail() >= count * 8) {
                    touchMajors = new float[count];
                    touchMinors = new float[count];
                    for (int i = 0; i < count; i++) {
                        touchMajors[i] = data.readFloat();
                        touchMinors[i] = data.readFloat();
                    }
                }
                float[] penAxes = null;
                long[] penTimes = null;
                float[] penHistory = null;
                if (data.dataAvail() >= count * 12) {
                    penAxes = new float[count * 3];
                    for (int i = 0; i < penAxes.length; i++) penAxes[i] = data.readFloat();
                    if (data.dataAvail() >= 4) {
                        int history = data.readInt();
                        if (history < 1 || history > 16 || data.dataAvail() != history * 8 + history * count * 24) {
                            if (reply != null) reply.writeInt(0);
                            return true;
                        }
                        penTimes = new long[history];
                        penHistory = new float[history * count * 6];
                        for (int i = 0; i < history; i++) penTimes[i] = data.readLong();
                        for (int i = 0; i < penHistory.length; i++) penHistory[i] = data.readFloat();
                    }
                }
                WindowSession ws = compositor.getWindowSnapshot(winId);
                if ((action & android.view.MotionEvent.ACTION_MASK) == android.view.MotionEvent.ACTION_DOWN
                        && ws != null && !ws.focused) {
                    inputRouter.releaseAllHeldKeys();
                    compositor.performWindowAction(winId, BridgeProtocol.WIN_ACTION_FOCUS, null);
                    ws = compositor.getWindowSnapshot(winId);
                }
                boolean ok = inputRouter.injectWindowMotion(
                        ws, action, downTime, eventTime, source, buttonState, actionButton,
                        hScroll, vScroll, ids, toolTypes, xs, ys, pressures,
                        motionFlags, touchMajors, touchMinors, penAxes, penTimes, penHistory);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_INJECT_NATIVE_WINDOW_KEY: {
                int winId = data.readInt(), displayId = data.readInt(), taskId = data.readInt();
                String uniqueId = data.readString();
                WindowSession ws = compositor.getWindowSnapshot(winId);
                boolean ok = false;
                if (ws != null && ws.isLive() && ws.displayId == displayId && ws.taskId == taskId
                        && java.util.Objects.equals(ws.vdUniqueId, uniqueId)
                        && data.dataAvail() > 0 && data.dataAvail() <= 65536) {
                    try {
                        KeyEvent event = KeyEvent.CREATOR.createFromParcel(data);
                        if (data.dataAvail() == 0) {
                            ok = inputRouter.injectGuardedNativeWindowKey(ws, event, displayId, taskId, uniqueId);
                            if (ok && event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP)
                                compositor.notifyBackSent(winId);
                        }
                    } catch (RuntimeException malformed) { }
                }
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_INJECT_WINDOW_KEY: {
                int winId = data.readInt();
                int action = data.readInt();
                int keyCode = data.readInt();
                int metaState = data.readInt();
                int deviceId = (data.dataAvail() >= 4) ? data.readInt() : KeyCharacterMap.VIRTUAL_KEYBOARD;
                int scanCode = (data.dataAvail() >= 4) ? data.readInt() : 0;
                int repeatCount = (data.dataAvail() >= 4) ? data.readInt() : 0;
                WindowSession ws = compositor.getWindowSnapshot(winId);
                boolean ok;
                if (data.dataAvail() >= 8) {
                    int displayId = data.readInt();
                    int taskId = data.readInt();
                    String uniqueId = data.dataAvail() > 0 ? data.readString() : "";
                    ok = inputRouter.injectGuardedWindowKey(ws, action, keyCode, metaState,
                            deviceId, scanCode, repeatCount, displayId, taskId, uniqueId == null ? "" : uniqueId);
                } else {
                    ok = inputRouter.injectWindowKey(ws, action, keyCode, metaState, deviceId, scanCode, repeatCount);
                }
                if (ok && ws != null && keyCode == KeyEvent.KEYCODE_BACK && action == KeyEvent.ACTION_UP) {
                    compositor.notifyBackSent(ws.windowId);
                }
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_GET_WINDOW_SNAPSHOT: {
                int winId = data.readInt();
                byte[] snap = compositor.getHibernatedSnapshotBytes(winId);
                if (snap == null) {
                    WindowSession ws = compositor.getWindowSnapshot(winId);
                    if (ws != null && ws.taskId > 0) {
                        snap = taskApi.captureTaskSnapshotJpeg(ws.taskId);
                        compositor.updateCachedSnapshot(winId, snap);
                    }
                }
                if (reply != null) reply.writeByteArray(snap != null ? snap : new byte[0]);
                return true;
            }
            case BridgeProtocol.TX_UPDATE_COMPOSITOR_CONFIG: {
                int inputMode = data.readInt();
                int maxVd = data.readInt();
                int canvasW = data.readInt();
                int canvasH = data.readInt();
                int canvasDpi = data.readInt();
                int dockInsetDp = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int topBarInsetDp = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int leftDockInsetDp = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int rightDockInsetDp = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int resourceMode = (data.dataAvail() >= 4) ? data.readInt() : -1;
                if (resourceMode >= 0 && resourceMode <= 2) {
                    config.setResourceMode(resourceMode);
                    compositor.setResourceMode(resourceMode);
                }
                int prevInputMode = config.getInputBackendMode();
                int prevMaxVd = config.getMaxActiveDisplays();
                int prevCanvasW = config.getCanvasWidth(), prevCanvasH = config.getCanvasHeight();
                config.updateRuntimeConfig(inputMode, maxVd, canvasW, canvasH, canvasDpi, dockInsetDp, topBarInsetDp,
                        leftDockInsetDp, rightDockInsetDp);
                if (prevCanvasW != config.getCanvasWidth() || prevCanvasH != config.getCanvasHeight()) {
                    compositor.refitAppOrientationWindows();
                }
                if (maxVd >= DaemonConfig.MIN_MAX_VD && maxVd <= DaemonConfig.HARD_MAX_VD) {
                    compositor.setConfiguredMaxDisplays(config.getMaxActiveDisplays());
                }
                int nextInputMode = config.getInputBackendMode();
                int nextMaxVd = config.getMaxActiveDisplays();
                int status = (inputMode >= BridgeProtocol.INPUT_BACKEND_AUTO
                        && inputMode <= BridgeProtocol.INPUT_BACKEND_UHID
                        && (nextInputMode != prevInputMode || nextInputMode == BridgeProtocol.INPUT_BACKEND_UHID))
                        ? inputRouter.onInputBackendConfigChanged(nextInputMode)
                        : inputRouter.getLastInjectStatus();
                if (nextInputMode != prevInputMode || nextMaxVd != prevMaxVd) {
                    System.out.println("OPALDESK_CFG_UPDATE inputMode=" + prevInputMode + "->" + nextInputMode
                            + " injectStatus=" + status + " maxVd=" + prevMaxVd + "->" + nextMaxVd);
                }
                if (reply != null) reply.writeInt(status);
                return true;
            }
            case BridgeProtocol.TX_HOLD_RESOURCE_RECLAIM: {
                int durationMs = data.readInt();
                compositor.holdResourceReclaim(durationMs);
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_CLOSE_ALL_WINDOWS: {
                boolean removeTasks = data.readInt() != 0;
                System.out.println("OPALDESK_CLOSE_ALL_WINDOWS removeTasks=" + removeTasks);
                compositor.closeAllWindows(removeTasks);
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_GET_REMOTE_STREAM_STATUS: {
                OpalCastCompositorBridge.RemoteStatusSnapshot st = (remoteBridge != null)
                        ? remoteBridge.getStatusSnapshot()
                        : new OpalCastCompositorBridge.RemoteStatusSnapshot(false, 0, "", 0, 0, 0, 0, false, 0, "", false, 0, "", -1);
                if (reply != null) {
                    reply.writeInt(st.connected ? 1 : 0);
                    reply.writeInt(st.sinkType);
                    reply.writeString(st.peerName);
                    reply.writeInt(st.width);
                    reply.writeInt(st.height);
                    reply.writeInt(st.fpsX100);
                    reply.writeInt(st.bitrateKbps);
                    reply.writeInt(st.wifiEnabled ? 1 : 0);
                    reply.writeInt(st.wifiPort);
                    reply.writeString(st.certFingerprint);
                    reply.writeInt(st.activeSessionPermanent ? 1 : 0);
                    reply.writeInt(st.trustedCount);
                    reply.writeString(st.lanIp);
                    reply.writeInt(st.desktopDisplayId);
                    reply.writeString(st.usbTetherIp);
                    reply.writeString(st.usbTetherInterface);
                    reply.writeInt(st.tlsBindScope);
                    reply.writeString(st.standalonePackagesCsv);
                    reply.writeString(st.wifiEnabled && st.tlsBindScope == BridgeProtocol.TLS_BIND_SCOPE_PUBLIC_IPV6
                            ? io.github.lengsukq.opaldesk.daemon.stream.PublicIpv6Policy.detectAddress() : "");
                    reply.writeString(remoteBridge != null ? remoteBridge.getPublicIpv6Invite() : "");
                    reply.writeInt(remoteBridge != null && remoteBridge.isGameStreamEnabled() ? 1 : 0);
                    reply.writeInt(remoteBridge != null && remoteBridge.isGameStreamActive() ? 1 : 0);
                    reply.writeInt(io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.ipv6Available() ? 1 : 0);
                }
                return true;
            }
            case BridgeProtocol.TX_SET_WIFI_STREAM_ENABLED: {
                boolean enable = data.readInt() != 0;
                int port = data.readInt();
                int bindScope = (data.dataAvail() >= 4)
                        ? data.readInt()
                        : BridgeProtocol.TLS_BIND_SCOPE_ALL;
                RemoteStreamServer.WifiConfigStatus st = (remoteBridge != null)
                        ? remoteBridge.configureWifi(enable, port, bindScope)
                        : new RemoteStreamServer.WifiConfigStatus(false, 0, "", BridgeProtocol.TLS_BIND_SCOPE_ALL, "engine_unavailable");
                System.out.println("OPALDESK_WIFI_STREAM_CFG reqEnable=" + enable
                        + " scope=" + bindScope + " effective=" + st.enabled
                        + " effScope=" + st.bindScope + " port=" + st.port);
                if (reply != null) {
                    reply.writeInt(st.enabled ? 1 : 0);
                    reply.writeInt(st.port);
                    reply.writeString(st.certFingerprint);
                    reply.writeInt(st.bindScope);
                    reply.writeString(st.errorCode);
                }
                return true;
            }
            case BridgeProtocol.TX_REGENERATE_WIFI_PIN: {
                // Legacy no-op: static 6-digit PIN pairing has been replaced by interactive consent.
                if (reply != null) {
                    reply.writeString("");
                }
                return true;
            }
            case BridgeProtocol.TX_DISCONNECT_REMOTE_STREAM: {
                if (remoteBridge != null) remoteBridge.disconnectActiveClient();
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_ENABLE_CONNECTED_EXTERNAL_DISPLAYS: {
                int count = services != null ? services.enableConnectedExternalDisplays() : 0;
                if (reply != null) reply.writeInt(count);
                return true;
            }
            case BridgeProtocol.TX_SET_WIRED_DISPLAY_ROTATION: {
                int displayId = data.readInt();
                int rotation = data.readInt();
                boolean remoteDisplay = remoteBridge != null && remoteBridge.hasActiveDesktopSession()
                        && displayId == remoteBridge.getActiveDesktopDisplayId();
                boolean ok = !remoteDisplay && services != null
                        && services.setWiredDisplayRotation(displayId, rotation);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_EXTERNAL_DISPLAY_MODE: {
                int displayId = data.readInt();
                int reqW = data.readInt();
                int reqH = data.readInt();
                int fpsX100 = data.readInt();
                int scalingMode = (data.dataAvail() >= 4)
                        ? data.readInt()
                        : BridgeProtocol.EXTERNAL_SCALING_SMART_AUTO;
                float reqFps = fpsX100 / 100f;
                boolean ok;
                if (remoteBridge != null && remoteBridge.hasActiveDesktopSession()
                        && (displayId <= 0 || displayId == remoteBridge.getActiveDesktopDisplayId())) {
                    ok = remoteBridge.reconfigureActiveDesktop(reqW, reqH, reqFps);
                } else {
                    ok = services != null
                            && services.setExternalDisplayMode(displayId, reqW, reqH, reqFps, scalingMode);
                }
                System.out.println("OPALDESK_EXT_DISPLAY_MODE displayId=" + displayId
                        + " req=" + reqW + "x" + reqH + "@" + reqFps
                        + " scaling=" + scalingMode + " ok=" + ok);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_UPDATE_DISPLAY_PREFS: {
                int targetFps = data.readInt();
                int dpiScalePct = data.readInt();
                int reqSupersample = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int reqWindowPreset = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int reqFollowOrientation = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int reqMouseTouchCompatibility = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int prevFps = config.getTargetFps();
                int prevDpi = config.getWindowDpiScalePct();
                int prevSupersample = config.getWindowSupersampleMode();
                config.updateDisplayPrefs(targetFps, dpiScalePct, reqSupersample, reqWindowPreset, reqFollowOrientation, reqMouseTouchCompatibility);
                if (reqFollowOrientation == 0) compositor.restoreAutomaticOrientationWindows();
                int nextFps = config.getTargetFps();
                int nextDpi = config.getWindowDpiScalePct();
                int nextSupersample = config.getWindowSupersampleMode();
                if (nextDpi != prevDpi || nextSupersample != prevSupersample) {
                    compositor.reapplyWindowDpiScale();
                }
                if (nextFps != prevFps) {
                    boolean remoteActive = remoteBridge != null && remoteBridge.hasActiveDesktopSession();
                    int boundExtId = (mouseRouter != null) ? mouseRouter.getBoundDisplayId() : -1;
                    float autoFallback;
                    if (remoteActive) {
                        autoFallback = remoteBridge.getActiveNativeFps();
                    } else if (services != null && boundExtId > 0) {
                        autoFallback = services.getDisplayRefreshRate(boundExtId);
                    } else if (services != null) {
                        autoFallback = services.getDisplayRefreshRate(android.view.Display.DEFAULT_DISPLAY);
                    } else {
                        autoFallback = 60f;
                    }
                    compositor.reapplyTargetFps(autoFallback);
                    if (remoteActive) {
                        remoteBridge.applyTargetFpsIfActive(nextFps);
                    } else if (services != null && boundExtId > 0 && nextFps > 0) {
                        services.setExternalDisplayRefreshRate(boundExtId, (float) nextFps);
                    }
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_SET_BETA_PERIPHERAL_LOCK: {
                boolean enabled = data.readInt() != 0;
                boolean active = data.readInt() != 0;
                long generation = data.readLong();
                if (data.dataAvail() != 8) return false;
                boolean penExternal = data.readInt() != 0;
                boolean touchExternal = data.readInt() != 0;
                BetaPeripheralRouter beta = this.betaPeripheralRouter;
                long identity = Binder.clearCallingIdentity();
                boolean ok = false;
                try {
                    if (beta != null) {
                        synchronized (beta) {
                            boolean wasNative = beta.isNativeCompatibilityActive();
                            boolean oldPen = beta.isPenExternal(), oldTouch = beta.isTouchExternal();
                            ok = beta.applySnapshot(generation, enabled, active, penExternal, touchExternal);
                            if (wasNative != beta.isNativeCompatibilityActive()
                                    || (beta.isNativeCompatibilityActive() && (oldPen != beta.isPenExternal() || oldTouch != beta.isTouchExternal()))) {
                                inputRouter.releaseLocalInputSequences();
                                inputRouter.releaseAllHeldKeys();
                            }
                            if (mouseRouter != null) {
                                mouseRouter.setAbsolutePeripheralRouting(beta.isNativeCompatibilityActive(),
                                        beta.isPenExternal(), beta.isTouchExternal());
                            }
                        }
                    }
                } finally {
                    Binder.restoreCallingIdentity(identity);
                }
                if (reply != null) {
                    reply.writeInt(ok ? 1 : 0);
                    reply.writeString(beta != null ? beta.status() : "");
                    reply.writeInt(beta != null && beta.isPenExternal() ? 1 : 0);
                    reply.writeInt(beta != null && beta.isTouchExternal() ? 1 : 0);
                }
                return true;
            }
            case BridgeProtocol.TX_GET_BETA_PERIPHERAL_STATE: {
                BetaPeripheralRouter beta = this.betaPeripheralRouter;
                boolean includeDiagnostics = data.dataAvail() >= 4 && data.readInt() != 0;
                if (reply != null) {
                    reply.writeString(beta != null ? beta.status() : "");
                    long identity = Binder.clearCallingIdentity();
                    try {
                        String diagnostics = includeDiagnostics && beta != null ? beta.diagnostics(mouseRouter) : "";
                        // A visible foreign task is a diagnostic hint, not proof of a surface replacement.
                        // Never seize another application's render layer or move its task.
                        if (includeDiagnostics && mouseRouter != null && mouseRouter.hasPhysicalExternalDisplay()
                                && taskApi != null) {
                            int displayId = mouseRouter.getObservedExternalDisplayId();
                            String top = taskApi.findTopVisiblePackageOnDisplay(displayId);
                            if (top != null && !top.isEmpty() && !top.equals(io.github.lengsukq.opaldesk.daemon.BridgeBuildConfig.HELPER_PACKAGE)) {
                                diagnostics += "\nDisplay #" + displayId + " · other visible task: " + top + "\n";
                            }
                        }
                        reply.writeString(diagnostics);
                    } finally {
                        Binder.restoreCallingIdentity(identity);
                    }
                    reply.writeInt(beta != null && beta.isPenExternal() ? 1 : 0);
                    reply.writeInt(beta != null && beta.isTouchExternal() ? 1 : 0);
                }
                return true;
            }
            case BridgeProtocol.TX_SET_MOUSE_TARGET: {
                int targetMode = data.readInt();
                int externalDisplayId = data.readInt();
                boolean persist = data.dataAvail() < 4 || data.readInt() != 0;
                if (mouseRouter != null &&
                        (targetMode == BridgeProtocol.MOUSE_TARGET_LOCAL || targetMode == BridgeProtocol.MOUSE_TARGET_EXTERNAL)
                        && mouseRouter.getEffectiveMouseTargetMode() != targetMode) {
                    inputRouter.releaseLocalInputSequences();
                    inputRouter.releaseAllHeldKeys();
                }
                int boundCount = (mouseRouter != null)
                        ? mouseRouter.setMouseTarget(targetMode, externalDisplayId, persist)
                        : 0;
                BetaPeripheralRouter beta = this.betaPeripheralRouter;
                if (beta != null) beta.requestRefresh();
                if (reply != null) {
                    reply.writeInt(1);
                    reply.writeInt(boundCount);
                }
                return true;
            }
            case BridgeProtocol.TX_SET_POINTER_SPEED: {
                float sensitivity = data.readFloat();
                boolean ok = mouseRouter != null && mouseRouter.applyHardwarePointerSpeed(sensitivity);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_HOST_SCREEN_POWER: {
                boolean screenOn = data.readInt() != 0;
                boolean ok = services != null && services.setPrimaryPhysicalDisplayPower(screenOn);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_LOCAL_IME_FOCUS: {
                boolean focused = data.readInt() != 0;
                int hostDisplayId = (data.dataAvail() >= 4)
                        ? data.readInt()
                        : android.view.Display.DEFAULT_DISPLAY;
                int remoteDispId = (remoteBridge != null) ? remoteBridge.getActiveDesktopDisplayId() : -1;
                boolean isRemoteHostDisplay = (remoteDispId > 0 && hostDisplayId == remoteDispId);
                if (inputRouter != null) {
                    if (remoteDispId <= 0 || !isRemoteHostDisplay) {
                        inputRouter.setLocalImeActive(focused);
                    }
                }
                if (remoteBridge != null) {
                    if (isRemoteHostDisplay) {
                        remoteBridge.setLocalHostTextFieldFocused(focused);
                    } else if (!focused && remoteDispId <= 0) {
                        remoteBridge.setLocalHostTextFieldFocused(false);
                    }
                }
                if (focused && services != null) {
                    int targetDisplay = (hostDisplayId >= 0)
                            ? hostDisplayId
                            : android.view.Display.DEFAULT_DISPLAY;
                    services.focusDisplay(targetDisplay);
                } else if (!focused && services != null && mouseRouter != null && mouseRouter.isHostMouseDisplayAnchored()) {
                    WindowSession focusedWin = compositor.getFocusedLiveWindow();
                    if (focusedWin != null && focusedWin.displayId > 0) {
                        services.focusDisplay(focusedWin.displayId);
                    }
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_INJECT_REMOTE_TRACKPAD: {
                int action = data.readInt();
                float x = data.readFloat();
                float y = data.readFloat();
                float hScroll = data.readFloat();
                float vScroll = data.readFloat();
                int buttonState = data.readInt();
                boolean ok = remoteBridge != null
                        && (data.dataAvail() >= 12
                        ? remoteBridge.injectHostTrackpadEvent(action, x, y, hScroll, vScroll, buttonState, data.readInt(), data.readLong())
                        : remoteBridge.injectHostTrackpadEvent(action, x, y, hScroll, vScroll, buttonState));
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_GET_DAEMON_LOGS: {
                int maxLines = data.readInt();
                String logs = DaemonLogBuffer.snapshotTail(maxLines);
                if (reply != null) reply.writeString(logs);
                return true;
            }
            case BridgeProtocol.TX_SET_REMOTE_MEDIA_CONFIG: {
                boolean micEnabled = data.readInt() != 0;
                boolean cameraEnabled = data.readInt() != 0;
                boolean prevMic = config.isRemoteMicEnabled();
                boolean prevCamera = config.isRemoteCameraEnabled();
                boolean accepted = config.setRemoteMediaConfig(micEnabled, cameraEnabled);
                boolean effectiveCamera = config.isRemoteCameraEnabled();
                if (remoteBridge != null) {
                    remoteBridge.applyRemoteMediaPolicy(
                            micEnabled,
                            effectiveCamera,
                            micEnabled && !prevMic,
                            effectiveCamera && !prevCamera);
                }
                if (reply != null) reply.writeInt(accepted ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_AUDIO_ROUTE_MODE: {
                int mode = data.readInt();
                config.setAudioRouteMode(mode);
                if (remoteBridge != null) {
                    remoteBridge.applyAudioRouteMode(config.getAudioRouteMode());
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_LAUNCH_EXTERNAL_DESKTOP: {
                int displayId = data.readInt();
                boolean isWireless = data.readInt() != 0;
                long reservation = data.readLong();
                long launchToken = data.readLong();
                boolean ok = DesktopOwnership.INSTANCE.canLaunchPhysical(reservation, displayId) && services != null
                        && services.launchExternalDesktopOnDisplay(displayId, isWireless, reservation, launchToken);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_DEX_IME_CONFIG: {
                int displayMode = data.readInt();
                String lockedImeId = data.readString();
                boolean muteHostOnCast = data.readInt() != 0;
                int showWithHardKbd = (data.dataAvail() >= 4)
                        ? data.readInt()
                        : BridgeProtocol.HARD_KBD_SOFT_IME_SYSTEM;
                boolean autoBridgeOnCast = (data.dataAvail() >= 4)
                        ? (data.readInt() != 0)
                        : config.isAutoBridgeImeOnCast();
                config.updateDexImeConfig(displayMode, lockedImeId, muteHostOnCast, showWithHardKbd, autoBridgeOnCast);
                DexImeManager mgr = this.imeManager;
                if (mgr != null) {
                    mgr.onConfigUpdated();
                }
                Runnable sync = this.imePolicySyncTrigger;
                if (sync != null) {
                    sync.run();
                }
                String activeIme = (mgr != null) ? mgr.getCurrentDefaultImeIdSafe() : "";
                System.out.println("OPALDESK_DEX_IME_CFG mode=" + config.getDexImeDisplayMode()
                        + " locked=" + config.getDexLockedImeId()
                        + " muteCast=" + config.isMuteHostImeOnCast()
                        + " hardKbd=" + config.getShowImeWithHardKeyboard()
                        + " autoBridgeCast=" + config.isAutoBridgeImeOnCast()
                        + " activeIme=" + activeIme);
                if (reply != null) {
                    reply.writeInt(1);
                    reply.writeString(activeIme);
                }
                return true;
            }
            case BridgeProtocol.TX_SET_DEX_IME_SESSION_ACTIVE: {
                boolean active = data.readInt() != 0;
                DexImeManager mgr = this.imeManager;
                if (mgr != null) {
                    mgr.setClientDexSessionActive(active);
                }
                Runnable sync = this.imePolicySyncTrigger;
                if (sync != null) {
                    sync.run();
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_GET_SYSTEM_IME_STATE: {
                DexImeManager mgr = this.imeManager;
                boolean physKbd = mouseRouter != null && mouseRouter.hasPhysicalKeyboard();
                boolean physExt = mouseRouter != null && mouseRouter.hasPhysicalExternalDisplay();
                boolean remoteDesktop = remoteBridge != null && remoteBridge.hasActiveDesktopSession();
                boolean bridgeImeActive = mgr != null && mgr.isBridgeImeConfiguredOrActive();
                boolean lockedSystemIme = io.github.lengsukq.opaldesk.daemon.input.ImeDisplayPolicyResolver.hasLockedSystemIme(config);
                int effPolicy = io.github.lengsukq.opaldesk.daemon.input.ImeDisplayPolicyResolver.resolveWindowDisplayImePolicy(
                        physKbd,
                        remoteDesktop,
                        true,
                        config.getDexImeDisplayMode(),
                        config.isMuteHostImeOnCast(),
                        physExt,
                        bridgeImeActive,
                        config.getShowImeWithHardKeyboard(),
                        lockedSystemIme);
                String json = (mgr != null) ? mgr.toStateJson(effPolicy, physKbd) : "{}";
                if (reply != null) reply.writeString(json);
                return true;
            }
            case BridgeProtocol.TX_NOTIFY_BRIDGE_IME_EVENT: {
                int evtType = data.readInt();
                int imeDisplayId = data.readInt();
                int inputType = data.readInt();
                String pkg = data.readString();
                DexImeManager mgr = this.imeManager;
                String yieldedImeId = "";
                if (evtType == BridgeProtocol.BRIDGE_IME_EVT_YIELD_TO_DISPLAY0) {
                    boolean localDesktopPinned = mouseRouter != null && mouseRouter.isLocalDesktopPinned();
                    boolean hostScreenOff = services != null && services.isHostScreenOff();
                    if (!localDesktopPinned && !hostScreenOff && mgr != null) {
                        yieldedImeId = mgr.yieldToDisplay0OriginalIme();
                        Runnable sync = this.imePolicySyncTrigger;
                        if (sync != null && !yieldedImeId.isEmpty()) {
                            sync.run();
                        }
                    }
                } else if (evtType == BridgeProtocol.BRIDGE_IME_EVT_SHOW_REQUESTED) {
                    boolean handledRemote = remoteBridge != null
                            && remoteBridge.onBridgeImeShowRequested(imeDisplayId, pkg != null ? pkg : "", inputType);
                    if (!handledRemote) {
                        WindowSession focused = compositor.getFocusedLiveWindow();
                        if (focused != null && focused.isLive()
                                && (imeDisplayId <= 0 || focused.displayId == imeDisplayId)) {
                            int hostType = io.github.lengsukq.opaldesk.daemon.input.ImmsDumpInspector
                                    .sanitizeHostInputType(inputType);
                            helperBridge.pushImeRequest(focused.windowId, true, hostType);
                        }
                    }
                } else if (evtType == BridgeProtocol.BRIDGE_IME_EVT_HIDE_OR_FINISH) {
                    boolean handledRemote = remoteBridge != null
                            && remoteBridge.onBridgeImeHideRequested(imeDisplayId, pkg != null ? pkg : "");
                    if (!handledRemote) {
                        WindowSession focused = compositor.getFocusedLiveWindow();
                        if (focused != null && (imeDisplayId <= 0 || focused.displayId == imeDisplayId)) {
                            helperBridge.pushImeRequest(focused.windowId, false, 0);
                        }
                    }
                }
                if (reply != null) {
                    reply.writeInt(1);
                    reply.writeString(yieldedImeId != null ? yieldedImeId : "");
                }
                return true;
            }
            case BridgeProtocol.TX_GET_SECONDARY_USER_APPS: {
                String json = (services != null)
                        ? services.querySecondaryUserLaunchableAppsJson()
                        : "[]";
                if (reply != null) reply.writeString(json);
                return true;
            }
            case BridgeProtocol.TX_GET_INPUT_BINDINGS: {
                if (reply != null) reply.writeString(config.getInputBindingsJson());
                return true;
            }
            case BridgeProtocol.TX_SET_INPUT_BINDINGS: {
                String rulesJson = data.readString();
                String normalized = config.setInputBindingsJson(rulesJson);
                if (remoteBridge != null) {
                    remoteBridge.reloadInputBindings(normalized);
                }
                if (reply != null) {
                    reply.writeInt(1);
                    reply.writeString(normalized);
                }
                return true;
            }
            case BridgeProtocol.TX_INPUT_BINDING_CAPTURE: {
                int op = data.readInt();
                String captured = "";
                boolean active = false;
                if (remoteBridge != null) {
                    if (op == BridgeProtocol.INPUT_CAPTURE_OP_START) remoteBridge.setInputBindingCaptureMode(true);
                    else if (op == BridgeProtocol.INPUT_CAPTURE_OP_STOP) remoteBridge.setInputBindingCaptureMode(false);
                    else if (op == BridgeProtocol.INPUT_CAPTURE_OP_POLL) captured = remoteBridge.pollLastCapturedInputEventJson();
                    active = remoteBridge.isInputBindingCaptureMode();
                }
                if (reply != null) {
                    reply.writeInt(active ? 1 : 0);
                    reply.writeString(captured);
                }
                return true;
            }
            case BridgeProtocol.TX_SET_FORCE_PHONE_SPEAKER: {
                boolean enable = data.readInt() != 0;
                boolean persist = (data.dataAvail() >= 4) ? (data.readInt() != 0) : true;
                boolean preferLocal = (data.dataAvail() >= 4) ? (data.readInt() != 0) : config.isPreferLocalAudio();
                if (persist) config.setHostAudioPreference(enable, preferLocal);
                // Persist the preference independently of the current display lifetime.
                // A daemon reconnect without an external monitor must not force global speaker audio.
                boolean hasPhysicalDisplay = mouseRouter != null && mouseRouter.hasPhysicalExternalDisplay();
                boolean ok = false;
                if (services != null) {
                    if (enable && preferLocal && !hasPhysicalDisplay) {
                        ok = services.setForcePhoneSpeaker(false, true);
                    } else {
                        ok = services.setForcePhoneSpeaker(enable, preferLocal);
                    }
                }
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_PREPARE_UNINSTALL: {
                if (data.dataAvail() < 4) return false;
                boolean keepConfig = data.readInt() != 0;
                shutdownTrigger.run();
                boolean cleaned = io.github.lengsukq.opaldesk.daemon.util.DaemonStorage.cleanForUninstall(keepConfig);
                if (reply != null) reply.writeInt(cleaned ? 1 : 0);
                new Thread(() -> {
                    SystemClock.sleep(150L);
                    System.exit(0);
                }, "OpalUninstallExit").start();
                return true;
            }
            case BridgeProtocol.TX_GET_DEVICE_TELEMETRY: {
                if (reply != null) reply.writeString(telemetryCollector.collectJson());
                return true;
            }
            case BridgeProtocol.TX_GET_WINDOW_FPS: {
                int taskId = data != null && data.dataAvail() >= 4 ? data.readInt() : -1;
                String pkg = data != null && data.dataAvail() > 0 ? data.readString() : "";
                if (reply != null) reply.writeString(windowFrameRateCollector.collectJson(taskId, pkg));
                return true;
            }
            case BridgeProtocol.TX_SET_EXTERNAL_GESTURE_NAV: {
                boolean suppress = data != null && data.dataAvail() >= 4 && data.readInt() != 0;
                if (suppress) {
                    io.github.lengsukq.opaldesk.daemon.platform.ExternalGestureNavController.INSTANCE.suppress();
                } else {
                    io.github.lengsukq.opaldesk.daemon.platform.ExternalGestureNavController.INSTANCE.restore();
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_SET_GAMEPAD_SUSPENDED: {
                boolean suspended = data != null && data.dataAvail() >= 4 && data.readInt() != 0;
                io.github.lengsukq.opaldesk.daemon.input.GamepadMappingEngine.INSTANCE.setInjectionSuspended(suspended);
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_GET_GAMEPAD_STATE: {
                if (reply != null) reply.writeString(
                    io.github.lengsukq.opaldesk.daemon.input.GamepadMappingEngine.INSTANCE.stateJson());
                return true;
            }
            case BridgeProtocol.TX_GAMEPAD_GYRO: {
                float dx = data != null && data.dataAvail() >= 4 ? data.readFloat() : 0f;
                float dy = data != null && data.dataAvail() >= 4 ? data.readFloat() : 0f;
                io.github.lengsukq.opaldesk.daemon.input.GamepadMappingEngine.INSTANCE.pushGyro(dx, dy);
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_SET_GAMEPAD_MAPPING: {
                String pkg = data != null ? data.readString() : null;
                String payload = data != null ? data.readString() : null;
                System.out.println("OPALDESK_GAMEPAD_TX pkg=" + pkg + " bytes=" + (payload == null ? 0 : payload.length()));
                io.github.lengsukq.opaldesk.daemon.input.GamepadMappingEngine.INSTANCE.attach(services, compositor, inputRouter);
                io.github.lengsukq.opaldesk.daemon.input.GamepadMappingEngine.INSTANCE.setProfile(pkg, payload);
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_SHUTDOWN: {
                System.out.println("OPALDESK_SHUTDOWN_REQUESTED");
                shutdownTrigger.run();
                if (reply != null) reply.writeInt(1);
                new Thread(() -> {
                    SystemClock.sleep(150L);
                    System.exit(0);
                }, "OpalBinderExit").start();
                return true;
            }
            default:
                return super.onTransact(code, data, reply, flags);
        }
        } finally {
            if (policy.requiresGrant) DesktopOwnership.INSTANCE.endSurface();
        }
    }
}
