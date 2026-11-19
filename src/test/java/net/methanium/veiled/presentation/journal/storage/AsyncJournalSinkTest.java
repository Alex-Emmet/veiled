package net.methanium.veiled.presentation.journal.storage;

import java.io.BufferedWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AsyncJournalSinkTest {
    @Test void checkpointFlushesItsPrefixBeforeLaterBatchesFinish() throws Exception {
        var blocked = new CountDownLatch(1); var release = new CountDownLatch(1);
        var output = new StringWriter();
        var sink = new AsyncJournalSink(() -> new BufferedWriter(output) {
            @Override public void write(String value, int offset, int count) throws java.io.IOException {
                if (value.equals("later")) {
                    blocked.countDown();
                    try { release.await(); } catch (InterruptedException failure) { throw new java.io.IOException(failure); }
                }
                super.write(value, offset, count);
            }
        }, new AsyncJournalSink.Policy(4, 1024, 1000));
        sink.append(List.of("first"));
        var checkpoint = sink.checkpoint();
        sink.append(List.of("later")); sink.start();
        try {
            assertTrue(blocked.await(2, TimeUnit.SECONDS));
            checkpoint.get(2, TimeUnit.SECONDS);
            assertEquals("first\n", output.toString());
            assertFalse(sink.finish().workerFinished().isDone());
        } finally { release.countDown(); sink.finish(); }
        sink.finish().completion().get(2, TimeUnit.SECONDS);
        assertEquals("first\nlater\n", output.toString());
    }

    @Test void finishHasReservedAdmissionAndDrainsAcceptedBatches() throws Exception {
        var opening = new CountDownLatch(1);
        var output = new StringWriter();
        var sink = new AsyncJournalSink(() -> {
            try { opening.await(); } catch (InterruptedException interrupted) { throw new java.io.IOException(interrupted); }
            return new BufferedWriter(output);
        }, new AsyncJournalSink.Policy(1, 128, 10));
        sink.start();
        try {
            assertEquals(AsyncJournalSink.AppendResult.ACCEPTED, sink.append(List.of("first", "second")));
            assertEquals(AsyncJournalSink.AppendResult.FAILED, sink.append(List.of("rejected")));
            var drain = sink.finish();
            assertSame(drain, sink.finish());
            assertFalse(drain.workerFinished().isDone());
            opening.countDown();
            drain.workerFinished().get(2, TimeUnit.SECONDS);
            assertThrows(java.util.concurrent.CompletionException.class, () -> drain.completion().join());
            assertEquals("first\nsecond\n", output.toString());
            assertEquals(1, sink.status().written());
            assertEquals(1, sink.status().flushed());
        } finally { opening.countDown(); sink.finish(); }
    }

    @Test void openingFailureReleasesWorkerAndRejectsLaterBatches() throws Exception {
        var sink = new AsyncJournalSink(() -> { throw new java.io.IOException("open failed"); },
            new AsyncJournalSink.Policy(1, 128, 10));
        sink.start();
        sink.finish().workerFinished().get(2, TimeUnit.SECONDS);
        assertTrue(sink.ready().isCompletedExceptionally());
        assertEquals(AsyncJournalSink.AppendResult.FAILED, sink.append(List.of("late")));
    }
}
