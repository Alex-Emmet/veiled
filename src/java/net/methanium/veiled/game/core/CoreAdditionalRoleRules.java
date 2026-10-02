package net.methanium.veiled.game.core;

import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.win.RoleWinRule;
import net.methanium.veiled.game.win.WinPriority;
import net.methanium.veiled.game.win.WinRecipient;

final class CoreAdditionalRoleRules {
    private CoreAdditionalRoleRules() {}

    static final RoleWinRule FEARMONGER_WIN = new RoleWinRule("fearmonger_execution",
        "win.veiled.fearmonger.execution", WinPriority.ROLE_OVERRIDE, WinRecipient.BAD, context -> {
            var owner = context.owner().id();
            return context.session().ledger().executions().stream().anyMatch(execution -> {
                if (execution.nominationId() == null) return false;
                boolean hadActiveMark = context.session().ledger().statusApplications().stream().anyMatch(application ->
                    application.actor().equals(owner)
                        && application.target().equals(execution.player())
                        && application.statusId().equals(CoreStatuses.FEARMONGER_MARK.id())
                        && application.round() + 1 == execution.round());
                if (!hadActiveMark) return false;
                return context.session().ledger().nomination(execution.nominationId())
                    .map(nomination -> nomination.nominator().equals(owner)
                        && nomination.nominee().equals(execution.player())).orElse(false);
            });
        });

    static final RoleWinRule GOBLIN_WIN = new RoleWinRule("goblin_execution",
        "win.veiled.goblin.execution", WinPriority.ROLE_OVERRIDE, WinRecipient.BAD, context ->
            context.owner().role().memory().get(CoreMemoryKeys.GOBLIN_ACTIVE_NOMINATION)
                .map(nominationId -> context.session().ledger().executions().stream().anyMatch(execution ->
                    execution.player().equals(context.owner().id())
                        && nominationId.equals(execution.nominationId())))
                .orElse(false));

    static final RoleWinRule GENERAL_WIN = new RoleWinRule("general_deadline",
        "win.veiled.general.deadline", WinPriority.ABSOLUTE, WinRecipient.BAD, context -> {
            int deadline = context.session().config().generalDayNumber();
            if (deadline == 0) deadline = (int) context.session().ledger().initialPlayers().stream()
                .filter(player -> player.actualRole().archetype() == RoleArchetype.VILLAGER).count();
            return deadline > 0 && context.session().round() >= deadline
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
