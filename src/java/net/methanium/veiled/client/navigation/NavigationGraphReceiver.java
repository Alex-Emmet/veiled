package net.methanium.veiled.client.navigation;

import net.methanium.veiled.client.session.*;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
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
    private static long generation;
    private static int ticks, retryAt, retries;
    private static boolean ready;
    private static boolean decoding;
    private static PreparedNavigationGraph decoded;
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
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> worker.terminate());
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            ticks++;
            if (decoded != null && manifest != null) install(manifest, decoded);
            if (manifest != null && !ready && !decoding && ticks >= retryAt && retries < 3) request();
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
        long requestGeneration = generation;
        worker.supplyTimed(PerformanceStage.NAVIGATION_ARTIFACT_READ, () -> cache.load(next.hash()))
            .whenComplete((graph, error) -> Minecraft.getInstance().execute(() -> {
                if (requestGeneration != generation || !current(next)) return;
                if (error == null && graph != null) install(next, graph);
                else request();
            }));
    }
    private static void request() {
        transfer = new NavigationFragmentAssembler(manifest.length(), manifest.fragments());
        retries++; retryAt = ticks + 400;
        ClientPlayNetworking.send(new NavigationGraphRequestPayload(manifest.matchId(), manifest.contextSequence(), manifest.hash()));
    }
    private static void fragment(NavigationGraphFragmentPayload payload) {
        if (manifest == null || transfer == null || ready || !current(manifest) || manifest.contextSequence() != payload.contextSequence()
                || !manifest.matchId().equals(payload.matchId()) || !manifest.hash().equals(payload.hash())) return;
        try {
            retryAt = ticks + 400;
            if (!transfer.accept(payload.index(), payload.bytes())) return;
            var completed = transfer; transfer = null; decoding = true;
            var current = manifest; long requestGeneration = generation;
            worker.supplyTimed(PerformanceStage.NAVIGATION_ARTIFACT_READ, () -> cache.store(current.hash(), completed.finish()))
                .whenComplete((graph, failure) -> Minecraft.getInstance().execute(() -> {
                    if (requestGeneration != generation || !current(current)) return;
                    decoding = false;
                    if (failure == null) install(current, graph);
                    else {
                        net.methanium.veiled.Veiled.LOGGER.warn("Navigation artifact rejected", failure);
                        ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
                    }
                }));
        } catch (IllegalArgumentException failure) {
            transfer = null;
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
        }
    }
    private static void install(NavigationManifestPayload current, PreparedNavigationGraph graph) {
        if (!current(current)) return;
        if (graph.graph().revision() != current.revision()) { retryAt = ticks + 400; return; }
        ready = true;
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().identifier().toString().equals(current.dimension())) { decoded = graph; return; }
        decoded = null;
        ClientNavigationService.install(current.matchId(), current.contextSequence(), current.dimension(), graph);
        applyAccess(graph.graph().portals().size());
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
        generation++; manifest = null; transfer = null; ready = false; decoding = false; decoded = null; pendingAccess = null;
        ClientNavigationService.clear();
    }
}
