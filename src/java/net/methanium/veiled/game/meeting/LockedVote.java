package net.methanium.veiled.game.meeting;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.history.RegistrationSnapshot;
import net.methanium.veiled.game.history.RoleSnapshot;

public record LockedVote(UUID voter, VoteIntent intent, boolean aliveAtLock, boolean baseYes,
        boolean consumedDeadYes, long sequence, RoleSnapshot roleSnapshot,
        RegistrationSnapshot registrationSnapshot, List<VoteModifierSnapshot> modifierSnapshots, BaseVoteCause baseCause) {
    public LockedVote {
        modifierSnapshots = List.copyOf(modifierSnapshots);
    }
    public LockedVote(UUID voter, VoteIntent intent, boolean aliveAtLock, boolean baseYes,
            boolean consumedDeadYes, long sequence, RoleSnapshot roleSnapshot,
            RegistrationSnapshot registrationSnapshot, List<VoteModifierSnapshot> modifierSnapshots) {
        this(voter, intent, aliveAtLock, baseYes, consumedDeadYes, sequence, roleSnapshot, registrationSnapshot,
            modifierSnapshots, intent == VoteIntent.NO ? BaseVoteCause.SHOWN_NO
                : consumedDeadYes ? BaseVoteCause.GHOST_VOTE_SPENT
                : baseYes ? BaseVoteCause.LIVING_VOTE : BaseVoteCause.NO_GHOST_VOTES);
    }
}
