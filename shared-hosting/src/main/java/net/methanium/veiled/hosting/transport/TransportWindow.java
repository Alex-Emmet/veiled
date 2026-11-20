package net.methanium.veiled.hosting.transport;

import java.util.Map;

public record TransportWindow(Map<TransportObserver.Direction, QueueWindow> queues,
        Map<PipeObserver.Direction, PipeWindow> pipes, Map<PipeObserver.CloseReason, Long> closes) {
    public TransportWindow {
        queues = Map.copyOf(queues);
        pipes = Map.copyOf(pipes);
        closes = Map.copyOf(closes);
    }

    public record QueueWindow(long queuedPackets, long queuedBytes, long failures, long ageCount,
            long ageSumNanos, long ageMaxNanos, long writes, long writeSumNanos, long writtenBytes,
            Map<TransportObserver.Drop, Long> drops) {
        public QueueWindow { drops = Map.copyOf(drops); }
    }

    public record PipeWindow(long writes, long writeSumNanos, long writtenBytes, long writeFailures, long blockedMaxNanos) { }
}
