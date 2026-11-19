package net.methanium.veiled.game.session.ending;

public record MatchEndSchedule(long titleOffset, long firstEntryOffset, long entryGapTicks,
        int entryCount, long lastRevealOffset, long durationTicks) {
    public MatchEndSchedule {
        if (titleOffset < 0 || firstEntryOffset < titleOffset || entryGapTicks < 0 || entryCount < 0
                || lastRevealOffset < titleOffset || durationTicks < lastRevealOffset)
            throw new IllegalArgumentException("Invalid match-end schedule");
        long expected = entryCount == 0 ? titleOffset : Math.addExact(firstEntryOffset,
            Math.multiplyExact(entryCount - 1L, entryGapTicks));
        if (expected != lastRevealOffset || entryCount == 0 && firstEntryOffset != titleOffset)
            throw new IllegalArgumentException("Inconsistent match-end schedule");
    }

    public static MatchEndSchedule create(long minimumTicks, long resultHoldTicks, long titleLeadTicks,
            long entryGapTicks, long finalHoldTicks, int entryCount) {
        if (minimumTicks < 0 || resultHoldTicks < 0 || titleLeadTicks < 0 || entryGapTicks < 0
                || finalHoldTicks < 0 || entryCount < 0) throw new IllegalArgumentException("Negative match-end timing");
        long first = entryCount == 0 ? resultHoldTicks : Math.addExact(resultHoldTicks, titleLeadTicks);
        long last = entryCount == 0 ? resultHoldTicks : Math.addExact(first, Math.multiplyExact(entryCount - 1L, entryGapTicks));
        return new MatchEndSchedule(resultHoldTicks, first, entryGapTicks, entryCount, last,
            Math.max(minimumTicks, Math.addExact(last, finalHoldTicks)));
    }

    public int visibleEntries(long elapsedTicks) {
        if (entryCount == 0 || elapsedTicks < firstEntryOffset) return 0;
        if (entryGapTicks == 0) return entryCount;
        long reached = (elapsedTicks - firstEntryOffset) / entryGapTicks;
        return reached >= entryCount - 1L ? entryCount : (int) reached + 1;
    }
}
