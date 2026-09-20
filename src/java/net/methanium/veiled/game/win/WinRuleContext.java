package net.methanium.veiled.game.win;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;

public record WinRuleContext(GameSession session, GamePlayer owner, RoleDefinition role) {
    public long livingPlayers() {
        return session.players().stream().filter(GamePlayer::alive).count();
    }

    public long livingArchetype(RoleArchetype archetype) {
        return session.players().stream().filter(GamePlayer::alive)
            .filter(player -> player.role().definition().archetype() == archetype).count();
    }

    public boolean hasLivingArchetype(RoleArchetype archetype) {
        return livingArchetype(archetype) > 0;
    }
}
