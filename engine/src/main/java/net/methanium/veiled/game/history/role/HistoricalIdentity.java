package net.methanium.veiled.game.history.role;

import java.util.UUID;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.Team;

public record HistoricalIdentity(UUID player, int roleGeneration, String actualRoleId,
        String functionalRoleId, String apparentRoleId, Team effectiveTeam) implements net.methanium.veiled.game.history.HistoryFact {
    public static HistoricalIdentity from(GamePlayer player) {
        return new HistoricalIdentity(player.id(), player.roleGeneration(), player.role().definition().id(),
            player.role().functionalDefinition().id(), player.role().apparentDefinition().id(), player.effectiveTeam());
    }
}
