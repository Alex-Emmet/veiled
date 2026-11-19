package net.methanium.veiled.game.mechanics.meeting.voting.state;

public record VoteStateChange(EffectiveVoteState before, EffectiveVoteState after, VoteChangeCause cause) {}
