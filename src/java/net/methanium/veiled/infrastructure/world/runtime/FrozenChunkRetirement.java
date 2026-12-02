package net.methanium.veiled.infrastructure.world.runtime;

public interface FrozenChunkRetirement {
    boolean veiled$advanceStorage(Budget budget);
    boolean veiled$columnSettled(long chunk);

    interface EntityOwner {
        Entities veiled$entityStorage();
    }

    interface Entities {
        void veiled$advanceLoads(Budget budget);
        boolean veiled$entityColumnSettled(long chunk, Budget budget);
    }

    final class Budget {
        private final long started = System.nanoTime();
        private final long nanos;
        private int remaining;

        public Budget(long nanos, int allowance) {
            this.nanos = nanos;
            remaining = allowance;
        }

        public boolean available() {
            return remaining > 0 && System.nanoTime() - started < nanos;
        }

        public boolean spend() {
            if (!available()) return false;
            remaining--;
            return true;
        }
    }
}
