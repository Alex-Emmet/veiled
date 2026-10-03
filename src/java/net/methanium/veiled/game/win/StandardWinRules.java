package net.methanium.veiled.game.win;

import java.util.List;
import java.util.Set;

import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public final class StandardWinRules {
    public static final String GOOD_NO_INSTIGATOR_ID = "standard_good_no_instigator";
    public static final String BAD_FINAL_THREE_ID = "standard_bad_final_three";

    public static final RoleWinRule GOOD_NO_INSTIGATOR = new RoleWinRule(
        GOOD_NO_INSTIGATOR_ID, "win.veiled.good.no_instigator", WinPriority.STANDARD,
        WinRecipient.OWNER_TEAM, context -> !context.hasLivingArchetype(RoleArchetype.INSTIGATOR));

    public static final GlobalWinRule GOOD_NO_INSTIGATOR_GLOBAL = new GlobalWinRule(
        GOOD_NO_INSTIGATOR_ID, "win.veiled.good.no_instigator", WinPriority.STANDARD,
        Team.GOOD, session -> session.players().stream().noneMatch(player -> player.alive()
            && player.role().definition().archetype() == RoleArchetype.INSTIGATOR));

    public static final RoleWinRule BAD_FINAL_THREE = new RoleWinRule(
        BAD_FINAL_THREE_ID, "win.veiled.bad.final_three", WinPriority.STANDARD,
        WinRecipient.OWNER_TEAM, context -> context.hasLivingArchetype(RoleArchetype.INSTIGATOR)
            && context.livingPlayers() <= 3);

    public static final GlobalWinRule BAD_FINAL_THREE_GLOBAL = new GlobalWinRule(
        BAD_FINAL_THREE_ID, "win.veiled.bad.final_three", WinPriority.STANDARD,
        Team.BAD, session -> session.players().stream().anyMatch(player -> player.alive()
            && player.role().definition().archetype() == RoleArchetype.INSTIGATOR)
            && session.players().stream().filter(net.methanium.veiled.game.player.GamePlayer::alive).count() <= 3);

    public static final WinSuppressionRule MAYOR_FINAL_THREE_HOLD = new WinSuppressionRule(
        "mayor_final_three_hold", Set.of(BAD_FINAL_THREE_ID), context -> context.owner().alive()
            && context.livingPlayers() == 3
            && !context.session().ledger().hasMeetingRecord(context.session().round()));

    public static final RoleWinRule MAYOR_NO_EXECUTION = new RoleWinRule(
        "mayor_no_execution", "win.veiled.mayor.no_execution", WinPriority.ROLE_OVERRIDE,
        WinRecipient.OWNER_TEAM, context -> context.owner().alive() && context.livingPlayers() == 3
            && context.session().ledger().meetingInRound(context.session().round()).isPresent()
            && !context.session().ledger().hadSuccessfulExecution(context.session().round()));

    public static final RoleWinRule SAINT_EXECUTED = new RoleWinRule(
        "saint_executed", "win.veiled.saint.executed", WinPriority.ROLE_OVERRIDE,
        WinRecipient.OPPOSING_TEAM, context -> context.session().ledger().executions().stream()
            .anyMatch(record -> record.died() && record.player().equals(context.owner().id())));

    private StandardWinRules() {}

    public static List<GlobalWinRule> globalRules() {
        return List.of(GOOD_NO_INSTIGATOR_GLOBAL, BAD_FINAL_THREE_GLOBAL);
    }
}
