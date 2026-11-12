package net.methanium.veiled.game.meeting;

public record VoteStateChange(EffectiveVoteState before, EffectiveVoteState after, VoteChangeCause cause) {}
