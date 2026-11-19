package net.methanium.veiled.game.mechanics.win.rules;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;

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
