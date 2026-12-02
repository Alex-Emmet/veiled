package net.methanium.veiled.game.mechanics.win.rules;

import net.methanium.veiled.game.mechanics.win.model.*;

import java.util.List;

import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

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
        WinRecipient.OWNER_TEAM, context -> context.owner().alive()
            && context.role().archetype() == RoleArchetype.INSTIGATOR
            && context.livingPlayers() <= 3);

    public static final RoleWinRule SAINT_EXECUTED = new RoleWinRule(
        "saint_executed", "win.veiled.saint.executed", WinPriority.ROLE_OVERRIDE,
        WinRecipient.BAD, context -> context.owner().role().memory()
            .getOrDefault(CoreMemoryKeys.SAINT_EXECUTION_QUALIFIED, false), RoleEffectDudPolicy.UNAFFECTED);

    private StandardWinRules() {}

    public static List<GlobalWinRule> globalRules() {
        return List.of(GOOD_NO_INSTIGATOR_GLOBAL);
    }
}
