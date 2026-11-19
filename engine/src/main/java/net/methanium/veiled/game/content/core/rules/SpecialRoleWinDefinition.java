package net.methanium.veiled.game.content.core.rules;

import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.content.core.abilities.policy.PlagueSchedule;


import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.roles.state.DemagogueProgress;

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

public final class SpecialRoleWinDefinition {
    private SpecialRoleWinDefinition() {}

    public static RoleWinRule win(String ruleId, String roleId,
            net.methanium.veiled.game.mechanics.win.rules.WinRulePredicate predicate, RoleEffectDudPolicy dudPolicy) {
        return new RoleWinRule(ruleId, "win.veiled." + roleId + "." + ruleId,
            WinPriority.ROLE_OVERRIDE, WinRecipient.BAD, predicate, dudPolicy);
    }
}
