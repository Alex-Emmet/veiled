package net.methanium.veiled.presentation.journal.storage;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AsyncJournalSinkTest {
    private static final AsyncJournalSink.Policy POLICY = new AsyncJournalSink.Policy(4, 1024, 1024, 1000);

    @Test void closeFailureRetainsTheResourceAfterOutputAndWorkerSettlement() throws Exception {
        var closeFailure = new IOException("close failed");
        var output = new ByteArrayOutputStream() {
            @Override public void close() throws IOException { throw closeFailure; }
        };
        var sink = new AsyncJournalSink<List<String>>(() -> output, POLICY, List::forEach);
        sink.append(List.of("saved"), 32);
        var drain = sink.finish();

        drain.completion().get(2, TimeUnit.SECONDS);
        drain.workerFinished().get(2, TimeUnit.SECONDS);
        assertEquals("saved\n", output.toString(StandardCharsets.UTF_8));
        assertSame(closeFailure, sink.resourceFailure());
        assertFalse(drain.resourcesReleased().isDone());
    }

    @Test void eachCheckpointFlushesItsPrefixBeforeLaterBatchesFinish() throws Exception {
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var output = new ByteArrayOutputStream();
        var sink = new AsyncJournalSink<List<String>>(() -> output, POLICY, (lines, emit) -> {
            if (lines.getFirst().equals("later")) {
                blocked.countDown();
                await(release);
            }
            lines.forEach(emit);
        });
        sink.append(List.of("first"), 128);
        var first = sink.checkpoint();
        sink.append(List.of("later"), 128);
        var second = sink.checkpoint();
        sink.start();

        try {
            assertTrue(blocked.await(2, TimeUnit.SECONDS));
            first.get(2, TimeUnit.SECONDS);
            assertFalse(second.isDone());
            assertEquals("first\n", output.toString(StandardCharsets.UTF_8));
        } finally {
            release.countDown();
            sink.finish();
        }
        second.get(2, TimeUnit.SECONDS);
        sink.finish().completion().get(2, TimeUnit.SECONDS);
        assertEquals("first\nlater\n", output.toString(StandardCharsets.UTF_8));
    }

    @Test void finishHasReservedAdmissionAndDrainsAcceptedBatches() throws Exception {
        var opening = new CountDownLatch(1);
        var output = new ByteArrayOutputStream();
        var sink = new AsyncJournalSink<List<String>>(() -> {
            await(opening);
            return output;
        }, new AsyncJournalSink.Policy(1, 128, 1024, 10), List::forEach);
        sink.start();

        try {
            assertEquals(AsyncJournalSink.AppendResult.ACCEPTED, sink.append(List.of("first", "second"), 128));
            assertEquals(AsyncJournalSink.AppendResult.FAILED, sink.append(List.of("rejected"), 1));
            var drain = sink.finish();
            assertSame(drain, sink.finish());
            assertFalse(drain.workerFinished().isDone());
            opening.countDown();
            drain.workerFinished().get(2, TimeUnit.SECONDS);
            assertThrows(CompletionException.class, () -> drain.completion().join());
            assertEquals("first\nsecond\n", output.toString(StandardCharsets.UTF_8));
            assertEquals(2, sink.status().failedSequence());
            assertEquals(1, sink.status().written());
            assertEquals(1, sink.status().flushed());
        } finally {
            opening.countDown();
            sink.finish();
        }
    }

    @Test void openingFailureReleasesWorkerAndRejectsLaterBatches() throws Exception {
        var sink = new AsyncJournalSink<List<String>>(() -> { throw new IOException("open failed"); },
            POLICY, List::forEach);
        sink.append(List.of("accepted"), 128);
        var checkpoint = sink.checkpoint();
        sink.finish().workerFinished().get(2, TimeUnit.SECONDS);

        assertTrue(sink.ready().isCompletedExceptionally());
        assertTrue(checkpoint.isCompletedExceptionally());
        assertEquals(AsyncJournalSink.AppendResult.FAILED, sink.append(List.of("late"), 128));
        assertEquals(1, sink.status().failedSequence());
        assertEquals(0, sink.status().flushed());
    }

    @Test void formatterFailureNeverWritesPartOfThatBatch() throws Exception {
        var output = new ByteArrayOutputStream();
        var sink = new AsyncJournalSink<String>(() -> output, POLICY, (line, emit) -> {
            emit.accept(line);
            if (line.equals("broken")) throw new IllegalArgumentException("broken input");
        });
        sink.append("first", 128);
        var prefix = sink.checkpoint();
        sink.append("broken", 128);
        sink.append("later", 128);
        var drain = finishAndCheckPrefix(sink, prefix);

        assertInstanceOf(AsyncJournalSink.FormattingFailure.class,
            assertThrows(CompletionException.class, () -> drain.completion().join()).getCause());
        assertEquals("first\n", output.toString(StandardCharsets.UTF_8));
        assertEquals(2, sink.status().failedSequence());
        assertEquals(3, sink.status().accepted());
        assertEquals(1, sink.status().written());
        assertEquals(1, sink.status().flushed());
    }

    @Test void encodedLimitCountsUtf8BytesAndLineSeparator() throws Exception {
        var output = new ByteArrayOutputStream();
        int limit = "a\n".getBytes(StandardCharsets.UTF_8).length;
        var sink = new AsyncJournalSink<List<String>>(() -> output,
            new AsyncJournalSink.Policy(4, 1024, limit, 10), List::forEach);
        sink.append(List.of("a"), 128);
        var prefix = sink.checkpoint();
        sink.append(List.of("é"), 128);
        var drain = finishAndCheckPrefix(sink, prefix);

        assertThrows(CompletionException.class, () -> drain.completion().join());
        assertEquals("a\n", output.toString(StandardCharsets.UTF_8));
        assertEquals(2, sink.status().failedSequence());
        assertEquals(1, sink.status().flushed());
    }

    @Test void finishingWithBlockedOutputKeepsOwnershipUntilLateCompletionAfterReplacement() throws Exception {
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var oldOutput = new ByteArrayOutputStream() {
            @Override public void write(byte[] bytes, int offset, int count) {
                blocked.countDown();
                await(release);
                super.write(bytes, offset, count);
            }
        };
        var newOutput = new ByteArrayOutputStream();
        var oldSink = new AsyncJournalSink<List<String>>(() -> oldOutput, POLICY, List::forEach);
        var replacement = new AsyncJournalSink<List<String>>(() -> newOutput, POLICY, List::forEach);
        oldSink.append(List.of("old"), 128);
        oldSink.start();

        try {
            assertTrue(blocked.await(2, TimeUnit.SECONDS));
            var oldDrain = oldSink.finish();
            assertEquals(AsyncJournalSink.AppendResult.CLOSED, oldSink.append(List.of("too late"), 128));
            replacement.append(List.of("new"), 128);
            replacement.finish().workerFinished().get(2, TimeUnit.SECONDS);
            assertFalse(oldDrain.workerFinished().isDone());
            assertEquals("new\n", newOutput.toString(StandardCharsets.UTF_8));
        } finally {
            release.countDown();
            oldSink.finish();
        }

        oldSink.finish().workerFinished().get(2, TimeUnit.SECONDS);
        assertEquals("old\n", oldOutput.toString(StandardCharsets.UTF_8));
        assertEquals("new\n", newOutput.toString(StandardCharsets.UTF_8));
    }

    private static AsyncJournalSink.Drain finishAndCheckPrefix(AsyncJournalSink<?> sink, CompletableFuture<Void> checkpoint)
            throws Exception {
        var drain = sink.finish();
        drain.workerFinished().get(2, TimeUnit.SECONDS);
        checkpoint.get(2, TimeUnit.SECONDS);
        return drain;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("Latch timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }
}
