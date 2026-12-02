package net.methanium.veiled.game.content.core.rules;

import static net.methanium.veiled.game.content.core.rules.SpecialRoleWinDefinition.win;

import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.content.core.abilities.policy.DevourerTargets;


import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import net.methanium.veiled.game.content.core.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.setup.RoleSetupHook;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy;
import net.methanium.veiled.game.mechanics.win.rules.RoleWinRule;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;
import net.methanium.veiled.game.mechanics.win.model.WinRecipient;

public final class SourceLifeWins {
    private SourceLifeWins() {}

    public static RoleWinRule devourerWin() {
        return win("devourer_threshold", "devourer", context -> context.owner().alive()
            && DevourerTargets.livingDevouredBy(context.session(), context.owner())
                >= context.session().matchParameters().roleRules().get(
                    net.methanium.veiled.config.role.CoreRoleRuleSettings.DEVOURER_WIN_THRESHOLD), RoleEffectDudPolicy.AFFECTED_BY_DUD);
    }

    public static RoleWinRule plagueWin() {
        return win("plaguebearer_infection", "plaguebearer", context -> {
            if (!context.owner().alive()) return false;
            var livingNonEvil = context.session().players().stream()
                .filter(net.methanium.veiled.game.participant.player.GamePlayer::alive)
                .filter(player -> player.effectiveTeam() != Team.BAD).toList();
            return !livingNonEvil.isEmpty() && livingNonEvil.stream().allMatch(player ->
                context.session().statuses().find(player, CoreStatuses.PLAGUE_INFECTED,
                    context.owner().id()).isPresent());
        }, RoleEffectDudPolicy.AFFECTED_BY_DUD);
    }

    public static RoleWinRule turncoatWin() {
        return win("turncoat_execution", "turncoat", context -> context.owner().role().memory()
            .get(CoreMemoryKeys.TURNCOAT_OWNER_LIFE).filter(life -> life.sameLivingLife(context.owner())).isPresent()
            && context.owner().role().memory().getOrDefault(CoreMemoryKeys.TURNCOAT_EXECUTION_QUALIFIED, false), RoleEffectDudPolicy.UNAFFECTED);
    }

}
