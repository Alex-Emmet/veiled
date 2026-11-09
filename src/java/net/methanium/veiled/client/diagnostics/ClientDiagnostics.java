package net.methanium.veiled.client.diagnostics;

import com.mojang.blaze3d.systems.RenderSystem;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientMapEditorState;
import net.methanium.veiled.debug.client.*;
import net.minecraft.client.Minecraft;

/**
 * Client adapter only. No domain state objects, player identifiers, content, or
 * server addresses cross the DiagnosticReport boundary.
 */
public final class ClientDiagnostics {
    // Initial diagnostic policy, not measured performance claims.
    private static final int FRAME_CAPACITY = 2048;
    private static final int SPAN_CAPACITY = 2048;
    private static final long SLOW_FRAME_NANOS = 50_000_000L;
    private static final long REPORT_COOLDOWN_NANOS = 60_000_000_000L;
    private static final int MAX_STALL_REPORTS = 12;
    private static final int MAX_ERROR_REPORTS = 24;
    private static final int RETAINED_REPORTS = 16;
    private static final int MAX_PENDING_WORK = 4;
    private static volatile ClientDiagnostics instance;

    private static final class Authorization {
        private volatile boolean revoked;
        void revoke() { revoked = true; }
        boolean allowed() { return !revoked; }
    }

    /** The mode and its revocable permission travel together from observation to send. */
    private record Observation(Authorization token, ClientDiagnosticsSettings settings,
                               ClientFlightRecorder recorder, UiHistory history) {
        Observation(Authorization token, ClientDiagnosticsSettings settings, ClientFlightRecorder recorder) {
            this(token, settings, recorder, new UiHistory());
        }
    }

    private final Path settingsPath;
    private final Path reportDirectory;
    private final DiagnosticReportStore store;
    private final UUID session = UUID.randomUUID();
    private final AtomicLong dropped = new AtomicLong();
    private final DiagnosticWorkQueue worker = new DiagnosticWorkQueue(MAX_PENDING_WORK, dropped::incrementAndGet);
    private final Object settingsLock = new Object();
    private final LocalDiagnosticProfile profile = new LocalDiagnosticProfile();
    private final long[] lastError = new long[DiagnosticFailurePoint.values().length];
    private final boolean[] seenError = new boolean[DiagnosticFailurePoint.values().length];
    private final Properties build = new Properties();
    private final String release;
    private volatile Observation observation;
    private volatile Map<String, String> environment = Map.of();
    private volatile String phase = "NO_MATCH";
    private volatile String screen = "menu";
    private volatile boolean sprinting, moving, focused, closed;
    private volatile long framesObserved, eligibleFramesObserved;
    private Object previousLevel;
    private boolean previousEligible;
    private DiagnosticWorkload previousWorkload = DiagnosticWorkload.INELIGIBLE;
    private long previousSceneRevision, previousConnectionGeneration;
    private Observation previousObservation;
    private final long[] lastSignal = new long[DiagnosticSignal.values().length];
    private final boolean[] seenSignal = new boolean[DiagnosticSignal.values().length];
    private int anomalyReports;
    private boolean previousSprinting, previousMoving;
    private String previousPhase = "NO_MATCH", previousScreen = "menu";
    private long tickStarted, lastEnvironmentRefresh;
    private int errorReports;
    private boolean crashReported;
    // Worker-owned. The token is revoked before this client is closed.
    private SentryDiagnosticTransport transport;
    private Authorization transportAuthorization;

    private ClientDiagnostics() {
        var loader = FabricLoader.getInstance();
        settingsPath = loader.getConfigDir().resolve("veiled/client-diagnostics.properties");
        reportDirectory = loader.getGameDir().resolve("debug/veiled/client-diagnostics");
        store = new DiagnosticReportStore(reportDirectory, RETAINED_REPORTS);
        ClientDiagnosticsSettings loaded;
        try {
            loaded = ClientDiagnosticsSettings.load(settingsPath);
        } catch (java.io.IOException | RuntimeException invalid) {
            // Invalid configuration never enables remote reporting.
            loaded = new ClientDiagnosticsSettings(ClientDiagnosticsSettings.Mode.LOCAL, "");
            System.getLogger(ClientDiagnostics.class.getName()).log(System.Logger.Level.WARNING,
                "Client diagnostics configuration could not be loaded; using local mode.");
        }
        observation = new Observation(new Authorization(), loaded, newRecorder());
        try (var input = ClientDiagnostics.class.getResourceAsStream("/veiled-diagnostics-build.properties")) {
            if (input != null) build.load(input);
        } catch (java.io.IOException ignored) {
            // Missing build identity is reported as development, never guessed.
        }
        String version = build.getProperty("version", loader.getModContainer("veiled")
            .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("development"));
        String buildId = build.getProperty("build", "development");
        release = "veiled@" + version + "+" + buildId;
        environment = Map.of("release", release, "build", buildId);
        lastEnvironmentRefresh = System.nanoTime();
    }

