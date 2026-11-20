package net.methanium.veiled.client.diagnostics;

import net.methanium.veiled.client.setup.*;

import com.mojang.blaze3d.systems.RenderSystem;
import java.lang.management.ManagementFactory;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.debug.client.*;
import net.minecraft.client.Minecraft;
import net.methanium.veiled.telemetry.TelemetryHub;

final class ClientDiagnosticEnvironment {
    private final Properties build = new Properties();
    private final String release;
    private volatile Map<String, String> environment;
    private volatile long[] garbageCollection = {0, 0};
    volatile String phase = "NO_MATCH";
    volatile String screen = "menu";
    volatile boolean sprinting, moving, focused;
    long lastEnvironmentRefresh;
    long configurationRevision;

    ClientDiagnosticEnvironment() {
        try (var input = ClientDiagnostics.class.getResourceAsStream("/veiled-diagnostics-build.properties")) {
            if (input != null) build.load(input);
        } catch (java.io.IOException ignored) {
            // Missing build identity is reported as development, never guessed.
        }
        release = TelemetryHub.policy().release();
        environment = Map.of("release", release, "build", build.getProperty("build", "development"));
        lastEnvironmentRefresh = System.nanoTime();
    }

    String release() { return release; }
    Map<String, String> snapshot() { return environment; }

    Map<String, String> currentContext(DiagnosticWorkload workload, UiHistory history, long dropped, long framesObserved, long eligibleFramesObserved) {
        return context(phase, screen, sprinting, moving, focused, workload, history, dropped, framesObserved, eligibleFramesObserved);
    }

    Map<String, String> context(String phase, String screen, boolean sprinting, boolean moving, boolean focused,
            DiagnosticWorkload workload, UiHistory history, long dropped, long framesObserved, long eligibleFramesObserved) {
        Map<String, String> values = new HashMap<>(environment);
        values.put("phase", phase); values.put("screen", screen);
        values.put("workload", workload.name());
        var room=net.methanium.veiled.client.setup.ClientRoomState.view();
        if(room!=null){values.put("room_surface",room.surface().name());values.put("startup_stage",room.stage().name());}
        var navigation=history.snapshot();
        if(!navigation.isEmpty())values.put("navigation_reason",navigation.getLast().reason().name());
        var panorama=net.methanium.veiled.client.panorama.ClientPanoramaPresentation.room();
        values.put("panorama_state",net.methanium.veiled.client.panorama.ClientPanoramaPresentation.replacing()?"REPLACING":panorama.textures()==null?"FALLBACK":"READY");
        var operation=net.methanium.veiled.client.hosting.ClientHostedMapProgress.view();
        if(operation!=null)values.put("map_operation_stage",operation.phase().name());
        var voice=net.methanium.veiled.infrastructure.voice.ClientVoiceStatusBridge.local();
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
        var gc = garbageCollection;
        values.put("gc_collections", Long.toString(gc[0]));
        values.put("gc_collection_millis", Long.toString(gc[1]));
        values.put("diagnostics_dropped", Long.toString(dropped));
        values.put("frames_observed", Long.toString(framesObserved));
        values.put("eligible_frames_observed", Long.toString(eligibleFramesObserved));
        return values;
    }

    void refresh(Minecraft client, Runnable flushFrameWindows, AtomicLong dropped) {
        try {
            long collections = 0, collectionMillis = 0;
            for (var collector : ManagementFactory.getGarbageCollectorMXBeans()) {
                collections += Math.max(0, collector.getCollectionCount());
                collectionMillis += Math.max(0, collector.getCollectionTime());
            }
            garbageCollection = new long[] {collections, collectionMillis};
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
            values.put("frame_limit", Integer.toString(client.options.framerateLimit().get()));
            values.put("fullscreen", Boolean.toString(client.options.fullscreen().get()));
            values.put("frame_budget_source", ClientFrameClassifier.targetPeriodNanos(
                client.options.framerateLimit().get() >= net.minecraft.client.Options.UNLIMITED_FRAMERATE_CUTOFF
                    ? 0 : client.options.framerateLimit().get(), client.options.enableVsync().get()) == 0 ? "unknown" : "configured_cap");
            if (!values.equals(environment)) {
                flushFrameWindows.run();
                configurationRevision++;
                environment = Map.copyOf(values);
                var numbers = new HashMap<String, Long>();
                numbers.put("configuration_revision", configurationRevision);
                if (!TelemetryHub.submit(net.methanium.veiled.telemetry.TelemetryObservation.info("client.environment", values,
                        new net.methanium.veiled.telemetry.TelemetryNumbers(numbers, Map.of())))) dropped.incrementAndGet();
            }
            lastEnvironmentRefresh = System.nanoTime();
        } catch (RuntimeException | LinkageError ignored) { dropped.incrementAndGet(); }
    }

}
