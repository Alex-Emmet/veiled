package net.methanium.veiled.game.core;

import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;

public final class InstigatorLeadership {
    private InstigatorLeadership() {}
    public static Optional<GamePlayer> startingLeader(GameSession session) {
        return session.playersBySeat().stream().filter(player -> player.role() != null)
            .filter(player -> player.role().startingDefinition().archetype() == RoleArchetype.INSTIGATOR).findFirst();
    }
    public static boolean isStartingLeader(GameSession session, UUID playerId) {
        return startingLeader(session).map(GamePlayer::id).filter(playerId::equals).isPresent();
    }
}
