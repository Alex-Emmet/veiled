package net.methanium.veiled.server.assembly;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;

/** Owns construction resources until a completed runtime takes them over. */
public final class AssemblyRollback {
    sealed interface Cleanup permits Registration, StorageCleanup {
        String resource();
        boolean advance(MinecraftServer server);
    }

    private record StorageCleanup(String resource,
            Supplier<CompletableFuture<Void>> release) implements Cleanup {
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

    public void ownStorage(String resource, Supplier<CompletableFuture<Void>> release) {
        add(new StorageCleanup(resource, release));
    }

    public <T> T acquireStorage(String resource, Supplier<T> acquire, Function<T, CompletableFuture<Void>> release) {
        if (transferred) throw new IllegalStateException("Construction ownership already transferred");
        var value = Objects.requireNonNull(acquire.get());
        ownStorage(resource, () -> release.apply(value));
        return value;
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
