package net.methanium.veiled.game.schedule;

import java.util.UUID;
import net.methanium.veiled.game.death.DeathRequest;

public record ScheduledDeath(UUID commitmentId, PhaseOccurrence due, PhaseOccurrence origin,
        DeathRequest request) implements MatchCommitment {}
