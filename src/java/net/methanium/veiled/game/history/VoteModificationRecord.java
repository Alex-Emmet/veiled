package net.methanium.veiled.game.history;

import java.util.UUID;
import net.methanium.veiled.game.meeting.EffectiveVoteState;

public record VoteModificationRecord(int round, long nominationId, UUID voter, String modifierId,
        EffectiveVoteState input, EffectiveVoteState output) {}
