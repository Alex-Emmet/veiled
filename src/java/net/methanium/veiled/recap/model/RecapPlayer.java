package net.methanium.veiled.recap.model;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.role.Team;

public record RecapPlayer(UUID id, String name, int seat, String startingRoleId,
        String finalRoleId, Team finalTeam, boolean alive, PersonalResult result) {
    public RecapPlayer {
        Objects.requireNonNull(id); Objects.requireNonNull(name); Objects.requireNonNull(startingRoleId);
        Objects.requireNonNull(finalRoleId); Objects.requireNonNull(finalTeam); Objects.requireNonNull(result);
    }
}
