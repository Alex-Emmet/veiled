package net.methanium.veiled.game.role.information;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.history.information.ObserverRegistrationSnapshot;
import net.methanium.veiled.game.history.information.RegistrationSnapshot;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.value.InformationValueType;
import net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

class ProvocateurReportTest {
    @Test
    void repeatedYesVoterUsesLatestQualifyingNominationSnapshot() {
        var session = setup();
        assertOnlyRegistrationReport(session, session.players().get(1).id(), "soldier");
    }

    @Test
    void deathAndRevivalSuppressesTheOldNominationReport() {
        assertOldNominationsSuppressedAfterDeath(21);
    }

    @Test
    void sameTickDeathAndRevivalSuppressesTheOldNominationReport() {
        assertOldNominationsSuppressedAfterDeath(20);
    }

    @Test
    void nominationAfterSameTickRevivalQualifiesForTheReport() {
        var session = setup();
        var owner = session.players().getFirst();
        var newVoter = session.players().get(4);
        recordDeathAndRevival(session, 20);
        addVote(session, owner.id(), newVoter.id(), 45L, 20, "monk");

        assertOnlyRegistrationReport(session, newVoter.id(), "monk");
    }

    @Test
    void copiedInformationIsCopiedOncePerVoter() {
        var session = setup();
        var voter = session.players().get(1);
        var result = copyReport(session, new KnowledgeEntry(ObservationType.PLAYER_ROLE,
            InformationSubject.of(session.players().get(4).id()), InformationValue.role("monk"),
            "undertaker_info", 0, MatchPhase.NIGHT_RESOLUTION));

        assertEquals(1, result.effects().observations().size());
        var observation = result.effects().observations().getFirst();
        assertEquals(InformationValueType.RECEIVED_INFORMATION, observation.mechanicalValue().type());
        ReceivedInformationValue received = observation.mechanicalValue().receivedInformation();
        assertEquals(voter.id(), received.recipient());
        assertEquals("undertaker_info", received.sourceId());
        assertEquals(InformationValue.role("monk"), received.deliveredValue());
    }

    @Test
    void copiedInformationRetainsItsOriginalPlausibleDomain() {
        var session = setup();
        var result = copyReport(session, new KnowledgeEntry(ObservationType.PLAYER_ROLE,
            InformationSubject.of(session.players().get(4).id()), InformationValue.role("monk"),
            "undertaker_info", 0, MatchPhase.NIGHT_RESOLUTION,
            List.of(InformationValue.role("monk"), InformationValue.role("soldier"))));
        var copied = result.effects().observations().getFirst();
        var candidates = copied.domain().validatedCandidates(session, copied);
        assertEquals(List.of(InformationValue.role("monk"), InformationValue.role("soldier")),
            candidates.stream().map(value -> value.receivedInformation().deliveredValue()).toList());
    }

    private static GameSession setup() {
        var session = net.methanium.veiled.game.fixtures.MeetingLedgerFixture.provocateurSession();
        var owner = session.players().getFirst();
        var voter = session.players().get(1);
        addVote(session, owner.id(), voter.id(), 41L, 10, "monk");
        addVote(session, owner.id(), voter.id(), 44L, 20, "soldier");
        return session;
    }

    private static void assertOldNominationsSuppressedAfterDeath(long tick) {
        var session = setup();
        recordDeathAndRevival(session, tick);
        assertTrue(registrationReport(session).isEmpty());
    }

    private static void assertOnlyRegistrationReport(GameSession session, java.util.UUID voter, String role) {
        var observations = registrationReport(session);
        assertEquals(1, observations.size());
        var observation = observations.getFirst();
        assertEquals(voter, observation.subject().players().getFirst());
        assertEquals(InformationValue.role(role), observation.mechanicalValue());
    }

    private static List<ObservationRequest> registrationReport(GameSession session) {
        SessionTestAccess.advanceRound(session);
        var result = ExpandedRoleTestSupport.trigger(session, 0,
            "provocateur_registration_report", new GameEvent.MorningStarted(1));
        assertTrue(result.successful());
        return result.effects().observations();
    }

    private static void recordDeathAndRevival(GameSession session, long tick) {
        var owner = session.players().getFirst();
        owner.markDead();
        session.ledger().death(new FactContext(0, MatchPhase.MEETING, tick),
            new DeathRecord(owner.id(), DeathCause.ABILITY, 0, MatchPhase.MEETING, List.of()));
        owner.revive();
    }

    private static net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution copyReport(GameSession session, KnowledgeEntry reading) {
        session.players().get(1).knowledge().add(reading);
        SessionTestAccess.advanceRound(session);
        return ExpandedRoleTestSupport.trigger(session, 0, "provocateur_copy_report", new GameEvent.MorningStarted(1));
    }

    private static void addVote(GameSession session, java.util.UUID owner, java.util.UUID voter,
            long nominationId, long createdAt, String registration) {
        var nominator = session.players().get(nominationId == 41L ? 2 : 3);
        session.ledger().nomination(new NominationRecord(0, createdAt, nominator.id(), owner, nominationId));
        session.ledger().vote(new VoteRecord(0, nominationId, owner, voter, VoteIntent.YES, true, false,
            true, true, null, null, List.of(new ObserverRegistrationSnapshot(owner,
                new RegistrationSnapshot(registration, Team.GOOD, RoleArchetype.VILLAGER)))));
    }

}
