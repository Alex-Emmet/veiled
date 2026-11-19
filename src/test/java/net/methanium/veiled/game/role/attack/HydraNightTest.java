package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static net.methanium.veiled.game.role.attack.HydraTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.knowledge.information.delivery.InformationUnreliabilityCause;
import net.methanium.veiled.game.mechanics.status.StatusFlag;

class HydraNightTest {
    @Test
    void oneOrTwoUnanimousTargetsProduceIndependentNormalInstigatorAttacks() {
        for (int count : List.of(1, 2)) {
            var session = hydraSession("hydra", "baron", "chef", "washerwoman", "slayer", "soldier");
            SessionTestAccess.beginLaterNight(session, 0);
            int[] targets = count == 1 ? new int[] {2} : new int[] {2, 3};
            choose(session, 0, targets);
            choose(session, 1, targets);
            resolveNight(session);
            assertEquals(count, session.ledger().lethalAttempts().size());
            assertTrue(session.ledger().lethalAttempts().stream().allMatch(attempt ->
                attempt.abilityId().equals("hydra_resolve") && attempt.attackKind() == AttackKind.DEMON_NIGHT_KILL));
            assertFalse(session.players().get(2).alive());
            assertEquals(count == 1, session.players().get(3).alive());
        }
    }

    @Test
    void reversedPairAgreesAndProtectionOnlyStopsItsOwnAttack() {
        var session = hydraSession("hydra", "baron", "chef", "washerwoman", "monk", "slayer");
        SessionTestAccess.beginLaterNight(session, 0);
        choose(session, 0, 2, 3);
        choose(session, 1, 3, 2);
        var monk = session.players().get(4);
        session.selectAbility(monk.id(), ExpandedRoleTestSupport.ability(monk, "monk_protect").instanceId(),
            new AbilityTarget.PlayerTarget(session.players().get(2).id()));
        resolveNight(session);
        assertTrue(session.collectiveNightActions().lockedHydra().orElseThrow().unanimous());
        assertEquals(2, session.ledger().lethalAttempts().size());
        assertTrue(session.players().get(2).alive());
        assertFalse(session.players().get(3).alive());
    }

    @Test
    void immunityDoesNotCancelOtherAgreedAttack() {
        var session = hydraSession("hydra", "baron", "soldier", "chef", "slayer", "washerwoman");
        SessionTestAccess.beginLaterNight(session, 0);
        choose(session, 0, 2, 3);
        choose(session, 1, 2, 3);
        resolveNight(session);
        assertTrue(session.players().get(2).alive());
        assertFalse(session.players().get(3).alive());
    }

