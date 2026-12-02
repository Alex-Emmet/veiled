package net.methanium.veiled.infrastructure.acoustic.runtime;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticPairProjection.Branch;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticPairProjection.Endpoint;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticPairPublisher.Capture;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticPairPublisher.Dependencies;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticPairPublisher.Projection;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;
import net.methanium.veiled.server.spatial.VoiceContributionSink.Permission;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

final class AcousticPairPublisherTest {
    private static final AcousticListeningProfile PROFILE = AcousticListeningProfile.PARTICIPANT;
    private final ArrayDeque<Runnable> work = new ArrayDeque<>();
    private final AtomicLong now = new AtomicLong();
    private final AcousticPairPublisher publisher = new AcousticPairPublisher(work::add, now::get, Duration.ofNanos(100), 8192);
    private final Dependencies dependencies = new Dependencies(SpatialContextId.create(), 1, 0, new Permission(2, 3, false));
    private final UUID speaker = UUID.randomUUID();
    private final UUID listener = UUID.randomUUID();
    private final IndexedAcousticTraversal traversal = new IndexedAcousticTraversal(
        AcousticTestGrid.topology(AcousticTestGrid.line(48, AcousticCellType.AIR)),
        new PortalStateTracker(List.of(), ignored -> PortalRuntimeState.invalid()));

    @Test void movingEndpointsCanAdoptOlderCompletedSamplesUntilTheInstalledSampleExpires() {
        var cache = new AcousticFieldCache(AcousticSearchMode.ASYNCHRONOUS_INDEXED, work::add, 0);
        publisher.capture(capture(cache, 0, 1), dependencies, publisher.captureTime());
        publisher.advance(dependencies, cache);
        now.set(20);
        drain();
        assertFalse(publisher.adopt(dependencies).acoustics().canHear(speaker, listener));
        assertTrue(publisher.capturing());

        publisher.advance(dependencies, cache);
        now.set(40);
        drain();
        var first = publisher.adopt(dependencies);
        assertTrue(first.acoustics().canHear(speaker, listener));
        assertEquals(0, first.sample().capturedAtNanos());

        publisher.capture(capture(cache, 2, 40), dependencies, publisher.captureTime());
        publisher.advance(dependencies, cache);
        now.set(100);
        assertFalse(first.sample().freshAt(now.get()));
        assertNull(publisher.adopt(dependencies));
        drain();
        publisher.adopt(dependencies);
        publisher.advance(dependencies, cache);
        drain();
        var replacement = publisher.adopt(dependencies);
        assertTrue(replacement.sample().ordinal() > first.sample().ordinal());
        assertEquals(40, replacement.sample().capturedAtNanos());
        assertFalse(replacement.acoustics().canHear(speaker, listener));
    }

    @Test void outOfOrderSamplesAndObsoleteDependenciesCannotReplaceTheInstalledProjection() {
        var installed = projection(dependencies, 6, 50);
        assertFalse(AcousticPairPublisher.canAdopt(projection(dependencies, 5, 60), installed, dependencies, 65));
        assertFalse(AcousticPairPublisher.canAdopt(projection(dependencies, 6, 55), installed, dependencies, 65));
        assertFalse(AcousticPairPublisher.canAdopt(projection(dependencies, 7, 0), installed, dependencies, 100));
        assertTrue(AcousticPairPublisher.canAdopt(projection(dependencies, 7, 60), installed, dependencies, 65));

        var transferred = new Dependencies(SpatialContextId.create(), 1, 0, dependencies.permission());
        var changedTopology = new Dependencies(dependencies.context(), 2, 0, dependencies.permission());
        var changedPortal = new Dependencies(dependencies.context(), 1, 1, dependencies.permission());
        var changedPermission = new Dependencies(dependencies.context(), 1, 0, new Permission(2, 4, false));
        for (var current : List.of(transferred, changedTopology, changedPortal, changedPermission)) {
            assertFalse(AcousticPairPublisher.canAdopt(projection(dependencies, 7, 60), installed, current, 65));
            assertTrue(AcousticPairPublisher.canAdopt(projection(current, 1, 60), installed, current, 65));
        }
    }

