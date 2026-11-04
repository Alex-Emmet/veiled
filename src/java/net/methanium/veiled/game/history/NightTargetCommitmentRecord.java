package net.methanium.veiled.game.history;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import net.methanium.veiled.game.role.Team;

public record NightTargetCommitmentRecord(
        int round,
        UUID actor,
        String abilityId,
        Team actingTeam,
        List<UUID> targets
) {
    public NightTargetCommitmentRecord {
        Objects.requireNonNull(actor);
        Objects.requireNonNull(abilityId);
        Objects.requireNonNull(actingTeam);
        targets = List.copyOf(targets);

        if (targets.isEmpty()) {
            throw new IllegalArgumentException("Night target commitment requires targets");
        }
    }
}
