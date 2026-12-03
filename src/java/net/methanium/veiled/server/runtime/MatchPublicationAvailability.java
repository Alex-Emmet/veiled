package net.methanium.veiled.server.runtime;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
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
        // Reuse the immutable snapshot until its entries change.
        Collection<CatalogueEntry> entries();
        Verification verify(PublicationIdentity identity) throws Exception;
        boolean setVerificationInProgress(PublicationIdentity identity, boolean inProgress);
        boolean settle(PublicationIdentity identity, Verification result);
    }

    private record Probe(PublicationIdentity identity, Submission<Verification> work) {}

    private final Map<PublicationIdentity, Long> nextProbe = new LinkedHashMap<>();
    private final Catalogue catalogue;
    private final Function<Callable<Verification>, Submission<Verification>> submit;
    private Collection<CatalogueEntry> scheduledEntries;
    private long nextDueTick = Long.MIN_VALUE;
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

        var entries = catalogue.entries();
        if (entries != scheduledEntries) {
            scheduledEntries = entries;
            var current = entries.stream().map(CatalogueEntry::identity).toList();
            nextProbe.keySet().retainAll(Set.copyOf(current));
            for (var identity : current) nextProbe.putIfAbsent(identity, Long.MIN_VALUE);
            nextDueTick = Long.MIN_VALUE;
        }
        if (tick < nextDueTick) return changed;

        PublicationIdentity next = null;
        nextDueTick = Long.MAX_VALUE;
        for (var entry : nextProbe.entrySet()) {
            nextDueTick = Math.min(nextDueTick, entry.getValue());
            if (entry.getValue() > tick) continue;

            var identity = entry.getKey();
            if (identity.name().equals(selectedMap)) {
                next = identity;
                break;
            }
            if (next == null) next = identity;
        }
        if (next != null) {
            var identity = next;
            var work = submit.apply(() -> catalogue.verify(identity));
            if (work.admitted()) {
                pending = new Probe(identity, work);
                changed |= catalogue.setVerificationInProgress(identity, true);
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
        if (result.isCompletedExceptionally()) return catalogue.setVerificationInProgress(identity, false);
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
