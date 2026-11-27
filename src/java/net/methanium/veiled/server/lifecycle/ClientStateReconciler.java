package net.methanium.veiled.server.lifecycle;

import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.payload.match.MatchClientLifecycle;
import net.methanium.veiled.server.diagnostic.ServerDiagnostics;
import net.methanium.veiled.server.presentation.MatchClientLifecyclePublisher;

public final class ClientStateReconciler {
    private final MatchRuntimeOwner.Access match;
    private final Predicate<GameSession> terminating;
    private final BooleanSupplier failedStartCleanup;
    private final MatchClientLifecyclePublisher lifecycle;
    private final ServerDiagnostics diagnostics;
    private final ServerOperationalSupervisor.Status recovery;
    private final LongPredicate referenceDue;
    private final Runnable publishReference;
    private final LongConsumer publishWaiting;

    public ClientStateReconciler(MatchRuntimeOwner.Access match, Predicate<GameSession> terminating,
            BooleanSupplier failedStartCleanup, MatchClientLifecyclePublisher lifecycle, ServerDiagnostics diagnostics,
            ServerOperationalSupervisor.Status recovery,
            LongPredicate referenceDue, Runnable publishReference, LongConsumer publishWaiting) {
        this.match = match; this.terminating = terminating; this.failedStartCleanup = failedStartCleanup;
        this.lifecycle = lifecycle; this.diagnostics = diagnostics; this.referenceDue = referenceDue;
        this.recovery = recovery;
        this.publishReference = publishReference; this.publishWaiting = publishWaiting;
    }
    public void tick(long tick) {
        var active = match.session();
        var state = active == null
            ? failedStartCleanup.getAsBoolean() ? MatchClientLifecycle.RETURNING_TO_LOBBY : MatchClientLifecycle.WAITING
            : active.finished() || terminating.test(active) ? MatchClientLifecycle.RETURNING_TO_LOBBY
            : active.phase() == MatchPhase.GAME_END ? MatchClientLifecycle.GAME_END : MatchClientLifecycle.ACTIVE;
        lifecycle.publish(state, active == null ? lifecycle.matchId() : active.matchId().value());
        if (active != null) {
            if (referenceDue.test(tick)) recovery.recover(diagnostics, "active-book-reference", publishReference);
        } else publishWaiting.accept(tick);
    }
}
