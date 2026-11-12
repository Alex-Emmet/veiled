package net.methanium.veiled.game.history;

import java.util.UUID;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.Team;

public record HistoricalIdentity(UUID player, int roleGeneration, String actualRoleId,
        String functionalRoleId, String apparentRoleId, Team effectiveTeam) {
    public static HistoricalIdentity from(GamePlayer player) {
        return new HistoricalIdentity(player.id(), player.roleGeneration(), player.role().definition().id(),
            player.role().functionalDefinition().id(), player.role().apparentDefinition().id(), player.effectiveTeam());
    }
}
