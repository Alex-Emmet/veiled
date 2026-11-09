package net.methanium.veiled.game.role;

import net.methanium.veiled.game.player.GamePlayer;

public final class PerceivedTeamPolicy {
    private PerceivedTeamPolicy() {}

    public static boolean isRevealedAccomplice(GamePlayer player) {
        return player.role() != null && player.effectiveTeam() == Team.BAD
            && (player.role().definition().archetype() == RoleArchetype.ACCOMPLICE
                || RoleFamilies.GOON.contains(player.role().definition().id()));
    }
}
