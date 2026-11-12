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
    void shabalothAndChargedPoKeepLivingAttacksWhenAnotherTargetDies() {
        var shabaloth = ExpandedRoleTestSupport.session("shabaloth", "monk", "chef", "soldier");
        shabaloth.beginLaterNightForTesting(0);
        var shabalothTargets = pair(shabaloth, 1, 2);
        shabaloth.players().get(1).markDead();
        var shabalothResult = resolve(shabaloth, 0, "shabaloth_kill", shabalothTargets);
        assertTrue(shabalothResult.successful());
        assertEquals(List.of(shabaloth.players().get(2).id()),
            shabalothResult.effects().lethalAttempts().stream().map(LethalAttempt::target).toList());

        var po = ExpandedRoleTestSupport.session("po", "monk", "chef", "soldier", "poisoner");
        po.beginLaterNightForTesting(0);
        var poAbility = ability(po.players().getFirst(), "po_kill");
        poAbility.memory().set(net.methanium.veiled.game.core.CoreMemoryKeys.PO_CHARGE_ROUND, po.round() - 1);
        var poTargets = new AbilityTarget.PlayerListTarget(List.of(po.players().get(1).id(), po.players().get(2).id(),
            po.players().get(3).id()));
        po.players().get(1).markDead();
        var poIntent = new AbilityIntent(po.players().getFirst().id(), poAbility.instanceId(), poTargets);
        var poEffects = new ResolutionAccumulator();
        assertTrue(poAbility.definition().effect().resolve(
            new ResolutionContext(po, poAbility, null), poIntent, poEffects));
        assertEquals(2, poEffects.lethalAttempts().size());
        for (var effect : poEffects.abilityMemoryEffects()) {
            if (effect instanceof AbilityMemoryEffect.Remove remove) poAbility.memory().remove(remove.key());
        }
        assertTrue(poAbility.memory().get(net.methanium.veiled.game.core.CoreMemoryKeys.PO_CHARGE_ROUND).isEmpty());
    }

    @Test
    void fortuneTellerKeepsSelectedPairAfterEitherOrBothTargetsDie() {
        for (List<Integer> deaths : List.of(List.of(1), List.of(2), List.of(1, 2))) {
            var session = session("fortune_teller", "monk", "imp", "soldier", "poisoner");
            var actor = session.players().getFirst();
            session.beginInitialNightForTesting(0);
            var selected = pair(session, 1, 2);
            var ability = ability(actor, "fortune_teller_info");
            session.actions().select(actor.id(), ability.instanceId(), selected);
            session.actions().forceResolveNightDecisions();
            session.actions().lockAllAndSnapshot();
            deaths.forEach(index -> session.players().get(index).markDead());

            var result = resolve(session, 0, "fortune_teller_info", selected);
            assertTrue(result.successful());
            assertEquals(1, result.effects().observations().size());
        }
    }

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
        session.beginInitialNightForTesting(0);
        session.actions().select(session.players().getFirst().id(), ability(session.players().getFirst(), "chambermaid_info").instanceId(), pair(session, 1, 2));
        session.actions().forceResolveNightDecisions();
        session.actions().lockAllAndSnapshot();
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
            session.beginInitialNightForTesting(0);
            session.actions().select(session.players().getFirst().id(), ability(session.players().getFirst(), "nightwatchman_info").instanceId(), target(session, 1));
            session.actions().forceResolveNightDecisions();
            session.actions().lockAllAndSnapshot();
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
