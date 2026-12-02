package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.EngineTestHost;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static net.methanium.veiled.game.role.attack.HydraTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.content.core.roles.policies.HydraRules;
import net.methanium.veiled.game.content.core.InstigatorSuccessionRules;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;

class HydraSuccessionTest {
    @Test
    void executionRevealsActualRoleDurablyToEveryoneAndTransfersOnce() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        var hydra = session.players().getFirst();
        session.players().get(2).setConnected(false);
        hydra.role().setApparentDefinition(session.content().role("imp"));
        SessionTestAccess.beginFreeDay(session, 0);
        assertTrue(session.executePlayerRecord(hydra.id()).died());
        assertEquals("hydra", session.players().get(1).role().definition().id());
        assertEquals(session.players().get(1).id(), session.memory().get(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER).orElseThrow());
        assertEquals(1, session.ledger().roleChanges().size());
        assertEquals(5, session.ledger().knowledgeGrants().size());
        assertTrue(((EngineTestHost) session.host()).publicSplashes.contains(new EngineTestHost.PublicSplash(
            "splash.veiled.hydra_revealed.title", "splash.veiled.hydra_revealed.subtitle")));
        for (var player : session.players()) {
            var knowledge = player.knowledge().entries().stream()
                .filter(entry -> entry.source().equals("hydra_execution_reveal")).findFirst().orElseThrow();
            assertEquals(ObservationType.PLAYER_ROLE, knowledge.type());
            assertEquals(InformationSubject.of(hydra.id()), knowledge.subject());
            assertEquals(InformationValue.role("hydra"), knowledge.value());
            assertTrue(new PlayerViewService().build(session, player.id()).knowledge().stream()
                .anyMatch(entry -> entry.source().equals("hydra_execution_reveal")));
        }
        assertTrue(session.auditEntries().stream().anyMatch(entry -> entry.type().equals("public_ability_feedback")
            && entry.data().equals("hydra_execution_succession")));
    }

    @Test
    void poisonedHydraStillRevealsAndTransfersOnExecution() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        SessionTestAccess.beginFreeDay(session, 0);
        TestSessionFactory.applyStatus(session, new StatusApplication(session.players().get(1).id(),
            session.players().getFirst().id(), CoreStatuses.POISONED, 1));
        session.executePlayerRecord(session.players().getFirst().id());
        assertEquals("hydra", session.players().get(1).role().definition().id());
        assertEquals(5, session.ledger().knowledgeGrants().size());
    }

    @Test
    void preventedExecutionDoesNotRevealOrTransfer() {
        var session = hydraSession("hydra", "baron", "pardoner", "slayer", "soldier");
        SessionTestAccess.beginFreeDay(session, 0);
        var hydra = session.players().getFirst();
        var role = hydra.role().definition();
        var intercepted = new net.methanium.veiled.game.content.role.definition.RoleDefinition(role.id(), role.text(),
            role.team(), role.archetype(), role.abilityIds(), role.rosterModifier(), role.voteModifiers(),
            role.boardQualificationRules(), List.of(net.methanium.veiled.game.content.role.definition.RoleModifierBinding.aliveOnly("test_hydra_interceptor",
                (context, request) -> request.cause() == DeathCause.EXECUTION
                    ? new net.methanium.veiled.game.mechanics.death.rules.DeathInterception.Cancelled()
                    : new net.methanium.veiled.game.mechanics.death.rules.DeathInterception.Unchanged(request))),
            role.registrationModifiers(), role.lethalImmunities(), role.scores(), role.setupHook(),
            role.winRules(), role.winSuppressions());
        PlayerTestAccess.setRole(hydra, new RoleInstance(hydra.role().startingDefinition(), intercepted,
            hydra.role().apparentDefinition()));
        assertFalse(session.executePlayerRecord(hydra.id()).died());
        assertTrue(hydra.alive());
        assertTrue(session.ledger().knowledgeGrants().isEmpty());
        assertTrue(session.ledger().roleChanges().isEmpty());
        assertTrue(HydraRules.isActiveHolder(session, hydra.id()));
        assertFalse(((EngineTestHost) session.host()).publicSplashes.stream()
            .anyMatch(splash -> splash.title().equals("splash.veiled.hydra_revealed.title")));
    }

    @Test
    void nonExecutionDeathDoesNotUseDedicatedSuccession() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        SessionTestAccess.beginFreeDay(session, 0);
        var death = session.deaths().resolve(List.of(new DeathRequest(session.players().getFirst().id(),
            DeathCause.ABILITY, List.of(), false))).getFirst();
        session.resolveEvent(new GameEvent.PlayerDied(death));
        assertTrue(session.ledger().knowledgeGrants().isEmpty());
        assertTrue(session.ledger().roleChanges().isEmpty());
    }

    @Test
    void scarletWomanPrivatelyReceivesExecutedHydraAndStillClaimsOtherHydraDeaths() {
        for (boolean execution : List.of(true, false)) {
            var session = execution
                ? hydraSession("hydra", "scarlet_woman", "baron", "chef", "slayer")
                : hydraSession("hydra", "scarlet_woman", "baron", "chef", "slayer", "soldier");
            SessionTestAccess.beginFreeDay(session, 0);
            var hydra = session.players().getFirst();
            if (execution) {
                session.executePlayerRecord(hydra.id());
                assertTrue(InstigatorSuccessionRules.firstClaimableInstigatorDeathInBatch(session,
                    session.ledger().deaths().getFirst()).isEmpty());
                assertEquals("hydra", session.players().get(1).role().definition().id());
                assertEquals("baron", session.players().get(2).role().definition().id());
                assertTrue(session.ledger().knowledgeGrants().isEmpty());
                assertFalse(((EngineTestHost) session.host()).publicSplashes.stream()
                    .anyMatch(splash -> splash.title().equals("splash.veiled.hydra_revealed.title")));
                assertEquals(1, session.ledger().timeline().stream().map(fact -> fact.value())
                    .filter(net.methanium.veiled.game.history.role.RoleChangeCauseRecord.class::isInstance)
                    .map(net.methanium.veiled.game.history.role.RoleChangeCauseRecord.class::cast)
                    .filter(record -> record.sourceAbilityId().equals("hydra_execution_succession")).count());
            } else {
                var death = session.deaths().resolve(List.of(new DeathRequest(hydra.id(), DeathCause.NIGHT_KILL,
                    List.of(), false))).getFirst();
                session.resolveEvent(new GameEvent.PlayerDied(death));
                assertEquals("hydra", session.players().get(1).role().definition().id());
                assertTrue(session.ledger().knowledgeGrants().isEmpty());
            }
            assertEquals(1, session.ledger().roleChanges().size());
        }
    }

    @Test
    void anotherLivingInstigatorDoesNotBlockHydraSuccession() {
        var session = hydraSession("hydra", "baron", "imp", "chef", "slayer", "soldier");
        SessionTestAccess.beginFreeDay(session, 0);
        session.executePlayerRecord(session.players().getFirst().id());
        assertEquals("hydra", session.players().get(1).role().definition().id());
        assertTrue(session.players().get(2).alive());
    }

    @Test
    void poisonedHydraPrivatelyTransfersToPoisonedScarletWoman() {
        var session = hydraSession("hydra", "scarlet_woman", "baron", "chef", "slayer", "soldier");
        SessionTestAccess.beginFreeDay(session, 0);
        for (int index : List.of(0, 1)) TestSessionFactory.applyStatus(session, new StatusApplication(
            session.players().get(2).id(), session.players().get(index).id(), CoreStatuses.POISONED, 1));
        session.executePlayerRecord(session.players().getFirst().id());
        assertEquals("hydra", session.players().get(1).role().definition().id());
        assertTrue(HydraRules.isActiveHolder(session, session.players().get(1).id()));
        assertTrue(session.ledger().knowledgeGrants().isEmpty());
    }

    @Test
    void deadOrApparentScarletWomanDoesNotSuppressPublicReveal() {
        for (boolean dead : List.of(true, false)) {
            var session = hydraSession("hydra", "scarlet_woman", "baron", "chef", "slayer", "soldier");
            if (dead) {
                session.players().get(1).markDead();
            } else {
                ExpandedRoleTestSupport.assign(session, session.players().get(1), session.content().role("chef"));
                session.players().get(1).role().setApparentDefinition(session.content().role("scarlet_woman"));
            }
            SessionTestAccess.beginFreeDay(session, 0);
            session.executePlayerRecord(session.players().getFirst().id());
            assertEquals("hydra", session.players().get(2).role().definition().id());
            assertEquals(6, session.ledger().knowledgeGrants().size());
        }
    }

    @Test
    void revivedFormerHydraCannotActOrSucceedAgain() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        SessionTestAccess.beginFreeDay(session, 0);
        var former = session.players().getFirst();
        var successor = session.players().get(1);
        session.executePlayerRecord(former.id());
        session.life().revive(former.id());
        SessionTestAccess.beginLaterNight(session, 1);
        assertEquals("hydra", former.role().definition().id());
        assertEquals("hydra", successor.role().definition().id());
        assertTrue(session.collectiveNightActions().viewsFor(former.id()).isEmpty());
        assertEquals(1, session.collectiveNightActions().viewsFor(successor.id()).size());
        choose(session, 1, 2);
        session.forceCloseNightSelection();
        for (var player : List.of(former, successor)) {
            var ability = ExpandedRoleTestSupport.ability(player, "hydra_resolve");
            assertEquals(player == successor, ability.definition().availabilityRule().available(
                new AbilityAvailabilityContext(session, player, ability, null)));
        }
        SessionTestAccess.beginFreeDay(session, 2);
        session.executePlayerRecord(former.id());
        assertEquals(1, session.ledger().roleChanges().size());
        assertEquals(5, session.ledger().knowledgeGrants().size());
        assertTrue(HydraRules.isActiveHolder(session, successor.id()));
    }

    @Test
    void noSuccessorLeavesHolderForLaterRevival() {
        var session = hydraSession("hydra", "chef", "slayer", "soldier");
        SessionTestAccess.beginLaterNight(session, 0);
        var hydra = session.players().getFirst();
        session.executePlayerRecord(hydra.id());
        assertEquals(4, session.ledger().knowledgeGrants().size());
        assertTrue(HydraRules.isActiveHolder(session, hydra.id()));
        assertNull(session.outcome());
        session.life().revive(hydra.id());
        SessionTestAccess.beginLaterNight(session, 1);
        assertEquals(1, session.collectiveNightActions().viewsFor(hydra.id()).size());
    }
}
