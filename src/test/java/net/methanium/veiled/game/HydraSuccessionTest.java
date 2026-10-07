package net.methanium.veiled.game;

import static net.methanium.veiled.game.HydraTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityAvailabilityContext;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.core.HydraRules;
import net.methanium.veiled.game.core.InstigatorSuccessionRules;
import net.methanium.veiled.game.death.DeathRequest;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.information.InformationSubject;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.network.PlayerViewService;

class HydraSuccessionTest {
    @Test
    void executionRevealsActualRoleDurablyToEveryoneAndTransfersOnce() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        var hydra = session.players().getFirst();
        session.players().get(2).setConnected(false);
        hydra.role().setApparentDefinition(session.content().role("imp"));
        session.beginFreeDayForTesting(0);
        assertTrue(session.executePlayerRecord(hydra.id()).died());
        assertEquals("hydra", session.players().get(1).role().definition().id());
        assertEquals(session.players().get(1).id(), session.memory().get(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER).orElseThrow());
        assertEquals(1, session.ledger().roleChanges().size());
        assertEquals(5, session.ledger().knowledgeGrants().size());
        assertTrue(((FakeMatchHost) session.host()).publicSplashes.contains(new FakeMatchHost.PublicSplash(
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
        session.beginFreeDayForTesting(0);
        TestSessionFactory.applyStatus(session, new StatusApplication(session.players().get(1).id(),
            session.players().getFirst().id(), CoreStatuses.POISONED, 1));
        session.executePlayerRecord(session.players().getFirst().id());
        assertEquals("hydra", session.players().get(1).role().definition().id());
        assertEquals(5, session.ledger().knowledgeGrants().size());
    }

    @Test
    void preventedExecutionDoesNotRevealOrTransfer() {
        var session = hydraSession("hydra", "baron", "pardoner", "slayer", "soldier");
        session.beginFreeDayForTesting(0);
        var hydra = session.players().getFirst();
        var role = hydra.role().definition();
        hydra.role().setCurrentDefinition(new net.methanium.veiled.game.role.RoleDefinition(role.id(), role.text(),
            role.team(), role.archetype(), role.abilityIds(), role.rosterModifier(), role.voteModifiers(),
            role.boardQualificationRules(), List.of(net.methanium.veiled.game.role.RoleModifierBinding.aliveOnly("test_hydra_interceptor",
                (context, request) -> request.cause() == DeathCause.EXECUTION
                    ? new net.methanium.veiled.game.death.DeathInterception.Cancelled()
                    : new net.methanium.veiled.game.death.DeathInterception.Unchanged(request))),
            role.registrationModifiers(), role.lethalImmunities(), role.scores(), role.setupHook(),
            role.winRules(), role.winSuppressions()));
        assertFalse(session.executePlayerRecord(hydra.id()).died());
        assertTrue(hydra.alive());
        assertTrue(session.ledger().knowledgeGrants().isEmpty());
        assertTrue(session.ledger().roleChanges().isEmpty());
        assertTrue(HydraRules.isActiveHolder(session, hydra.id()));
        assertFalse(((FakeMatchHost) session.host()).publicSplashes.stream()
            .anyMatch(splash -> splash.title().equals("splash.veiled.hydra_revealed.title")));
    }

    @Test
    void nonExecutionDeathDoesNotUseDedicatedSuccession() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        session.beginFreeDayForTesting(0);
        var death = session.deaths().resolve(List.of(new DeathRequest(session.players().getFirst().id(),
            DeathCause.ABILITY, List.of(), false))).getFirst();
        session.resolveEvent(new GameEvent.PlayerDied(death));
        assertTrue(session.ledger().knowledgeGrants().isEmpty());
        assertTrue(session.ledger().roleChanges().isEmpty());
    }

    @Test
    void scarletWomanPrivatelyReceivesExecutedHydraAndStillClaimsOtherHydraDeaths() {
        for (boolean execution : List.of(true, false)) {
            var session = hydraSession("hydra", "scarlet_woman", "baron", "chef", "slayer", "soldier");
            session.beginFreeDayForTesting(0);
            var hydra = session.players().getFirst();
            if (execution) {
                session.executePlayerRecord(hydra.id());
                assertTrue(InstigatorSuccessionRules.firstClaimableInstigatorDeathInBatch(session,
                    session.ledger().deaths().getFirst()).isEmpty());
                assertEquals("hydra", session.players().get(1).role().definition().id());
                assertEquals("baron", session.players().get(2).role().definition().id());
                assertTrue(session.ledger().knowledgeGrants().isEmpty());
                assertFalse(((FakeMatchHost) session.host()).publicSplashes.stream()
                    .anyMatch(splash -> splash.title().equals("splash.veiled.hydra_revealed.title")));
                assertEquals(1, session.ledger().timeline().stream().map(fact -> fact.value())
                    .filter(net.methanium.veiled.game.history.RoleChangeCauseRecord.class::isInstance)
                    .map(net.methanium.veiled.game.history.RoleChangeCauseRecord.class::cast)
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
        session.beginFreeDayForTesting(0);
        session.executePlayerRecord(session.players().getFirst().id());
        assertEquals("hydra", session.players().get(1).role().definition().id());
        assertTrue(session.players().get(2).alive());
    }

    @Test
    void poisonedHydraPrivatelyTransfersToPoisonedScarletWoman() {
        var session = hydraSession("hydra", "scarlet_woman", "baron", "chef", "slayer", "soldier");
        session.beginFreeDayForTesting(0);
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
            session.beginFreeDayForTesting(0);
            session.executePlayerRecord(session.players().getFirst().id());
            assertEquals("hydra", session.players().get(2).role().definition().id());
            assertEquals(6, session.ledger().knowledgeGrants().size());
        }
    }

    @Test
    void revivedFormerHydraCannotActOrSucceedAgain() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        session.beginFreeDayForTesting(0);
        var former = session.players().getFirst();
        var successor = session.players().get(1);
        session.executePlayerRecord(former.id());
        session.life().revive(former.id());
        session.beginLaterNightForTesting(1);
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
        session.beginFreeDayForTesting(2);
        session.executePlayerRecord(former.id());
        assertEquals(1, session.ledger().roleChanges().size());
        assertEquals(5, session.ledger().knowledgeGrants().size());
        assertTrue(HydraRules.isActiveHolder(session, successor.id()));
    }

    @Test
    void noSuccessorLeavesHolderForLaterRevival() {
        var session = hydraSession("hydra", "chef", "slayer", "soldier");
        session.beginFreeDayForTesting(0);
        var hydra = session.players().getFirst();
        session.executePlayerRecord(hydra.id());
        assertEquals(4, session.ledger().knowledgeGrants().size());
        assertTrue(HydraRules.isActiveHolder(session, hydra.id()));
        session.life().revive(hydra.id());
        session.beginLaterNightForTesting(1);
        assertEquals(1, session.collectiveNightActions().viewsFor(hydra.id()).size());
    }
}
