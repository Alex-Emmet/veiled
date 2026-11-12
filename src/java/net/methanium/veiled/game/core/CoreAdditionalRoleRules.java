package net.methanium.veiled.game.core;

import java.util.Set;

import net.methanium.veiled.game.win.RoleWinRule;
import net.methanium.veiled.game.win.StandardWinRules;
import net.methanium.veiled.game.win.WinPriority;
import net.methanium.veiled.game.win.WinRecipient;
import net.methanium.veiled.game.win.WinSuppressionRule;

final class CoreAdditionalRoleRules {
    static final String GENERAL_WIN_ID = "general_deadline";
    static final String MAYOR_NO_EXECUTION_ID = "mayor_no_execution";

    private CoreAdditionalRoleRules() {}

    static net.methanium.veiled.game.role.RoleSetupConstraint snitchClaims() {
        return context -> {
            long absentGood = context.configuration().possibleRoleIds().stream().map(context.content()::role)
                .filter(role -> role.team() == net.methanium.veiled.game.role.Team.GOOD)
                .filter(role -> !context.roster().containsRole(role.id())).count();
            long required = CoreRoleParameters.SNITCH_SAFE_CLAIM_COUNT
                + context.roster().selectedRoles().stream().filter(role -> role.id().equals("drunk") || role.id().equals("mummer")).count();
            return absentGood >= required ? java.util.Optional.empty()
                : java.util.Optional.of("Not enough absent Good roles for Snitch claims after reserving apparent identities.");
        };
    }

    static final RoleWinRule GENERAL_WIN = new RoleWinRule(GENERAL_WIN_ID,
        "win.veiled.general.deadline", WinPriority.HIGHEST_PRECEDENCE, WinRecipient.BAD, context -> {
            int deadline = context.session().matchParameters().generalDeadlineDay();
            return context.owner().alive() && context.session().round() == deadline
                && context.session().ledger().hasMeetingRecord(deadline);
        });

    static final WinSuppressionRule MAYOR_FINAL_THREE_HOLD = new WinSuppressionRule(
        "mayor_final_three_hold", Set.of(StandardWinRules.BAD_FINAL_THREE_ID, GENERAL_WIN_ID),
        context -> context.owner().alive() && context.livingPlayers() == 3
            && !context.session().ledger().hadSuccessfulExecution(context.session().round()));

    static final RoleWinRule MAYOR_NO_EXECUTION = new RoleWinRule(
        MAYOR_NO_EXECUTION_ID, "win.veiled.mayor.no_execution", WinPriority.ROLE_OVERRIDE,
        WinRecipient.OWNER_TEAM, context -> context.owner().alive() && context.livingPlayers() == 3
            && context.session().ledger().meetingInRound(context.session().round()).isPresent()
            && !context.session().ledger().hadSuccessfulExecution(context.session().round()));

    static net.methanium.veiled.game.role.RoleSetupConstraint lookoutRolePool() {
        return context -> {
            var roles = context.configuration().possibleRoleIds().stream().map(context.content()::role).toList();
            boolean good = roles.stream().anyMatch(role -> role.team() == net.methanium.veiled.game.role.Team.GOOD);
            boolean bad = roles.stream().anyMatch(role -> role.team() == net.methanium.veiled.game.role.Team.BAD);
            return roles.size() >= 3 && good && bad ? java.util.Optional.empty()
                : java.util.Optional.of("Lookout requires at least three possible roles including Good and Bad.");
        };
    }
}
