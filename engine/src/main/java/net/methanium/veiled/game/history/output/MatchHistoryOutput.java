package net.methanium.veiled.game.history.output;

import java.util.concurrent.CompletableFuture;

public interface MatchHistoryOutput extends AutoCloseable {
    MatchHistoryOutput NONE = new MatchHistoryOutput() {};

    default CompletableFuture<Void> ready() { return CompletableFuture.completedFuture(null); }
    default HistoryDrain finishAsync() {
        var done = CompletableFuture.<Void>completedFuture(null);
        return new HistoryDrain(done, done);
    }
    default void committed(CommittedHistoryBatch batch) {}
    @Override default void close() {}
}
