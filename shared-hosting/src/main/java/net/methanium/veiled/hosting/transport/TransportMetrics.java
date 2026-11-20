package net.methanium.veiled.hosting.transport;

import java.util.Arrays;
import java.util.EnumMap;

/** Neutral process windows. Callbacks only update bounded primitive state under one monitor. */
public final class TransportMetrics implements PipeObserver {
    private static final TransportObserver.Direction[] DIRECTIONS = TransportObserver.Direction.values();
    private static final TransportObserver.Drop[] DROPS = TransportObserver.Drop.values();
    private static final CloseReason[] CLOSE_REASONS = CloseReason.values();
    private final long[][] drops = new long[DIRECTIONS.length][DROPS.length];
    private final long[] packets = new long[2], bytes = new long[2], failures = new long[2];
    private final long[] ageCount = new long[2], ageNanos = new long[2], ageMaximum = new long[2];
    private final long[] writeCount = new long[2], writeNanos = new long[2], writtenBytes = new long[2];
    private final long[] pipeWrites = new long[2], pipeNanos = new long[2], pipeBytes = new long[2], pipeFailures = new long[2];
    private final long[] pipeBlockedMaximum = new long[2], pipeCloses = new long[CLOSE_REASONS.length];

    /** Each queue has a separate observer so process queue gauges sum rather than overwrite. */
    public TransportObserver observer() {
        return new TransportObserver() {
            private final int[] previousPackets = new int[2], previousBytes = new int[2];
            public void drop(TransportObserver.Direction direction, Drop reason) {
                synchronized (TransportMetrics.this) { drops[direction.ordinal()][reason.ordinal()]++; }
            }
            public void queueAge(TransportObserver.Direction direction, long nanos) {
                if (nanos < 0) return;
                synchronized (TransportMetrics.this) {
                    int i = direction.ordinal(); ageCount[i]++; ageNanos[i] += nanos;
                    ageMaximum[i] = Math.max(ageMaximum[i], nanos);
                }
            }
            public void queueDepth(TransportObserver.Direction direction, int count, int size) {
                if (count < 0 || size < 0) return;
                synchronized (TransportMetrics.this) {
                    int i = direction.ordinal(); packets[i] += count - previousPackets[i]; bytes[i] += size - previousBytes[i];
                    previousPackets[i] = count; previousBytes[i] = size;
                }
            }
            public void written(TransportObserver.Direction direction, int size, long nanos) {
                if (size < 0 || nanos < 0) return;
                synchronized (TransportMetrics.this) {
                    int i = direction.ordinal(); writeCount[i]++; writeNanos[i] += nanos; writtenBytes[i] += size;
                }
            }
            public void failed(TransportObserver.Direction direction) {
                synchronized (TransportMetrics.this) { failures[direction.ordinal()]++; }
            }
        };
    }

    @Override public synchronized void write(Direction direction, int size, long nanos, boolean completed) {
        int i = direction.ordinal(); pipeWrites[i]++; pipeNanos[i] += Math.max(0, nanos);
        if (completed) pipeBytes[i] += Math.max(0, size); else pipeFailures[i]++;
    }
    @Override public synchronized void blocked(Direction direction, long nanos) {
        int i = direction.ordinal(); pipeBlockedMaximum[i] = Math.max(pipeBlockedMaximum[i], nanos);
    }
    @Override public synchronized void closed(CloseReason reason) { pipeCloses[reason.ordinal()]++; }

    /** A lossless concurrent window boundary. Queue gauges survive the interval drain. */
    public synchronized TransportWindow drain() {
        var queues = new EnumMap<TransportObserver.Direction, TransportWindow.QueueWindow>(TransportObserver.Direction.class);
        for (var direction : DIRECTIONS) {
            int i = direction.ordinal();
            var byReason = new EnumMap<TransportObserver.Drop, Long>(TransportObserver.Drop.class);
            for (var drop : DROPS) byReason.put(drop, drops[i][drop.ordinal()]);
            queues.put(direction, new TransportWindow.QueueWindow(packets[i], bytes[i], failures[i], ageCount[i],
                ageNanos[i], ageMaximum[i], writeCount[i], writeNanos[i], writtenBytes[i], byReason));
            Arrays.fill(drops[i], 0);
        }
        var pipes = new EnumMap<Direction, TransportWindow.PipeWindow>(Direction.class);
        for (var direction : Direction.values()) {
            int i = direction.ordinal();
            pipes.put(direction, new TransportWindow.PipeWindow(pipeWrites[i], pipeNanos[i], pipeBytes[i], pipeFailures[i], pipeBlockedMaximum[i]));
        }
        var closes = new EnumMap<CloseReason, Long>(CloseReason.class);
        for (var reason : CLOSE_REASONS) closes.put(reason, pipeCloses[reason.ordinal()]);
        for (long[] interval : new long[][] { failures, ageCount, ageNanos, ageMaximum, writeCount, writeNanos, writtenBytes,
                pipeWrites, pipeNanos, pipeBytes, pipeFailures, pipeBlockedMaximum, pipeCloses }) Arrays.fill(interval, 0);
        return new TransportWindow(queues, pipes, closes);
    }
}
