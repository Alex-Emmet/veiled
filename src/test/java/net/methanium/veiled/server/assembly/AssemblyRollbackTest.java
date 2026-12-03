package net.methanium.veiled.server.assembly;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class AssemblyRollbackTest {
    @Test void constructionFailureHandsOffStorageWithoutWaitingForTheWorker() {
        var rollback = new AssemblyRollback();
        var releases = new ArrayList<String>();
        var worker = new CompletableFuture<Void>();
        var archive = new Object();
        assertSame(archive, rollback.acquireStorage("recaps", () -> archive, owned -> {
            assertSame(archive, owned);
            releases.add("recaps");
            return worker;
        }));
        rollback.own("presentation", () -> releases.add("presentation"));

        rollback.unwind(null, new IllegalStateException("Construction failed"));

        assertEquals(List.of("presentation", "recaps"), releases);
        assertTrue(FailedConstructionCleanup.settled(null));
        var storage = FailedConstructionCleanup.detachStorage(null);
        assertFalse(storage.isDone());
        worker.complete(null);
        assertTrue(storage.isDone());
        rollback.unwind(null, new IllegalStateException("Repeated failure"));
        assertEquals(List.of("presentation", "recaps"), releases);
    }

    @Test void transferredOwnershipLeavesReleaseWithTheLiveOwner() {
        var rollback = new AssemblyRollback();
        rollback.acquireStorage("recaps", Object::new, value -> {
            throw new AssertionError("Construction tried to release live storage");
        });
        rollback.transfer();
        rollback.unwind(null, new IllegalStateException("Post-construction failure"));

        assertThrows(IllegalStateException.class, () -> rollback.acquireStorage("late acquisition",
            () -> { throw new AssertionError("Storage acquired after transfer"); }, value -> CompletableFuture.completedFuture(null)));
    }
}
