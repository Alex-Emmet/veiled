package net.methanium.veiled.infrastructure.navigation.storage;

public final class NavigationAccounting {
    public enum Kind { ENCODED_BYTES, GRAPH_UNITS, TEMPORARY_UNITS, PATH_UNITS }
    public record Usage(long encodedBytes, long graphUnits, long temporaryUnits, long pathUnits) {
        public Usage(long encodedBytes, long graphUnits, long temporaryUnits) {
            this(encodedBytes, graphUnits, temporaryUnits, 0);
        }
    }

    private final long[] used = new long[Kind.values().length];

    public synchronized Usage usage() {
        return new Usage(used[0], used[1], used[2], used[3]);
    }

    public synchronized Charge retain(Kind kind, long amount) {
        if (amount < 0) throw new IllegalArgumentException("Negative navigation charge");
        int index = kind.ordinal();
        long next = Math.addExact(used[index], amount);
        var charge = new Charge(index, amount);
        used[index] = next;
        return charge;
    }

    synchronized Charge retainEncoded(long bytes, long limit) throws NavigationCapacityException {
        if (bytes > limit) throw new NavigationCapacityException(NavigationCapacityException.Reason.EXCEEDS_LIMIT);
        if (used[Kind.ENCODED_BYTES.ordinal()] > limit - bytes)
            throw new NavigationCapacityException(NavigationCapacityException.Reason.BUSY);
        return retain(Kind.ENCODED_BYTES, bytes);
    }

    public final class Charge implements AutoCloseable {
        private final int index;
        private long amount;
        private boolean closed;

        private Charge(int index, long amount) {
            this.index = index;
            this.amount = amount;
        }

        public void reduceTo(long retained) {
            synchronized (NavigationAccounting.this) {
                if (retained < 0 || retained > amount) throw new IllegalArgumentException("Invalid retained navigation charge");
                used[index] -= amount - retained;
                amount = retained;
            }
        }

        public void resize(long retained) {
            synchronized (NavigationAccounting.this) {
                if (closed) throw new IllegalStateException("Navigation charge closed");
                if (retained < 0) throw new IllegalArgumentException("Negative navigation charge");
                used[index] = Math.addExact(used[index] - amount, retained);
                amount = retained;
            }
        }

        @Override public void close() {
            synchronized (NavigationAccounting.this) {
                reduceTo(0);
                closed = true;
            }
        }
    }
}
