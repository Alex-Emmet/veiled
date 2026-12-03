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
import net.methanium.veiled.server.match.MinecraftPresentation;
import net.minecraft.server.MinecraftServer;

/** Runs the ordered operational and independent recovery steps for one server. */
public final class ServerOperationalSupervisor {
    public record RoomOperations(Runnable waitingConfinement, Runnable waitingVoice, LongConsumer itemThrows,
            Runnable lobbyCartography, Runnable worldHost, Runnable publicLobby, Runnable scenes, LongConsumer maps,
            Runnable previews, LongConsumer connections, Runnable observers, Runnable setupAccess,
            Runnable cartography, Runnable inventories, LongConsumer waiting, Runnable waitingCommands) {}
    public record MatchOperations(LongConsumer startup, Supplier<GameSession> session, ObjLongConsumer<GameSession> activeTick,
            BooleanSupplier hasPauseGuard, Consumer<GameSession> enforcePause, Runnable clearPause,
            Predicate<GameSession> terminating, Consumer<GameSession> portals, Consumer<GameSession> boundary,
            Consumer<GameSession> acoustics, Runnable commands) {}
    public record Operations(RoomOperations room, MatchOperations match) {}
    public record PersistenceRecovery(Runnable waitingPersistence, Runnable hostedPersistence, Runnable photographs,
            Runnable recap, LongConsumer clientState, Runnable participantNetwork, Runnable panorama, Runnable assets, Runnable mapProgress) {}
    public record MatchRecovery(LongConsumer terminalClock, LongConsumer termination, LongConsumer failedStart,
            LongConsumer detached) {}
    public record Recovery(PersistenceRecovery persistence, MatchRecovery match) {}

    private final MinecraftServer server;
    private final ServerDiagnostics diagnostics;
    private final Operations operations;
    private final Recovery recovery;
    public static final class Status {
        private final Map<String, Integer> failures = new LinkedHashMap<>();
        private record Incident(Class<?> type, String summary, int count) {}
        private final Map<String, Incident> recoveryIncidents = new LinkedHashMap<>();
        private String lastFailure;
        public Map<String, Integer> failures() { return new LinkedHashMap<>(failures); }
        public String lastFailure() { return lastFailure; }
        private int record(String name, RuntimeException failure) {
            lastFailure = summarize(failure);
            return failures.merge(name, 1, Integer::sum);
        }

        void recover(ServerDiagnostics diagnostics, String operation, Runnable action) {
            recover(diagnostics, operation, operation, action);
        }

        private void recover(ServerDiagnostics diagnostics, String operation, String metric, Runnable action) {
            var stage = ServerDiagnostics.stage(metric);
            try (var scope = diagnostics == null ? null : diagnostics.enter(stage)) {
                action.run();
            } catch (RuntimeException failure) {
                if (diagnostics != null) diagnostics.failure(stage, failure);
                record(operation, failure);
                var previous = recoveryIncidents.get(operation);
                var summary = lastFailure;
                int count = previous != null && previous.type() == failure.getClass() && previous.summary().equals(summary)
                    ? previous.count() + 1 : 1;
                recoveryIncidents.put(operation, new Incident(failure.getClass(), summary, count));
                if (count == 1 || count % 100 == 0)
                    net.methanium.veiled.Veiled.LOGGER.error("Veiled recovery step '{}' failed (occurrence {})", operation, count, failure);
                return;
            }
            var previous = recoveryIncidents.remove(operation);
            if (previous != null)
                net.methanium.veiled.Veiled.LOGGER.info("Veiled recovery step '{}' recovered after {} failures", operation, previous.count());
        }
    }
    private final Status status;
    private String subsystem = "idle";

    public ServerOperationalSupervisor(MinecraftServer server, ServerDiagnostics diagnostics, Status status,
            Operations operations, Recovery recovery) {
        this.server = server; this.diagnostics = diagnostics; this.status = status;
        this.operations = operations; this.recovery = recovery;
    }
    public Map<String, Integer> failures() { return status.failures(); }
    public String lastFailure() { return status.lastFailure(); }

