package net.methanium.veiled.hosting.transport;

public interface PipeObserver {
    enum Direction { FIRST_TO_SECOND, SECOND_TO_FIRST }
    enum CloseReason { SHUTDOWN, REMOTE_EOF, READ_TIMEOUT, WRITE_DEADLINE, IO_FAILURE, CONTROL_LOST }

    void write(Direction direction, int attemptedBytes, long durationNanos, boolean completed);
    void blocked(Direction direction, long ageNanos);
    void closed(CloseReason reason);

    PipeObserver NONE = new PipeObserver() {
        public void write(Direction direction, int bytes, long nanos, boolean completed) {}
        public void blocked(Direction direction, long nanos) {}
        public void closed(CloseReason reason) {}
    };

    static PipeObserver isolated(PipeObserver observer) {
        return new PipeObserver() {
            public void write(Direction direction, int bytes, long nanos, boolean completed) {
                try { observer.write(direction, bytes, nanos, completed); } catch (RuntimeException | LinkageError ignored) {}
            }
            public void blocked(Direction direction, long nanos) {
                try { observer.blocked(direction, nanos); } catch (RuntimeException | LinkageError ignored) {}
            }
            public void closed(CloseReason reason) {
                try { observer.closed(reason); } catch (RuntimeException | LinkageError ignored) {}
            }
        };
    }
}
