package net.methanium.veiled.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public final class GameRandom {
    private final Random random;

    public GameRandom(long seed) {
        random = new Random(seed);
    }

    public <T> T choose(List<T> values) {
        if (values.isEmpty()) throw new IllegalArgumentException("Cannot choose from empty list");
        return values.get(random.nextInt(values.size()));
    }

    public boolean chance(double probability) {
        return random.nextDouble() < probability;
    }

    public long nextLong() {
        return random.nextLong();
    }

    public int betweenInclusive(int minInclusive, int maxInclusive) {
        if (minInclusive > maxInclusive) {
            throw new IllegalArgumentException("Minimum exceeds maximum");
        }
        return minInclusive + random.nextInt(maxInclusive - minInclusive + 1);
    }

    public <T> List<T> shuffled(Collection<T> input) {
        List<T> result = new ArrayList<>(input);
        Collections.shuffle(result, random);
        return result;
    }
}
