package net.methanium.veiled.game.history.meeting;

import net.methanium.veiled.game.history.information.ObserverRegistrationSnapshot;
import net.methanium.veiled.game.history.information.RegistrationSnapshot;
import net.methanium.veiled.game.history.role.RoleSnapshot;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;

public record VoteRecord(int round, long nominationId, UUID nominee, UUID voter, VoteIntent lockedIntent,
        boolean aliveAtLock, boolean consumedDeadYes, boolean baseYes, boolean effectiveYes,
        RoleSnapshot voterRole, RegistrationSnapshot voterRegistration,
        List<ObserverRegistrationSnapshot> observerRegistrations) implements net.methanium.veiled.game.history.HistoryFact {
    public VoteRecord { observerRegistrations = observerRegistrations == null ? List.of() : List.copyOf(observerRegistrations); }

    public VoteRecord(int round, long nominationId, UUID nominee, UUID voter, VoteIntent lockedIntent,
            boolean aliveAtLock, boolean consumedDeadYes, boolean baseYes, boolean effectiveYes,
            RoleSnapshot voterRole, RegistrationSnapshot voterRegistration) {
        this(round, nominationId, nominee, voter, lockedIntent, aliveAtLock, consumedDeadYes,
            baseYes, effectiveYes, voterRole, voterRegistration, List.of());
    }

    public VoteRecord(int round, UUID nominee, UUID voter, VoteIntent lockedIntent,
            boolean aliveAtLock, boolean consumedDeadYes, boolean baseYes, boolean effectiveYes,
            RoleSnapshot voterRole, RegistrationSnapshot voterRegistration) {
        this(round, 0, nominee, voter, lockedIntent, aliveAtLock, consumedDeadYes, baseYes, effectiveYes,
            voterRole, voterRegistration, List.of());
    }
    public VoteRecord(int round, UUID nominee, UUID voter, VoteIntent lockedIntent,
            boolean baseYes, boolean effectiveYes, RoleSnapshot voterRole, RegistrationSnapshot voterRegistration) {
        this(round, 0, nominee, voter, lockedIntent, true, false, baseYes, effectiveYes,
            voterRole, voterRegistration, List.of());
    }
    public VoteRecord(int round, UUID nominee, UUID voter, VoteIntent lockedIntent,
            boolean baseYes, boolean effectiveYes) {
        this(round, 0, nominee, voter, lockedIntent, true, false, baseYes, effectiveYes, null, null, List.of());
    }
    public VoteRecord(int round, UUID nominee, UUID voter, VoteIntent lockedIntent,
            boolean baseYes, boolean effectiveYes, RoleSnapshot voterRole) {
        this(round, 0, nominee, voter, lockedIntent, true, false, baseYes, effectiveYes, voterRole, null, List.of());
    }
}
