package net.methanium.veiled.game.information;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.runtime.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.query.MatchHistoryQueries;
import net.methanium.veiled.game.history.meeting.VoteAuditResult;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;

class HistoricalInformationRolesTest {
    @Test
    void informationSelectionsRejectSelfDeadAndUnknownPlayersOnTheServer() {
        for (String role : List.of("auditor", "apothecary", "infiltrator")) {
            var session = TestSessionFactory.createConfiguredRoles(role, "soldier", "headsman", "poisoner");
            SessionTestAccess.beginLaterNight(session, 0);
            var actor = session.players().getFirst();
            var target = session.players().get(1);
            var ability = session.newAbilityInstance(actor, AbilityRegistry.get(role + "_info"));
            PlayerTestAccess.addAbility(actor, ability);
            target.markDead();
            for (UUID invalid : List.of(actor.id(), target.id(), UUID.randomUUID())) {
                assertThrows(net.methanium.veiled.game.session.error.GameRuleException.class, () -> session.actions().select(
                    actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(invalid)), role);
            }
        }
    }

    @Test
    void auditorDistinguishesNoVotesFromCountedNoAndDetectsAnyDiscrepancy() {
        UUID voter = UUID.randomUUID();
        UUID nominee = UUID.randomUUID();
        assertEquals(VoteAuditResult.NO_VOTES, VoteAuditResult.audit(List.of()));
        var no = new VoteRecord(1, nominee, voter, VoteIntent.NO, false, false);
        var yes = new VoteRecord(1, nominee, voter, VoteIntent.YES, true, true);
        var changedYes = new VoteRecord(1, nominee, voter, VoteIntent.YES, true, false);
        var changedNo = new VoteRecord(1, nominee, voter, VoteIntent.NO, false, true);
        var exhaustedYes = new VoteRecord(1, 1L, nominee, voter, VoteIntent.YES,
            false, false, false, false, null, null);
        assertEquals(VoteAuditResult.MATCHED, VoteAuditResult.audit(List.of(no)));
        assertEquals(VoteAuditResult.MATCHED, VoteAuditResult.audit(List.of(yes)));
        assertEquals(VoteAuditResult.DIFFERED, VoteAuditResult.audit(List.of(no, changedYes, yes)));
        assertEquals(VoteAuditResult.DIFFERED, VoteAuditResult.audit(List.of(changedNo)));
        assertEquals(VoteAuditResult.DIFFERED, VoteAuditResult.audit(List.of(exhaustedYes)));
    }

    @Test
    void auditorDoesNotReadVotesFromOtherRoundsOrSubjects() {
        var session = TestSessionFactory.createConfiguredRoles("auditor", "soldier", "headsman");
        SessionTestAccess.beginLaterNight(session, 0);
        var observer = session.players().getFirst();
        var target = session.players().get(1);
        session.ledger().vote(new VoteRecord(0, observer.id(), target.id(), VoteIntent.YES, true, false));
        session.ledger().vote(new VoteRecord(1, target.id(), observer.id(), VoteIntent.YES, true, false));
        var result = execute(session, "auditor_info", target.id());
        var request = result.effects().observations().getFirst();
        assertEquals(VoteAuditResult.NO_VOTES.value(), request.mechanicalValue());
        assertEquals(List.of(VoteAuditResult.NO_VOTES.value()), request.domain().validatedCandidates(session, request));
    }

