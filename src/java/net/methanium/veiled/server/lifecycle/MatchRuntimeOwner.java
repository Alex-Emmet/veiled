package net.methanium.veiled.server.lifecycle;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.minecraft.server.MinecraftServer;
import net.methanium.veiled.server.MatchStartupCoordinator;

/** Owns an activating or active match until its runtime has been retired. */
public final class MatchRuntimeOwner {
    private final MinecraftServer server;
    public MatchRuntimeOwner(MinecraftServer server) { this.server = Objects.requireNonNull(server); }

    private MatchStartupCoordinator.PendingMatchStart attempt;
    private ActiveMatch active;
    private boolean cancellationRequested;
    private UUID faultedMatchId;
    private String faultedReason;

    public ActiveMatch active() { return active; }
    public MatchStartupCoordinator.PendingMatchStart pending() { return attempt; }
    public boolean cancellationRequested() { return cancellationRequested; }
    public UUID faultedMatchId() { return faultedMatchId; }
    public String faultedReason() { return faultedReason; }
    public void markFaulted(UUID matchId, String reason) {
        requireServerThread();
        if (active == null || !active.session().matchId().value().equals(matchId)) throw new IllegalStateException("Stale match fault");
        faultedMatchId = matchId;
        faultedReason = reason;
    }
    public void requestCancellation() {
        requireServerThread();
        if (attempt != null) cancellationRequested = true;
    }

    public void beginStart(MatchStartupCoordinator.PendingMatchStart next) {
        requireServerThread();
        if (attempt != null || active != null) throw new IllegalStateException("A match is already owned");
        attempt = Objects.requireNonNull(next);
        cancellationRequested = false;
    }

    public void beginActivation(MatchStartupCoordinator.PendingMatchStart token, ActiveMatch prepared) {
        requireServerThread();
        requireAttempt(token);
        if (active != null) throw new IllegalStateException("A match is already active");
        active = Objects.requireNonNull(prepared);
    }

    public void requireCurrentActivation(MatchStartupCoordinator.PendingMatchStart token) {
        requireServerThread();
        requireAttempt(token);
        if (active == null || active.session() != token.session() || active.runtimeMap() != token.runtime())
            throw new IllegalStateException("Match activation ownership changed");
    }

    public void activationSucceeded(MatchStartupCoordinator.PendingMatchStart token) {
        requireCurrentActivation(token);
        attempt = null;
        cancellationRequested = false;
    }

    public ActiveMatch abortStart(MatchStartupCoordinator.PendingMatchStart token) {
        requireServerThread();
        requireAttempt(token);
        var owned = active;
        active = null;
        attempt = null;
        cancellationRequested = false;
        return owned;
    }

    public static final class RetirementReceipt {
        private final ActiveMatch bundle;
        private RetirementReceipt(ActiveMatch bundle) { this.bundle = bundle; }
    }

    public RetirementReceipt retirementReceipt(ActiveMatch released) {
        requireServerThread();
        if (attempt != null || active != released || released == null) throw new IllegalStateException("Stale match retirement");
        return new RetirementReceipt(released);
    }

    public void retire(RetirementReceipt receipt) {
        requireServerThread();
        if (receipt == null || active != receipt.bundle || attempt != null)
            throw new IllegalStateException("Stale match retirement");
        active = null;
        faultedMatchId = null;
        faultedReason = null;
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Match transition outside server thread");
    }

    private void requireAttempt(MatchStartupCoordinator.PendingMatchStart token) {
        if (attempt != token || token == null) throw new IllegalStateException("Stale match start");
    }

    public void replacePendingForFixture(MatchStartupCoordinator.PendingMatchStart replacement) {
        requireServerThread();
        attempt = replacement;
        cancellationRequested = false;
    }

    public void replaceForFixture(ActiveMatch replacement) {
        requireServerThread();
        if (attempt != null) throw new IllegalStateException("Match start is in progress");
        active = replacement;
    }
    public static final class Access {
        public record Lifecycle(UUID matchId, MatchPhase phase, boolean acceptsGameplay, boolean ownsRuntime,
                boolean preparingPhase, boolean terminationAdmitted, boolean retainsTerminalOutput,
                boolean finished, boolean failedStartCleanup) {}

        private final MatchRuntimeOwner runtime;
        private final java.util.function.Predicate<net.methanium.veiled.game.session.state.GameSession> terminating;
        private final java.util.function.BooleanSupplier failedStartCleanup;
        public Access(MatchRuntimeOwner runtime,
                java.util.function.Predicate<net.methanium.veiled.game.session.state.GameSession> terminating,
                java.util.function.BooleanSupplier failedStartCleanup) {
            this.runtime = Objects.requireNonNull(runtime);
            this.terminating = Objects.requireNonNull(terminating);
            this.failedStartCleanup = Objects.requireNonNull(failedStartCleanup);
        }
        public net.methanium.veiled.game.session.state.GameSession session() {
            return runtime.active() == null ? null : runtime.active().session();
        }
        public boolean healthy(net.methanium.veiled.game.session.state.GameSession active) {
            return active != null && active == session() && !active.finished() && !terminating.test(active)
                && !active.matchId().value().equals(runtime.faultedMatchId())
                && active.resolution().status() != net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED;
        }
        public boolean inputsAllowed(net.methanium.veiled.game.session.state.GameSession active) {
            return runtime.pending() == null && healthy(active) && active.participantInputsCommitted() && !active.paused()
                && !active.phasePreparationPending() && active.phase() != MatchPhase.GAME_END;
        }
        public Lifecycle lifecycle() {
            var active = session();
            if (active == null) {
                return new Lifecycle(null, null, false, false, false, false, false, false,
                    failedStartCleanup.getAsBoolean());
            }
            return new Lifecycle(active.matchId().value(), active.phase(), inputsAllowed(active), true,
                active.phasePreparationPending(), terminating.test(active), active.historySealed(), active.finished(), false);
        }
        public boolean terminating() { var active = session(); return active != null && terminating.test(active); }
        public boolean activeLevel(net.minecraft.world.level.Level level) {
            return runtime.active() != null && runtime.active().runtimeMap().level() == level;
        }
        public boolean waiting() { return session() == null && runtime.pending() == null && !failedStartCleanup.getAsBoolean(); }
        public net.methanium.veiled.game.session.state.GameSession requireSession() {
            var active = session();
            if (active == null) throw new net.methanium.veiled.game.session.error.GameRuleException("NO_ACTIVE_GAME");
            if (active.finished() || terminating.test(active))
                throw new net.methanium.veiled.game.session.error.GameRuleException("MATCH_TERMINATING");
            return active;
        }
    }

}
