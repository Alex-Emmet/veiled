package net.methanium.veiled.game.mechanics.schedule;

import net.methanium.veiled.game.mechanics.death.model.*;

import java.util.UUID;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;

public record ScheduledDeath(UUID commitmentId, PhaseOccurrence due, PhaseOccurrence origin,
        DeathRequest request) implements MatchCommitment , net.methanium.veiled.game.history.HistoryFact {}
