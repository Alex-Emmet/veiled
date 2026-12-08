package net.methanium.veiled.map.cartography.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

public final class CartographyReadLease {
    public static final class BackingRetired extends IllegalStateException {
        private BackingRetired() {
            super("Cartography backing retired");
        }
    }

    static final class Backing {
        private final Supplier<CompletableFuture<Void>> release;
        private final CompletableFuture<Void> released = new CompletableFuture<>();
        private int references = 1;

        Backing(Supplier<CompletableFuture<Void>> release) {
            this.release = Objects.requireNonNull(release);
        }

        synchronized void retain() {
            if (references == 0) throw new BackingRetired();
            references = Math.incrementExact(references);
        }

        synchronized CompletableFuture<Void> retire() {
            if (--references != 0) return CompletableFuture.completedFuture(null);
            try {
                Objects.requireNonNull(release.get()).whenComplete((ignored, failure) -> {
                    if (failure == null) released.complete(null);
                    else released.completeExceptionally(failure);
                });
            } catch (RuntimeException failure) {
                released.completeExceptionally(failure);
            }
            return released;
        }
    }

    private final CartographyDefinition document;
    private final Set<Backing> backings;
    private CompletableFuture<Void> retired;

    private CartographyReadLease(CartographyDefinition document, Set<Backing> backings) {
        this.document = document;
        this.backings = backings;
    }

    public static CartographyReadLease resident(CartographyDefinition document) {
        return new CartographyReadLease(document, Set.of());
    }

    public static CartographyReadLease owned(CartographyDefinition document, Supplier<CompletableFuture<Void>> release) {
        var backings = Set.of(new Backing(release));
        document.indexedPages().bindBackings(backings);
        return new CartographyReadLease(document, backings);
    }

    public static CompletableFuture<Void> retireBacking(String resource, AutoCloseable backing) {
        return DetachedStorageDrain.releaseAfterRetrying(resource, CompletableFuture.completedFuture(null), backing).settled();
    }

    public static CartographyReadLease retainDocument(CartographyDefinition document) {
        return hold(document, known(document));
    }

    public CartographyDefinition document() {
        return document;
    }

    public synchronized CartographyReadLease retain() {
        return hold(document, liveBackings());
    }

    public synchronized CartographyReadLease retain(CartographyDefinition replacement) {
        var current = liveBackings();
        if (replacement == null) return resident(null);

        var known = known(replacement);
        if (!known.isEmpty()) return hold(replacement, known);
        var retained = hold(replacement, current);
        replacement.indexedPages().bindBackings(current);
        return retained;
    }

    public CartographyReadLease retainWith(CartographyReadLease... others) {
        var combined = new LinkedHashSet<>(liveBackings());
        for (var lease : others) combined.addAll(lease.liveBackings());
        return hold(document, Set.copyOf(combined));
    }

    public synchronized CompletableFuture<Void> retire() {
        if (retired == null) {
            retired = CompletableFuture.allOf(backings.stream().map(Backing::retire).toArray(CompletableFuture[]::new));
        }
        return retired.copy();
    }

    public CompletableFuture<Void> retireAndAwaitBackingRelease() {
        retire();
        return CompletableFuture.allOf(backings.stream().map(backing -> backing.released).toArray(CompletableFuture[]::new));
    }

    private synchronized Set<Backing> liveBackings() {
        if (retired != null) throw new IllegalStateException("Cartography lease retired");
        return backings;
    }

    private static Set<Backing> known(CartographyDefinition document) {
        return document == null ? Set.of() : document.indexedPages().backings();
    }

    private static CartographyReadLease hold(CartographyDefinition document, Set<Backing> backings) {
        if (backings.isEmpty()) return resident(document);
        var retained = new ArrayList<Backing>(backings.size());
        try {
            for (var backing : backings) {
                backing.retain();
                retained.add(backing);
            }
            return new CartographyReadLease(document, backings);
        } catch (RuntimeException | Error failure) {
            retained.forEach(Backing::retire);
            throw failure;
        }
    }
}
