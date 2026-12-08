package net.methanium.veiled.game.mechanics.meeting;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.methanium.veiled.game.content.ContentRuleContributions;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.fixtures.MeetingLedgerFixture;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.information.RegistrationCheckRecord;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationPurpose;
import net.methanium.veiled.game.mechanics.action.eligibility.ActionCommitmentScope;
import net.methanium.veiled.game.mechanics.action.mutation.ActionMutationPolicy;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.GameSession;
import org.junit.jupiter.api.Test;

class VoteObservationRuleTest {
    @Test
    void provocateurCapturesTheVotersRegistrationBeforeTheVoterAdvances() {
        assertVoteObservation(MeetingLedgerFixture.provocateurSession(), "provocateur_vote_registration",
            RegistrationPurpose.INFORMATION);
    }

    @Test
    void customNomineeRuleCanChooseRegistrationPurpose() {
        var core = TestSessionFactory.initializeCoreContent();
        var contributions = new ContentRuleContributions(Map.of(), List.of(), session -> ActionCommitmentScope.NONE,
            ActionMutationPolicy.NONE, Map.of(), Map.of("monk", (session, nominee, voter) -> Optional.of(
                new VoteObservationRule.RegistrationQuery(nominee.id(), RegistrationPurpose.ABILITY_RULE, "custom_vote"))),
            Map.of(), List.of());
        var content = TestSessionFactory.withRuleContributions(core, contributions);
        assertVoteObservation(TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(),
            content, "monk", "soldier", "imp"), "custom_vote", RegistrationPurpose.ABILITY_RULE);
    }

    private static void assertVoteObservation(GameSession session, String source, RegistrationPurpose purpose) {
        var nominee = session.players().getFirst();
        var voter = session.players().get(1);
        var coordinator = new MeetingVotingCoordinator(session, session.meeting());
        coordinator.currentVote = new VoteSession(nominee.id(), List.of(voter.id(), nominee.id()));
        try (var capture = session.ledger().captureFacts(id -> {
            if (session.ledger().fact(id).orElseThrow().value() instanceof RegistrationCheckRecord)
                assertEquals(voter.id(), coordinator.currentVote.currentVoter());
        })) {
            coordinator.lockCurrentVoter(0);
        }

        PlayerTestAccess.setTeamOverride(voter, Team.BAD);
        var snapshot = coordinator.observerRegistrationSnapshots.get(voter.id());
        assertEquals(nominee.id(), snapshot.observer());
        assertEquals(Team.GOOD, snapshot.registration().team());
        var history = session.ledger().factValues(RegistrationCheckRecord.class).getFirst();
        assertEquals(source, history.abilityId());
        assertEquals(voter.id(), history.subject());
        assertEquals(purpose, history.resolution().purpose());
        assertEquals(nominee.id(), coordinator.currentVote.currentVoter());
    }
}
