package net.methanium.veiled.server.lifecycle;

import java.util.Objects;
import java.util.UUID;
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

    public void activationSucceeded(MatchStartupCoordinator.PendingMatchStart token) {
        requireServerThread();
        requireAttempt(token);
        if (active == null) throw new IllegalStateException("No match is activating");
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
}
