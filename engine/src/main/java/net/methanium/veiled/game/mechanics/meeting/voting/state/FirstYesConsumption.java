package net.methanium.veiled.game.mechanics.meeting.voting.state;

import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;
public record FirstYesConsumption(int round, long nominationId, FirstYesVoteRule rule) implements RuleCommitmentFact {}