    @Test
    void partialOverlapPoisonsBothHydraTargetsAndNeverAttacks() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        SessionTestAccess.beginLaterNight(session, 0);
        choose(session, 0, 2, 3);
        choose(session, 1, 2);
        resolveNight(session);
        assertTrue(session.ledger().lethalAttempts().isEmpty());
        assertPoisoned(session, 2, true);
        assertPoisoned(session, 3, true);
    }

    @Test
    void disagreementsOnlyPoisonHydrasChoiceRegardlessOfOtherSelections() {
        var session = hydraSession("hydra", "baron", "scarlet_woman", "chef", "slayer", "soldier");
        SessionTestAccess.beginLaterNight(session, 0);
        choose(session, 0, 3);
        choose(session, 1, 4);
        choose(session, 2, 5);
        resolveNight(session);
        assertTrue(session.ledger().lethalAttempts().isEmpty());
        assertPoisoned(session, 3, true);
        assertPoisoned(session, 4, false);
        assertPoisoned(session, 5, false);
    }

    @Test
    void forcedAccompliceSkipDisagreesAndRecordsPassWithoutTarget() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        SessionTestAccess.beginLaterNight(session, 0);
        choose(session, 0, 2);
        resolveNight(session);
        assertTrue(session.ledger().lethalAttempts().isEmpty());
        assertPoisoned(session, 2, true);
        var records = session.ledger().abilityDecisions().stream()
            .filter(record -> record.abilityId().equals("hydra_consensus")).toList();
        assertEquals(2, records.size());
        assertEquals(AbilityDecisionRecord.DecisionKind.SELECTED, records.getFirst().kind());
        assertEquals(AbilityDecisionRecord.DecisionKind.PASSED, records.getLast().kind());
        assertNull(records.getLast().target());
        assertTrue(session.auditEntries().stream().anyMatch(entry -> entry.type().equals("hydra_collective_forced_skip")));
    }

    @Test
    void forcedHydraSkipDoesNotInventPoisonTargets() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        SessionTestAccess.beginLaterNight(session, 0);
        choose(session, 1, 2);
        resolveNight(session);
        assertTrue(session.ledger().lethalAttempts().isEmpty());
        assertTrue(session.ledger().statusApplications().isEmpty());
        assertTrue(session.collectiveNightActions().lockedHydra().orElseThrow().hydraSelection().isEmpty());
    }

    @Test
    void poisonSurvivesMorningAndDayAndExpiresWhenMeetingFinishes() {
        var session = lockedDisagreement();
        for (int tick = 1; tick < 20 && session.phase() == MatchPhase.NIGHT_RESOLUTION; tick++) session.tick(tick);
        assertEquals(MatchPhase.MORNING, session.phase());
        assertPoisoned(session, 2, true);
        SessionTestAccess.beginFreeDay(session, 20);
        assertPoisoned(session, 2, true);
        SessionTestAccess.beginMeeting(session, 21);
        assertPoisoned(session, 2, true);
        session.onMeetingFinished();
        assertPoisoned(session, 2, false);
    }

    @Test
    void disagreementPoisonsInformationResolvingLaterThatNight() {
        var session = hydraSession("hydra", "baron", "empath", "chef", "slayer", "soldier");
        SessionTestAccess.beginLaterNight(session, 0);
        choose(session, 0, 2);
        choose(session, 1, 3);
        session.forceCloseNightSelection();
        for (int tick = 1; tick < 20 && session.phase() == MatchPhase.NIGHT_RESOLUTION; tick++) session.tick(tick);
        var observation = session.ledger().observations().stream().map(record -> record.observation())
            .filter(value -> value.sourceAbilityId().equals("empath_info")).findFirst().orElseThrow();
        assertTrue(observation.provenance().unreliabilityCauses().contains(InformationUnreliabilityCause.POISONED));
    }

    @Test
    void alreadyPoisonedHydraStillResolvesAttacksOrDisagreementPoison() {
        for (boolean agree : List.of(true, false)) {
            var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
            SessionTestAccess.beginLaterNight(session, 0);
            TestSessionFactory.applyStatus(session, new StatusApplication(session.players().get(1).id(),
                session.players().getFirst().id(), CoreStatuses.POISONED, 1));
            choose(session, 0, 2);
            choose(session, 1, agree ? 2 : 3);
            resolveNight(session);
            assertEquals(agree ? 1 : 0, session.ledger().lethalAttempts().size());
            assertEquals(agree ? 0 : 1, session.ledger().statusApplications().size());
        }
    }

    @Test
    void lockedParticipantsRemainCountedAfterDeathAndSnapshotIsImmutable() {
        var session = lockedDisagreement();
        var locked = session.collectiveNightActions().lockedHydra().orElseThrow();
        assertThrows(UnsupportedOperationException.class, () -> locked.participants().clear());
        assertThrows(UnsupportedOperationException.class, () -> locked.selections().clear());
        assertThrows(UnsupportedOperationException.class, () -> locked.hydraSelection().clear());
        session.players().get(1).markDead();
        session.players().getFirst().markDead();
        var result = ExpandedRoleTestSupport.resolve(session, 0, "hydra_resolve", new AbilityTarget.NoTarget());
        assertTrue(result.effects().lethalAttempts().isEmpty());
        assertEquals(Set.of(session.players().get(2).id()), result.effects().statusApplications().stream()
            .map(StatusApplication::target).collect(java.util.stream.Collectors.toSet()));
    }

    private static GameSession lockedDisagreement() {
        var session = hydraSession("hydra", "baron", "chef", "slayer", "soldier");
        SessionTestAccess.beginLaterNight(session, 0);
        choose(session, 0, 2);
        choose(session, 1, 3);
        session.forceCloseNightSelection();
        return session;
    }

    private static void assertPoisoned(GameSession session, int index, boolean poisoned) {
        assertEquals(poisoned, session.statuses().hasFlag(session.players().get(index), StatusFlag.POISONED));
        if (poisoned) assertTrue(session.statuses().find(session.players().get(index), CoreStatuses.POISONED,
            session.players().getFirst().id()).isPresent());
    }
}
