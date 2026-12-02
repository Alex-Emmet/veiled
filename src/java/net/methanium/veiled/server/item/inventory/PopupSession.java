package net.methanium.veiled.server.item.inventory;

import net.methanium.veiled.server.item.*;

import java.util.UUID;

public record PopupSession(UUID sessionId, UUID sourceItemId, int sourceMenuSlot, int page, long generation) {
    public PopupSession {
        if (sessionId == null || sourceItemId == null || sourceMenuSlot < 0 || page < 0 || generation < 0) {
            throw new IllegalArgumentException("Invalid popup session");
        }
    }
}
