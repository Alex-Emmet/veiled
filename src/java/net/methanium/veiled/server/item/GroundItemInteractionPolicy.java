package net.methanium.veiled.server.item;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ObserverInteractionPolicy;
import net.minecraft.server.level.ServerPlayer;

public final class GroundItemInteractionPolicy {
    private GroundItemInteractionPolicy() {}

    public static boolean canInteract(GameManager manager, GameSession session, ServerPlayer player) {
        if (manager == null || session == null || !manager.isActiveMatchLevel(player.level())
                || !ObserverInteractionPolicy.mayInteract(player, manager) || player.isSpectator()) return false;
        var participant = session.findPlayer(player.getUUID());
        return participant != null && participant.alive() && session.phase() == MatchPhase.FREE_DAY;
    }
}
