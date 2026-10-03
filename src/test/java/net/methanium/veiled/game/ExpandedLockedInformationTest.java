package net.methanium.veiled.game;

import static net.methanium.veiled.game.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.*;
import net.methanium.veiled.game.history.AbilityDecisionRecord;
import net.methanium.veiled.game.information.InformationSubject;

class ExpandedLockedInformationTest {
    @Test
    void seamstressReportsTeamsAndRetainsPairAfterAnyParticipantsDie() {
        for (int dead : List.of(-1, 0, 1, 2)) {
            for (boolean same : List.of(true, false)) {
                var session = session("seamstress", "monk", same ? "chef" : "imp", "soldier", "poisoner");
                var actor = session.players().getFirst();
                session.beginInitialNightForTesting(0);
                var ability = ability(actor, "seamstress_info");
                session.actions().select(actor.id(), ability.instanceId(), pair(session, 1, 2));
                session.actions().forceResolveNightDecisions();
                session.actions().lockAllAndSnapshot();
                assertFalse(ability.hasUses());
                if (dead >= 0) session.players().get(dead).markDead();
                var result = resolve(session, 0, "seamstress_info", pair(session, 1, 2));
                assertTrue(result.successful());
                assertEquals(same, result.effects().observations().getFirst().mechanicalValue().booleanValue());
                deliver(session, result);
                var knowledge = actor.knowledge().entries().getLast();
                assertInstanceOf(InformationSubject.Players.class, knowledge.subject());
                assertEquals(pair(session, 1, 2).players(), knowledge.subject().players());
                assertEquals(same, knowledge.value().booleanValue());
            }
        }
    }

    @Test
    void chambermaidCountsSelectedPlayersNotAbilitiesAndIgnoresPassesAndTriggers() {
        var session = session("chambermaid", "monk", "imp", "ravenkeeper", "chef");
        decision(session, 1, "monk_protect", AbilityDecisionRecord.DecisionKind.SELECTED);
        decision(session, 1, "fortune_teller_info", AbilityDecisionRecord.DecisionKind.SELECTED);
        decision(session, 2, "imp_kill", AbilityDecisionRecord.DecisionKind.PASSED);
        decision(session, 3, "ravenkeeper_info", AbilityDecisionRecord.DecisionKind.SELECTED);
        decision(session, 4, "chef_info", AbilityDecisionRecord.DecisionKind.SELECTED);
        assertEquals(1, resolve(session, 0, "chambermaid_info", pair(session, 1, 2)).effects().observations().getFirst().mechanicalValue().integerValue());
        assertEquals(0, resolve(session, 0, "chambermaid_info", pair(session, 3, 4)).effects().observations().getFirst().mechanicalValue().integerValue());
        decision(session, 2, "imp_kill", AbilityDecisionRecord.DecisionKind.SELECTED);
        session.players().getFirst().markDead();
        session.players().get(1).markDead();
        session.players().get(2).markDead();
        var result = resolve(session, 0, "chambermaid_info", pair(session, 1, 2));
        assertEquals(2, result.effects().observations().getFirst().mechanicalValue().integerValue());
        deliver(session, result);
        assertEquals(2, session.players().getFirst().knowledge().entries().getLast().value().integerValue());
    }

    @Test
    void nightwatchmanDeliversToRecipientAfterEitherOrBothDie() {
        for (int deaths = 0; deaths < 4; deaths++) {
            var session = session("nightwatchman", "monk", "chef", "imp", "poisoner");
            if ((deaths & 1) != 0) session.players().getFirst().markDead();
            if ((deaths & 2) != 0) session.players().get(1).markDead();
            var result = resolve(session, 0, "nightwatchman_info", target(session, 1));
            deliver(session, result);
            assertTrue(session.players().getFirst().knowledge().entries().isEmpty());
            assertEquals(session.players().getFirst().id(), session.players().get(1).knowledge().entries().getLast().value().player());
        }
    }

    @Test
    void lockedInformationCanDeliverUnreliableAlternativesAndConsumesOneUseAtLock() {
        for (String role : List.of("seamstress", "chambermaid", "nightwatchman")) {
            var session = session(role, "monk", "chef", "imp", "poisoner");
            var actor = session.players().getFirst();
            var ability = ability(actor, role + "_info");
            ability.setExecutionMode(AbilityExecutionMode.DUD);
            session.beginInitialNightForTesting(0);
            var target = role.equals("nightwatchman") ? target(session, 1) : pair(session, 1, 2);
            session.actions().select(actor.id(), ability.instanceId(), target);
            session.actions().forceResolveNightDecisions();
            session.actions().lockAllAndSnapshot();
            assertFalse(ability.hasUses());
            var result = resolve(session, 0, role + "_info", target);
            assertTrue(result.effects().unreliableInformationForced());
            var request = result.effects().observations().getFirst();
            assertTrue(request.domain().validatedCandidates(session, request).stream()
                .anyMatch(value -> !value.equals(request.mechanicalValue())));
            if (role.equals("nightwatchman")) assertTrue(request.domain().candidates(session, request).stream()
                .anyMatch(value -> !value.player().equals(actor.id())));
        }
    }

    static void decision(GameSession session, int actor, String id, AbilityDecisionRecord.DecisionKind kind) {
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(session.players().get(actor).id(),
            java.util.UUID.randomUUID(), id, kind, new AbilityTarget.NoTarget()));
    }

    private static void deliver(GameSession session, AbilityResolution result) {
        for (var request : result.effects().observations()) session.information().resolve(request,
            DeliveryTiming.IMMEDIATE, result.ability().definition().id());
    }
}
