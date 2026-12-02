package net.methanium.veiled.game.win;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.game.development.DevelopmentAbilities;
import net.methanium.veiled.game.development.DevelopmentRoles;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.meeting.MeetingRecord;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.win.rules.RoleWinRule;
import net.methanium.veiled.game.mechanics.win.rules.StandardWinRules;
import net.methanium.veiled.game.mechanics.win.rules.WinConditionEvaluator;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;

class WinConditionEvaluatorTest {
    private static GameSession generalWithExecutedChef() {
        var session = atGeneralDeadline("general", "mayor", "chef");
        var victim = session.players().get(2);
        victim.markDead();
        session.ledger().execution(ExecutionRecord.successful(session.round(), 0, victim.id(), null, 1L, null));
        return session;
    }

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
        List<net.methanium.veiled.game.participant.player.GamePlayer> players = session.players();
        PlayerTestAccess.setRole(players.get(0), new RoleInstance(badRole("instigator")));
        PlayerTestAccess.setRole(players.get(1), new RoleInstance(goodRole("good_a", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        PlayerTestAccess.setRole(players.get(2), new RoleInstance(goodRole("good_b", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));

        var outcome = new WinConditionEvaluator(session).evaluate().orElseThrow();

        assertEquals(Team.BAD, outcome.winningTeam());
        assertEquals(StandardWinRules.BAD_FINAL_THREE_ID, outcome.ruleId());
    }

    @Test
    void opposingHighestPriorityClaimsAreRejected() {
        GameSession session = session(4);
        var players = session.players();
        var goodClaim = new RoleWinRule("test_good", "test.good", net.methanium.veiled.game.mechanics.win.model.WinPriority.ROLE_OVERRIDE,
            net.methanium.veiled.game.mechanics.win.model.WinRecipient.GOOD, context -> true,
            net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy.UNAFFECTED);
        var badClaim = new RoleWinRule("test_bad", "test.bad", net.methanium.veiled.game.mechanics.win.model.WinPriority.ROLE_OVERRIDE,
            net.methanium.veiled.game.mechanics.win.model.WinRecipient.BAD, context -> true,
            net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy.UNAFFECTED);
        PlayerTestAccess.setRole(players.get(0), new RoleInstance(role("conflict_good", Team.GOOD, RoleArchetype.VILLAGER,
            List.of(goodClaim), List.of())));
        PlayerTestAccess.setRole(players.get(1), new RoleInstance(role("conflict_bad", Team.BAD, RoleArchetype.ACCOMPLICE,
            List.of(badClaim), List.of())));
        PlayerTestAccess.setRole(players.get(2), new RoleInstance(goodRole("other_good", List.of(), List.of())));
        PlayerTestAccess.setRole(players.get(3), new RoleInstance(goodRole("other_good_2", List.of(), List.of())));

        var exception = assertThrows(net.methanium.veiled.game.mechanics.win.model.WinRuleConflictException.class,
            () -> session.winConditions().evaluate());
        assertEquals(Set.of(Team.GOOD, Team.BAD), exception.claims().stream()
            .map(net.methanium.veiled.game.mechanics.win.model.WinClaim::winningTeam).collect(Collectors.toSet()));
    }

    @Test
    void mayorSuppressesBadFinalThreeBeforeCompletedMeeting() {
        GameSession session = session(3);
        List<net.methanium.veiled.game.participant.player.GamePlayer> players = session.players();
        PlayerTestAccess.setRole(players.get(0), new RoleInstance(badRole("instigator")));
        PlayerTestAccess.setRole(players.get(1), new RoleInstance(mayorRole(false)));
        PlayerTestAccess.setRole(players.get(2), new RoleInstance(goodRole("good", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));

        assertTrue(new WinConditionEvaluator(session).evaluate().isEmpty());
    }

    @Test
    void detailedEvaluationKeepsBlockedClaimAndPreviewsDoNotRecordTrace() {
        GameSession session = session(3);
        var players = session.players();
        PlayerTestAccess.setRole(players.get(0), new RoleInstance(badRole("instigator")));
        PlayerTestAccess.setRole(players.get(1), new RoleInstance(mayorRole(false)));
        PlayerTestAccess.setRole(players.get(2), new RoleInstance(goodRole("good", List.of(), List.of())));
        long before = session.ledger().latestFactId();
        var evaluation = session.winConditions().evaluateDetailed(Set.of());
        assertTrue(evaluation.decision().isEmpty());
        assertEquals(StandardWinRules.BAD_FINAL_THREE_ID, evaluation.blockedClaims().getFirst().claim().ruleId());
        assertEquals(1, evaluation.blockedClaims().getFirst().blockers().size());
        session.winConditions().evaluateIgnoringSuppressions(Set.of());
        assertEquals(before, session.ledger().latestFactId());
        assertFalse(session.checkWinConditions());
        long recorded = session.ledger().latestFactId();
        assertTrue(recorded > before);
        assertFalse(session.checkWinConditions());
        assertEquals(recorded, session.ledger().latestFactId());
    }

    @Test
    void detailedDecisionRetainsSamePriorityCoDeciders() {
        GameSession session = session(4);
        var players = session.players();
        var claim = new RoleWinRule("shared_win", "test.win", net.methanium.veiled.game.mechanics.win.model.WinPriority.ROLE_OVERRIDE,
            net.methanium.veiled.game.mechanics.win.model.WinRecipient.BAD, context -> true,
            net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy.UNAFFECTED);
        PlayerTestAccess.setRole(players.get(0), new RoleInstance(role("first", Team.BAD, RoleArchetype.ACCOMPLICE, List.of(claim), List.of())));
        PlayerTestAccess.setRole(players.get(1), new RoleInstance(role("second", Team.BAD, RoleArchetype.ACCOMPLICE, List.of(claim), List.of())));
        PlayerTestAccess.setRole(players.get(2), new RoleInstance(goodRole("third", List.of(), List.of())));
        PlayerTestAccess.setRole(players.get(3), new RoleInstance(goodRole("fourth", List.of(), List.of())));
        var decision = session.winConditions().evaluateDetailed(Set.of()).decision().orElseThrow();
        assertEquals(2, decision.decisiveClaims().size());
        assertEquals(decision.decisiveClaims().getFirst(), decision.compatibilityPrimary());
        assertEquals(1, decision.lowerPriorityClaims().size());
    }

    @Test
    void mayorWinsWhenMeetingHadNoExecution() {
        GameSession session = session(3);
        List<net.methanium.veiled.game.participant.player.GamePlayer> players = session.players();
        PlayerTestAccess.setRole(players.get(0), new RoleInstance(badRole("instigator")));
        PlayerTestAccess.setRole(players.get(1), new RoleInstance(mayorRole(true)));
        PlayerTestAccess.setRole(players.get(2), new RoleInstance(goodRole("good", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        session.ledger().meeting(new MeetingRecord(session.round(), 0));

        var outcome = new WinConditionEvaluator(session).evaluate().orElseThrow();

        assertEquals(Team.GOOD, outcome.winningTeam());
        assertEquals("mayor_no_execution", outcome.ruleId());
    }

    @Test
    void ledgerExecutionDoesNotQualifySaintWithoutEventResolution() {
        GameSession session = session(3);
        List<net.methanium.veiled.game.participant.player.GamePlayer> players = session.players();
        PlayerTestAccess.setRole(players.get(0), new RoleInstance(saintRole()));
        PlayerTestAccess.setRole(players.get(1), new RoleInstance(goodRole("good_a", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        PlayerTestAccess.setRole(players.get(2), new RoleInstance(goodRole("good_b", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        players.get(0).markDead();
        session.ledger().execution(ExecutionRecord.successful(1, 0, players.get(0).id(),
            new net.methanium.veiled.game.history.role.RoleSnapshot("saint", Team.GOOD, RoleArchetype.BURDENER), 1L, null));

        var outcome = new WinConditionEvaluator(session).evaluate().orElseThrow();

        assertNotEquals("saint_executed", outcome.ruleId());
    }

    @Test
    void mayorWinsAfterPreventedExecutionButNotAfterSuccessfulExecution() {
        GameSession session = session(3);
        var players = session.players();
        PlayerTestAccess.setRole(players.get(0), new RoleInstance(badRole("instigator")));
        PlayerTestAccess.setRole(players.get(1), new RoleInstance(mayorRole(true)));
        PlayerTestAccess.setRole(players.get(2), new RoleInstance(goodRole("good", List.of(), List.of())));
        session.ledger().meeting(new MeetingRecord(session.round(), 1));
        session.ledger().execution(ExecutionRecord.prevented(session.round(), 0, players.get(2).id(), null, null));

        assertEquals("mayor_no_execution", new WinConditionEvaluator(session).evaluate().orElseThrow().ruleId());

        session.ledger().execution(ExecutionRecord.successful(session.round(), 1, players.get(2).id(), null, 1L, null));
        assertEquals(StandardWinRules.BAD_FINAL_THREE_ID,
            new WinConditionEvaluator(session).evaluate().orElseThrow().ruleId());
    }

    @Test
    void saintSurvivingExecutionDoesNotTriggerSaintWin() {
        GameSession session = session(3);
        assign(session, goodRole("good", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of()));
        var saint = session.players().getFirst();
        PlayerTestAccess.setRole(saint, new RoleInstance(saintRole()));
        session.ledger().execution(ExecutionRecord.prevented(session.round(), 0, saint.id(),
            new net.methanium.veiled.game.history.role.RoleSnapshot("saint", Team.GOOD, RoleArchetype.BURDENER), null));

        assertFalse(session.ledger().hadSuccessfulExecution(session.round()));
        assertEquals(StandardWinRules.GOOD_NO_INSTIGATOR_ID,
            new WinConditionEvaluator(session).evaluate().orElseThrow().ruleId());
    }

    @Test
    void devouredSaintDoesNotClaimItsExecutionWin() {
        var session = TestSessionFactory.createConfiguredRoles("saint", "chef", "chef");
        var saint = session.players().getFirst();
        saint.markDead();
        session.ledger().execution(ExecutionRecord.successful(session.round(), 0, saint.id(),
            new net.methanium.veiled.game.history.role.RoleSnapshot("saint", Team.GOOD, RoleArchetype.BURDENER), 1L, null));
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication(
            session.players().get(1).id(), saint.id(), net.methanium.veiled.game.content.core.CoreStatuses.DEVOURED,
            0, new net.methanium.veiled.game.mechanics.status.StatusLifetime.SourceDeath()));

        var outcome = session.winConditions().evaluate().orElseThrow();

        assertEquals(StandardWinRules.GOOD_NO_INSTIGATOR_ID, outcome.ruleId());
    }

    @Test
    void transformedScarletWomanBecomesLivingInstigator() {
        GameSession session = session(4);
        List<net.methanium.veiled.game.participant.player.GamePlayer> players = session.players();
        PlayerTestAccess.setRole(players.get(0), new RoleInstance(badRole("dead_instigator")));
        PlayerTestAccess.setRole(players.get(1), new RoleInstance(goodRole("scarlet", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        PlayerTestAccess.setRole(players.get(2), new RoleInstance(goodRole("good_a", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        PlayerTestAccess.setRole(players.get(3), new RoleInstance(goodRole("good_b", List.of(StandardWinRules.GOOD_NO_INSTIGATOR), List.of())));
        players.get(0).markDead();

        session.roles().transform(players.get(1).id(), session.content().role("imp"));

        var outcome = new WinConditionEvaluator(session).evaluate().orElseThrow();

        assertEquals(Team.BAD, outcome.winningTeam());
        assertEquals(StandardWinRules.BAD_FINAL_THREE_ID, outcome.ruleId());
    }

    @Test
    void generalDoesNotTriggerStandardFinalThreeByItself() {
        var session = TestSessionFactory.createConfiguredRoles("general", "chef", "chef");

        assertTrue(session.winConditions().evaluate().isEmpty());
    }

    @Test
    void livingGeneralDoesNotSuppressAnotherLivingInstigator() {
        var session = TestSessionFactory.createConfiguredRoles("general", "imp", "chef");

        var outcome = session.winConditions().evaluate().orElseThrow();

        assertEquals(Team.BAD, outcome.winningTeam());
        assertEquals(StandardWinRules.BAD_FINAL_THREE_ID, outcome.ruleId());
    }

    @Test
    void deadNormalInstigatorDoesNotProvideFinalThreeForLivingGeneral() {
        var session = TestSessionFactory.createConfiguredRoles("general", "imp", "chef", "chef");
        session.players().get(1).markDead();

        assertTrue(session.winConditions().evaluate().isEmpty());
    }

    @Test
    void generalWinsAtDeadlineWithoutMayorInterference() {
        var session = atGeneralDeadline("general", "chef", "chef");
        assertEquals(session.matchParameters().generalDeadlineDay(), session.round());
        assertTrue(session.winConditions().evaluate().isEmpty());
        session.ledger().meeting(new MeetingRecord(session.round(), 0));

        var outcome = session.winConditions().evaluate().orElseThrow();

        assertEquals(Team.BAD, outcome.winningTeam());
        assertEquals("general_deadline", outcome.ruleId());
    }

    @Test
    void mayorNoExecutionBeatsGeneralOnDeadlineAtFinalThree() {
        var session = atGeneralDeadline("general", "mayor", "chef");
        assertEquals(session.matchParameters().generalDeadlineDay(), session.round());
        assertTrue(session.winConditions().evaluate().isEmpty());
        session.ledger().meeting(new MeetingRecord(session.round(), 0));

        var outcome = session.winConditions().evaluate().orElseThrow();

        assertEquals(Team.GOOD, outcome.winningTeam());
        assertEquals("mayor_no_execution", outcome.ruleId());
    }

    @Test
    void preventedExecutionStillAllowsMayorToBeatGeneral() {
        var session = atGeneralDeadline("general", "mayor", "chef");
        var target = session.players().get(2);
        session.ledger().execution(ExecutionRecord.prevented(session.round(), 0, target.id(), null, null));
        session.ledger().meeting(new MeetingRecord(session.round(), 1));

        var outcome = session.winConditions().evaluate().orElseThrow();

        assertEquals(Team.GOOD, outcome.winningTeam());
        assertEquals("mayor_no_execution", outcome.ruleId());
    }

    @Test
    void successfulExecutionReleasesGeneralFromMayorHold() {
        var session = generalWithExecutedChef();
        session.ledger().meeting(new MeetingRecord(session.round(), 1));

        var outcome = session.winConditions().evaluate().orElseThrow();

        assertEquals(Team.BAD, outcome.winningTeam());
        assertEquals("general_deadline", outcome.ruleId());
    }

    @Test
    void mayorSuppressesBothGeneralAndNormalFinalThree() {
        var session = atGeneralDeadline("general", "imp", "mayor");
        assertTrue(session.winConditions().evaluate().isEmpty());
        session.ledger().meeting(new MeetingRecord(session.round(), 0));

        var outcome = session.winConditions().evaluate().orElseThrow();

        assertEquals(Team.GOOD, outcome.winningTeam());
        assertEquals("mayor_no_execution", outcome.ruleId());
    }

    @Test
    void successfulExecutionReleasesNormalFinalThreeBeforeGeneralDeadline() {
        var session = TestSessionFactory.createConfiguredRoles("general", "imp", "mayor");
        var victim = session.players().getFirst();
        victim.markDead();
        session.ledger().execution(ExecutionRecord.successful(session.round(), 0, victim.id(), null, 1L, null));
        session.ledger().meeting(new MeetingRecord(session.round(), 1));

        var outcome = session.winConditions().evaluate().orElseThrow();

        assertEquals(Team.BAD, outcome.winningTeam());
        assertEquals(StandardWinRules.BAD_FINAL_THREE_ID, outcome.ruleId());
    }

    @Test
    void deadMayorSuppressesNeitherGeneralNorNormalFinalThree() {
        var session = TestSessionFactory.createConfiguredRoles("general", "imp", "mayor", "chef");
        session.players().get(2).markDead();

        assertEquals(StandardWinRules.BAD_FINAL_THREE_ID,
            session.winConditions().evaluate().orElseThrow().ruleId());

        advanceToGeneralDeadline(session);
        session.ledger().meeting(new MeetingRecord(session.round(), 0));

        var outcome = session.winConditions().evaluate().orElseThrow();
        assertEquals(Team.BAD, outcome.winningTeam());
        assertEquals("general_deadline", outcome.ruleId());
    }

    @Test
    void successfulExecutionConsumesMayorFinalThreeHoldForRound() {
        var session = generalWithExecutedChef();
        var victim = session.players().get(2);
        victim.revive();
        assertEquals(3, session.players().stream().filter(net.methanium.veiled.game.participant.player.GamePlayer::alive).count());
        session.ledger().meeting(new MeetingRecord(session.round(), 1));

        var outcome = session.winConditions().evaluate().orElseThrow();

        assertEquals(Team.BAD, outcome.winningTeam());
        assertEquals("general_deadline", outcome.ruleId());
    }

    private static GameSession atGeneralDeadline(String... roles) {
        var session = TestSessionFactory.createConfiguredRoles(roles);
        advanceToGeneralDeadline(session);
        return session;
    }

    private static void advanceToGeneralDeadline(GameSession session) {
        while (session.round() < session.matchParameters().generalDeadlineDay()) SessionTestAccess.advanceRound(session);
    }

    private static void assign(GameSession session, RoleDefinition role) {
        for (var player : session.players()) PlayerTestAccess.setRole(player, new RoleInstance(role));
    }

    private static RoleDefinition goodRole(String id, List<RoleWinRule> wins, List<net.methanium.veiled.game.mechanics.win.rules.WinSuppressionRule> suppressions) {
        return role(id, Team.GOOD, RoleArchetype.VILLAGER, wins, suppressions);
    }

    private static RoleDefinition badRole(String id) {
        return role(id, Team.BAD, RoleArchetype.INSTIGATOR, List.of(StandardWinRules.BAD_FINAL_THREE), List.of());
    }

    private static RoleDefinition mayorRole(boolean noExecution) {
        RoleRegistry.initialize();
        var mayor = RoleRegistry.get("mayor");
        return role("mayor", Team.GOOD, RoleArchetype.VILLAGER, noExecution ? mayor.winRules() : List.of(),
            mayor.winSuppressions());
    }

    private static RoleDefinition saintRole() {
        return role("saint", Team.GOOD, RoleArchetype.BURDENER,
            List.of(StandardWinRules.GOOD_NO_INSTIGATOR, StandardWinRules.SAINT_EXECUTED), List.of());
    }

    private static RoleDefinition role(String id, Team team, RoleArchetype archetype,
            List<RoleWinRule> wins, List<net.methanium.veiled.game.mechanics.win.rules.WinSuppressionRule> suppressions) {
        return new RoleDefinition(id, "", "", team, archetype, List.of(), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, wins, suppressions);
    }

    private static GameSession session(int count) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) ids.add(UUID.randomUUID());

        var rosterConfiguration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
            new RosterCounts(count, 0, 0, 0), TestSessionFactory.allRoleIds());
        var config = TestSessionFactory.fastConfig().build();
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(count, 0, 0, 0));
        var map = TestSessionFactory.testMap();
        return TestSessionFactory.create(MatchId.create(), config, rosterConfiguration, ids, map, roster);
    }
}
