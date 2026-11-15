package net.methanium.veiled.game.core;

import java.util.List;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.AbilityAvailabilityContext;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRoster;

public final class CoreNextRoleParameters {
    private CoreNextRoleParameters() {}

    public static List<RoleDefinition> hitmanEligibleRoles(RoleRoster roster) {
        return roster.selectedRoles().stream()
            .filter(role -> !role.id().equals("trap_maker"))
            .filter(role -> role.archetype() == RoleArchetype.VILLAGER
                || role.archetype() == RoleArchetype.BURDENER)
            .distinct().toList();
    }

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

    public static long livingDevouredBy(GameSession session, GamePlayer owner) {
        return session.players().stream().filter(GamePlayer::alive)
            .filter(player -> session.statuses().find(player, CoreStatuses.DEVOURED, owner.id()).isPresent()).count();
    }
}
