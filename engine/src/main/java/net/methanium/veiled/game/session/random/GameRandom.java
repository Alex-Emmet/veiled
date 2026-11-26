package net.methanium.veiled.game.session.random;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public final class GameRandom {
    private final Stream random;
    private IndexReservation reservation;

    public GameRandom(long seed) {
        random = new Stream(seed);
    }

    private static final class Stream extends Random {
        private static final long MULTIPLIER = 0x5deece66dL;
        private static final long MASK = (1L << 48) - 1;
        private long state;
        private boolean reserved;

        Stream(long seed) {
            super(0);
            state = (seed ^ MULTIPLIER) & MASK;
        }

        @Override
        protected int next(int bits) {
            if (reserved) throw new IllegalStateException("Random stream has an outstanding index reservation");
            state = (state * MULTIPLIER + 11) & MASK;
            return (int) (state >>> (48 - bits));
        }
    }

    public final class IndexReservation implements AutoCloseable {
        private final BigInteger index;
        private final long nextState;

        private IndexReservation(BigInteger index, long nextState) {
            this.index = index;
            this.nextState = nextState;
        }

        public BigInteger index() { return index; }

        public void commit() {
            synchronized (GameRandom.this) {
                if (reservation != this) throw new IllegalStateException("Random reservation is closed");
                random.state = nextState;
                close();
            }
        }

        @Override
        public void close() {
            synchronized (GameRandom.this) {
                if (reservation == this) {
                    reservation = null;
                    random.reserved = false;
                }
            }
        }
    }

    public synchronized IndexReservation reserveIndex(BigInteger count) {
        if (count.signum() <= 0) throw new IllegalArgumentException("Cannot choose from empty domain");
        if (reservation != null) throw new IllegalStateException("Random stream has an outstanding index reservation");
        var preview = new Stream(0);
        preview.state = random.state;
        BigInteger index = count.bitLength() <= 31 ? BigInteger.valueOf(preview.nextInt(count.intValueExact()))
            : chooseLargeIndexV1(preview, count);
        random.reserved = true;
        reservation = new IndexReservation(index, preview.state);
        return reservation;
    }

    // Version 1 draws Java Random bytes in order, masks excess high bits and rejects values at or above the bound.
    private static BigInteger chooseLargeIndexV1(Random preview, BigInteger count) {
        int bits = count.subtract(BigInteger.ONE).bitLength();
        byte[] bytes = new byte[(bits - 1) / Byte.SIZE + 1];
        int highBits = (bits - 1) % Byte.SIZE + 1;
        BigInteger index;
        do {
            preview.nextBytes(bytes);
            bytes[0] &= (byte) ((1 << highBits) - 1);
            index = new BigInteger(1, bytes);
        } while (index.compareTo(count) >= 0);
        return index;
    }

    public synchronized <T> T choose(List<T> values) {
        if (values.isEmpty()) throw new IllegalArgumentException("Cannot choose from empty list");
        return values.get(random.nextInt(values.size()));
    }

    public synchronized boolean chance(double probability) {
        return random.nextDouble() < probability;
    }

    public synchronized long nextLong() {
        return random.nextLong();
    }

    public synchronized int betweenInclusive(int minInclusive, int maxInclusive) {
        if (minInclusive > maxInclusive) {
            throw new IllegalArgumentException("Minimum exceeds maximum");
        }
        return minInclusive + random.nextInt(maxInclusive - minInclusive + 1);
    }

    public synchronized long betweenInclusive(long minInclusive, long maxInclusive) {
        if (minInclusive > maxInclusive) throw new IllegalArgumentException("Minimum exceeds maximum");
        if (minInclusive == maxInclusive) return minInclusive;
        long range = maxInclusive - minInclusive + 1;
        if (range > 0) return minInclusive + random.nextLong(range);
        while (true) {
            long candidate = random.nextLong();
            if (candidate >= minInclusive && candidate <= maxInclusive) return candidate;
        }
    }

    public synchronized <T> List<T> shuffled(Collection<T> input) {
        List<T> result = new ArrayList<>(input);
        Collections.shuffle(result, random);
        return result;
    }
}