    @Test
    void poisonedAuditorStillHasAValidTypedDomainWithoutNoVotes() {
        var session = TestSessionFactory.createConfiguredRoles("auditor", "butler", "headsman", "soldier", "poisoner");
        SessionTestAccess.beginLaterNight(session, 0);
        var observer = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new StatusApplication(observer.id(), observer.id(), CoreStatuses.POISONED, 1));
        session.ledger().vote(new VoteRecord(1, observer.id(), target.id(), VoteIntent.YES, true, true));
        var result = execute(session, "auditor_info", target.id());
        assertTrue(result.effects().unreliableInformationForced());
        var request = result.effects().observations().getFirst();
        var domain = request.domain().validatedCandidates(session, request);
        assertTrue(domain.contains(VoteAuditResult.MATCHED.value()));
        assertTrue(domain.contains(VoteAuditResult.DIFFERED.value()));
        assertFalse(domain.contains(VoteAuditResult.NO_VOTES.value()));
    }

    @Test
    void apothecaryDetectsPoisonAndDevouringButNotDrunkExecutionMode() {
        for (int mask = 0; mask < 4; mask++) {
            var session = TestSessionFactory.createConfiguredRoles("apothecary", "soldier", "headsman", "poisoner");
            SessionTestAccess.beginInitialNight(session, 0);
            var target = session.players().get(1);
            if ((mask & 1) != 0) TestSessionFactory.applyStatus(session,
                new StatusApplication(target.id(), target.id(), CoreStatuses.POISONED, 1));
            if ((mask & 2) != 0) TestSessionFactory.applyStatus(session,
                new StatusApplication(target.id(), target.id(), CoreStatuses.DEVOURED, 0));
            assertEquals(InformationValue.yesNo(mask != 0),
                execute(session, "apothecary_info", target.id()).effects().observations().getFirst().mechanicalValue());
        }
        var session = TestSessionFactory.createConfiguredRoles("apothecary", "drunk", "headsman", "poisoner");
        SessionTestAccess.beginInitialNight(session, 0);
        assertEquals(InformationValue.yesNo(false), execute(session, "apothecary_info", session.players().get(1).id())
            .effects().observations().getFirst().mechanicalValue());
    }

    @Test
    void poisonedApothecaryKeepsTruthAndPlausibleBooleanAlternatives() {
        var session = TestSessionFactory.createConfiguredRoles("apothecary", "soldier", "headsman", "poisoner");
        SessionTestAccess.beginInitialNight(session, 0);
        var observer = session.players().getFirst();
        TestSessionFactory.applyStatus(session, new StatusApplication(observer.id(), observer.id(), CoreStatuses.POISONED, 1));
        var result = execute(session, "apothecary_info", session.players().get(1).id());
        assertTrue(result.effects().unreliableInformationForced());
        var request = result.effects().observations().getFirst();
        assertEquals(2, request.domain().validatedCandidates(session, request).size());
    }

    @Test
    void infiltratorUsesHistoricalTriggerAndOriginalOrderedDistinctSelections() {
        var session = TestSessionFactory.createConfiguredRoles("infiltrator", "fortune_teller", "soldier", "headsman");
        SessionTestAccess.beginInitialNight(session, 0);
        var subject = session.players().get(1);
        var first = session.players().get(2).id();
        var second = session.players().get(3).id();
        var fact = session.factContext();
        session.ledger().abilityDecision(fact, new AbilityDecisionRecord(subject.id(), UUID.randomUUID(), "fortune_teller_info",
            AbilityDecisionRecord.DecisionKind.SELECTED, new AbilityTarget.PlayerListTarget(List.of(second, first)), AbilityTrigger.ACTIVE_NIGHT));
        session.ledger().abilityDecision(fact, new AbilityDecisionRecord(subject.id(), UUID.randomUUID(), "monk_protect",
            AbilityDecisionRecord.DecisionKind.SELECTED, new AbilityTarget.PlayerTarget(first), AbilityTrigger.ACTIVE_NIGHT));
        session.ledger().abilityDecision(fact, new AbilityDecisionRecord(subject.id(), UUID.randomUUID(), "slayer_shot",
            AbilityDecisionRecord.DecisionKind.SELECTED, new AbilityTarget.PlayerTarget(subject.id()), AbilityTrigger.ACTIVE_DAY));
        session.ledger().abilityDecision(new FactContext(99, MatchPhase.NIGHT_SELECTION, 0), new AbilityDecisionRecord(subject.id(), UUID.randomUUID(), "monk_protect",
            AbilityDecisionRecord.DecisionKind.SELECTED, new AbilityTarget.PlayerTarget(subject.id()), AbilityTrigger.ACTIVE_NIGHT));
        PlayerTestAccess.setRole(subject, new RoleInstance(RoleRegistry.get("soldier")));
        subject.markDead();
        assertEquals(List.of(second, first), new MatchHistoryQueries(session.ledger()).selectedNightPlayers(0, subject.id()));
        assertEquals(InformationValue.players(List.of(second, first)), execute(session, "infiltrator_info", subject.id())
            .effects().observations().getFirst().mechanicalValue());
    }

    @Test
    void infiltratorEmptySelectionIsAnEmptyListIncludingWhenPoisoned() {
        for (boolean poisoned : List.of(false, true)) {
            var session = TestSessionFactory.createConfiguredRoles("infiltrator", "soldier", "headsman", "poisoner");
            SessionTestAccess.beginInitialNight(session, 0);
            var observer = session.players().getFirst();
            if (poisoned) TestSessionFactory.applyStatus(session,
                new StatusApplication(observer.id(), observer.id(), CoreStatuses.POISONED, 1));
            var result = execute(session, "infiltrator_info", session.players().get(1).id());
            assertEquals(poisoned, result.effects().unreliableInformationForced());
            var request = result.effects().observations().getFirst();
            assertEquals(InformationValue.players(List.of()), request.mechanicalValue());
            request.domain().validatedCandidates(session, request).forEach(value ->
                value.players().forEach(id -> assertNotNull(session.findPlayer(id))));
        }
    }

    private AbilityResolution execute(GameSession session, String id, UUID target) {
        var actor = session.players().getFirst();
        var ability = session.newAbilityInstance(actor, AbilityRegistry.get(id));
        PlayerTestAccess.addAbility(actor, ability);
        var result = new AbilityExecutor(session).execute(
            new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(target)), null);
        assertTrue(result.successful());
        return result;
    }
}
