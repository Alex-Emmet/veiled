package net.methanium.veiled.game.action;

import java.util.UUID;
import net.methanium.veiled.game.role.Team;

public record TeamChangeEffect(UUID source, UUID target, Team team, String reason) {
    public TeamChangeEffect {
        java.util.Objects.requireNonNull(source);
        java.util.Objects.requireNonNull(target);
        java.util.Objects.requireNonNull(team);
        java.util.Objects.requireNonNull(reason);
        if (team == Team.NEUTRAL) throw new IllegalArgumentException("Cannot recruit to Neutral");
    }
}
