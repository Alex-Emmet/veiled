package net.methanium.veiled.game.history;

import java.util.UUID;

import net.methanium.veiled.game.meeting.VoteIntent;

public record VoteRecord(int round, UUID nominee, UUID voter, VoteIntent lockedIntent,
        boolean baseYes, boolean effectiveYes, RoleSnapshot voterRole) {
    public VoteRecord(int round, UUID nominee, UUID voter, VoteIntent lockedIntent,
            boolean baseYes, boolean effectiveYes) {
        this(round, nominee, voter, lockedIntent, baseYes, effectiveYes, null);
    }
}
