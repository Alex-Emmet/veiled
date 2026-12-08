package net.methanium.veiled.game.mechanics.schedule;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.ResultContextRecord;
import net.methanium.veiled.game.history.information.RegistrationCheckRecord;
import net.methanium.veiled.game.history.life.ExecutionOrigin;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.Test;

class PhaseSettlementTest {
    @Test void transferredCommitmentsRemainOwnedAcrossAnAdmissionYield() {
        var session = session(1);
        var due = session.schedule().occurrence();
        var victim = session.players().getFirst();
        var death = new ScheduledDeath(UUID.randomUUID(), due, due,
            new DeathRequest(victim.id(), DeathCause.ABILITY, List.of(), false));
        session.schedule().add(death);
        var allowance = session.resolution().workBudgetForTick(session.currentTick());
        while (allowance.trySpend()) { }
        session.schedule().settleDeaths(due);
        assertFalse(session.resolution().stable());
        assertEquals(List.of(death), session.schedule().pending());
        session.resolution().pumpForTick(session.currentTick() + 1);
        assertTrue(victim.alive());
        assertEquals(List.of(death), session.schedule().pending());
        drain(session);
        assertFalse(victim.alive());
        assertTrue(session.schedule().pending().isEmpty());
    }

    @Test void slicedAndUnslicedSettlementPreserveDeathOrderAndBatch() {
        assertEquals(settle(100_000), settle(1));
    }

    @Test void deferredExecutionMatchesTheMaturityRoleAtEitherBoundary() {
        for (boolean phaseExit : List.of(false, true)) {
            var session = ExpandedRoleTestSupport.session("heretic", "forgetful", "chef", "monk", "soldier", "imp");
            declareRole(session, "chef");
            beginMeetingDiscussion(session);
            var victim = session.players().get(1);
            var nomination = new NominationRecord(session.round(), session.currentTick(), session.players().get(3).id(),
                victim.id(), 17L);
            session.ledger().nomination(nomination);
            var attempted = session.executePlayerRecord(victim.id(), nomination.nominationId());
            assertFalse(attempted.died());
            assertEquals("forgetful", attempted.executedRole().roleId());
            assertTrue(session.committedEffects().executionWins().isEmpty());

            session.roles().transform(victim.id(), session.content().role("chef"));
            SessionTestAccess.advanceRound(session);
            if (phaseExit) session.schedule().endPhase(PhaseOccurrence.lethal(session.round()));
            else session.schedule().settleDeaths(PhaseOccurrence.execution(session.round()));

            assertTrue(session.resolution().stable(), session.resolution().failure());
            var settled = session.ledger().executions().getLast();
            assertTrue(settled.died());
            assertEquals("chef", settled.executedRole().roleId());
            assertEquals(attempted.origin(), settled.origin());
            assertEquals(nomination.nominationId(), settled.origin().ballot().nominationId());
            assertEquals(1, session.committedEffects().activeWinClaims().stream()
                .filter(claim -> claim.ruleId().equals("heretic_execution")).count());
        }
    }

    @Test void sameTickSourceRevivalExpiresDeferredExecutionClaim() {
        var session = ExpandedRoleTestSupport.session("heretic", "forgetful", "chef", "monk", "soldier", "imp");
        declareRole(session, "forgetful");
        beginMeetingDiscussion(session);
        var victim = session.players().get(1);
        var attempted = session.executePlayerRecord(victim.id());
        assertFalse(attempted.died());
        long tick = session.currentTick();

        var heretic = session.players().getFirst();
        session.deaths().resolve(heretic.id(), DeathCause.ABILITY);
        session.life().revive(heretic.id()).orElseThrow();
        assertEquals(tick, session.currentTick());
        SessionTestAccess.advanceRound(session);
        session.schedule().settleDeaths(PhaseOccurrence.execution(session.round()));

        assertEquals(2, session.ledger().executions().size());
        assertTrue(session.ledger().executions().getLast().died());
        assertTrue(session.committedEffects().executionWins().isEmpty());
        assertTrue(session.committedEffects().activeWinClaims().isEmpty());
    }

    @Test void sourceDeathInTheSameBatchExpiresThePreparedWinClaim() {
        var session = ExpandedRoleTestSupport.session("heretic", "chef", "monk", "soldier", "butler", "imp");
        declareRole(session, "chef");
        var due = session.schedule().occurrence();
        var origin = new ExecutionOrigin(session.round(), session.currentTick(), null);
        var execution = DeathRequest.execution(session.players().get(1).id(), origin, false);
        var sourceDeath = new DeathRequest(session.players().getFirst().id(), DeathCause.ABILITY, List.of(), false);
        for (var request : List.of(execution, sourceDeath)) {
            session.schedule().add(new ScheduledDeath(UUID.randomUUID(), due, due, request));
        }

        session.schedule().settleDeaths(due);

        var deaths = session.ledger().deaths();
        assertEquals(2, deaths.size());
        assertEquals(deaths.getFirst().batchId(), deaths.getLast().batchId());
        assertTrue(session.ledger().executions().getFirst().died());
        assertEquals(1, session.committedEffects().executionWins().size());
        assertTrue(session.committedEffects().activeWinClaims().isEmpty());
    }

