package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.NominationRecord;
import net.methanium.veiled.game.history.ObserverRegistrationSnapshot;
import net.methanium.veiled.game.history.RegistrationSnapshot;
import net.methanium.veiled.game.history.VoteRecord;
import net.methanium.veiled.game.information.InformationSubject;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.KnowledgeEntry;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.information.InformationValueType;
import net.methanium.veiled.game.information.ReceivedInformationValue;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

class ProvocateurReportTest {
    @Test
    void repeatedYesVoterUsesLatestQualifyingNominationSnapshot() {
        var session = setup();
        session.advanceRound();
        var result = ExpandedRoleTestSupport.trigger(session, 0, "provocateur_registration_report", new GameEvent.MorningStarted(1));

        assertTrue(result.successful());
        assertEquals(1, result.effects().observations().size());
        var observation = result.effects().observations().getFirst();
        assertEquals(session.players().get(1).id(), observation.subject().players().getFirst());
        assertEquals(InformationValue.role("soldier"), observation.mechanicalValue());
    }

    @Test
    void deathAndRevivalSuppressesTheOldNominationReport() {
        var session = setup();
        var owner = session.players().getFirst();
        var record = new net.methanium.veiled.game.death.DeathRecord(owner.id(),
            net.methanium.veiled.game.DeathCause.ABILITY, 0, MatchPhase.MEETING, List.of());
        session.ledger().death(new net.methanium.veiled.game.history.FactContext(0, MatchPhase.MEETING, 21), record);
        owner.revive();
        session.advanceRound();

        var result = ExpandedRoleTestSupport.trigger(session, 0,
            "provocateur_registration_report", new GameEvent.MorningStarted(1));

        assertTrue(result.successful());
        assertTrue(result.effects().observations().isEmpty());
    }

    @Test
    void copiedInformationIsCopiedOncePerVoter() {
        var session = setup();
        var voter = session.players().get(1);
        voter.knowledge().add(new KnowledgeEntry(ObservationType.PLAYER_ROLE,
            InformationSubject.of(session.players().get(4).id()), InformationValue.role("monk"),
            "undertaker_info", 0, MatchPhase.NIGHT_RESOLUTION));
        session.advanceRound();
        var result = ExpandedRoleTestSupport.trigger(session, 0, "provocateur_copy_report", new GameEvent.MorningStarted(1));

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
        var voter = session.players().get(1);
        voter.knowledge().add(new KnowledgeEntry(ObservationType.PLAYER_ROLE,
            InformationSubject.of(session.players().get(4).id()), InformationValue.role("monk"),
            "undertaker_info", 0, MatchPhase.NIGHT_RESOLUTION,
            List.of(InformationValue.role("monk"), InformationValue.role("soldier"))));
        session.advanceRound();
        var result = ExpandedRoleTestSupport.trigger(session, 0, "provocateur_copy_report", new GameEvent.MorningStarted(1));
        var copied = result.effects().observations().getFirst();
        var candidates = copied.domain().validatedCandidates(session, copied);
        assertEquals(List.of(InformationValue.role("monk"), InformationValue.role("soldier")),
            candidates.stream().map(value -> value.receivedInformation().deliveredValue()).toList());
    }

    private static GameSession setup() {
        var session = TestSessionFactory.createConfiguredRoles("provocateur", "monk", "soldier", "butler", "poisoner", "imp");
        var owner = session.players().getFirst();
        ExpandedRoleTestSupport.assign(session, owner, session.content().role("provocateur"));
        var voter = session.players().get(1);
        addVote(session, owner.id(), voter.id(), 41L, 10, "monk");
        addVote(session, owner.id(), voter.id(), 44L, 20, "soldier");
        return session;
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
