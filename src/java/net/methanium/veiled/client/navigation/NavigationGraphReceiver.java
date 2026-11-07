package net.methanium.veiled.client.navigation;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.navigation.*;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
import net.methanium.veiled.network.payload.gameplay.*;
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.methanium.veiled.network.payload.setup.*;
import net.methanium.veiled.world.WorldIoExecutor;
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
        ClientPlayNetworking.registerGlobalReceiver(NavigationManifestPayload.TYPE,
            (payload, context) -> context.client().execute(() -> receive(payload)));
        ClientPlayNetworking.registerGlobalReceiver(NavigationGraphFragmentPayload.TYPE,
            (payload, context) -> context.client().execute(() -> fragment(payload)));
        ClientPlayNetworking.registerGlobalReceiver(NavigationAccessPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (manifest != null && manifest.matchId().equals(payload.matchId()))
                    ClientNavigationService.access(new NavigationAccessSnapshot(payload.revision(), payload.permitted(), payload.blockedPortals()));
            }));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> worker.terminate());
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            ticks++;
            if (manifest != null && !ready && ticks >= retryAt && retries < 3) request();
        });
    }
    private static void receive(NavigationManifestPayload next) {
        clear(); manifest = next; retries = 0; retryAt = ticks + 400;
        long requestGeneration = generation;
        worker.supplyTimed(PerformanceStage.NAVIGATION_ARTIFACT_READ, () -> cache.load(next.hash()))
            .whenComplete((graph, error) -> Minecraft.getInstance().execute(() -> {
                if (requestGeneration != generation) return;
                if (error == null && graph != null) install(next, graph);
                else request();
            }));
    }
    private static void request() {
        transfer = new NavigationFragmentAssembler(manifest.length(), manifest.fragments());
        retries++; retryAt = ticks + 400;
        ClientPlayNetworking.send(new NavigationGraphRequestPayload(manifest.matchId(), manifest.hash()));
    }
    private static void fragment(NavigationGraphFragmentPayload payload) {
        if (manifest == null || transfer == null || ready || !manifest.matchId().equals(payload.matchId()) || !manifest.hash().equals(payload.hash())) return;
        try {
            retryAt = ticks + 400;
            if (!transfer.accept(payload.index(), payload.bytes())) return;
            byte[] bytes = transfer.finish(); transfer = null;
            var current = manifest; long requestGeneration = generation;
            worker.supplyTimed(PerformanceStage.NAVIGATION_ARTIFACT_READ, () -> cache.store(current.hash(), bytes))
                .whenComplete((graph, failure) -> Minecraft.getInstance().execute(() -> {
                    if (requestGeneration != generation) return;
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
        if (graph.graph().revision() != current.revision()) { retryAt = ticks + 400; return; }
        ready = true;
        ClientNavigationService.install(current.matchId(), current.dimension(), graph);
    }
    public static void ended(java.util.UUID match) {
        if (manifest != null && manifest.matchId().equals(match)) clear();
    }
    private static void clear() {
        generation++; manifest = null; transfer = null; ready = false;
        ClientNavigationService.clear();
    }
}
