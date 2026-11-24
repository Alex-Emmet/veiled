package net.methanium.veiled.presentation.recap.model;

import net.methanium.veiled.game.content.role.definition.Team;

public enum PersonalResult {
    WIN, LOSS, NO_CONTEST, OBSERVER;

    public static PersonalResult forTeams(Team player, Team winner) {
        if (player == Team.NEUTRAL || winner == Team.NEUTRAL) return NO_CONTEST;
        return player == winner ? WIN : LOSS;
    }
}
