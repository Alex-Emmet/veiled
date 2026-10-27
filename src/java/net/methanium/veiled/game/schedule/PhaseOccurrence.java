package net.methanium.veiled.game.schedule;

import net.methanium.veiled.game.MatchPhase;

/** Segment and ordinal distinguish multiple voting/discussion occurrences within one meeting. */
public record PhaseOccurrence(int round, MatchPhase phase, String segment, int ordinal) {
    public static PhaseOccurrence morning(int round) { return new PhaseOccurrence(round, MatchPhase.MORNING, "morning", 0); }
    public static PhaseOccurrence lethal(int round) { return new PhaseOccurrence(round, MatchPhase.NIGHT_RESOLUTION, "lethal", 0); }
    public static PhaseOccurrence execution(int round) { return new PhaseOccurrence(round, MatchPhase.MEETING, "execution", 0); }
    public PhaseOccurrence nextDay() { return new PhaseOccurrence(round + 1, phase, segment, ordinal); }
}
