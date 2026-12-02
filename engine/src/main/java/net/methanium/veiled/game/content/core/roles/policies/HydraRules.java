package net.methanium.veiled.game.content.core.roles.policies;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;

public final class HydraRules {
    private HydraRules() {}

    public static Optional<GamePlayer> activeHolder(GameSession session) {
        return session.memory().get(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER)
            .map(session::findPlayer)
            .filter(player -> player.role() != null && player.role().definition().id().equals("hydra"));
    }

    public static Optional<GamePlayer> activeLivingHolder(GameSession session) {
        return activeHolder(session).filter(GamePlayer::alive);
    }

    public static boolean isActiveHolder(GameSession session, UUID player) {
        return activeHolder(session).map(GamePlayer::id).filter(player::equals).isPresent();
    }

    public static List<GamePlayer> livingAccomplices(GameSession session) {
        return session.playersBySeat().stream().filter(GamePlayer::alive)
            .filter(player -> player.role() != null)
            .filter(player -> player.role().definition().archetype() == RoleArchetype.ACCOMPLICE)
            .toList();
    }
}
