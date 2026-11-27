package net.methanium.veiled.server.assembly;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;

/** Retains failed construction resources until their dependent work has stopped. */
public final class FailedConstructionCleanup {
    private static final Map<MinecraftServer, Deque<Chain>> PENDING = java.util.Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<MinecraftServer, CompletableFuture<Void>> STORAGE = new IdentityHashMap<>();

    static synchronized void retainStorage(MinecraftServer server, CompletableFuture<Void> settled) {
        STORAGE.merge(server, settled, CompletableFuture::allOf);
    }

    public static synchronized CompletableFuture<Void> detachStorage(MinecraftServer server) {
        var storage = STORAGE.remove(server);
        return storage == null ? CompletableFuture.completedFuture(null) : storage;
    }

    static synchronized void adopt(MinecraftServer server, Deque<BooleanSupplier> owners, Throwable failure) {
        if (!owners.isEmpty()) PENDING.computeIfAbsent(server, ignored -> new ArrayDeque<>())
            .addLast(new Chain(new ArrayDeque<>(owners), failure));
    }

    public static void drain(MinecraftServer server) {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        server.managedBlock(() -> {
            advance(server);
            return !PENDING.containsKey(server) || System.nanoTime() >= deadline;
        });
        if (PENDING.containsKey(server)) net.methanium.veiled.Veiled.LOGGER.error(
            "Failed construction cleanup remains owned after the server shutdown drain");
    }

    public static boolean settled(MinecraftServer server) {
        return !PENDING.containsKey(server);
    }

    public static synchronized void advance(MinecraftServer server) {
        var chains = PENDING.get(server);
        if (chains == null) return;
        var iterator = chains.iterator();
        while (iterator.hasNext()) {
            var chain = iterator.next();
            while (!chain.owners.isEmpty()) {
                try {
                    if (!chain.owners.peek().getAsBoolean()) break;
                    chain.owners.pop();
                } catch (RuntimeException | Error failure) {
                    if (failure != chain.failure && java.util.Arrays.stream(chain.failure.getSuppressed()).noneMatch(previous ->
                            previous.getClass() == failure.getClass() && java.util.Objects.equals(previous.getMessage(), failure.getMessage())))
                        chain.failure.addSuppressed(failure);
                    break;
                }
            }
            if (chain.owners.isEmpty()) iterator.remove();
        }
        if (chains.isEmpty()) PENDING.remove(server);
    }

    private record Chain(Deque<BooleanSupplier> owners, Throwable failure) {}
}
