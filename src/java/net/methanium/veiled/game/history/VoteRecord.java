package net.methanium.veiled.game.history;

import java.util.UUID;

import net.methanium.veiled.game.meeting.VoteIntent;

public record VoteRecord(int round, long nominationId, UUID nominee, UUID voter, VoteIntent lockedIntent,
        boolean aliveAtLock, boolean consumedDeadYes, boolean baseYes, boolean effectiveYes,
    RoleSnapshot voterRole, RegistrationSnapshot voterRegistration) {
    public VoteRecord(int round, UUID nominee, UUID voter, VoteIntent lockedIntent,
            boolean aliveAtLock, boolean consumedDeadYes, boolean baseYes, boolean effectiveYes,
            RoleSnapshot voterRole, RegistrationSnapshot voterRegistration) {
        this(round, 0, nominee, voter, lockedIntent, aliveAtLock, consumedDeadYes, baseYes, effectiveYes,
            voterRole, voterRegistration);
    }
    public VoteRecord(int round, UUID nominee, UUID voter, VoteIntent lockedIntent,
            boolean baseYes, boolean effectiveYes, RoleSnapshot voterRole, RegistrationSnapshot voterRegistration) {
        this(round, 0, nominee, voter, lockedIntent, true, false, baseYes, effectiveYes, voterRole, voterRegistration);
    }

    public VoteRecord(int round, UUID nominee, UUID voter, VoteIntent lockedIntent,
            boolean baseYes, boolean effectiveYes) {
        this(round, 0, nominee, voter, lockedIntent, true, false, baseYes, effectiveYes, null, null);
    }

    public VoteRecord(int round, UUID nominee, UUID voter, VoteIntent lockedIntent,
            boolean baseYes, boolean effectiveYes, RoleSnapshot voterRole) {
        this(round, 0, nominee, voter, lockedIntent, true, false, baseYes, effectiveYes, voterRole, null);
    }
}
