package net.methanium.veiled.game.history;

import java.util.UUID;

public record NominationRecord(int round, long tick, UUID nominator, UUID nominee, long nominationId,
        RoleSnapshot nominatorRole, RegistrationSnapshot nominatorRegistration) {
    public NominationRecord(int round, long tick, UUID nominator, UUID nominee, long nominationId) {
        this(round, tick, nominator, nominee, nominationId, null, null);
    }

    public NominationRecord(int round, long tick, UUID nominator, UUID nominee, long nominationId,
            RoleSnapshot nominatorRole) {
        this(round, tick, nominator, nominee, nominationId, nominatorRole, null);
    }
}
