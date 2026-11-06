package net.methanium.veiled.server.item;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ObserverInteractionPolicy;
import net.minecraft.server.level.ServerPlayer;

public final class GroundItemInteractionPolicy {
    private GroundItemInteractionPolicy() {}

    public static boolean canInteract(GameManager manager, GameSession session, ServerPlayer player) {
        return MatchPhysicalAccess.duringFreeDay(manager, session, player);
    }
}
