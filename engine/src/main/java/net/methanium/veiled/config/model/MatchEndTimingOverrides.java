package net.methanium.veiled.config.model;

public record MatchEndTimingOverrides(Long resultHoldTicks, Long titleLeadTicks, Long entryGapTicks, Long finalHoldTicks) {
    public MatchEndTiming resolve(MatchEndTiming defaults) {
        return new MatchEndTiming(resultHoldTicks == null ? defaults.resultHoldTicks() : resultHoldTicks,
            titleLeadTicks == null ? defaults.titleLeadTicks() : titleLeadTicks,
            entryGapTicks == null ? defaults.entryGapTicks() : entryGapTicks,
            finalHoldTicks == null ? defaults.finalHoldTicks() : finalHoldTicks);
    }
    public static MatchEndTimingOverrides all(MatchEndTiming timing) {
        return new MatchEndTimingOverrides(timing.resultHoldTicks(), timing.titleLeadTicks(), timing.entryGapTicks(), timing.finalHoldTicks());
    }
}
