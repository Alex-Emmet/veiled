package net.methanium.veiled.server.assembly;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.MinecraftServer;

/** Retains failed construction resources until their dependent work has stopped. */
public final class FailedConstructionCleanup {
    private static final Map<MinecraftServer, Deque<Chain>> PENDING = java.util.Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<MinecraftServer, CompletableFuture<Void>> STORAGE = new IdentityHashMap<>();

    public static synchronized void retainStorage(MinecraftServer server, CompletableFuture<Void> settled) {
        STORAGE.merge(server, settled, CompletableFuture::allOf);
    }

    public static synchronized CompletableFuture<Void> detachStorage(MinecraftServer server) {
        var storage = STORAGE.remove(server);
        return storage == null ? CompletableFuture.completedFuture(null) : storage;
    }

    static synchronized void adopt(MinecraftServer server, Deque<AssemblyRollback.Cleanup> owners, Throwable failure) {
        if (!owners.isEmpty()) PENDING.computeIfAbsent(server, ignored -> new ArrayDeque<>())
            .addLast(new Chain(new ArrayDeque<>(owners), failure));
    }

    public static void drain(MinecraftServer server, net.methanium.veiled.server.lifecycle.ShutdownDeadline deadline) {
        if (!deadline.await(server, () -> {
            advance(server);
            return settled(server);
        })) net.methanium.veiled.Veiled.LOGGER.error(
            "Failed construction cleanup remains owned after the server shutdown deadline: {}", blockers(server));
    }

    private static synchronized java.util.List<String> blockers(MinecraftServer server) {
        var chains = PENDING.get(server);
        return chains == null ? java.util.List.of() : chains.stream().map(chain -> chain.owners.peek().resource()).toList();
    }

    public static synchronized boolean settled(MinecraftServer server) {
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
                    if (!chain.owners.peek().advance(server)) break;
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

    private record Chain(Deque<AssemblyRollback.Cleanup> owners, Throwable failure) {}
}
