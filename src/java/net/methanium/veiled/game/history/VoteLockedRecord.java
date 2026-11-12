package net.methanium.veiled.game.history;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.meeting.BaseVoteCause;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.meeting.VoteChangeCause;

public record VoteLockedRecord(long nominationId, UUID voter, VoteIntent shown, boolean aliveAtLock,
        boolean baseYes, boolean consumedDeadYes, BaseVoteCause baseCause, long sequence,
        RoleSnapshot role, RegistrationSnapshot registration, List<String> modifierIds, VoteChangeCause baseCauseSource) {
    public VoteLockedRecord { modifierIds = List.copyOf(modifierIds); }
}
