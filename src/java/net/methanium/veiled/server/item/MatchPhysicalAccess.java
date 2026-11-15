package net.methanium.veiled.server.item;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ObserverInteractionPolicy;
import net.minecraft.server.level.ServerPlayer;

public final class MatchPhysicalAccess {
    private MatchPhysicalAccess() {}

    public static boolean participant(GameManager manager, GameSession session, ServerPlayer player) {
        return manager != null && session != null && player != null
            && !manager.privateWaitingRestricted(player)
            && manager.matchMutationsAllowed(session)
            && manager.isActiveMatchLevel(player.level()) && !player.isSpectator()
            && ObserverInteractionPolicy.mayInteract(player, manager)
            && session.findPlayer(player.getUUID()) != null;
    }

    public static boolean duringFreeDay(GameManager manager, GameSession session, ServerPlayer player) {
        return participant(manager, session, player) && manager.playerInputsAllowed(session) && session.phase() == MatchPhase.FREE_DAY;
    }
    public static boolean mutation(GameManager manager, GameSession session, ServerPlayer player) {
        return participant(manager, session, player) && manager.playerInputsAllowed(session);
    }

    public static boolean canShop(GameManager manager, GameSession session, ServerPlayer player) {
        return participant(manager, session, player)
            && manager.playerInputsAllowed(session)
            && session.phase() != MatchPhase.STARTING
            && session.phase() != MatchPhase.GAME_END;
    }
}
