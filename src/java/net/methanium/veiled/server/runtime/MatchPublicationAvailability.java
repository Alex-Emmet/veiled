package net.methanium.veiled.server.runtime;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.CatalogueEntry;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.PublicationIdentity;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.Verification;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.Submission;

final class MatchPublicationAvailability {
    private static final long REFRESH_TICKS = 600;

    interface Catalogue {
        Collection<CatalogueEntry> entries();
        Verification verify(PublicationIdentity identity) throws Exception;
        boolean markVerifying(PublicationIdentity identity);
        boolean settle(PublicationIdentity identity, Verification result);
    }

    private record Probe(PublicationIdentity identity, Submission<Verification> work) {}

    private final Map<PublicationIdentity, Long> nextProbe = new LinkedHashMap<>();
    private final Catalogue catalogue;
    private final Function<Callable<Verification>, Submission<Verification>> submit;
    private Probe pending;
    private CompletableFuture<Void> closed;

    MatchPublicationAvailability(Catalogue catalogue, Function<Callable<Verification>, Submission<Verification>> submit) {
        this.catalogue = catalogue;
        this.submit = submit;
    }

    boolean advance(long tick, String selectedMap) {
        if (closed != null) return false;

        boolean changed = settle(tick);
        if (pending != null) return changed;

        var current = catalogue.entries().stream().map(CatalogueEntry::identity).toList();
        var live = java.util.Set.copyOf(current);
        nextProbe.keySet().retainAll(live);
        for (var identity : current) nextProbe.putIfAbsent(identity, Long.MIN_VALUE);
        var due = nextProbe.entrySet().stream().filter(entry -> entry.getValue() <= tick).map(Map.Entry::getKey).toList();
        var next = due.stream().filter(identity -> identity.name().equals(selectedMap)).findFirst()
            .orElse(due.isEmpty() ? null : due.getFirst());
        if (next != null) {
            var work = submit.apply(() -> catalogue.verify(next));
            if (work.admitted()) {
                pending = new Probe(next, work);
                changed |= catalogue.markVerifying(next);
            }
        }
        return changed;
    }

    private boolean settle(long tick) {
        if (pending == null || !pending.work().workerFinished().isDone()) return false;
        var probe = pending;
        pending = null;
        var identity = probe.identity();
        nextProbe.remove(identity);
        nextProbe.put(identity, tick + REFRESH_TICKS);
        var result = probe.work().completion();
        if (result.isCompletedExceptionally()) return false;
        return catalogue.settle(identity, result.join());
    }

    CompletableFuture<Void> close() {
        if (closed == null) {
            var probe = pending;
            pending = null;
            closed = probe == null ? CompletableFuture.completedFuture(null) : probe.work().workerFinished().thenCompose(ignored -> {
                var result = probe.work().completion();
                return result.isCompletedExceptionally() ? CompletableFuture.completedFuture(null) : result.join().retire();
            });
        }
        return closed.copy();
    }
}
