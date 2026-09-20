package net.methanium.veiled.game.status;

import java.util.Set;

public record StatusDefinition(
    String id,
    String displayTranslationKey,
    StatusExpiry expiry,
    Set<StatusFlag> flags
) {
    public StatusDefinition(String id, String displayTranslationKey) {
        this(id, displayTranslationKey, StatusExpiry.AFTER_ROUNDS, Set.of());
    }
}
