package net.methanium.veiled.client.navigation;

import net.methanium.veiled.client.session.*;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.minecraft.client.Minecraft;

public final class NavigationGraphReceiver {
    private static final WorldIoExecutor worker = new WorldIoExecutor("Veiled-Client-Artifact", 4);
    private static final ClientNavigationCache cache = new ClientNavigationCache(
        net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("cache/veiled/navigation"));
    private static NavigationManifestPayload manifest;
    private static NavigationFragmentAssembler transfer;
    private static int ticks, retryAt, retries;
    private static boolean ready;
    private static boolean decoding;
    private static LoadedNavigationArtifact decoded;
    private static final DecodeCompletions completions = new DecodeCompletions();

    record DecodeCompletion(long generation, SpatialWorkOwner owner, NavigationManifestPayload manifest,
            LoadedNavigationArtifact artifact, Throwable failure, boolean cacheRead) {
        void discard() { if (artifact != null) artifact.close(); }
    }

    static final class DecodeCompletions {
        private final java.util.ArrayDeque<DecodeCompletion> ready = new java.util.ArrayDeque<>();
        private long generation;
        private boolean stopped;

        synchronized long generation() { return generation; }
        synchronized DecodeCompletion poll() { return ready.pollFirst(); }

        synchronized void publish(DecodeCompletion completion) {
            if (stopped || completion.generation() != generation) completion.discard();
            else ready.add(completion);
        }

        synchronized void invalidate() {
            generation++;
            ready.forEach(DecodeCompletion::discard);
            ready.clear();
        }

        synchronized void stop() {
            stopped = true;
            invalidate();
        }
    }

