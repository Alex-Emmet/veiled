package net.methanium.veiled.game.session;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.history.meeting.BallotCloseRecord;
import net.methanium.veiled.game.history.meeting.VoteLockedRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteChangeCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.network.recap.RecapCodec;
import net.methanium.veiled.presentation.recap.MatchRecapProjector;
import net.methanium.veiled.presentation.recap.RecapHistoryFixture;
import org.junit.jupiter.api.Test;

class MatchRecapProjectionTest {
    @Test void committedTransfersRemainConnectedThroughMastermindToSaintExecution() {
        var session = ExpandedRoleTestSupport.session("imp", "scarlet_woman", "poisoner", "mastermind",
            "snake_charmer", "saint", "chef", "monk", "soldier");
        session.executePlayer(session.players().get(0).id());
        assertEquals("imp", session.players().get(1).role().definition().id());
        SessionTestAccess.beginLaterNight(session, 0);
        session.forceCloseNightSelection();
        var selfKill = ExpandedRoleTestSupport.resolve(session, 1, "imp_kill", ExpandedRoleTestSupport.target(session, 1));
        session.applyAbilityResolutions(List.of(selfKill), DeathCause.NIGHT_KILL);
        settle(session);
        assertFalse(session.players().get(1).alive());
        assertEquals("imp", session.players().get(2).role().definition().id());
        assertNull(session.outcome(), "Imp succession must settle before outcome evaluation");
        var charm = ExpandedRoleTestSupport.resolve(session, 4, "snake_charmer_choose", ExpandedRoleTestSupport.target(session, 2));
        session.applyAbilityResolutions(List.of(charm), DeathCause.ABILITY);
        // The acquired Imp still has a legal same-night action; Soldier survives it.
        for (var prompt : session.prompts().pending())
            session.answerPrompt(prompt.player(), prompt.promptId(), ExpandedRoleTestSupport.target(session, 8));
        settle(session);
        assertEquals("imp", session.players().get(4).role().definition().id());
        assertEquals("lunatic", session.players().get(2).role().definition().id());
        assertNull(session.outcome(), "Paired transfer must settle before outcome evaluation");
        SessionTestAccess.beginMeeting(session, 1);
        session.executePlayer(session.players().get(4).id());
        settle(session);
        assertTrue(session.players().get(3).role().memory().get(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isPresent());
        assertNull(session.outcome());
        SessionTestAccess.advanceRound(session);
        session.executePlayer(session.players().get(5).id());
        settle(session);
        assertEquals(net.methanium.veiled.game.content.role.definition.Team.BAD, session.outcome().winningTeam());
        var recap = new MatchRecapProjector().project(session);
        var transfers = recap.story().contributions().stream().filter(event -> event.kind() == net.methanium.veiled.presentation.recap.model.ResultContribution.Kind.SUCCESSION
            || event.kind() == net.methanium.veiled.presentation.recap.model.ResultContribution.Kind.TRANSFER).map(event -> event.presentationId()).toList();
        assertEquals(List.of("scarlet_succession", "imp_succession", "snake_charm"), transfers);
        assertTrue(recap.story().endingRuleIds().contains("saint_executed"));
        assertEquals(recap, RecapCodec.decode(RecapCodec.encode(recap)));
    }

    private static void settle(GameSession session) {
        for (long tick = session.currentTick() + 1; !session.resolution().stable() && tick < session.currentTick() + 100; tick++)
            session.resolution().pumpForTick(tick);
        assertTrue(session.resolution().stable(), "The configured transfer sequence must fully commit");
    }

    @Test void groupedHistoryAndInterruptedBallotSurviveCodec() {
        var history = new RecapHistoryFixture();
        var ledger = history.session.ledger();
        ledger.abilityDecision(history.night, history.selection());
        var effect = ledger.recordFact(history.night, history.poison(history.target));
        ledger.actionResolution(history.night, history.resolution(effect.id()));
        ledger.nomination(history.meeting, history.nomination);
        ledger.recordFact(history.meeting, history.checkpoint);
        long ballot = history.nomination.nominationId();
        ledger.recordFact(history.meeting, new VoteLockedRecord(ballot, history.actor, VoteIntent.YES, true, false, false,
            BaseVoteCause.DEVOURED, 1, null, null, List.of(), new VoteChangeCause("devoured", history.target, "imp", "chef_info")));
        ledger.recordFact(history.meeting, new BallotCloseRecord(ballot, BallotCloseRecord.Status.INTERRUPTED_BY_MATCH_END, null));

        var recap = new MatchRecapProjector().project(history.session);
        var decoded = RecapCodec.decode(RecapCodec.encode(recap));
        var action = decoded.rows().stream().filter(row -> row.sentence().key().equals("result.veiled.history.choice")).findFirst().orElseThrow();
        assertEquals(2, action.details().size());
        assertEquals(1, action.section().round());
        var nomination = decoded.rows().stream().filter(row -> row.sentence().key().equals("result.veiled.history.nomination_interrupted")).findFirst().orElseThrow();
        var voters = nomination.ballot().orElseThrow().voters();
        assertEquals("result.veiled.ballot.reason.devoured", voters.get(0).reasons().getFirst().key());
        assertEquals(net.methanium.veiled.presentation.recap.model.BallotEntryStatus.NOT_REACHED, voters.get(1).status());
    }
}
