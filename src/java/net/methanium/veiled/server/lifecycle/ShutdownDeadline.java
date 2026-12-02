package net.methanium.veiled.server.lifecycle;

import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import net.minecraft.server.MinecraftServer;

public record ShutdownDeadline(long expiresAtNanos, LongSupplier clock) {
    public static final Duration MAX_BUDGET = Duration.ofMinutes(5);

    public static ShutdownDeadline after(Duration budget, LongSupplier clock) {
        if (budget.isZero() || budget.isNegative() || budget.compareTo(MAX_BUDGET) > 0) {
            throw new IllegalArgumentException("Shutdown budget must be positive and at most " + MAX_BUDGET);
        }
        return new ShutdownDeadline(clock.getAsLong() + budget.toNanos(), clock);
    }

    public boolean expired() {
        return clock.getAsLong() - expiresAtNanos >= 0;
    }

    public boolean await(MinecraftServer server, BooleanSupplier settled) {
        if (!settled.getAsBoolean() && !expired()) {
            server.managedBlock(() -> settled.getAsBoolean() || expired());
        }
        return settled.getAsBoolean();
    }
}
