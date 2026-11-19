package net.methanium.veiled.game.history.meeting;

import java.util.UUID;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;

public record VoteModificationRecord(int round, long nominationId, UUID voter, String modifierId,
        EffectiveVoteState input, EffectiveVoteState output) implements net.methanium.veiled.game.history.HistoryFact {}
