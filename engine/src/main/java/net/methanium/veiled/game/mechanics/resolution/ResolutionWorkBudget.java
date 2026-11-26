package net.methanium.veiled.game.mechanics.resolution;

import java.util.function.BooleanSupplier;

public final class ResolutionWorkBudget {
    private final BooleanSupplier charge;
    private final boolean synchronous;
    private long remaining;

    public ResolutionWorkBudget(long operations) {
        this(operations, () -> true);
    }

    public ResolutionWorkBudget(long operations, BooleanSupplier charge) {
        this(operations, charge, false);
    }

    private ResolutionWorkBudget(long operations, BooleanSupplier charge, boolean synchronous) {
        if (operations < 0) throw new IllegalArgumentException("Negative operation budget");
        this.remaining = operations;
        this.charge = charge;
        this.synchronous = synchronous;
    }

    static ResolutionWorkBudget synchronous() {
        return new ResolutionWorkBudget(Long.MAX_VALUE, () -> true, true);
    }

    public boolean allowsBlocking() {
        return synchronous;
    }

    public boolean trySpend() {
        if (remaining == 0 || !charge.getAsBoolean()) return false;
        remaining--;
        return true;
    }
}
