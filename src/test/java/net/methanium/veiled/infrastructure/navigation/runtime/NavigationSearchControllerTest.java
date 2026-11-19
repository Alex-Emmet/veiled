package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.*;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NavigationSearchControllerTest {
    @Test void unreachableSearchIsNotResubmittedUntilRelevantStateChangesAndMissingStartRecovers() {
        var cache = new NavigationSearchCache();
        var target = new net.methanium.veiled.map.model.position.PositionRegion(10, 1, 10, 0, 0, 1);
        var match = UUID.randomUUID();
        var key = new NavigationSearchKey(match, 1, "house", 1, 1, 1, target, 7, NavigationObstacles.EMPTY);
        var position = new net.minecraft.world.phys.Vec3(0, 1, 0);
        cache.remember(key, position, new NavigationSearchResult.Unreachable());
        for (int tick = 0; tick < 100; tick++) assertTrue(cache.blocks(key, position));
        assertFalse(cache.blocks(new NavigationSearchKey(match, 1, key.targetId(), 1, 1, 2, target, 7, key.obstacles()), position));
        assertFalse(cache.blocks(new NavigationSearchKey(match, 1, key.targetId(), 1, 2, 1, target, 7, key.obstacles()), position));
        assertFalse(cache.blocks(new NavigationSearchKey(match, 1, key.targetId(), 1, 1, 1, target, 8, key.obstacles()), position));
        assertFalse(cache.blocks(new NavigationSearchKey(match, 2, key.targetId(), 1, 1, 1, target, 7, key.obstacles()), position));
        assertFalse(cache.blocks(new NavigationSearchKey(match, 1, key.targetId(), 2, 1, 1, target, 7, key.obstacles()), position));
        cache.remember(key, position, new NavigationSearchResult.NoStartingNode());
        assertFalse(cache.unreachable());
        assertTrue(cache.blocks(key, position.add(.1, 0, 0)));
        assertFalse(cache.blocks(key, position.add(1, 0, 0)));
        cache.clear(); assertFalse(cache.blocks(key, position));
    }
    private static final class ManualExecutor implements Executor {
        final Queue<Runnable> tasks = new ArrayDeque<>();
        @Override public void execute(Runnable task) { tasks.add(task); }
        void runNext() { tasks.remove().run(); }
    }
    @Test void supersededAndDisconnectedResultsCannotPublishEvenAfterWorkerCompletion() {
        var worker = new ManualExecutor(); var owner = new ManualExecutor();
        var searches = new NavigationSearchController(worker, owner);
        var published = new ArrayList<NavigationRoute>();
        searches.request(() -> NavigationRoute.EMPTY, published::add, error -> fail(error));
        worker.runNext(); // Old result is queued to the client, but not installed.
        searches.request(() -> NavigationRoute.EMPTY, published::add, error -> fail(error));
        owner.runNext();
        assertTrue(published.isEmpty());
        assertTrue(searches.searching());
        worker.runNext(); searches.cancel(); owner.runNext();
        assertTrue(published.isEmpty());
        assertFalse(searches.searching());
        searches.request(() -> NavigationRoute.EMPTY, published::add, error -> fail(error));
        worker.runNext(); owner.runNext();
        assertEquals(1, published.size());
    }
    @Test void cancelledQueuedTasksDoNoWorkAndRejectedSubmissionSettlesTheRequest() {
        var worker = new ManualExecutor();
        var searches = new NavigationSearchController(worker, Runnable::run);
        searches.request(() -> { fail("Cancelled search executed"); return NavigationRoute.EMPTY; }, route -> fail("Published"), error -> fail(error));
        searches.cancel(); worker.runNext();
        var failures = new ArrayList<Exception>();
        var rejected = new NavigationSearchController(task -> { throw new java.util.concurrent.RejectedExecutionException(); }, Runnable::run);
        rejected.request(() -> NavigationRoute.EMPTY, route -> fail("Published"), failures::add);
        assertFalse(rejected.searching());
        assertEquals(1, failures.size());
    }
}