    public void tick() {
        long tick = server.getTickCount();
        try { tickOperational(tick); }
        catch (RuntimeException failure) {
            status.record(subsystem, failure);
            net.methanium.veiled.Veiled.LOGGER.error("Veiled operational tick failed in {} at tick {}", subsystem, tick, failure);
        } finally {
            status.recover(diagnostics, "waiting-persistence", recovery.persistence().waitingPersistence());
            if (recovery.persistence().hostedPersistence() != null) status.recover(diagnostics, "hosted-persistence", recovery.persistence().hostedPersistence());
            status.recover(diagnostics, "photograph-completions", recovery.persistence().photographs());
            status.recover(diagnostics, "match-recap", recovery.persistence().recap());
            status.recover(diagnostics, "terminal-clock", "match-termination", () -> recovery.match().terminalClock().accept(tick));
            status.recover(diagnostics, "match-termination", () -> recovery.match().termination().accept(tick));
            status.recover(diagnostics, "failed-start-cleanup", () -> recovery.match().failedStart().accept(tick));
            status.recover(diagnostics, "detached-cleanup", () -> recovery.match().detached().accept(tick));
            status.recover(diagnostics, "client-state-reconciliation", () -> recovery.persistence().clientState().accept(tick));
            status.recover(diagnostics, "participant-network", recovery.persistence().participantNetwork());
            status.recover(diagnostics, "optional-panorama", recovery.persistence().panorama());
            status.recover(diagnostics, "optional-asset-delivery", recovery.persistence().assets());
            if (recovery.persistence().mapProgress() != null) status.recover(diagnostics, "map-selection-progress", recovery.persistence().mapProgress());
        }
    }
    private void tickOperational(long tick) {
        subsystem(PerformanceStage.SERVER_WAITING_CONFINEMENT, operations.room().waitingConfinement());
        subsystem(PerformanceStage.SERVER_WAITING_VOICE, operations.room().waitingVoice());
        subsystem(PerformanceStage.SERVER_ITEM_THROWS, () -> operations.room().itemThrows().accept(tick));
        subsystem(PerformanceStage.SERVER_LOBBY_CARTOGRAPHY, operations.room().lobbyCartography());
        subsystem(PerformanceStage.SERVER_WORLD_HOST, operations.room().worldHost());
        subsystem(PerformanceStage.SERVER_PUBLIC_LOBBY, operations.room().publicLobby());
        subsystem(PerformanceStage.SERVER_SCENE_TRANSITIONS, operations.room().scenes());
        subsystem(PerformanceStage.SERVER_MAP_SERVICES, () -> operations.room().maps().accept(tick));
        subsystem(PerformanceStage.SERVER_MATCH_STARTUP, () -> operations.match().startup().accept(tick));
        subsystem(PerformanceStage.SERVER_PREVIEWS, operations.room().previews());
        subsystem(PerformanceStage.SERVER_CONNECTIONS, () -> operations.room().connections().accept(tick));
        subsystem(PerformanceStage.SERVER_OBSERVER_COORDINATION, operations.room().observers());
        subsystem(PerformanceStage.SERVER_LOBBY_ACCESS_PUBLICATION, operations.room().setupAccess());
        subsystem(PerformanceStage.SERVER_PUBLISHED_CARTOGRAPHY, operations.room().cartography());
        if (tick % 20 == 0) subsystem(PerformanceStage.SERVER_INVENTORY_ENFORCEMENT, operations.room().inventories());
        var active = operations.match().session().get();
        if (active == null) {
            operations.match().clearPause().run();
            if (subsystem(PerformanceStage.SERVER_WAITING_CONFIGURATION, () -> operations.room().waiting().accept(tick)))
                subsystem(PerformanceStage.SERVER_WAITING_COMMAND_VISIBILITY, operations.room().waitingCommands());
            return;
        }
        operations.match().activeTick().accept(active, tick);
        if (operations.match().hasPauseGuard().getAsBoolean()) {
            if (active.paused()) subsystem(PerformanceStage.SERVER_PAUSE_MOVEMENT, () -> operations.match().enforcePause().accept(active));
            else operations.match().clearPause().run();
        }
        subsystem(PerformanceStage.SERVER_MATCH_PUBLICATION_RETRY, () -> {
            if (active.presentation() instanceof MinecraftPresentation presentation) presentation.publishNotices(tick);
            if (tick % 20 == 0) active.views().retryPendingPublications();
        });
        if (active.finished() || operations.match().terminating().test(active) || operations.match().session().get() != active) return;
        subsystem(PerformanceStage.SERVER_PORTALS, () -> operations.match().portals().accept(active));
        if (!active.paused()) subsystem(PerformanceStage.SERVER_MAP_BOUNDARY, () -> operations.match().boundary().accept(active));
        subsystem(PerformanceStage.SERVER_ACOUSTICS, () -> operations.match().acoustics().accept(active));
        subsystem(PerformanceStage.SERVER_COMMAND_VISIBILITY, operations.match().commands());
    }
    public boolean subsystem(PerformanceStage stage, Runnable operation) {
        String name = stage.name();
        try (var scope = diagnostics == null ? null : diagnostics.enter(stage)) {
            operation.run(); return true;
        } catch (RuntimeException failure) {
            if (diagnostics != null) diagnostics.failure(stage, failure);
            int count = status.record(name, failure);
            if (count == 1 || count % 100 == 0)
                net.methanium.veiled.Veiled.LOGGER.error("Veiled subsystem '{}' failed at tick {} (failure {})", name, server.getTickCount(), count, failure);
            return false;
        }
    }
    private static String summarize(Throwable failure) {
        return net.methanium.veiled.server.MatchShutdownCoordinator.summarizeFailure(failure);
    }
}
