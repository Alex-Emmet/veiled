package net.methanium.veiled.server.assembly;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;

/** Owns construction resources until a completed runtime takes them over. */
public final class AssemblyRollback {
    private final Deque<BooleanSupplier> owners = new ArrayDeque<>();
    public static final class Registration implements BooleanSupplier {
        private final BooleanSupplier release;
        private Registration(BooleanSupplier release) { this.release = release; }
        @Override public boolean getAsBoolean() { return release.getAsBoolean(); }
    }
    private boolean transferred;

    public Registration own(BooleanSupplier release) {
        if (transferred) throw new IllegalStateException("Construction ownership already transferred");
        var registration = new Registration(java.util.Objects.requireNonNull(release));
        owners.push(registration);
        return registration;
    }
    public void prioritize(Registration registration) {
        if (transferred || !owners.remove(registration)) throw new IllegalStateException("Unknown construction owner");
        owners.push(registration);
    }
    void transfer() { transferred = true; owners.clear(); }
    void unwind(MinecraftServer server, Throwable failure) {
        if (transferred) return;
        FailedConstructionCleanup.adopt(server, owners, failure);
        owners.clear(); transferred = true;
        FailedConstructionCleanup.advance(server);
    }
}
