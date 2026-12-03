package net.methanium.veiled.server.runtime;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.Availability;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.CatalogueEntry;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.Publication;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.PublicationIdentity;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.Verification;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.Submission;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import org.junit.jupiter.api.Test;

final class MatchPublicationAvailabilityTest {
    @Test
    void prioritizesSelectionAndSettlesOnlyAfterWorkerReturn() {
        var other = identity("other");
        var selected = identity("selected");
        var catalogue = new TestCatalogue(other, selected);
        var availability = new MatchPublicationAvailability(catalogue, check -> catalogue.submit());

        assertTrue(availability.advance(1, selected.name()));
        assertEquals(List.of(selected), catalogue.started);
        var first = catalogue.work.getFirst();
        first.completion().complete(new Verification(null, "unavailable"));
        assertFalse(availability.advance(2, selected.name()));
        assertTrue(catalogue.settled.isEmpty());

        first.workerFinished().complete(null);
        assertTrue(availability.advance(3, selected.name()));
        assertEquals(List.of(selected), catalogue.settled);
        assertEquals(List.of(selected, other), catalogue.started);
    }

    @Test
    void failedProbeEndsVerificationOnlyAfterWorkerReturn() {
        var selected = identity("selected");
        var catalogue = new TestCatalogue(selected);
        var availability = new MatchPublicationAvailability(catalogue, check -> catalogue.submit());

        assertTrue(availability.advance(1, selected.name()));
        var first = catalogue.work.getFirst();
        first.completion().completeExceptionally(new java.sql.SQLException("Temporary verification failure"));
        assertFalse(availability.advance(2, selected.name()));
        assertTrue(catalogue.deferred.isEmpty());

        first.workerFinished().complete(null);
        assertTrue(availability.advance(3, selected.name()));
        assertEquals(List.of(selected), catalogue.deferred);
        assertTrue(catalogue.settled.isEmpty());
        assertFalse(availability.advance(602, selected.name()));
        assertTrue(availability.advance(603, selected.name()));
        assertEquals(List.of(selected, selected), catalogue.started);
    }

    @Test
    void shutdownDiscardsTheOpenAndWaitsForItsCleanupReceipt() {
        var selected = identity("selected");
        var catalogue = new TestCatalogue(selected);
        var worker = new Submission<Verification>(true, new CompletableFuture<>(), new CompletableFuture<>());
        var availability = new MatchPublicationAvailability(catalogue, check -> worker);
        assertTrue(availability.advance(1, selected.name()));

        var cleanup = new CompletableFuture<Void>();
        var definition = net.methanium.veiled.map.fixtures.MapFixtures.map("selected", 1)
            .withCartography(net.methanium.veiled.map.fixtures.MapFixtures.largeCartography());
        var backing = CartographyReadLease.owned(definition.cartography(), () -> cleanup);
        var publication = new Publication(definition, selected.operationId(), selected.source(), backing, true);
        worker.completion().complete(new Verification(publication, null));

        var stopped = availability.close();
        assertFalse(stopped.isDone());
        assertFalse(availability.advance(2, selected.name()));
        worker.workerFinished().complete(null);
        assertFalse(stopped.isDone());
        cleanup.complete(null);
        stopped.join();
        assertTrue(catalogue.settled.isEmpty());
        assertThrows(IllegalStateException.class, backing::retain);
    }

    private static PublicationIdentity identity(String name) {
        return new PublicationIdentity(name, UUID.randomUUID(), new Revision(UUID.randomUUID(), 1));
    }

    private static final class TestCatalogue implements MatchPublicationAvailability.Catalogue {
        private final List<CatalogueEntry> entries;
        private final List<Submission<Verification>> work = new ArrayList<>();
        private final List<PublicationIdentity> started = new ArrayList<>();
        private final List<PublicationIdentity> deferred = new ArrayList<>();
        private final List<PublicationIdentity> settled = new ArrayList<>();

        private TestCatalogue(PublicationIdentity... publications) {
            entries = java.util.Arrays.stream(publications).map(identity -> new CatalogueEntry(identity, Availability.UNVERIFIED, null)).toList();
        }

        private Submission<Verification> submit() {
            var probe = new Submission<Verification>(true, new CompletableFuture<>(), new CompletableFuture<>());
            work.add(probe);
            return probe;
        }

        @Override public Collection<CatalogueEntry> entries() { return entries; }
        @Override public Verification verify(PublicationIdentity identity) { throw new AssertionError("Future controlled by test"); }
        @Override public boolean setVerificationInProgress(PublicationIdentity identity, boolean inProgress) {
            return (inProgress ? started : deferred).add(identity);
        }
        @Override public boolean settle(PublicationIdentity identity, Verification result) { return settled.add(identity); }
    }
}
