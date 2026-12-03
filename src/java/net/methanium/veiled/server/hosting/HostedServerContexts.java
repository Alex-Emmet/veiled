package net.methanium.veiled.server.hosting;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.MinecraftServer;

/** Association is by actual server instance, never a process-wide pending context. */
public final class HostedServerContexts {
    private static final Map<MinecraftServer, HostedServerContext> CONTEXTS = new IdentityHashMap<>();
    private static final Map<MinecraftServer,RuntimeException> FAILURES=new IdentityHashMap<>();
    private static final Map<MinecraftServer, Release> RELEASES = new IdentityHashMap<>();

    private static final class Release {
        final HostedServerContext context;
        final CompletableFuture<Void> storage;
        final CompletableFuture<Void> resources = new CompletableFuture<>();
        CompletableFuture<Void> source;
        CompletableFuture<Void> profile;

        private Release(HostedServerContext context, CompletableFuture<Void> storage) {
            this.context = context;
            this.storage = storage;
        }

        void advance() {
            storage.thenCompose(ignored -> {
                if (context == null) return CompletableFuture.completedFuture(null);
                source = context.source().requestRelease();
                profile = context.profileLease().requestRelease();
                return CompletableFuture.allOf(source, profile);
            }).whenComplete((ignored, failure) -> {
                if (failure == null) resources.complete(null);
                else resources.completeExceptionally(failure);
            });
        }
    }

    private HostedServerContexts() {}

    public static synchronized void bind(MinecraftServer server, HostedServerContext context) {
        if (CONTEXTS.containsKey(server) || RELEASES.containsKey(server)) {
            throw new IllegalStateException("Server already has a hosting context");
        }
        CONTEXTS.put(server, context);
    }
    public static synchronized HostedServerContext get(MinecraftServer server) { return CONTEXTS.get(server); }
    public static synchronized boolean bound(HostedServerContext context) { return CONTEXTS.values().stream().anyMatch(value -> value==context); }
    public static synchronized void failed(MinecraftServer server,RuntimeException failure) { FAILURES.put(server,failure); }
    public static synchronized RuntimeException failure(MinecraftServer server) { return FAILURES.get(server); }
    public static synchronized HostedServerContext onlyHosted() {
        HostedServerContext active = null;
        for (var entry : CONTEXTS.entrySet()) {
            if (RELEASES.containsKey(entry.getKey())) continue;
            if (active != null) throw new IllegalStateException("Only one managed voice server is supported per process");
            active = entry.getValue();
        }
        return active;
    }
    static CompletableFuture<Void> releaseAfter(MinecraftServer server, HostedServerContext expected,
            CompletableFuture<Void> storage) {
        Release release;
        synchronized (HostedServerContexts.class) {
            if (CONTEXTS.get(server) != expected) {
                return CompletableFuture.failedFuture(new IllegalStateException("Hosted context changed during shutdown"));
            }
            release = RELEASES.get(server);
            if (release != null) return release.resources.copy();
            release = new Release(expected, storage);
            RELEASES.put(server, release);
        }
        release.advance();
        return release.resources.copy();
    }

    static synchronized boolean forgetReleased(MinecraftServer server, HostedServerContext expected) {
        var release = RELEASES.get(server);
        if (release == null || release.context != expected || CONTEXTS.get(server) != expected
                || !release.resources.isDone() || release.resources.isCompletedExceptionally()) return false;

        CONTEXTS.remove(server);
        FAILURES.remove(server);
        RELEASES.remove(server);
        return true;
    }
}
