package net.methanium.veiled.game.mechanics.status;

import java.util.Set;

public record StatusDefinition(
    String id,
    String displayTranslationKey,
    StatusExpiry expiry,
    Set<StatusFlag> flags,
    boolean grimoireVisible
) {
    public StatusDefinition {
        flags = Set.copyOf(flags);
    }

    public StatusDefinition(String id, String displayTranslationKey, StatusExpiry expiry, Set<StatusFlag> flags) {
        this(id, displayTranslationKey, expiry, flags, false);
    }

    public StatusDefinition(String id, String displayTranslationKey) {
        this(id, displayTranslationKey, StatusExpiry.AFTER_ROUNDS, Set.of(), false);
    }
}
