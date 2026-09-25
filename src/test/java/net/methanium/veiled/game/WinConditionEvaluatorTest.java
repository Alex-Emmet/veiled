package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.game.development.DevelopmentAbilities;
import net.methanium.veiled.game.development.DevelopmentRoles;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.history.MeetingRecord;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.win.RoleWinRule;
import net.methanium.veiled.game.win.StandardWinRules;
import net.methanium.veiled.game.win.WinConditionEvaluator;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;

class WinConditionEvaluatorTest {
    @BeforeEach
    void setup() {
        DevelopmentAbilities.initialize();
        DevelopmentRoles.initialize();
    }

    @Test
    void noLivingInstigatorGivesGoodVictory() {
        GameSession session = session(3);
        assign(session, goodRole("good", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of()));

        var outcome = new WinConditionEvaluator(session).evaluate().orElseThrow();

        assertEquals(Team.GOOD, outcome.winningTeam());
        assertEquals(StandardWinRules.GOOD_NO_INSTIGATOR_ID, outcome.ruleId());
    }

    @Test
    void livingInstigatorWithThreePlayersGivesBadVictory() {
        GameSession session = session(3);
        List<net.methanium.veiled.game.player.GamePlayer> players = session.players();
        players.get(0).setRole(new RoleInstance(badRole("instigator")));
        players.get(1).setRole(new RoleInstance(goodRole("good_a", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        players.get(2).setRole(new RoleInstance(goodRole("good_b", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));

        var outcome = new WinConditionEvaluator(session).evaluate().orElseThrow();

        assertEquals(Team.BAD, outcome.winningTeam());
        assertEquals(StandardWinRules.BAD_FINAL_THREE_ID, outcome.ruleId());
    }

    @Test
    void mayorSuppressesBadFinalThreeBeforeCompletedMeeting() {
        GameSession session = session(3);
        List<net.methanium.veiled.game.player.GamePlayer> players = session.players();
        players.get(0).setRole(new RoleInstance(badRole("instigator")));
        players.get(1).setRole(new RoleInstance(mayorRole(false)));
        players.get(2).setRole(new RoleInstance(goodRole("good", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));

        assertTrue(new WinConditionEvaluator(session).evaluate().isEmpty());
    }

    @Test
    void mayorWinsWhenMeetingHadNoExecution() {
        GameSession session = session(3);
        List<net.methanium.veiled.game.player.GamePlayer> players = session.players();
        players.get(0).setRole(new RoleInstance(badRole("instigator")));
        players.get(1).setRole(new RoleInstance(mayorRole(true)));
        players.get(2).setRole(new RoleInstance(goodRole("good", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        session.ledger().meeting(new MeetingRecord(session.round(), 0));

        var outcome = new WinConditionEvaluator(session).evaluate().orElseThrow();

        assertEquals(Team.GOOD, outcome.winningTeam());
        assertEquals("mayor_no_execution", outcome.ruleId());
    }

    @Test
    void saintExecutionOverridesGoodVictory() {
        GameSession session = session(3);
        List<net.methanium.veiled.game.player.GamePlayer> players = session.players();
        players.get(0).setRole(new RoleInstance(saintRole()));
        players.get(1).setRole(new RoleInstance(goodRole("good_a", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        players.get(2).setRole(new RoleInstance(goodRole("good_b", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        players.get(0).markDead();
        session.ledger().execution(new ExecutionRecord(1, 0, players.get(0).id()));

        var outcome = new WinConditionEvaluator(session).evaluate().orElseThrow();

        assertEquals(Team.BAD, outcome.winningTeam());
        assertEquals("saint_executed", outcome.ruleId());
    }

    @Test
    void transformedScarletWomanBecomesLivingInstigator() {
        GameSession session = session(4);
        List<net.methanium.veiled.game.player.GamePlayer> players = session.players();
        players.get(0).setRole(new RoleInstance(badRole("dead_instigator")));
        players.get(1).setRole(new RoleInstance(goodRole("scarlet", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        players.get(2).setRole(new RoleInstance(goodRole("good_a", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        players.get(3).setRole(new RoleInstance(goodRole("good_b", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        players.get(0).markDead();

        session.roles().transform(players.get(1).id(), badRole("new_instigator"));

        var outcome = new WinConditionEvaluator(session).evaluate().orElseThrow();

        assertEquals(Team.BAD, outcome.winningTeam());
        assertEquals(StandardWinRules.BAD_FINAL_THREE_ID, outcome.ruleId());
    }

    private static void assign(GameSession session, RoleDefinition role) {
        for (var player : session.players()) player.setRole(new RoleInstance(role));
    }

    private static RoleDefinition goodRole(String id, List<RoleWinRule> wins, List<net.methanium.veiled.game.win.WinSuppressionRule> suppressions) {
        return role(id, Team.GOOD, RoleArchetype.VILLAGER, wins, suppressions);
    }

    private static RoleDefinition badRole(String id) {
        return role(id, Team.BAD, RoleArchetype.INSTIGATOR, List.of(StandardWinRules.BAD_FINAL_THREE), List.of());
    }

    private static RoleDefinition mayorRole(boolean noExecution) {
        List<RoleWinRule> wins = new ArrayList<>();
        if (noExecution) wins.add(StandardWinRules.MAYOR_NO_EXECUTION);
        return role("mayor", Team.GOOD, RoleArchetype.VILLAGER, wins,
            List.of(StandardWinRules.MAYOR_FINAL_THREE_HOLD));
    }

    private static RoleDefinition saintRole() {
        return role("saint", Team.GOOD, RoleArchetype.BURDENER,
            List.of(StandardWinRules.GOOD_NO_INSTIGATOR, StandardWinRules.SAINT_EXECUTED), List.of());
    }

    private static RoleDefinition role(String id, Team team, RoleArchetype archetype,
            List<RoleWinRule> wins, List<net.methanium.veiled.game.win.WinSuppressionRule> suppressions) {
        return new RoleDefinition(id, "", "", team, archetype, List.of(), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, wins, suppressions);
    }

    private static GameSession session(int count) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) ids.add(UUID.randomUUID());

        var preset = new ArchetypePreset("test", Map.of(count, new RosterCounts(count, 0, 0, 0)), Set.of());
<<<<<<< HEAD
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1.0, 1, 1, 1, 1, 1, 1, 1, 1);
=======
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1.0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(count, 0, 0, 0));
        var map = new MapDefinition(2, "test", "test", "minecraft:overworld", null, null,
            List.of(), List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), 0);
        return TestSessionFactory.create(new WaitingConfig(null, "test", config), preset, ids, map, roster);
    }
}
