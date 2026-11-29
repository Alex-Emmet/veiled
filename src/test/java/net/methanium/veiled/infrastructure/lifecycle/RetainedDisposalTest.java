package net.methanium.veiled.infrastructure.lifecycle;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RetainedDisposalTest {
    private final List<AutoCloseable> admitted = new ArrayList<>();

    @Test void transferDefersClosureAndAdmitsTheOwnerOnlyOnce() throws Exception {
        var closed = new AtomicInteger();
        var disposal = new RetainedDisposal(List.of(closed::incrementAndGet));

        assertTrue(disposal.transferTo(admitted::add));
        assertTrue(disposal.transferTo(admitted::add));
        assertEquals(1, admitted.size());
        assertEquals(0, closed.get());
        assertFalse(disposal.complete());

        admitted.getFirst().close();
        assertTrue(disposal.complete());
        assertEquals(1, closed.get());
    }

    @Test void failedAdmissionDoesNotConsumeTheTransfer() throws Exception {
        var closed = new AtomicInteger();
        var disposal = new RetainedDisposal(List.of(closed::incrementAndGet));

        assertThrows(RejectedExecutionException.class, () -> disposal.transferTo(ignored -> {
            throw new RejectedExecutionException("injected");
        }));
        assertEquals(0, closed.get());
        assertTrue(disposal.transferTo(admitted::add));
        admitted.getFirst().close();
        assertEquals(1, closed.get());
    }

    @Test void transferredOwnerRetainsOnlyTheResourcesWhoseClosureFailed() throws Exception {
        var first = new AtomicInteger();
        var retried = new AtomicInteger();
        var disposal = new RetainedDisposal(List.of(first::incrementAndGet, () -> {
            if (retried.incrementAndGet() == 1) throw new IOException("injected");
        }));
        assertTrue(disposal.transferTo(admitted::add));
        var owner = admitted.getFirst();

        assertThrows(IOException.class, owner::close);
        assertFalse(disposal.complete());
        owner.close();
        assertTrue(disposal.complete());
        assertEquals(1, first.get());
        assertEquals(2, retried.get());
    }
}
