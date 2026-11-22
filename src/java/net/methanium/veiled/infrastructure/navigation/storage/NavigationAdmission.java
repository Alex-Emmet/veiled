package net.methanium.veiled.infrastructure.navigation.storage;

public final class NavigationAdmission {
    // Initial structural limits for admission. Tune against measured published maps before release.
    public static final NavigationAdmission SERVER = new NavigationAdmission(192L << 20, 10_000_000, 16_000_000, 2);
    public static final NavigationAdmission CLIENT = new NavigationAdmission(128L << 20, 5_000_000, 8_000_000, 1);

    public record Usage(long encodedBytes, long graphUnits, long temporaryUnits, long decoders) {}

    enum Kind { ENCODED, GRAPH, TEMPORARY, DECODER }

    private final java.util.Set<Runnable> optionalEvictors = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final long[] limits;
    private final long[] used = new long[Kind.values().length];

    public NavigationAdmission(long encodedBytes, long graphUnits, long temporaryUnits, int decoders) {
        limits = new long[] {encodedBytes, graphUnits, temporaryUnits, decoders};
        for (long limit : limits) if (limit < 0) throw new IllegalArgumentException("Negative navigation capacity");
    }

    public synchronized Usage usage() {
        return new Usage(used[0], used[1], used[2], used[3]);
    }

    public void registerOptionalEvictor(Runnable evictor) {
        optionalEvictors.add(evictor);
    }

    public void unregisterOptionalEvictor(Runnable evictor) {
        optionalEvictors.remove(evictor);
    }

    Reservation reserve(Kind kind, long amount, Runnable evictOptional) throws NavigationCapacityException {
        if (amount < 0) throw new IllegalArgumentException("Negative navigation reservation");
        String resource = kind.name().toLowerCase(java.util.Locale.ROOT);
        if (amount > limits[kind.ordinal()])
            throw new NavigationCapacityException(NavigationCapacityException.Reason.EXCEEDS_LIMIT,
                "Navigation " + resource + " request exceeds the configured capacity");

        var reserved = tryReserve(kind, amount);
        if (reserved == null && (kind == Kind.ENCODED || kind == Kind.GRAPH)) {
            if (evictOptional != null) evictOptional.run();
            reserved = tryReserve(kind, amount);
            if (reserved == null) {
                for (var evictor : optionalEvictors) {
                    evictor.run();
                    reserved = tryReserve(kind, amount);
                    if (reserved != null) break;
                }
            }
        }
        if (reserved == null)
            throw new NavigationCapacityException(NavigationCapacityException.Reason.BUSY,
                "Navigation " + resource + " capacity is currently occupied");
        return reserved;
    }

    public Reservation reserveTemporary(long units) throws NavigationCapacityException {
        return reserve(Kind.TEMPORARY, units, null);
    }

    private synchronized Reservation tryReserve(Kind kind, long amount) {
        int index = kind.ordinal();
        if (amount < 0 || amount > limits[index] - used[index]) return null;
        var reservation = new Reservation(index, amount);
        used[index] += amount;
        return reservation;
    }

    public final class Reservation implements AutoCloseable {
        private final int index;
        private long amount;

        private Reservation(int index, long amount) {
            this.index = index;
            this.amount = amount;
        }

        void reduceTo(long retained) {
            synchronized (NavigationAdmission.this) {
                if (retained < 0 || retained > amount) throw new IllegalArgumentException("Invalid retained navigation charge");
                used[index] -= amount - retained;
                amount = retained;
            }
        }

        @Override
        public void close() {
            reduceTo(0);
        }
    }
}
