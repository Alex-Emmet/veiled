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

public final class PlagueSchedule {
    private PlagueSchedule() {}

    public static boolean infectionNight(AbilityAvailabilityContext context) {
        int start = context.actor().role().memory().getOrDefault(CoreMemoryKeys.PLAGUE_START_ROUND, 0);
        int offset = context.session().round() - start;
        if (offset < 0) return false;
        int interval = context.session().matchParameters().roleRules().get(
            net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL);
        return interval == 0 ? offset == 0 : offset % interval == 0;
    }

    public static int firstAvailableNightRound(GameSession session) {
        return session.phase() == MatchPhase.NIGHT_RESOLUTION ? session.round() + 1 : session.round();
    }
}
