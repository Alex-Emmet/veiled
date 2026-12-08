package net.methanium.veiled.game.mechanics.schedule;

import java.util.UUID;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;

public record ObservationDelay(UUID source, UUID recipient, int sourceRound) implements RuleCommitmentFact {}
