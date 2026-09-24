package net.methanium.veiled.game.meeting;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.history.RegistrationSnapshot;
import net.methanium.veiled.game.history.RoleSnapshot;

public record LockedVote(UUID voter, VoteIntent intent, boolean aliveAtLock, boolean baseYes,
        boolean consumedDeadYes, long sequence, RoleSnapshot roleSnapshot,
        RegistrationSnapshot registrationSnapshot, List<VoteModifierSnapshot> modifierSnapshots) {
    public LockedVote {
        modifierSnapshots = List.copyOf(modifierSnapshots);
    }
}
