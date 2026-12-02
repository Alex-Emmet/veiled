package net.methanium.veiled.presentation.journal.storage;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.history.output.CommittedHistoryBatch;
import net.methanium.veiled.game.history.output.HistoryDrain;
import net.methanium.veiled.game.history.output.MatchHistoryOutput;
import net.methanium.veiled.game.session.state.GameSession;

public final class MatchJournal implements MatchHistoryOutput {
    private final Path path;
    private final AsyncJournalSink<JournalWork> sink;
    private final CompletableFuture<Void> ready;
    private final LiveJournalRenderer memoryRenderer;
    private final StringBuilder memory;
    private HistoryDrain drain;
    private boolean rejected;

    MatchJournal(Path path, JournalIntroduction introduction) {
        this.path = path;
        var renderer = new LiveJournalRenderer();
        if (path == null) {
            sink = null;
            memoryRenderer = renderer;
            memory = new StringBuilder();
        } else {
            sink = new AsyncJournalSink<>(path, renderer::render);
            memoryRenderer = null;
            memory = null;
        }

        submit(introduction);
        ready = sink == null ? CompletableFuture.completedFuture(null) : sink.checkpoint();
        if (sink != null) {
            sink.completion().whenComplete((ignored, failure) -> {
                if (failure == null) return;
                var status = sink.status();
                Veiled.LOGGER.error("Live journal output incomplete: {} at sequence {} (accepted {}, written {}, flushed {})",
                    path, status.failedSequence(), status.accepted(), status.written(), status.flushed(), failure);
            });
        }
    }

    public static MatchJournal open(GameSession session) {
        return new MatchJournal(JournalPaths.newMatch(session.matchId(), session.seed()), JournalIntroduction.capture(session));
    }

    public static MatchJournal inMemory(GameSession session) {
        return new MatchJournal(null, JournalIntroduction.capture(session));
    }

    public void startOpening() { if (sink != null) sink.start(); }

    @Override
    public CompletableFuture<Void> ready() { return ready; }

    public Path path() { return path; }

    public String text() {
        if (memory == null) throw new IllegalStateException("Journal is file-backed");
        return memory.toString();
    }

    @Override
    public void committed(CommittedHistoryBatch batch) {
        if (drain != null) throw new IllegalStateException("History output is sealed");
        if (batch.entries().isEmpty()) return;

        submit(new JournalWork.Events(batch));
        if (sink != null && !rejected && batch.entries().stream().anyMatch(entry ->
                entry instanceof CommittedHistoryBatch.PhaseStarted || entry instanceof CommittedHistoryBatch.NightFacts
                || entry instanceof CommittedHistoryBatch.GameEnded || entry instanceof CommittedHistoryBatch.UnresolvedEnd)) {
            sink.checkpoint();
        }
    }

    private void submit(JournalWork work) {
        if (sink == null) {
            memoryRenderer.render(work, line -> memory.append(line).append(System.lineSeparator()));
        } else if (!rejected) {
            rejected = sink.append(work, JournalInputSize.bytes(work)) != AsyncJournalSink.AppendResult.ACCEPTED;
        }
    }

    @Override
    public HistoryDrain finishAsync() {
        if (drain != null) return drain;
        if (sink == null) {
            var done = CompletableFuture.<Void>completedFuture(null);
            drain = new HistoryDrain(done, done);
            return drain;
        }

        var sinkDrain = sink.finish();
        drain = new HistoryDrain(sinkDrain.completion(), sinkDrain.workerFinished(), sinkDrain.resourcesReleased(), sink::resourceFailure);
        return drain;
    }

    @Override
    public void close() { finishAsync(); }
}
