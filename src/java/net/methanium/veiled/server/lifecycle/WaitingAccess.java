package net.methanium.veiled.server.lifecycle;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.server.runtime.VeiledOperationException;

public final class WaitingAccess {
    private final MatchRuntimeOwner runtime;
    private final MatchRuntimeOwner.Access match;
    private final BooleanSupplier stopping;
    private BooleanSupplier blocked;
    private BooleanSupplier storageUncertain;
    private final Supplier<String> failedRuntime;

    public WaitingAccess(MatchRuntimeOwner runtime, MatchRuntimeOwner.Access match, BooleanSupplier stopping,
            Supplier<String> failedRuntime) {
        this.runtime = Objects.requireNonNull(runtime); this.match = Objects.requireNonNull(match);
        this.stopping = Objects.requireNonNull(stopping);
        this.failedRuntime = Objects.requireNonNull(failedRuntime);
    }
    public void bindSaving(BooleanSupplier blocked, BooleanSupplier storageUncertain) {
        if (this.blocked != null) throw new IllegalStateException("Waiting access already bound");
        this.blocked = Objects.requireNonNull(blocked);
        this.storageUncertain = Objects.requireNonNull(storageUncertain);
    }
    public boolean waiting() { return !stopping.getAsBoolean() && match.waiting(); }
    public void require() {
        if (storageUncertain.getAsBoolean()) throw VeiledOperationException.translated("error.veiled.config.storage_uncertain");
        if (blocked.getAsBoolean()) throw VeiledOperationException.translated("error.veiled.setup.saving");
        requireState();
    }
    public void requireState() {
        if (waiting()) return;
        if (stopping.getAsBoolean()) throw VeiledOperationException.translated("error.veiled.server.stopping");
        if (match.session() != null) throw new GameRuleException("WAITING_STATE_REQUIRED");
        if (runtime.pending() != null) throw VeiledOperationException.translated("error.veiled.map.match_map_still_loading");
        throw VeiledOperationException.translated("error.veiled.match.cleanup_pending", failedRuntime.get());
    }
}
