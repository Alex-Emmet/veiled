package net.methanium.veiled.client.session;

import java.util.OptionalLong;
import java.util.Objects;

public record CountdownProjection(OptionalLong remainingAtSample, long sampledClientTick, boolean paused) {
    public CountdownProjection {
        Objects.requireNonNull(remainingAtSample);
        if (remainingAtSample.isPresent() && remainingAtSample.getAsLong() < 0)
            throw new IllegalArgumentException("Negative countdown");
    }

    public static CountdownProjection sample(long remaining, long tick, boolean paused) {
        return new CountdownProjection(remaining < 0 ? OptionalLong.empty() : OptionalLong.of(remaining), tick, paused);
    }

    public long remaining(long tick) {
        if (remainingAtSample.isEmpty()) return -1;
        return paused ? remainingAtSample.getAsLong()
            : Math.max(0, remainingAtSample.getAsLong() - Math.max(0, tick - sampledClientTick));
    }
}
