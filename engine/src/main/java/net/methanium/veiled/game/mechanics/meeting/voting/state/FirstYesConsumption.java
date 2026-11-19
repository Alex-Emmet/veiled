package net.methanium.veiled.game.mechanics.meeting.voting.state;

public record FirstYesConsumption(int round, long nominationId, FirstYesVoteRule rule) implements net.methanium.veiled.game.history.HistoryFact {}
