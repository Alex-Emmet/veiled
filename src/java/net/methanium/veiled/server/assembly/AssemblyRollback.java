package net.methanium.veiled.server.assembly;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;

/** Owns construction resources until a completed runtime takes them over. */
public final class AssemblyRollback {
    sealed interface Cleanup permits Registration, StorageCleanup {
        String resource();
        boolean advance(MinecraftServer server);
    }

    private record StorageCleanup(String resource,
            java.util.function.Supplier<java.util.concurrent.CompletableFuture<Void>> release) implements Cleanup {
        @Override public boolean advance(MinecraftServer server) {
            FailedConstructionCleanup.retainStorage(server, release.get());
            return true;
        }
    }

    public record Registration(String resource, BooleanSupplier release) implements Cleanup {
        @Override public boolean advance(MinecraftServer server) { return release.getAsBoolean(); }
    }

    private final Deque<Cleanup> owners = new ArrayDeque<>();
    private boolean transferred;

    public Registration own(String resource, BooleanSupplier release) {
        var registration = new Registration(resource, release);
        add(registration);
        return registration;
    }

    public void ownStorage(String resource, java.util.function.Supplier<java.util.concurrent.CompletableFuture<Void>> release) {
        add(new StorageCleanup(resource, release));
    }

    private void add(Cleanup cleanup) {
        if (transferred) throw new IllegalStateException("Construction ownership already transferred");
        owners.push(cleanup);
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
