package net.methanium.veiled.server.lifecycle;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.ObjLongConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.diagnostic.ServerDiagnostics;
import net.minecraft.server.MinecraftServer;

/** Runs the ordered operational and independent recovery steps for one server. */
public final class ServerOperationalSupervisor {
    public record Operations(Runnable waitingConfinement, Runnable waitingVoice, LongConsumer itemThrows,
            Runnable lobbyCartography, Runnable worldHost, Runnable publicLobby, Runnable scenes, LongConsumer maps,
            LongConsumer startup, Runnable previews, LongConsumer connections, Runnable observers, Runnable setupAccess,
            Runnable cartography, Runnable inventories, Supplier<GameSession> session, ObjLongConsumer<GameSession> activeTick,
            BooleanSupplier hasPauseGuard, Consumer<GameSession> enforcePause, Runnable clearPause,
            Predicate<GameSession> terminating, LongConsumer waiting, Consumer<GameSession> portals,
            Consumer<GameSession> boundary, Consumer<GameSession> acoustics, Runnable commands) {}
    public record Recovery(Runnable waitingPersistence, Runnable hostedPersistence, Runnable photographs, Runnable recap,
            LongConsumer termination, LongConsumer failedStart, LongConsumer detached, LongConsumer clientState,
            Runnable panorama, Runnable assets, Runnable mapProgress) {}

    private final MinecraftServer server;
    private final ServerDiagnostics diagnostics;
    private final Operations operations;
    private final Recovery recovery;
    private final Map<String, Integer> failures = new LinkedHashMap<>();
    private String lastFailure;
    private String subsystem = "idle";

    public ServerOperationalSupervisor(MinecraftServer server, ServerDiagnostics diagnostics, Operations operations, Recovery recovery) {
        this.server = server; this.diagnostics = diagnostics; this.operations = operations; this.recovery = recovery;
    }
    public Map<String, Integer> failures() { return new LinkedHashMap<>(failures); }
    public String lastFailure() { return lastFailure; }

    public void tick() {
        long tick = server.getTickCount();
        try { tickOperational(tick); }
        catch (RuntimeException failure) {
            failures.merge(subsystem, 1, Integer::sum);
            lastFailure = summarize(failure);
            net.methanium.veiled.Veiled.LOGGER.error("Veiled operational tick failed in {} at tick {}", subsystem, tick, failure);
        } finally {
            recover(diagnostics, "waiting-persistence", recovery.waitingPersistence());
            if (recovery.hostedPersistence() != null) recover(diagnostics, "hosted-persistence", recovery.hostedPersistence());
            recover(diagnostics, "photograph-completions", recovery.photographs());
            recover(diagnostics, "match-recap", recovery.recap());
            recover(diagnostics, "match-termination", () -> recovery.termination().accept(tick));
            recover(diagnostics, "failed-start-cleanup", () -> recovery.failedStart().accept(tick));
            recover(diagnostics, "detached-cleanup", () -> recovery.detached().accept(tick));
            recover(diagnostics, "client-state-reconciliation", () -> recovery.clientState().accept(tick));
            recover(diagnostics, "optional-panorama", recovery.panorama());
            recover(diagnostics, "optional-asset-delivery", recovery.assets());
            if (recovery.mapProgress() != null) recover(diagnostics, "map-selection-progress", recovery.mapProgress());
        }
    }
    private void tickOperational(long tick) {
        subsystem(PerformanceStage.SERVER_WAITING_CONFINEMENT, operations.waitingConfinement());
        subsystem(PerformanceStage.SERVER_WAITING_VOICE, operations.waitingVoice());
        subsystem(PerformanceStage.SERVER_ITEM_THROWS, () -> operations.itemThrows().accept(tick));
        subsystem(PerformanceStage.SERVER_LOBBY_CARTOGRAPHY, operations.lobbyCartography());
        subsystem(PerformanceStage.SERVER_WORLD_HOST, operations.worldHost());
        subsystem(PerformanceStage.SERVER_PUBLIC_LOBBY, operations.publicLobby());
        subsystem(PerformanceStage.SERVER_SCENE_TRANSITIONS, operations.scenes());
        subsystem(PerformanceStage.SERVER_MAP_SERVICES, () -> operations.maps().accept(tick));
        subsystem(PerformanceStage.SERVER_MATCH_STARTUP, () -> operations.startup().accept(tick));
        subsystem(PerformanceStage.SERVER_PREVIEWS, operations.previews());
        subsystem(PerformanceStage.SERVER_CONNECTIONS, () -> operations.connections().accept(tick));
        subsystem(PerformanceStage.SERVER_OBSERVER_COORDINATION, operations.observers());
        subsystem(PerformanceStage.SERVER_LOBBY_ACCESS_PUBLICATION, operations.setupAccess());
        subsystem(PerformanceStage.SERVER_PUBLISHED_CARTOGRAPHY, operations.cartography());
        if (tick % 20 == 0) subsystem(PerformanceStage.SERVER_INVENTORY_ENFORCEMENT, operations.inventories());
        var active = operations.session().get();
        if (active == null) {
            operations.clearPause().run();
            subsystem(PerformanceStage.SERVER_WAITING_CONFIGURATION, () -> operations.waiting().accept(tick));
            return;
        }
        operations.activeTick().accept(active, tick);
        if (operations.hasPauseGuard().getAsBoolean()) {
            if (active.paused()) subsystem(PerformanceStage.SERVER_PAUSE_MOVEMENT, () -> operations.enforcePause().accept(active));
            else operations.clearPause().run();
        }
        if (tick % 20 == 0) subsystem(PerformanceStage.SERVER_MATCH_PUBLICATION_RETRY, () -> active.views().retryPendingPublications());
        if (active.finished() || operations.terminating().test(active) || operations.session().get() != active) return;
        subsystem(PerformanceStage.SERVER_PORTALS, () -> operations.portals().accept(active));
        if (!active.paused()) subsystem(PerformanceStage.SERVER_MAP_BOUNDARY, () -> operations.boundary().accept(active));
        subsystem(PerformanceStage.SERVER_ACOUSTICS, () -> operations.acoustics().accept(active));
        subsystem(PerformanceStage.SERVER_COMMAND_VISIBILITY, operations.commands());
    }
    public boolean subsystem(PerformanceStage stage, Runnable operation) {
        String name = stage.name();
        try (var scope = diagnostics == null ? null : diagnostics.enter(stage)) {
            operation.run(); return true;
        } catch (RuntimeException failure) {
            if (diagnostics != null) diagnostics.failure(stage, failure);
            int count = failures.merge(name, 1, Integer::sum);
            lastFailure = summarize(failure);
            if (count == 1 || count % 100 == 0)
                net.methanium.veiled.Veiled.LOGGER.error("Veiled subsystem '{}' failed at tick {} (failure {})", name, server.getTickCount(), count, failure);
            return false;
        }
    }
    private static String summarize(Throwable failure) {
        return net.methanium.veiled.server.MatchShutdownCoordinator.summarizeFailure(failure);
    }
    public static void recover(ServerDiagnostics diagnostics, String operation, Runnable action) {
        var stage = ServerDiagnostics.stage(operation);
        try (var scope = diagnostics == null ? null : diagnostics.enter(stage)) { action.run(); }
        catch (RuntimeException failure) {
            if (diagnostics != null) diagnostics.failure(stage, failure);
            net.methanium.veiled.Veiled.LOGGER.error("Veiled recovery step '{}' failed", operation, failure);
        }
    }
}