    @Test void slicedSettlementReleasesTheExecutionEventOnceAfterTheDeathChoice() {
        var session = session(1, "heretic", "chef", "butler", "monk", "soldier", "imp");
        var heretic = session.players().getFirst();
        ExpandedRoleTestSupport.assign(session, heretic, heretic.role().definition());
        declareRole(session, "chef");
        drain(session);
        int martyrStart = session.matchParameters().roleRules().get(CoreRoleRuleSettings.MARTYR_START_DAY);
        while (session.round() < martyrStart) SessionTestAccess.advanceRound(session);
        var victim = session.players().get(1);
        PlayerTestAccess.addAbility(victim, session.newAbilityInstance(victim, session.content().ability("klutz_choice")));
        PlayerTestAccess.addAbility(victim, session.newAbilityInstance(victim, session.content().ability("martyr_execution_qualify")));
        var due = session.schedule().occurrence();
        var origin = new ExecutionOrigin(session.round(), session.currentTick(), null);
        var request = DeathRequest.execution(victim.id(), origin, false);
        for (int index = 0; index < 2; index++) {
            session.schedule().add(new ScheduledDeath(UUID.randomUUID(), due, due, request));
        }

        session.schedule().settleDeaths(due);
        assertTrue(victim.alive());
        long tick = 2;
        for (; tick < 2000 && !session.resolution().stable() && !session.resolution().blocked(); tick++) {
            session.resolution().pumpForTick(tick);
        }
        assertEquals(1, session.choices().pending().size(), session.resolution().failure());
        var choice = session.choices().pending().getFirst();
        assertFalse(session.checkWinConditions());
        assertFalse(victim.role().memory().getOrDefault(CoreMemoryKeys.MARTYR_EXECUTION_QUALIFIED, false));
        assertEquals(1, session.ledger().executions().size());
        assertEquals(1, session.ledger().deaths().size());
        assertEquals(1, session.committedEffects().executionWins().size());
        assertEquals(1, session.ledger().factValues(RegistrationCheckRecord.class).stream()
            .filter(check -> check.abilityId().equals("heretic_name_role")).count());
        assertEquals(2, session.ledger().factValues(ResultContextRecord.class).stream()
            .filter(context -> context.kind() == ResultContextRecord.Kind.DEATH_DEFERRED).count());

        session.answerPrompt(choice.owner(), choice.id(), ExpandedRoleTestSupport.target(session, 2));
        for (; tick < 2000 && !session.resolution().stable(); tick++) session.resolution().pumpForTick(tick);
        assertTrue(session.resolution().stable(), session.resolution().failure());
        assertTrue(victim.role().memory().getOrDefault(CoreMemoryKeys.MARTYR_EXECUTION_QUALIFIED, false));
        assertEquals(1, session.ledger().factValues(ActionResolutionRecord.class).stream()
            .filter(result -> result.abilityId().equals("martyr_execution_qualify")).count());
        assertEquals(1, session.ledger().executions().size());
        assertEquals(1, session.committedEffects().executionWins().size());
    }

    private static void declareRole(GameSession session, String role) {
        SessionTestAccess.beginFreeDay(session, 0);
        var result = ExpandedRoleTestSupport.resolve(session, 0, "heretic_name_role", new AbilityTarget.RoleTarget(role));
        assertTrue(result.successful());
        new EffectResolver(session).apply(List.of(result), DeathCause.ABILITY);
    }

    private static void beginMeetingDiscussion(GameSession session) {
        SessionTestAccess.beginMeeting(session, 0);
        session.beginMeetingDiscussion();
    }

    private static List<Integer> settle(long allowance) {
        var session = session(allowance);
        var occurrence = session.schedule().occurrence();
        for (int index : List.of(1, 0)) {
            session.schedule().add(new ScheduledDeath(UUID.randomUUID(), occurrence, occurrence,
                new DeathRequest(session.players().get(index).id(), DeathCause.ABILITY, List.of(), false)));
        }
        session.schedule().settleDeaths(occurrence);
        drain(session);
        var deaths = session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(DeathRecord.class::isInstance).map(DeathRecord.class::cast).toList();
        assertEquals(2, deaths.size());
        assertEquals(deaths.getFirst().batchId(), deaths.getLast().batchId());
        return deaths.stream().map(death -> session.players().indexOf(session.player(death.victim()))).toList();
    }

    private static void drain(GameSession session) {
        for (long tick = 2; tick < 2000 && !session.resolution().stable(); tick++) session.resolution().pumpForTick(tick);
        assertTrue(session.resolution().stable(), session.resolution().failure());
    }

    private static GameSession session(long allowance) {
        return session(allowance, "monk", "chef", "saint", "imp", "soldier");
    }

    private static GameSession session(long allowance, String... roles) {
        String property = "veiled.resolution.operationsPerTick";
        String previous = System.getProperty(property);
        System.setProperty(property, Long.toString(allowance));
        try {
            return TestSessionFactory.createConfiguredRoles(roles);
        } finally {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }
    }
}