    @Test void capturedFieldsRemainReadableAfterEvictionAndOverBudgetPagesStayUnpublished() {
        var cache = new AcousticFieldCache(AcousticSearchMode.SYNCHRONOUS_INDEXED, Runnable::run, 0);
        publisher.capture(capture(cache, 0, 1), dependencies, publisher.captureTime());
        publisher.advance(dependencies, cache);
        cache.plan(List.of(), 0);
        assertEquals(0, cache.activeBytes());
        drain();
        assertTrue(publisher.adopt(dependencies).acoustics().canHear(speaker, listener));

        var constrained = new AcousticPairPublisher(Runnable::run, now::get, Duration.ofNanos(100), 400);
        constrained.capture(capture(cache, 0, 1), dependencies, constrained.captureTime());
        constrained.advance(dependencies, cache);
        assertNull(constrained.adopt(dependencies));
    }

    @Test void classifiedChangesRetainOnlyPairsWithCompleteUnaffectedReceipts() {
        var cache = new AcousticFieldCache(AcousticSearchMode.SYNCHRONOUS_INDEXED, Runnable::run);
        publisher.capture(capture(cache, 0, 1), dependencies, publisher.captureTime());
        publisher.advance(dependencies, cache);
        drain();
        assertTrue(publisher.adopt(dependencies).acoustics().canHear(speaker, listener));

        var changed = new Dependencies(dependencies.context(), 2, 0, dependencies.permission());
        var retained = publisher.restrict(changed,
            field -> field.unaffectedByChunk(net.minecraft.world.level.ChunkPos.pack(10, 0)));
        assertTrue(retained.acoustics().canHear(speaker, listener));
        assertEquals(0, retained.sample().capturedAtNanos());
        assertTrue(publisher.hasFreshProjection(changed));

        var affected = publisher.restrict(changed, field -> field.unaffectedByChunk(0));
        assertFalse(affected.acoustics().canHear(speaker, listener));
        assertTrue(affected.acoustics().pending(speaker, PROFILE));
    }

    @Test void permissionRevocationDuringProjectionPreventsLateCompletionAndRetention() {
        var cache = new AcousticFieldCache(AcousticSearchMode.SYNCHRONOUS_INDEXED, Runnable::run);
        publisher.capture(capture(cache, 0, 1), dependencies, publisher.captureTime());
        publisher.advance(dependencies, cache);
        var revoked = new Dependencies(dependencies.context(), dependencies.topology(), dependencies.portals(),
            new Permission(2, 4, false));
        drain();
        assertNull(publisher.adopt(revoked));

        publisher.capture(capture(cache, 0, 1), dependencies, publisher.captureTime());
        publisher.advance(dependencies, cache);
        drain();
        assertNotNull(publisher.adopt(dependencies));
        assertNull(publisher.restrict(revoked, field -> true));
        assertFalse(publisher.hasFreshProjection(revoked));
    }

    @Test void invalidationSettlesQueuedWorkAndPreventsLatePublication() {
        var cache = new AcousticFieldCache(AcousticSearchMode.SYNCHRONOUS_INDEXED, Runnable::run);
        publisher.capture(capture(cache, 0, 1), dependencies, publisher.captureTime());
        publisher.advance(dependencies, cache);
        assertFalse(publisher.workersFinished().isDone());
        publisher.invalidate();
        assertTrue(publisher.workersFinished().isDone());
        drain();
        assertNull(publisher.adopt(dependencies));
    }

    private Capture capture(AcousticFieldCache cache, int sourceX, int listenerX) {
        var source = new AcousticLocation(new BlockPos(sourceX, 0, 0), AcousticMedium.AIR);
        var target = new AcousticLocation(new BlockPos(listenerX, 0, 0), AcousticMedium.AIR);
        var key = cache.key(source, AcousticMode.DAY, PROFILE, 0);
        var members = Set.of(speaker, listener);
        var branch = new Branch(PROFILE, PROFILE.maxCost(), false,
            Map.of(speaker, new Endpoint(source, null), listener, new Endpoint(target, null)),
            Set.of(listener), Map.of(speaker, key));
        return new Capture(new AcousticPairProjection(members, members, List.of(branch), List.of(), Map.of(), null),
            List.of(cache.request(key, traversal, Set.of(target.pos()))));
    }

    private void drain() {
        while (!work.isEmpty()) work.removeFirst().run();
    }

    private static Projection projection(Dependencies dependencies, long ordinal, long time) {
        return new Projection(dependencies, new AcousticEndpointSample(ordinal, time, 100), AcousticVoiceSnapshot.empty());
    }
}
