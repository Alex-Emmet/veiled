package net.methanium.veiled.hosting.transport;

public interface TransportObserver {
    enum Direction { INBOUND, OUTBOUND }
    enum Drop { QUEUE_FULL, BYTE_LIMIT, EXPIRED, NOT_READY, CLOSED, TOO_LARGE, INVALID, RATE_LIMITED, NO_ROUTE }

    void drop(Direction direction, Drop reason);
    void queueAge(Direction direction, long nanos);
    void queueDepth(Direction direction, int packets, int bytes);
    void written(Direction direction, int bytes, long elapsedNanos);
    default void failed(Direction direction) {}

    TransportObserver NONE = new TransportObserver() {
        public void drop(Direction direction, Drop reason) {}
        public void queueAge(Direction direction, long nanos) {}
        public void queueDepth(Direction direction, int packets, int bytes) {}
        public void written(Direction direction, int bytes, long nanos) {}
    };

    static TransportObserver isolated(TransportObserver observer) {
        if (observer == NONE) return NONE;
        return new TransportObserver() {
            public void drop(Direction direction, Drop reason) {
                try { observer.drop(direction, reason); } catch (RuntimeException | LinkageError ignored) {}
            }
            public void queueAge(Direction direction, long nanos) {
                try { observer.queueAge(direction, nanos); } catch (RuntimeException | LinkageError ignored) {}
            }
            public void queueDepth(Direction direction, int packets, int bytes) {
                try { observer.queueDepth(direction, packets, bytes); } catch (RuntimeException | LinkageError ignored) {}
            }
            public void written(Direction direction, int bytes, long nanos) {
                try { observer.written(direction, bytes, nanos); } catch (RuntimeException | LinkageError ignored) {}
            }
            public void failed(Direction direction) {
                try { observer.failed(direction); } catch (RuntimeException | LinkageError ignored) {}
            }
        };
    }
}
