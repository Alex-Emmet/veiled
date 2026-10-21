package net.methanium.veiled.navigation;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.map.PositionKind;

public final class NavigationGuidancePolicy {
    private NavigationGuidancePolicy() {}
    public static boolean permitted(MatchPhase phase) {
        return phase == MatchPhase.MEETING || phase == MatchPhase.RETURN_HOME;
    }
    public static boolean active(PositionKind kind, MatchPhase phase) {
        return switch (kind) {
            case HOUSE -> phase == MatchPhase.RETURN_HOME;
            case MEETING_SEAT, EXECUTION_SLOT -> phase == MatchPhase.MEETING;
            case FREE -> false;
        };
    }
}
