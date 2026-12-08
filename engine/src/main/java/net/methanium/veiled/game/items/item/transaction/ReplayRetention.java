package net.methanium.veiled.game.items.item.transaction;

/** Tracks in-memory result ownership with synchronous, non-blocking callbacks that complete successfully. */
public interface ReplayRetention<R> {
    void retained(RequestReplayLog.Key key, R result);

    void retired(RequestReplayLog.Key key, R result);
}
