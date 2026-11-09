package net.methanium.veiled.game;

import static net.methanium.veiled.game.HydraTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.action.NightDecisionState;
import net.methanium.veiled.network.PlayerViewService;
import net.methanium.veiled.network.view.AbilityTargetData;
import net.methanium.veiled.server.GameRuleException;

class HydraDecisionTest {
    @Test
    void onlyLivingActualAccomplicesAndActiveHydraReceiveDecisions() {
        var session = hydraSession("hydra", "baron", "poisoner", "scarlet_woman", "recluse", "chef");
        session.players().get(3).markDead();
        session.players().get(5).role().setApparentDefinition(session.content().role("baron"));
        session.beginLaterNightForTesting(0);
        for (int index = 0; index < 6; index++) {
            assertEquals(index < 3 ? 1 : 0, session.collectiveNightActions().viewsFor(session.players().get(index).id()).size());
        }
        assertFalse(session.players().get(1).abilities().stream().anyMatch(ability -> ability.definition().id().startsWith("hydra")));
    }

    @Test
    void firstNightAndDeadActiveHydraHaveNoCollectiveChoice() {
        var session = hydraSession("hydra", "baron", "chef");
        session.beginInitialNightForTesting(0);
        assertTrue(session.collectiveNightActions().viewsFor(session.players().getFirst().id()).isEmpty());
        session.players().getFirst().markDead();
        session.beginLaterNightForTesting(1);
        assertTrue(session.collectiveNightActions().viewsFor(session.players().get(1).id()).isEmpty());
    }

    @Test
    void hydraAloneCanAgreeAndTargetItself() {
        var session = hydraSession("hydra", "chef", "slayer", "soldier");
        session.beginLaterNightForTesting(0);
        choose(session, 0, 0);
        resolveNight(session);
        assertTrue(session.collectiveNightActions().lockedHydra().orElseThrow().unanimous());
        assertEquals(1, session.ledger().lethalAttempts().size());
        assertFalse(session.players().getFirst().alive());
    }

    @Test
    void choicesBlockReadinessAndClearingRevokesIt() {
        var session = hydraSession("hydra", "baron", "chef");
        session.beginLaterNightForTesting(0);
        var hydra = session.players().getFirst();
        UUID instance = decisionId(session, 0);
        assertFalse(session.actions().nightReady(hydra.id()));
        assertTrue(session.actions().nightBlockers().getFirst().unresolvedRequired().contains(instance.toString()));
        choose(session, 0, 2);
        assertFalse(session.actions().nightReady(hydra.id()));
        session.nightResponses().confirm(hydra.id(), session.round(), session.nightResponses().confirmation(hydra.id()).revision());
        assertTrue(session.actions().nightReady(hydra.id()));
        session.clearNightDecision(hydra.id(), instance);
        assertFalse(session.actions().nightReady(hydra.id()));
        assertEquals(NightDecisionState.UNRESOLVED, session.collectiveNightActions().decisionState(hydra.id()));
        assertEquals("ABILITY_REQUIRES_CHOICE", assertThrows(GameRuleException.class,
            () -> session.passAbility(hydra.id(), instance)).getMessage());
        session.players().get(1).setConnected(false);
        assertTrue(session.actions().nightBlockers().stream().anyMatch(blocker ->
            blocker.playerId().equals(session.players().get(1).id()) && !blocker.connected()
                && blocker.unresolvedRequired().contains(decisionId(session, 1).toString())));
    }

    @Test
    void selectionsValidateOwnershipCountDuplicatesLifeAndPhase() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        session.beginLaterNightForTesting(0);
        var hydra = session.players().getFirst();
        var id = decisionId(session, 0);
        assertThrows(GameRuleException.class, () -> session.selectAbility(session.players().get(1).id(), id,
            new AbilityTarget.PlayerListTarget(List.of(hydra.id()))));
        for (var targets : List.of(List.<UUID>of(), List.of(hydra.id(), hydra.id()), List.of(UUID.randomUUID()),
                List.of(hydra.id(), session.players().get(1).id(), session.players().get(2).id()))) {
            assertThrows(GameRuleException.class, () -> session.selectAbility(hydra.id(), id, new AbilityTarget.PlayerListTarget(targets)));
        }
        session.players().get(2).markDead();
        assertThrows(GameRuleException.class, () -> choose(session, 0, 2));
        choose(session, 0, 3);
        choose(session, 1, 3);
        for (var player : session.players()) if (session.nightResponses().confirmation(player.id()).required())
            session.nightResponses().confirm(player.id(), session.round(), session.nightResponses().confirmation(player.id()).revision());
        session.tick(1);
        assertEquals(MatchPhase.NIGHT_RESOLUTION, session.phase());
        assertTrue(session.collectiveNightActions().selectionLocked(hydra.id()));
        assertThrows(GameRuleException.class, () -> session.clearNightDecision(hydra.id(), id));
        assertThrows(GameRuleException.class, () -> choose(session, 0, 4));
    }

    @Test
    void privateViewsDoNotChangeWhenOtherPlayersChooseOrClear() {
        var session = hydraSession("hydra", "baron", "scarlet_woman", "chef", "slayer");
        session.beginLaterNightForTesting(0);
        var views = new PlayerViewService();
        choose(session, 0, 3);
        var ownView = views.build(session, session.players().getFirst().id());
        choose(session, 1, 4);
        choose(session, 2, 3);
        assertEquals(ownView, views.build(session, session.players().getFirst().id()));
        session.clearNightDecision(session.players().get(1).id(), decisionId(session, 1));
        assertEquals(ownView, views.build(session, session.players().getFirst().id()));
        for (int index : List.of(0, 2)) {
            var consensus = views.build(session, session.players().get(index).id()).abilities().stream()
                .filter(ability -> ability.id().equals("hydra_consensus")).toList();
            assertEquals(1, consensus.size());
            assertEquals(AbilityTargetData.from(new AbilityTarget.PlayerListTarget(List.of(session.players().get(3).id()))),
                consensus.getFirst().selectedTarget());
        }
        assertTrue(views.build(session, session.players().get(3).id()).abilities().stream()
            .noneMatch(ability -> ability.id().equals("hydra_consensus")));
    }

    @Test
    void reconnectKeepsSameSyntheticIdAndOwnSelection() {
        var session = hydraSession("hydra", "baron", "chef");
        session.beginLaterNightForTesting(0);
        var id = decisionId(session, 1);
        choose(session, 1, 2);
        session.players().get(1).setConnected(false);
        session.players().get(1).setConnected(true);
        assertEquals(id, decisionId(session, 1));
        assertNotNull(session.collectiveNightActions().selectedTarget(session.players().get(1).id(), id));
        assertNull(session.collectiveNightActions().selectedTarget(session.players().getFirst().id(), id));
        session.beginLaterNightForTesting(1);
        assertNotEquals(id, decisionId(session, 1));
        assertEquals(NightDecisionState.UNRESOLVED, session.collectiveNightActions().decisionState(session.players().get(1).id()));
    }
}
