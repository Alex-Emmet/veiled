package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.position.PositionKind;

public final class NavigationGuidancePolicy {
    private NavigationGuidancePolicy() {}
    public static boolean permitted(MatchPhase phase) {
        return phase == MatchPhase.MEETING || phase == MatchPhase.RETURN_HOME;
    }
    public static boolean active(PositionKind kind, MatchPhase phase) {
        return switch (kind) {
            case HOUSE -> phase == MatchPhase.RETURN_HOME;
            case MEETING_AREA, MEETING_SEAT, EXECUTION_SLOT -> phase == MatchPhase.MEETING;
            case FREE -> false;
        };
    }
}
