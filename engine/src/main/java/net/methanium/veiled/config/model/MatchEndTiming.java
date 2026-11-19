package net.methanium.veiled.config.model;

public record MatchEndTiming(long resultHoldTicks, long titleLeadTicks, long entryGapTicks, long finalHoldTicks) {
    public MatchEndTiming {
        if (resultHoldTicks < 0 || titleLeadTicks < 0 || entryGapTicks < 0 || finalHoldTicks < 0)
            throw new IllegalArgumentException("Match-end timings must not be negative");
    }
    public static MatchEndTiming defaults() { return new MatchEndTiming(20, 20, 20, 40); }
}