    private static NavigationAccessPayload pendingAccess;
    private static long connectionEpoch;
    private NavigationGraphReceiver() {}
    public static void register() {
        ClientNavigationService.register();
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((dispatcher, registries) -> {
            var commands = net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("veiled-client-performance");
            commands.then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("reset").executes(context -> {
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.reset();
                context.getSource().sendFeedback(net.minecraft.network.chat.Component.translatable("command.veiled.client_performance.reset"));
                return 1;
            }));
            commands.then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("export").executes(context -> {
                var snapshot = net.methanium.veiled.debug.performance.PerformanceRegistry.shared.snapshot();
                var directory = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("debug/veiled/performance-client");
                worker.supplyTimed(PerformanceStage.NAVIGATION_ARTIFACT_WRITE,
                    () -> net.methanium.veiled.debug.performance.PerformanceReportWriter.write(directory, snapshot))
                    .whenComplete((path, failure) -> Minecraft.getInstance().execute(() -> {
                        if (failure == null) context.getSource().sendFeedback(net.minecraft.network.chat.Component.translatable("command.veiled.client_performance.report", path.toString()));
                        else context.getSource().sendError(net.minecraft.network.chat.Component.translatable("command.veiled.client_performance.export_failed"));
                    }));
                return 1;
            }));
            dispatcher.register(commands);
        });
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(NavigationManifestPayload.TYPE,
            (payload, context) -> context.client().execute(() -> receive(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(NavigationGraphFragmentPayload.TYPE,
            (payload, context) -> context.client().execute(() -> fragment(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(NavigationAccessPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (!attached(payload.matchId(), payload.contextSequence())) return;
                if (manifest != null && !manifest.hash().equals(payload.graphHash())) return;
                if (pendingAccess != null && pendingAccess.graphHash().equals(payload.graphHash()) && pendingAccess.revision() >= payload.revision()) return;
                pendingAccess = payload;
                if (manifest != null && ready && decoded == null) applyAccess(ClientNavigationService.portalCount());
            }));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            clear();
            completions.stop();
            cache.close();
            worker.terminate();
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            ticks++;
            drainCompletions();

            if (decoded != null && manifest != null) install(manifest, decoded);
            if (manifest != null && !ready && !decoding && ticks >= retryAt && retries < 3 && current(manifest)) request();
        });
    }
    private static void receive(NavigationManifestPayload next) {
        if (!attached(next.matchId(), next.contextSequence())) return;
        var context = net.methanium.veiled.client.session.ClientSpatialState.context();
        if (!context.dimension().equals(next.dimension()) || context.artifactRevision() != next.revision()) return;
        if (next.equals(manifest)) return;
        var access = pendingAccess;
        clear(); manifest = next; retries = 0; retryAt = ticks + 400;
        if (access != null && access.graphHash().equals(next.hash()) && access.contextSequence() == next.contextSequence()) pendingAccess = access;
        connectionEpoch = net.methanium.veiled.client.session.ClientSpatialState.connectionEpoch();
        var owner = net.methanium.veiled.client.session.SpatialWorkOwner.capture(Minecraft.getInstance());
        if (owner == null) return;
        decoding = true;
        submit(next, owner, () -> cache.load(next.hash()), null);
    }

    private static void request() {
        if (transfer != null) transfer.close();
        transfer = null;
        retries++;
        retryAt = ticks + 400;
        try {
            transfer = new NavigationFragmentAssembler(manifest.length(), manifest.fragments(),
                NavigationAdmission.CLIENT, cache::evictOptional);
            ClientPlayNetworking.send(new NavigationGraphRequestPayload(manifest.matchId(), manifest.contextSequence(), manifest.hash()));
        } catch (NavigationCapacityException pressure) {
            retryAt = ticks + 40;
        } catch (java.io.IOException | IllegalArgumentException failure) {
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
        }
    }

    private static void submit(NavigationManifestPayload current, SpatialWorkOwner owner,
            java.util.concurrent.Callable<LoadedNavigationArtifact> operation, NavigationFragmentAssembler assembler) {
        long requestGeneration = completions.generation();
        var work = worker.submitCancellable(() -> net.methanium.veiled.debug.performance.PerformanceTimer.measure(
            PerformanceStage.NAVIGATION_ARTIFACT_READ, operation), () -> {}, artifact -> {
                if (artifact != null) artifact.close();
            });
        work.workerFinished().whenComplete((ignored, failure) -> {
            if (assembler != null) assembler.close();
            work.completion().whenComplete((artifact, error) -> completions.publish(
                new DecodeCompletion(requestGeneration, owner, current, artifact, error, assembler == null)));
        });
    }

    private static void drainCompletions() {
        while (true) {
            var completion = completions.poll();
            if (completion == null) return;
            var artifact = completion.artifact();
            decoding = false;
            if (!completion.owner().current() || !current(completion.manifest())) {
                completion.discard();
                continue;
            }
            Throwable failure = completion.failure();
            if (artifact != null) {
                install(completion.manifest(), artifact);
            } else if (failure instanceof NavigationCapacityException) {
                retryAt = ticks + 40;
            } else if (failure == null && completion.cacheRead()) {
                request();
            } else if (failure != null) {
                net.methanium.veiled.Veiled.LOGGER.warn("Navigation artifact rejected", failure);
                ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
            }
        }
    }

    private static void fragment(NavigationGraphFragmentPayload payload) {
        if (manifest == null || transfer == null || ready || !current(manifest) || manifest.contextSequence() != payload.contextSequence()
                || !manifest.matchId().equals(payload.matchId()) || !manifest.hash().equals(payload.hash())) return;
        var owner = net.methanium.veiled.client.session.SpatialWorkOwner.capture(Minecraft.getInstance());
        if (owner == null) return;
        try {
            retryAt = ticks + 400;
            if (!transfer.accept(payload.index(), payload.bytes())) return;
            var completed = transfer;
            transfer = null;
            decoding = true;
            var current = manifest;
            submit(current, owner, () -> cache.store(current.hash(), completed.finish()), completed);
        } catch (IllegalArgumentException failure) {
            transfer.close();
            transfer = null;
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
        }
    }

    private static void install(NavigationManifestPayload current, LoadedNavigationArtifact graph) {
        if (!current(current) || graph.graph().revision() != current.revision()) {
            if (decoded == graph) decoded = null;
            graph.close();
            ready = false;
            retryAt = ticks + 400;
            return;
        }

        ready = true;
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().identifier().toString().equals(current.dimension())) {
            decoded = graph;
            return;
        }
        decoded = null;
        int portals = graph.graph().portals().size();
        ClientNavigationService.install(current.matchId(), current.contextSequence(), current.dimension(), graph);
        applyAccess(portals);
    }

    private static void applyAccess(int portalCount) {
        if (pendingAccess == null || manifest == null || !pendingAccess.graphHash().equals(manifest.hash())) return;
        if (pendingAccess.blockedPortals().stream().anyMatch(id -> id >= portalCount)) {
            net.methanium.veiled.Veiled.LOGGER.error("Navigation access references a portal outside its graph");
            ClientNavigationService.access(new NavigationAccessSnapshot(pendingAccess.revision(), false, java.util.Set.of()));
            return;
        }
        ClientNavigationService.access(new NavigationAccessSnapshot(pendingAccess.revision(), pendingAccess.permitted(), pendingAccess.blockedPortals()));
    }
    private static boolean attached(java.util.UUID id, long sequence) {
        return net.methanium.veiled.client.session.ClientSpatialState.matches(new net.methanium.veiled.spatial.SpatialContextId(id), sequence);
    }
    private static boolean current(NavigationManifestPayload value) {
        return attached(value.matchId(), value.contextSequence())
            && connectionEpoch == net.methanium.veiled.client.session.ClientSpatialState.connectionEpoch();
    }
    public static void clear() {
        completions.invalidate();
        if (transfer != null) transfer.close();
        if (decoded != null) decoded.close();
        manifest = null; transfer = null; ready = false; decoding = false; decoded = null; pendingAccess = null;
        ClientNavigationService.clear();
    }
}