    public static void initialize() {
        if (instance != null) return;
        instance = new ClientDiagnostics();
        ClientDiagnosticsCommands.register();
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            var current = instance;
            if (current != null) current.tickStarted = System.nanoTime();
        });
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> instance.refreshEnvironment(client));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if(!net.methanium.veiled.client.ClientRoomSession.currentConnection(handler.getConnection()))return;
            var current = instance;
            if (current != null) {
                current.observation.recorder().suspend();
                current.previousEligible = false;
                current.previousLevel = null;
                current.phase = "NO_MATCH";
                current.screen = "menu";
                current.sprinting = current.moving = false;
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> shutdown());
    }

    /** Register after Veiled's other END_CLIENT_TICK listeners. */
    public static void registerTickEnd() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var current = instance;
            if (current == null || !current.collecting()) return;
            finish(DiagnosticStage.CLIENT_TICK, current.tickStarted, 1);
            long now = System.nanoTime();
            if (now - current.lastEnvironmentRefresh >= 1_000_000_000L || current.environment.isEmpty()) {
                current.refreshEnvironment(client);
            }
        });
    }

    public static long start() { return System.nanoTime(); }

    public static final class WorkToken {
        private final Observation observation;
        private final long startedNanos;
        private final net.methanium.veiled.client.ClientRoomSession.Token connection;
        private WorkToken(Observation observation) {
            this(observation,net.methanium.veiled.client.ClientRoomSession.token());
        }
        private WorkToken(Observation observation,net.methanium.veiled.client.ClientRoomSession.Token connection) {
            this.observation = observation;
            startedNanos = System.nanoTime();
            this.connection = connection;
        }
    }

    public static WorkToken beginWork() {
        var current = instance;
        if (current == null) return null;
        var observed = current.observation;
        return current.collecting(observed) ? new WorkToken(observed) : null;
    }
    public static WorkToken beginWork(WorkToken permission) {
        var current=instance;
        if(current==null || permission==null || !current.collecting(permission.observation)
            || !permission.connection.equals(net.methanium.veiled.client.ClientRoomSession.token()))return null;
        return new WorkToken(permission.observation,permission.connection);
    }

    public static void finishWork(DiagnosticStage stage, WorkToken work, long units) {
        var current = instance;
        if (current == null || work == null || !current.collecting(work.observation)
                || !work.connection.equals(net.methanium.veiled.client.ClientRoomSession.token())) return;
        try { work.observation.recorder().span(stage, work.startedNanos, System.nanoTime() - work.startedNanos, units); }
        catch (RuntimeException | LinkageError ignored) { current.dropped.incrementAndGet(); }
    }

    public static void navigation(UiMark mark) {
        var current = instance;
        if (current == null) return;
        var observed = current.observation;
        if (current.collecting(observed)) observed.history().add(mark);
    }

    public static void signal(DiagnosticSignal signal) { signal(signal, beginWork()); }

    public static void signal(DiagnosticSignal signal, WorkToken work) {
        var current = instance;
        if (current == null || work == null || signal == null || !current.collecting(work.observation)
                || !work.connection.equals(net.methanium.veiled.client.ClientRoomSession.token())) return;
        long now = System.nanoTime();
        int index = signal.ordinal();
        synchronized (current) {
            // Process-wide budget survives mode changes and repeated screen repairs.
            if (current.anomalyReports >= 12 || current.seenSignal[index]
                    && now - current.lastSignal[index] < REPORT_COOLDOWN_NANOS) {
                current.dropped.incrementAndGet(); return;
            }
            current.seenSignal[index] = true;
            current.lastSignal[index] = now;
            current.anomalyReports++;
        }
        try {
            current.enqueue(new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(), now,
                DiagnosticReport.Kind.ANOMALY, null, null, 0, 0, current.currentContext(),
                work.observation.recorder().snapshot(), signal, work.observation.history().snapshot()), false, work.observation);
        } catch (RuntimeException | LinkageError ignored) { current.dropped.incrementAndGet(); }
    }

    public static void finish(DiagnosticStage stage, long startedNanos, long actualWorkUnits) {
        var current = instance;
        if (current == null) return;
        Observation observed = current.observation;
        if (!current.collecting(observed)) return;
        try {
            observed.recorder().span(stage, startedNanos, System.nanoTime() - startedNanos, actualWorkUnits);
        } catch (RuntimeException | LinkageError ignored) { current.dropped.incrementAndGet(); }
    }

    /** Entry-to-entry application intervals include frame pacing; this is not a GPU timer. */
    public static void frameBoundary(Minecraft client) {
        var current = instance;
        if (current == null) return;
        Observation observed = current.observation;
        if (!current.collecting(observed)) return;
        long now = System.nanoTime();
        boolean eligible = client.level != null && client.player != null
            && client.getWindow().isFocused() && !client.getWindow().isIconified()
            && client.gui.overlay() == null
            && (RoomDiagnosticScene.stable(client) || !client.isPaused() && client.gui.screen() == null);
        var workload = RoomDiagnosticScene.classify(client.gui.screen());
        long revision = RoomDiagnosticScene.revision();
        long connectionGeneration = net.methanium.veiled.client.ClientRoomSession.token().generation();
        boolean sameWindow = current.previousLevel == client.level && current.previousObservation == observed
            && current.previousWorkload == workload && current.previousSceneRevision == revision
            && current.previousConnectionGeneration == connectionGeneration;
        if (!sameWindow) {
            observed.recorder().suspend();
            current.previousEligible = false;
            current.previousLevel = client.level;
        }
        current.framesObserved++;
        if (eligible && current.previousEligible) current.eligibleFramesObserved++;
        var stall = observed.recorder().frame(now, eligible && current.previousEligible && sameWindow, workload);
        if (stall.isPresent()) {
            var incident = stall.get();
            var context = current.context(current.previousPhase, current.previousScreen,
                current.previousSprinting, current.previousMoving, true);
            current.enqueue(new DiagnosticReport(UUID.randomUUID(), current.session,
                System.currentTimeMillis(), now, DiagnosticReport.Kind.FRAME_STALL, null, null,
                incident.intervalNanos(), incident.baselineNanos(), context, incident.snapshot(), null, observed.history().snapshot()), false, observed);
        }
        current.focused = client.getWindow().isFocused();
        current.sprinting = client.player != null && client.player.isSprinting();
        current.moving = client.player != null && client.player.getDeltaMovement().lengthSqr() > 0.000001;
        var view = ClientGameState.view();
        current.phase = view == null ? "NO_MATCH" : view.phase().name();
        current.screen = client.gui.screen() != null ? "menu"
            : ClientMapEditorState.view() != null ? "editor" : eligible ? "world" : "loading";
        current.previousEligible = eligible;
        current.previousSprinting = current.sprinting;
        current.previousMoving = current.moving;
        current.previousPhase = current.phase;
        current.previousScreen = current.screen;
        current.previousWorkload = workload;
        current.previousSceneRevision = revision;
        current.previousConnectionGeneration = connectionGeneration;
        current.previousObservation = observed;
    }

    /** Capture unexpected faults at their recovery boundary, keeping existing game behavior. */
    public static void error(DiagnosticFailurePoint point, Throwable failure) {
        error(point,failure,beginWork());
    }

    public static void error(DiagnosticFailurePoint point, Throwable failure, WorkToken work) {
        var current = instance;
        if (current == null || point == null || failure == null
                || work==null || !work.connection.equals(net.methanium.veiled.client.ClientRoomSession.token())
                || failure instanceof VirtualMachineError || failure instanceof ThreadDeath) return;
        Observation observed = work.observation;
        if (!current.collecting(observed)) return;
        try {
            if (SanitizedFailure.expected(failure)) return;
            long now = System.nanoTime();
            if (!current.admitError(point, now)) return;
            var report = new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(),
                now, DiagnosticReport.Kind.ERROR, point, SanitizedFailure.capture(failure), 0, 0,
                current.currentContext(), observed.recorder().snapshot(), null, observed.history().snapshot());
            var pending = current.enqueue(report, point == DiagnosticFailurePoint.CLIENT_CRASH, observed);
            if (point == DiagnosticFailurePoint.CLIENT_CRASH) {
                // Fatal path only. Do not delay normal frames or recoverable error handling.
                try { pending.get(1, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                catch (ExecutionException | TimeoutException ignored) { }
            }
        } catch (RuntimeException | LinkageError ignored) {
            current.dropped.incrementAndGet();
        }
    }

    private synchronized boolean admitError(DiagnosticFailurePoint point, long now) {
        if (point == DiagnosticFailurePoint.CLIENT_CRASH) {
            if (crashReported) { dropped.incrementAndGet(); return false; }
            crashReported = true;
            return true;
        }
        int index = point.ordinal();
        if (errorReports >= MAX_ERROR_REPORTS
                || seenError[index] && now - lastError[index] < REPORT_COOLDOWN_NANOS) {
            dropped.incrementAndGet();
            return false;
        }
        seenError[index] = true;
        lastError[index] = now;
        errorReports++;
        return true;
    }

    private CompletableFuture<String> enqueue(DiagnosticReport report, boolean crash, Observation observed) {
        Authorization token = observed.token();
        ClientDiagnosticsSettings captured = observed.settings();
        Callable<String> operation = () -> {
            if (!collecting(observed)) return "Report discarded.";
            if (crash) closeResources();
            byte[] bytes = DiagnosticJson.encode(report).getBytes(StandardCharsets.UTF_8);
            Path path = store.write(report, bytes);
            boolean permitted = switch (report.kind()) {
                case ERROR, TEST_UPLOAD -> captured.mode().remote();
                case FRAME_STALL, ANOMALY -> captured.mode() == ClientDiagnosticsSettings.Mode.DIAGNOSTICS;
                case MANUAL -> false;
            };
            if (report.kind() != DiagnosticReport.Kind.MANUAL && permitted
                    && !captured.sentryDsn().isEmpty() && collecting(observed)) {
                if (transport == null || transportAuthorization != token) {
                    closeTransport();
                    transportAuthorization = token;
                    transport = new SentryDiagnosticTransport(captured.sentryDsn(),
                        release,
                        build.getProperty("build", "development").equals("development") ? "development" : "production",
                        () -> collecting(observed) && observation.settings().mode().remote());
                }
                transport.send(report, bytes);
                if (crash) transport.flushForCrash();
            }
            return "Diagnostic report saved locally: " + path
                + (report.kind() == DiagnosticReport.Kind.TEST_UPLOAD
                    ? ". Check the receiving project for the connection-test event and attachment; this message does not confirm delivery."
                    : "");
        };
        // Reserve queue space for the final crash independently of recoverable reports.
        if (crash) {
            synchronized (settingsLock) {
                if (!collecting(observed)) return CompletableFuture.completedFuture("Report discarded.");
                return worker.control(operation);
            }
        }
        if (!collecting(observed)) return CompletableFuture.completedFuture("Report discarded.");
        return worker.submit(operation);
    }

    public static CompletableFuture<String> exportLocal() {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        Observation observed = current.observation;
        if (!current.collecting(observed)) return CompletableFuture.completedFuture("Diagnostics are off.");
        var report = new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(),
            System.nanoTime(), DiagnosticReport.Kind.MANUAL, null, null, 0, 0,
            current.currentContext(), observed.recorder().snapshot(), null, observed.history().snapshot());
        return current.enqueue(report, false, observed);
    }

    /** Explicit destination check. No fake exception or gameplay history is created. */
    public static CompletableFuture<String> testUpload() {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        Observation observed = current.observation;
        if (!current.collecting(observed) || !observed.settings().mode().remote()
                || observed.settings().sentryDsn().isEmpty())
            return CompletableFuture.completedFuture("Configure a destination and explicitly enable errors or diagnostics before testing an upload.");
        var report = new DiagnosticReport(UUID.randomUUID(), current.session, System.currentTimeMillis(),
            System.nanoTime(), DiagnosticReport.Kind.TEST_UPLOAD, null, null, 0, 0,
            current.environment, new ClientFlightRecorder.Snapshot(List.of(), List.of()));
        return current.enqueue(report, false, observed);
    }

    public static String status() {
        var current = instance;
        if (current == null) return "Diagnostics are unavailable.";
        var settings = current.observation.settings();
        String destination = settings.sentryDsn().isEmpty() ? "not configured"
            : java.net.URI.create(settings.sentryDsn()).getHost();
        return "Diagnostics: " + settings.mode().name().toLowerCase(Locale.ROOT)
            + "; remote destination: " + destination + "; failed/dropped operations and suppressed errors: " + current.dropped.get()
            + ". Local exports never upload. Errors contain exception types/stacks and build/device data; "
            + "diagnostics mode also sends sampled frame-stall timing reports.";
    }

    public static CompletableFuture<String> mode(ClientDiagnosticsSettings.Mode next) {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        synchronized (current.settingsLock) {
            if (current.closed) return CompletableFuture.completedFuture("Diagnostics are stopping.");
            var previous = current.observation;
            if (next.remote() && previous.settings().sentryDsn().isEmpty())
                return CompletableFuture.completedFuture("No destination is configured. Configure sentryDsn locally and restart first.");
            // Publish a mode/permission pair atomically. An observation begun under
            // LOCAL can never inherit a later remote choice while it is being captured.
            previous.token().revoke();
            var requested = previous.settings().withMode(next);
            // Begin the new choice with a fresh timing history. This also keeps a
            // newly authorized report from attaching the preceding local history.
            var pending = new Observation(new Authorization(),
                requested.withMode(next.remote() ? ClientDiagnosticsSettings.Mode.LOCAL : next), newRecorder());
            current.observation = pending;
            current.previousEligible = false;
            String message;
            try {
                // This is an explicit settings command, never a frame/error callback.
                requested.save(current.settingsPath);
                pending.token().revoke();
                current.observation = new Observation(new Authorization(), requested, newRecorder());
                message = "Diagnostics mode saved: " + next.name().toLowerCase(Locale.ROOT)
                    + (next.remote() ? ". Uploads use sanitized reports; content and raw logs are excluded."
                        : ". Queued uploads are blocked; an upload already started cannot be recalled.");
            } catch (java.io.IOException | RuntimeException failure) {
                message = "Uploads are disabled for this session, but the setting could not be saved. "
                    + "Fix the diagnostics configuration file before restarting.";
            }
            String result = message + " Any unsaved local profile is discarded.";
            // Cleanup has queue priority even if persistence failed. All control jobs
            // close both resources, so a newer control job can safely supersede this one.
            return current.worker.control(() -> { current.closeResources(); return result; });
        }
    }

    public static CompletableFuture<String> clearLocal() {
        var current = instance;
        if (current == null) return CompletableFuture.completedFuture("Diagnostics are unavailable.");
        synchronized (current.settingsLock) {
            if (current.closed) return CompletableFuture.completedFuture("Diagnostics are stopping.");
            var previous = current.observation;
            previous.token().revoke();
            current.observation = new Observation(new Authorization(), previous.settings(), newRecorder());
            current.previousEligible = false;
            return current.worker.control(() -> {
                current.closeResources();
                current.store.clear();
                return "Retained JSON reports, timing history, and any unsaved profile cleared. Saved local JFR profiles are unchanged.";
            });
        }
    }

    public static CompletableFuture<String> profile(boolean start) {
        var current = instance;
        if (current == null)
            return CompletableFuture.completedFuture("Enable local diagnostics before profiling.");
        Observation observed = current.observation;
        if (!current.collecting(observed)) return CompletableFuture.completedFuture("Enable local diagnostics before profiling.");
        return current.worker.submit(() -> {
            if (!current.collecting(observed)) return "Profile request discarded after diagnostics settings changed.";
            if (start) {
                current.profile.start();
                return "Local JFR recording started; capture stops after two minutes. Use profile stop to save. JFR is never uploaded automatically.";
            }
            return "Local JFR saved: " + current.profile.stopAndSave(current.reportDirectory.resolve("profiles"))
                + ". Review its contents before sharing.";
        });
    }

    private boolean collecting() { return collecting(observation); }

    private boolean collecting(Observation observed) {
        return !closed && observed.token().allowed() && observed.token() == observation.token()
            && observed.settings().mode() != ClientDiagnosticsSettings.Mode.OFF;
    }

    private Map<String, String> currentContext() { return context(phase, screen, sprinting, moving, focused); }

    private Map<String, String> context(String phase, String screen, boolean sprinting, boolean moving, boolean focused) {
        Map<String, String> values = new HashMap<>(environment);
        values.put("phase", phase); values.put("screen", screen);
        values.put("workload", previousWorkload.name());
        var room=net.methanium.veiled.client.ClientRoomState.view();
        if(room!=null){values.put("room_surface",room.surface().name());values.put("startup_stage",room.stage().name());}
        var history=observation.history().snapshot();
        if(!history.isEmpty())values.put("navigation_reason",history.getLast().reason().name());
        var panorama=net.methanium.veiled.client.panorama.ClientPanoramaPresentation.room();
        values.put("panorama_state",net.methanium.veiled.client.panorama.ClientPanoramaPresentation.replacing()?"REPLACING":panorama.textures()==null?"FALLBACK":"READY");
        var operation=net.methanium.veiled.client.hosting.ClientHostedMapProgress.view();
        if(operation!=null)values.put("map_operation_stage",operation.phase().name());
        var voice=net.methanium.veiled.voice.ClientVoiceStatusBridge.local();
        values.put("voice_state",!voice.connected()?"DISCONNECTED":voice.disabled()?"DISABLED":voice.muted()?"MUTED":voice.talking()?"TALKING":"CONNECTED");
        values.put("voice_activation_mode",net.methanium.veiled.client.voice.SvcClientUiAdapter.activationMode());
        var host=net.methanium.veiled.client.hosting.PrivateHosting.host();
        if(host!=null && host.context()!=null) {
            values.put("launch_mode",host.context().launch().mode().name());
            var advertisement=host.context().advertisement().get();
            if(advertisement!=null && host.state()!=net.methanium.veiled.client.hosting.HostController.State.RUNNING)
                values.put("selection_matches",Boolean.toString(advertisement.selection().equals(host.context().selectedMap())));
        }
        values.put("sprinting", Boolean.toString(sprinting)); values.put("moving", Boolean.toString(moving));
        values.put("focused", Boolean.toString(focused));
        Runtime runtime = Runtime.getRuntime();
        values.put("heap_used_bytes", Long.toString(runtime.totalMemory() - runtime.freeMemory()));
        values.put("heap_max_bytes", Long.toString(runtime.maxMemory()));
        long collections = 0, collectionMillis = 0;
        for (var collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            collections += Math.max(0, collector.getCollectionCount());
            collectionMillis += Math.max(0, collector.getCollectionTime());
        }
        values.put("gc_collections", Long.toString(collections));
        values.put("gc_collection_millis", Long.toString(collectionMillis));
        values.put("diagnostics_dropped", Long.toString(dropped.get()));
        values.put("frames_observed", Long.toString(framesObserved));
        values.put("eligible_frames_observed", Long.toString(eligibleFramesObserved));
        return values;
    }

    private void refreshEnvironment(Minecraft client) {
        if (!collecting()) return;
        try {
            var loader = FabricLoader.getInstance();
            Map<String, String> values = new HashMap<>();
            String buildId = build.getProperty("build", "development");
            values.put("release", release);
            values.put("build", buildId);
            values.put("minecraft", loader.getModContainer("minecraft").orElseThrow().getMetadata().getVersion().getFriendlyString());
            values.put("loader", loader.getModContainer("fabricloader").orElseThrow().getMetadata().getVersion().getFriendlyString());
            values.put("java", System.getProperty("java.version", "unknown"));
            values.put("java_vendor", System.getProperty("java.vendor", "unknown"));
            values.put("os", System.getProperty("os.name", "unknown"));
            values.put("arch", System.getProperty("os.arch", "unknown"));
            var device = RenderSystem.tryGetDevice();
            if (device != null) {
                var info = device.getDeviceInfo();
                values.put("gpu_vendor", info.vendorName()); values.put("gpu_name", info.name());
                values.put("gpu_driver", info.driverInfo()); values.put("graphics_backend", info.backendName());
            }
            values.put("window_width", Integer.toString(client.getWindow().getWidth()));
            values.put("window_height", Integer.toString(client.getWindow().getHeight()));
            values.put("render_distance", Integer.toString(client.options.getEffectiveRenderDistance()));
            values.put("vsync", Boolean.toString(client.options.enableVsync().get()));
            environment = Map.copyOf(values);
            lastEnvironmentRefresh = System.nanoTime();
        } catch (RuntimeException | LinkageError ignored) { dropped.incrementAndGet(); }
    }

    private void closeTransport() {
        var previous = transport;
        transport = null;
        transportAuthorization = null;
        if (previous != null) previous.close();
    }

    private void closeResources() {
        try { profile.close(); }
        finally { closeTransport(); }
    }

    private static ClientFlightRecorder newRecorder() {
        return new ClientFlightRecorder(FRAME_CAPACITY, SPAN_CAPACITY, SLOW_FRAME_NANOS,
            3.0, REPORT_COOLDOWN_NANOS, MAX_STALL_REPORTS);
    }

    private static void shutdown() {
        var current = instance;
        if (current == null) return;
        synchronized (current.settingsLock) {
            current.closed = true;
            current.observation.token().revoke();
            current.worker.shutdown(() -> {
                current.closeResources();
                return "Diagnostics stopped.";
            });
        }
    }
}
