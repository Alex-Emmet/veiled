package net.methanium.veiled.server.match;

import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.server.diagnostic.ServerDiagnostics;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.lifecycle.MatchRuntimeOwner;
import net.methanium.veiled.server.observer.ObserverCoordinator;
import net.methanium.veiled.server.spatial.PlayerSpatialContexts;
import net.minecraft.server.MinecraftServer;

public final class MatchTickCoordinator {
    private final MinecraftServer server;
    private final MatchRuntimeOwner runtime;
    private final Predicate<GameSession> terminating;
    private final Function<Throwable, String> summarize;
    private final ServerDiagnostics diagnostics;
    private final Supplier<UUID> room;
    private final PlayerSpatialContexts spatial;
    private final ObserverCoordinator observers;

    public MatchTickCoordinator(MinecraftServer server, MatchRuntimeOwner runtime, Predicate<GameSession> terminating,
            Function<Throwable, String> summarize, ServerDiagnostics diagnostics, Supplier<UUID> room,
            PlayerSpatialContexts spatial, ObserverCoordinator observers) {
        this.server = server; this.runtime = runtime; this.terminating = terminating; this.summarize = summarize;
        this.diagnostics = diagnostics; this.room = room; this.spatial = spatial; this.observers = observers;
    }
    public void advanceTerminal(long tick) {
        if (runtime.pending() != null) return;
        var owned = runtime.active();
        var active = owned == null ? null : owned.session();
        if (active != null) active.advanceTerminalPreparation(tick);
        if (active != null && active.phase() == MatchPhase.GAME_END && !active.finished() && !terminating.test(active))
            active.advanceGameEndClock(tick);
    }
    public void tick(GameSession active, long tick) {
        if (runtime.pending() != null) return;
        var owned = runtime.active();
        if (owned == null || owned.session() != active) {
            net.methanium.veiled.Veiled.LOGGER.error("Refusing to tick match without its runtime: {}", active.matchId());
            return;
        }
        try (var scope = diagnostics == null ? null : diagnostics.enter(PerformanceStage.SERVER_ACTIVE_MATCH)) {
            active.advanceTerminalPreparation(tick);
            if (active.finished() || terminating.test(active) || active.matchId().value().equals(runtime.faultedMatchId())) return;
            active.tick(tick);
        } catch (ItemCommitFailureException failure) {
            ServerRuntime.get(server).recordItemCommitFault(active, failure);
            if (diagnostics != null) diagnostics.matchTickFailure(owned, tick, failure);
        } catch (RuntimeException failure) {
            if (diagnostics != null) diagnostics.matchTickFailure(owned, tick, failure);
            if (runtime.active() == owned) runtime.markFaulted(active.matchId().value(), summarize.apply(failure));
            net.methanium.veiled.Veiled.LOGGER.error("Match {} entered a faulted state during authoritative rule progression",
                active.matchId(), failure);
        }
    }
    public void portals(GameSession active) {
        if (runtime.pending() != null) return;
        var target = active.portalPhase();
        try {
            if (runtime.active().portalStates() != null) {
                runtime.active().portalStates().synchronize(target);
                runtime.active().portalStates().reconcilePhysicalStates();
            }
            if (runtime.active().portalAccess() != null)
                runtime.active().portalAccess().synchronize(runtime.active().portalStates(), target);
            if (active.host() instanceof MinecraftMatchHost host) host.tickPortalReadiness();
        } catch (RuntimeException failure) {
            if (active.phasePreparationPending() && active.host() instanceof MinecraftMatchHost host)
                host.failPortalPreparation(failure);
            throw failure;
        }
    }
    public void acoustics(GameSession active) {
        if (runtime.pending() != null) return;
        if (active.phase() == MatchPhase.GAME_END) {
            var schedule = active.matchEnd().schedule();
            double progress = schedule == null ? 0 : schedule.lastRevealOffset() == 0 ? 1
                : Math.clamp((double) (active.currentTick() - active.matchEnd().startedTick()) / schedule.lastRevealOffset(), 0, 1);
            runtime.active().runtime().acoustics().terminal(progress, active.config().matchEndAudio());
        }
        AcousticMode mode = switch (active.phase()) {
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> AcousticMode.NIGHT;
            default -> AcousticMode.DAY;
        };
        runtime.active().runtime().acoustics().tick(active.players().stream()
            .map(player -> server.getPlayerList().getPlayer(player.id())).filter(java.util.Objects::nonNull).toList(),
            observers.players(net.methanium.veiled.audience.ObserverMode.NORMAL),
            observers.players(net.methanium.veiled.audience.ObserverMode.ADMIN), mode);
        runtime.active().audioDevices().tick();
        MatchAcousticCoordinator.publish(room.get(), active.matchId().value(), runtime.active().runtime().acoustics().contextId(),
            spatial, net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).snapshot(), active.currentTick());
    }
}
