package net.methanium.veiled.journal;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.MatchPhase;

public final class NarrativeVocabulary {
    private NarrativeVocabulary() {}

    public static String deathCause(DeathCause cause) {
        return switch (cause) {
            case NIGHT_KILL -> "a night kill";
            case EXECUTION -> "execution";
            case ABILITY -> "an ability";
        };
    }

    public static String phase(MatchPhase phase) {
        return switch (phase) {
            case STARTING -> "setup";
            case MORNING -> "morning";
            case FREE_DAY -> "day";
            case MEETING -> "meeting";
            case RETURN_HOME -> "return home";
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> "night";
            case GAME_END -> "game end";
        };
    }
}
