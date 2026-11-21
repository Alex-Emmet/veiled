package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldRequest;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldResult;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldScheduler;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticPathfinder;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AcousticFieldSchedulerTest {
    @Test void coalescesSourcesAndRejectsCompletionsAfterInvalidationOrShutdown() {
        var worker = new ArrayDeque<Runnable>();
        var owner = new ArrayDeque<Runnable>();
        var results = new ArrayList<AcousticFieldResult>();
        var scheduler = new AcousticFieldScheduler(worker::add, owner::add, results::add, failure -> fail(failure));
        var grid = AcousticTestGrid.line(4, AcousticCellType.AIR);
        var topology = AcousticTestGrid.topology(grid);
        var portals = new PortalStateTracker(List.of(), ignored -> PortalRuntimeState.invalid());
        var chunks = Set.of(net.minecraft.world.level.ChunkPos.pack(grid.minX() >> 4, grid.minZ() >> 4));
        var profile = net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER;
        var traversal = new IndexedAcousticTraversal(topology, portals, chunks);
        var key = new AcousticFieldKey(0, AcousticMedium.AIR, AcousticMode.DAY, profile, 1, 0);
        var request = new AcousticFieldRequest(key, grid, traversal);
        scheduler.request(request); scheduler.request(request);
        assertEquals(1, worker.size()); assertEquals(1, scheduler.pendingCount());
        worker.removeFirst().run();
        scheduler.cancelPending();
        var reloaded = new AcousticFieldKey(0, AcousticMedium.AIR, AcousticMode.DAY, profile, 3, 0);
        scheduler.request(new AcousticFieldRequest(reloaded, grid, traversal));
        worker.removeFirst().run();
        owner.removeFirst().run();
        assertTrue(results.isEmpty());
        owner.removeFirst().run();
        assertEquals(reloaded, results.getFirst().key());
        var reference = new IndexedAcousticPathfinder().search(grid, traversal, 0, AcousticMedium.AIR,
            AcousticMode.DAY, profile, profile.maxCost());
        for (int i = 0; i < grid.cellCount(); i++) assertEquals(reference.costAt(i), results.getFirst().field().costAt(i));
        scheduler.request(request); worker.removeFirst().run(); scheduler.release(); owner.removeFirst().run();
        scheduler.request(request); assertTrue(worker.isEmpty()); assertEquals(1, results.size());
    }
    @Test void rejectionDoesNotRunSearchOnOwnerOrLeavePendingWork() {
        var failures = new ArrayList<Exception>();
        var scheduler = new AcousticFieldScheduler(task -> { throw new java.util.concurrent.RejectedExecutionException(); },
            Runnable::run, ignored -> fail("Rejected task completed"), failures::add);
        scheduler.request(new AcousticFieldRequest(new AcousticFieldKey(0, AcousticMedium.AIR, AcousticMode.DAY, 0, 0), null, null));
        assertEquals(0, scheduler.pendingCount()); assertEquals(1, failures.size());
    }
}
