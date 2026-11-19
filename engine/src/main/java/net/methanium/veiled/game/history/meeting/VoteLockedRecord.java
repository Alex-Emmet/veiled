package net.methanium.veiled.game.history.meeting;

import net.methanium.veiled.game.history.information.RegistrationSnapshot;
import net.methanium.veiled.game.history.role.RoleSnapshot;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteChangeCause;

public record VoteLockedRecord(long nominationId, UUID voter, VoteIntent shown, boolean aliveAtLock,
        boolean baseYes, boolean consumedDeadYes, BaseVoteCause baseCause, long sequence,
        RoleSnapshot role, RegistrationSnapshot registration, List<String> modifierIds, VoteChangeCause baseCauseSource) implements net.methanium.veiled.game.history.HistoryFact {
    public VoteLockedRecord { modifierIds = List.copyOf(modifierIds); }
}
