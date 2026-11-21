package net.methanium.veiled.game.mechanics.resolution;

import java.util.function.BooleanSupplier;

public final class ResolutionWorkBudget {
    private final BooleanSupplier charge;
    private long remaining;

    public ResolutionWorkBudget(long operations) {
        this(operations, () -> true);
    }

    ResolutionWorkBudget(long operations, BooleanSupplier charge) {
        if (operations < 0) throw new IllegalArgumentException("Negative operation budget");
        this.remaining = operations;
        this.charge = charge;
    }

    public boolean trySpend() {
        if (remaining == 0 || !charge.getAsBoolean()) return false;
        remaining--;
        return true;
    }
}
