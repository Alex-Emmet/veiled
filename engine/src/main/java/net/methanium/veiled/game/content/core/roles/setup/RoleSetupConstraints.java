package net.methanium.veiled.game.content.core.roles.setup;

import net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters;

import java.util.Set;

import net.methanium.veiled.game.mechanics.win.rules.RoleWinRule;
import net.methanium.veiled.game.mechanics.win.rules.StandardWinRules;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;
import net.methanium.veiled.game.mechanics.win.model.WinRecipient;
import net.methanium.veiled.game.mechanics.win.rules.WinSuppressionRule;

public final class RoleSetupConstraints {
    private RoleSetupConstraints() {}

    public static net.methanium.veiled.game.content.role.setup.RoleSetupConstraint snitchClaims() {
        return context -> {
            long absentGood = context.configuration().possibleRoleIds().stream().map(context.content()::role)
                .filter(role -> role.team() == net.methanium.veiled.game.content.role.definition.Team.GOOD)
                .filter(role -> !context.roster().containsRole(role.id())).count();
            long required = CoreRoleParameters.SNITCH_SAFE_CLAIM_COUNT
                + context.roster().selectedRoles().stream().filter(role -> role.id().equals("drunk") || role.id().equals("mummer")).count();
            return absentGood >= required ? java.util.Optional.empty()
                : java.util.Optional.of("Not enough absent Good roles for Snitch claims after reserving apparent identities.");
        };
    }

    public static net.methanium.veiled.game.content.role.setup.RoleSetupConstraint lookoutRolePool() {
        return context -> {
            var roles = context.configuration().possibleRoleIds().stream().map(context.content()::role).toList();
            boolean good = roles.stream().anyMatch(role -> role.team() == net.methanium.veiled.game.content.role.definition.Team.GOOD);
            boolean bad = roles.stream().anyMatch(role -> role.team() == net.methanium.veiled.game.content.role.definition.Team.BAD);
            return roles.size() >= 3 && good && bad ? java.util.Optional.empty()
                : java.util.Optional.of("Lookout requires at least three possible roles including Good and Bad.");
        };
    }}
