package net.methanium.veiled.server.item.physical;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.GameManager;
import net.minecraft.server.level.ServerPlayer;

public final class GroundItemInteractionPolicy {
    private GroundItemInteractionPolicy() {}

    public static boolean canInteract(GameManager manager, GameSession session, ServerPlayer player) {
        return MatchPhysicalAccess.mutation(manager, session, player);
    }
}
