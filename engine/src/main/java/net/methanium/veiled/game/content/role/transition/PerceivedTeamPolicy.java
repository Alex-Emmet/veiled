package net.methanium.veiled.game.content.role.transition;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import net.methanium.veiled.game.participant.player.GamePlayer;

public final class PerceivedTeamPolicy {
    private PerceivedTeamPolicy() {}

    public static boolean isRevealedAccomplice(GamePlayer player) {
        return player.role() != null && player.effectiveTeam() == Team.BAD
            && (player.role().definition().archetype() == RoleArchetype.ACCOMPLICE
                || RoleFamilies.GOON.contains(player.role().definition().id()));
    }
}
