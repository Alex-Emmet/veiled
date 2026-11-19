package net.methanium.veiled.game.content.core.abilities.policy;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import java.util.List;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;

public final class DevourerTargets {
    private DevourerTargets() {}

    public static long livingDevouredBy(GameSession session, GamePlayer owner) {
        return session.players().stream().filter(GamePlayer::alive)
            .filter(player -> session.statuses().find(player, CoreStatuses.DEVOURED, owner.id()).isPresent()).count();
    }
}
