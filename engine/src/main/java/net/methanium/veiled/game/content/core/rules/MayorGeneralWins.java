package net.methanium.veiled.game.content.core.rules;

import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters;

import java.util.Set;

import net.methanium.veiled.game.mechanics.win.rules.RoleWinRule;
import net.methanium.veiled.game.mechanics.win.rules.StandardWinRules;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;
import net.methanium.veiled.game.mechanics.win.model.WinRecipient;
import net.methanium.veiled.game.mechanics.win.rules.WinSuppressionRule;

public final class MayorGeneralWins {
    private MayorGeneralWins() {}

    public static final String GENERAL_WIN_ID = "general_deadline";
    public static final String MAYOR_NO_EXECUTION_ID = "mayor_no_execution";

    public static final RoleWinRule GENERAL_WIN = new RoleWinRule(GENERAL_WIN_ID,
        "win.veiled.general.deadline", WinPriority.HIGHEST_PRECEDENCE, WinRecipient.BAD, context -> {
            int deadline = context.session().matchParameters().generalDeadlineDay();
            return context.owner().alive() && context.session().round() == deadline
                && context.session().ledger().hasMeetingRecord(deadline);
        });

    public static final WinSuppressionRule MAYOR_FINAL_THREE_HOLD = new WinSuppressionRule(
        "mayor_final_three_hold", Set.of(StandardWinRules.BAD_FINAL_THREE_ID, GENERAL_WIN_ID),
        context -> context.owner().alive() && context.livingPlayers() == 3
            && !context.session().ledger().hadSuccessfulExecution(context.session().round()));

    public static final RoleWinRule MAYOR_NO_EXECUTION = new RoleWinRule(
        MAYOR_NO_EXECUTION_ID, "win.veiled.mayor.no_execution", WinPriority.ROLE_OVERRIDE,
        WinRecipient.OWNER_TEAM, context -> context.owner().alive() && context.livingPlayers() == 3
            && context.session().ledger().meetingInRound(context.session().round()).isPresent()
            && !context.session().ledger().hadSuccessfulExecution(context.session().round()));

}
