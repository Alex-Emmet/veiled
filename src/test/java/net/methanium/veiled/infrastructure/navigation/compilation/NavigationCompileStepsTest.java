package net.methanium.veiled.infrastructure.navigation.compilation;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal;
import org.junit.jupiter.api.Test;

class NavigationCompileStepsTest {
    @Test
    void failedCloseRemainsOwnedForTheNextOwnerAttempt() throws IOException {
        var attempts = new AtomicInteger();
        AutoCloseable resource = () -> {
            if (attempts.incrementAndGet() == 1) throw new IOException("injected close failure");
        };
        var work = new NavigationCompileSteps<Void>(Runnable::run, Runnable::run, () -> {});
        work.own(resource);
        assertThrows(IOException.class, () -> work.close(resource));
        work.close(resource);
        work.complete(null);
        assertEquals(2, attempts.get());
        assertTrue(work.result().isDone());
    }

    @Test
    void failedCompilationTransfersOnlyUnfinishedDisposalToItsOwner() throws Exception {
        var retired = new ArrayList<AutoCloseable>();
        var attempts = new AtomicInteger();
        var sibling = new AtomicInteger();
        var work = new NavigationCompileSteps<Void>(Runnable::run, Runnable::run, () -> {}, retired::add);
        work.io(() -> {
            work.own((AutoCloseable) sibling::incrementAndGet);
            work.own((AutoCloseable) () -> {
                if (attempts.incrementAndGet() == 1) throw new IOException("injected close failure");
            });
            throw new IOException("compilation failed");
        });
        assertTrue(work.result().isCompletedExceptionally());
        assertEquals(1, retired.size());
        retired.getFirst().close();
        assertEquals(2, attempts.get());
        assertEquals(1, sibling.get());
        assertTrue(((RetainedDisposal) retired.getFirst()).complete());
    }

    @Test
    void directExecutorsKeepTheirTrampoline() throws IOException {
        var work = new NavigationCompileSteps<Integer>(Runnable::run, Runnable::run, () -> {});
        var count = new AtomicInteger();
        NavigationCompileSteps.Step[] step = new NavigationCompileSteps.Step[1];
        step[0] = () -> {
            if (count.incrementAndGet() == 50_000) work.complete(count.get());
            else work.io(step[0]);
        };
        work.cpu(step[0]);
        assertEquals(50_000, work.synchronousResult());
    }
}
