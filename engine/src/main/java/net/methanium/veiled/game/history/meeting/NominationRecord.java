package net.methanium.veiled.game.history.meeting;

import net.methanium.veiled.game.history.information.RegistrationSnapshot;
import net.methanium.veiled.game.history.role.RoleSnapshot;

import java.util.UUID;

public record NominationRecord(int round, long tick, UUID nominator, UUID nominee, long nominationId,
        RoleSnapshot nominatorRole, RegistrationSnapshot nominatorRegistration) implements net.methanium.veiled.game.history.HistoryFact {
    public NominationRecord(int round, long tick, UUID nominator, UUID nominee, long nominationId) {
        this(round, tick, nominator, nominee, nominationId, null, null);
    }

    public NominationRecord(int round, long tick, UUID nominator, UUID nominee, long nominationId,
            RoleSnapshot nominatorRole) {
        this(round, tick, nominator, nominee, nominationId, nominatorRole, null);
    }
}
