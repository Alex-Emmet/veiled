package net.methanium.veiled.game.history;

import java.util.UUID;

public record NominationRecord(int round, long tick, UUID nominator, UUID nominee, long sequence,
        RoleSnapshot nominatorRole, RegistrationSnapshot nominatorRegistration) {
    public NominationRecord(int round, long tick, UUID nominator, UUID nominee, long sequence) {
        this(round, tick, nominator, nominee, sequence, null, null);
    }

    public NominationRecord(int round, long tick, UUID nominator, UUID nominee, long sequence,
            RoleSnapshot nominatorRole) {
        this(round, tick, nominator, nominee, sequence, nominatorRole, null);
    }
}
