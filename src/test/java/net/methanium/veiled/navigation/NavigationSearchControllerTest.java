package net.methanium.veiled.navigation;

import java.util.*;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NavigationSearchControllerTest {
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
