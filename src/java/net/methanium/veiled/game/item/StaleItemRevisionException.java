package net.methanium.veiled.game.item;

import java.util.UUID;

public final class StaleItemRevisionException extends IllegalStateException {
    public StaleItemRevisionException(UUID itemId) {
        super("Stale item revision: " + itemId);
    }
}
