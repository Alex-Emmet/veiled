package net.methanium.veiled.game.core;

import net.methanium.veiled.game.win.RoleWinRule;
import net.methanium.veiled.game.win.WinPriority;
import net.methanium.veiled.game.win.WinRecipient;

final class CoreAdditionalRoleRules {
    private CoreAdditionalRoleRules() {}

    static net.methanium.veiled.game.role.RoleSetupConstraint snitchClaims() {
        return context -> {
            long absentGood = context.configuration().possibleRoleIds().stream().map(context.content()::role)
                .filter(role -> role.team() == net.methanium.veiled.game.role.Team.GOOD)
                .filter(role -> !context.roster().containsRole(role.id())).count();
            long required = CoreRoleParameters.SNITCH_SAFE_CLAIM_COUNT
                + (context.roster().containsRole("drunk") ? 1L : 0L);
            return absentGood >= required ? java.util.Optional.empty()
                : java.util.Optional.of("Not enough absent Good roles for Snitch claims after reserving the Drunk's apparent identity.");
        };
    }

    static final RoleWinRule GENERAL_WIN = new RoleWinRule("general_deadline",
        "win.veiled.general.deadline", WinPriority.ABSOLUTE, WinRecipient.BAD, context -> {
            int deadline = context.session().matchParameters().generalDeadlineDay();
            return context.owner().alive() && context.session().round() == deadline
                && context.session().ledger().hasMeetingRecord(deadline);
        });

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
