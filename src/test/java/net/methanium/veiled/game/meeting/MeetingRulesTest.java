package net.methanium.veiled.game.meeting;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.FakeMatchHost;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.match.*;
import net.methanium.veiled.server.runtime.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.model.GameConfigBuilder;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.debug.InMemoryMatchAuditStore;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;
import net.methanium.veiled.network.view.gameplay.publicview.EarlyEndVoteView;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesConsumption;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;

class MeetingRulesTest {
    private GameSession session;
    private HandStateService hands;
    private FakeMatchHost host;

    @BeforeEach
    void setup() {
        createSession();
        SessionTestAccess.beginMeeting(session, 100);
        session.beginMeetingDiscussion();
    }

    private void createSession() {
        GameSession base = TestSessionFactory.createConfiguredRoles("chef", "imp", "chef", "chef", "chef", "chef", "chef");
        var builder = GameConfigBuilder.from(GameConfigs.standard());
        builder.meetingTicks = 1_000;
        builder.defenderVoiceGain = 2.0D;
        var players = new LinkedHashMap<UUID, GamePlayer>();
        base.players().forEach(player -> players.put(player.id(), player));
        hands = new HandStateService();
        host = new FakeMatchHost();
        session = new GameSession(base.matchId(), host, builder.build(), base.rosterConfiguration(),
            base.map(), players, base.roster(), 0, hands, new InMemoryMatchAuditStore(), ContentCatalog.fromRegistries());
        for (int index = 0; index < session.players().size(); index++) player(index).setSeatIndex(index);
    }

    @Test
    void interruptedBallotDoesNotSpendAnIndexedRule() {
        var voter = session.meeting().createVotingOrder(id(1)).getFirst();
        var rule = prepareFirstYesBallot(voter);

        session.nominate(id(0), id(1));
        session.tick(session.currentTick() + session.meeting().remainingTicks(session.currentTick()));
        session.tick(session.meeting().nominationEndTick());
        assertEquals(voter, session.meeting().currentVoter());
        session.tick(session.currentTick() + session.meeting().remainingTicks(session.currentTick()));
        assertEquals(VoteIntent.YES, session.meeting().lockedVoteIntent(voter));
        assertFalse(session.voteEffects().consumed(rule));

        session.beginGameEnd();
        assertFalse(session.voteEffects().consumed(rule));
        assertTrue(session.ledger().facts(FirstYesConsumption.class).isEmpty());
    }

    @Test
    void settledBallotsSpendAnIndexedRuleOnlyOnce() {
        var voter = id(2);
        var rule = prepareFirstYesBallot(voter);

        nominateAndFinishVote(0, 1);
        assertTrue(session.voteEffects().consumed(rule));
        nominateAndFinishVote(0, 3);

        assertEquals(1, session.ledger().facts(FirstYesConsumption.class).size());
        var votes = session.ledger().votesInRound(session.round()).stream().filter(vote -> vote.voter().equals(voter)).toList();
        assertEquals(2, votes.size());
        assertFalse(votes.getFirst().effectiveYes());
        assertTrue(votes.getLast().effectiveYes());
    }

    private FirstYesVoteRule prepareFirstYesBallot(UUID voter) {
        var rule = new FirstYesVoteRule(id(0), voter, "test_first_yes", "test", session.round(), 10);
        session.ledger().recordFact(session.factContext(), rule);
        hands.set(voter, HandState.UP);
        return rule;
    }

    @Test
    void fourthNominationBySamePlayerIsRejected() {
        exhaustNominations();
        assertEquals(0, session.meeting().nominationsRemaining(id(0)));
        assertRejectedNomination(0, 4, "NOMINATION_NOMINATOR_LIMIT_REACHED");
    }

    @Test
    void voteHistoryCapturesApprenticeAllegiance() {
        var apprentice = player(2);
        ExpandedRoleTestSupport.assign(session, apprentice, session.content().role("apprentice"));
        var allegiance = net.methanium.veiled.game.content.role.definition.Team.BAD;
        session.selectedRoles().changeTeam(new net.methanium.veiled.game.mechanics.action.effect.role.TeamChangeEffect(
            apprentice.id(), apprentice.id(), allegiance, "apprentice"));

        nominateAndFinishVote(0, 3);

        var locked = session.ledger().factValues(net.methanium.veiled.game.history.meeting.VoteLockedRecord.class).stream()
            .filter(vote -> vote.voter().equals(apprentice.id())).findFirst().orElseThrow();
        var finalVote = session.ledger().votesInRound(session.round()).stream()
            .filter(vote -> vote.voter().equals(apprentice.id())).findFirst().orElseThrow();
        assertEquals("apprentice", locked.role().roleId());
        assertEquals(allegiance, locked.role().team());
        assertEquals(locked.role(), finalVote.voterRole());
    }

    @Test
    void councillorVetoPausesExecutionsAndPreservesTheVoteHistory() {
        ExpandedRoleTestSupport.assign(session, player(0), session.content().role("councillor"));
        session.players().forEach(player -> hands.set(player.id(), HandState.UP));
        nominateAndFinishVote(0, 3);
        var votes = session.ledger().votesInRound(session.round());
        session.meeting().skipPhase();
        assertEquals(MeetingState.EXECUTION_POSITIONING, session.meeting().state());
        assertEquals(1, session.prompts().pending().size());
        var prompt = session.prompts().pending().iterator().next();
        assertEquals(net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility.PRIVATE, prompt.visibility());
        assertFalse(prompt.targetSpec().excludedPlayers().contains(id(3)));
        assertTrue(prompt.targetSpec().excludedPlayers().contains(id(1)));
        session.meeting().tick(session.currentTick() + 1_000);
        assertTrue(player(3).alive());
        session.answerPrompt(id(0), prompt.promptId(), new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.PlayerTarget(id(3)));
        assertTrue(session.meeting().boardOccupants().isEmpty());
        assertEquals(votes, session.ledger().votesInRound(session.round()));
        assertFalse(ExpandedRoleTestSupport.ability(player(0), "councillor_veto").hasUses());
        assertFalse(session.publicDeclarations().isEmpty());
        session.meeting().tick(session.currentTick() + 1_001);
        assertTrue(session.ledger().executions().isEmpty());
    }

    @Test
    void councillorsArePromptedInSeatOrderAndSkippingDoesNotConsumeTheUse() {
        for (int index : java.util.List.of(0, 2)) ExpandedRoleTestSupport.assign(session, player(index), session.content().role("councillor"));
        session.players().forEach(player -> hands.set(player.id(), HandState.UP));
        nominateAndFinishVote(0, 3);
        session.meeting().skipPhase();
        var first = session.prompts().pending().iterator().next();
        assertEquals(id(0), first.player());
        session.skipPrompt(id(0), first.promptId());
        assertTrue(ExpandedRoleTestSupport.ability(player(0), "councillor_veto").hasUses());
        session.meeting().tick(session.currentTick() + 1);
        var second = session.prompts().pending().iterator().next();
        assertEquals(id(2), second.player());
        session.answerPrompt(id(2), second.promptId(), new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.PlayerTarget(id(3)));
        assertTrue(session.meeting().boardOccupants().isEmpty());
        assertTrue(ExpandedRoleTestSupport.ability(player(0), "councillor_veto").hasUses());
    }

    @Test
    void fourthNominationOfSamePlayerIsRejected() {
        nominateAndFinishVote(0, 1);
        nominateAndFinishVote(2, 3);
        nominateAndFinishVote(2, 1);
        nominateAndFinishVote(3, 4);
        nominateAndFinishVote(3, 1);
        nominateAndFinishVote(4, 5);
        assertRejectedNomination(4, 1, "NOMINATION_NOMINEE_LIMIT_REACHED");
    }

    @Test
    void sameNomineeCanBeNominatedConsecutively() {
        nominateAndFinishVote(0, 1);
        session.nominate(id(2), id(1));
    }

    @Test
    void sameNominatorNomineePairCannotBeRepeated() {
        nominateAndFinishVote(0, 1);
        nominateAndFinishVote(2, 3);
        var nomination = new PlayerViewService().build(session, id(0)).nomination();
        assertEquals(2, nomination.remainingNominations());
        assertTrue(nomination.blockedTargets().contains(id(1)));
        assertRejectedNomination(0, 1, "NOMINATION_PAIR_ALREADY_USED");
    }

    @Test
    void rejectedNominationDoesNotEnterLedgerOrConsumeAllowance() {
        session.callEarlyEnd(id(0));
        player(1).markDead();
        assertRejectedNomination(2, 1, "TARGET_DEAD");
        assertTrue(session.meeting().earlyEndVoteActive());
        assertEquals(3, session.meeting().nominationsRemaining(id(2)));
    }

    @Test
    void acceptedNominationCancelsEarlyEndAndReturnsToSeatsBeforeDefence() {
        assertNull(host.defendingSpeaker);
        session.callEarlyEnd(id(0));
        assertTrue(session.meeting().earlyEndVoteActive());
        assertTrue(new PlayerViewService().build(session, id(1)).nomination().available());
        session.nominate(id(1), id(2));
        assertFalse(session.meeting().earlyEndVoteActive());
        assertEquals(MeetingState.RETURNING_TO_SEATS, session.meeting().state());
        assertEquals(id(2), session.meeting().currentNominee());
        assertNull(host.defendingSpeaker);
        assertEquals(400, session.meeting().remainingTicks(100));
        session.meeting().tick(499);
        assertEquals(MeetingState.RETURNING_TO_SEATS, session.meeting().state());
        session.meeting().tick(500);
        assertEquals(MeetingState.NOMINATION_PENDING, session.meeting().state());
        assertEquals(id(2), host.defendingSpeaker);
        assertEquals(2.0D, host.defendingGain);
        assertEquals(400, session.meeting().remainingTicks(500));
        session.meeting().tick(900);
        assertEquals(MeetingState.VOTING, session.meeting().state());
        assertNull(host.defendingSpeaker);
        assertEquals(1.0D, host.defendingGain);
        long voterTicks = session.meeting().remainingTicks(900);
        assertTrue(voterTicks >= 40 && voterTicks <= 80);
        assertEquals(0, voterTicks % 5);
    }

    @Test
    void nomineeDeathDuringDefenceClearsTheSpeaker() {
        session.nominate(id(1), id(2));
        session.meeting().tick(500);
        assertEquals(MeetingState.NOMINATION_PENDING, session.meeting().state());
        assertEquals(id(2), host.defendingSpeaker);
        player(2).markDead();
        session.meeting().tick(501);
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
        assertNull(host.defendingSpeaker);
        assertEquals(1.0D, host.defendingGain);
    }

    @Test
    void newMeetingClearsThePreviousDefender() {
        session.nominate(id(1), id(2));
        session.meeting().tick(500);
        assertEquals(id(2), host.defendingSpeaker);
        session.meeting().begin(501);
        assertNull(host.defendingSpeaker);
        assertEquals(1.0D, host.defendingGain);
    }

    @Test
    void matchShutdownDuringDefenceClearsTheSpeaker() {
        createSession();
        session.start();
        SessionTestAccess.beginMeeting(session, 100);
        session.beginMeetingDiscussion();
        session.nominate(id(1), id(2));
        session.meeting().tick(500);
        assertEquals(id(2), host.defendingSpeaker);
        session.shutdown();
        assertNull(host.defendingSpeaker);
        assertEquals(1.0D, host.defendingGain);
    }

    @Test
    void consecutiveNominationCancelsEarlyEnd() {
        nominateAndFinishVote(0, 1);
        session.callEarlyEnd(id(2));
        session.nominate(id(2), id(1));
        assertFalse(session.meeting().earlyEndVoteActive());
    }

    @Test
    void ghostCannotNominateOrInterruptEarlyEnd() {
        player(3).markDead();
        session.callEarlyEnd(id(0));
        assertRejectedNomination(3, 2, "NOMINATOR_CANNOT_NOMINATE");
        assertTrue(session.meeting().earlyEndVoteActive());
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
    }

    @Test
    void selfNominationIsStillAcceptedAndUsesThePair() {
        nominateAndFinishVote(0, 0);
        nominateAndFinishVote(1, 2);
        assertRejectedNomination(0, 0, "NOMINATION_PAIR_ALREADY_USED");
    }

    @Test
    void ghostCannotCallEarlyEndOrSeeItsControls() {
        player(1).markDead();
        assertEquals("EARLY_END_GHOST_CANNOT_CALL",
            assertThrows(GameRuleException.class, () -> session.callEarlyEnd(id(1))).getMessage());
        session.callEarlyEnd(id(0));
        assertEquals(EarlyEndVoteView.inactive(), new PlayerViewService().build(session, id(1)).earlyEndVote());
    }

    @Test
    void ghostHandDoesNotContributeToEarlyEndThreshold() {
        player(1).markDead();
        session.callEarlyEnd(id(0));
        handsUp(2, 3, 1);
        session.meeting().tick(200);
        assertFalse(session.meeting().earlyEndVoteActive());
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
    }

    @Test
    void earlyEndGhostHandDoesNotConsumeDeadYesVote() {
        player(1).markDead();
        int before = player(1).voting().deadYesVotesRemaining();
        session.callEarlyEnd(id(0));
        hands.set(id(1), HandState.UP);
        session.meeting().tick(200);
        assertEquals(before, player(1).voting().deadYesVotesRemaining());
    }

    @Test
    void earlyEndCallerCountsAsAnApprovalWithoutRaisingHand() {
        session.callEarlyEnd(id(0));
        handsUp(1, 2, 3, 4);
        assertEquals(HandState.DOWN, session.handState(id(0)));
        session.meeting().tick(200);
        assertFalse(session.meeting().earlyEndVoteActive());
        assertNotEquals(MeetingState.DISCUSSION, session.meeting().state());
    }

    @Test
    void earlyEndFailsOneApprovalBelowTwoThirds() {
        session.callEarlyEnd(id(0));
        handsUp(1, 2, 3);
        session.meeting().tick(200);
        assertFalse(session.meeting().earlyEndVoteActive());
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
    }

    @Test
    void executionBoardOccupantRemainsInEarlyEndElectorate() {
        startEarlyEndWithBoardOccupant();
        handsUp(2, 3, 4);
        long endTick = session.currentTick() + session.config().earlyEndVoteTicks();
        session.tick(endTick);
        assertFalse(session.meeting().earlyEndVoteActive());
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
    }

    @Test
    void executionBoardOccupantCanApproveEarlyEnd() {
        startEarlyEndWithBoardOccupant();
        handsUp(1, 2, 3, 4);
        long endTick = session.currentTick() + session.config().earlyEndVoteTicks();
        session.tick(endTick);
        assertFalse(session.meeting().earlyEndVoteActive());
        assertEquals(MeetingState.EXECUTION_POSITIONING, session.meeting().state());
    }

    @Test
    void ghostsAndDisconnectedPlayersAreExcludedFromEarlyEndElectorate() {
        player(1).markDead();
        player(2).setConnected(false);
        session.callEarlyEnd(id(0));
        handsUp(3, 4, 5);
        assertTrue(session.meeting().earlyEndVoteActive());
        session.meeting().tick(199);
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
        session.meeting().tick(200);
        assertFalse(session.meeting().earlyEndVoteActive());
        assertNotEquals(MeetingState.DISCUSSION, session.meeting().state());
    }

    @Test
    void allLivingConnectedHandsUpUsesExistingExecutionPipeline() {
        session.players().forEach(player -> hands.set(player.id(), HandState.UP));
        nominateAndFinishVote(0, 1);
        assertEquals(java.util.List.of(id(1)), session.meeting().boardOccupants());
        session.callEarlyEnd(id(0));
        long endTick = session.currentTick() + session.config().earlyEndVoteTicks();
        session.tick(endTick - 1);
        assertTrue(session.meeting().earlyEndVoteActive());
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
        session.tick(endTick);
        assertFalse(session.meeting().earlyEndVoteActive());
        assertEquals(MeetingState.EXECUTION_POSITIONING, session.meeting().state());
        assertEquals(100, session.meeting().remainingTicks(session.currentTick()));
        assertTrue(session.players().stream().allMatch(player -> session.handState(player.id()) == HandState.UP));
    }

    @Test
    void earlyEndExpiresWithoutExtendingDiscussion() {
        session.callEarlyEnd(id(0));
        handsUp(1, 2, 3);
        session.meeting().tick(150);
        assertTrue(session.meeting().earlyEndVoteActive());
        assertEquals(950, session.meeting().discussionRemainingTicks());
        assertEquals(50, session.meeting().earlyEndVoteRemainingTicks(150));
        session.meeting().tick(200);
        assertFalse(session.meeting().earlyEndVoteActive());
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
        assertEquals(900, session.meeting().discussionRemainingTicks());
    }

    @Test
    void thresholdReachedOnFinalTickStillPasses() {
        session.callEarlyEnd(id(0));
        handsUp(1, 2, 3);
        session.meeting().tick(199);
        assertTrue(session.meeting().earlyEndVoteActive());
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
        hands.set(id(4), HandState.UP);
        session.meeting().tick(200);
        assertFalse(session.meeting().earlyEndVoteActive());
        assertNotEquals(MeetingState.DISCUSSION, session.meeting().state());
    }

    @Test
    void normalDiscussionExpiryClearsEarlyEnd() {
        session.meeting().tick(1_050);
        session.tick(1_050);
        session.callEarlyEnd(id(0));
        session.meeting().tick(1_100);
        assertFalse(session.meeting().earlyEndVoteActive());
        assertNotEquals(MeetingState.DISCUSSION, session.meeting().state());
    }

    @Test
    void samePlayerCannotSpamEarlyEndCallsAndRejectedCallsConsumeNothing() {
        session.callEarlyEnd(id(0));
        assertEquals("EARLY_END_ALREADY_ACTIVE",
            assertThrows(GameRuleException.class, () -> session.callEarlyEnd(id(1))).getMessage());
        session.meeting().tick(200);
        assertEquals("EARLY_END_CALL_LIMIT_REACHED",
            assertThrows(GameRuleException.class, () -> session.callEarlyEnd(id(0))).getMessage());
        assertFalse(session.meeting().canCallEarlyEnd(id(0)));
        assertTrue(session.meeting().canCallEarlyEnd(id(1)));
        session.callEarlyEnd(id(1));
        assertTrue(session.meeting().earlyEndVoteActive());
    }

    @Test
    void disconnectedCallerIsRejectedAndEmptyElectorateCannotPass() {
        player(0).setConnected(false);
        assertEquals("EARLY_END_CALLER_DISCONNECTED",
            assertThrows(GameRuleException.class, () -> session.callEarlyEnd(id(0))).getMessage());
        player(0).setConnected(true);
        session.callEarlyEnd(id(0));
        session.players().forEach(player -> player.setConnected(false));
        session.meeting().tick(200);
        assertFalse(session.meeting().earlyEndVoteActive());
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
    }

    @Test
    void nextMeetingResetsCallsAndUsesOnlyItsOwnNominationHistory() {
        exhaustNominations();
        session.callEarlyEnd(id(0));
        SessionTestAccess.advanceRound(session);
        session.meeting().begin(session.currentTick());
        session.beginMeetingDiscussion();
        assertFalse(session.meeting().earlyEndVoteActive());
        assertTrue(session.meeting().canCallEarlyEnd(id(0)));
        assertEquals(3, session.meeting().nominationsRemaining(id(0)));
        session.callEarlyEnd(id(0));
        session.nominate(id(0), id(1));
        assertFalse(session.meeting().earlyEndVoteActive());
        assertEquals(1, session.ledger().nominationsInRound(session.round()).size());
    }

    private void exhaustNominations() {
        for (int nominee = 1; nominee <= 3; nominee++) nominateAndFinishVote(0, nominee);
    }

    private void nominateAndFinishVote(int nominator, int nominee) {
        session.nominate(id(nominator), id(nominee));
        net.methanium.veiled.game.fixtures.TestSessionFactory.finishNominationVote(session);
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
    }

    private void assertRejectedNomination(int nominator, int nominee, String reason) {
        var timeline = session.ledger().timeline();
        int remaining = session.meeting().nominationsRemaining(id(nominator));
        assertEquals(reason, assertThrows(GameRuleException.class,
            () -> session.nominate(id(nominator), id(nominee))).getMessage());
        assertEquals(timeline, session.ledger().timeline());
        assertEquals(remaining, session.meeting().nominationsRemaining(id(nominator)));
        assertEquals(MeetingState.DISCUSSION, session.meeting().state());
        assertNull(session.meeting().currentNominee());
    }

    private GamePlayer player(int index) { return session.players().get(index); }
    private UUID id(int index) { return player(index).id(); }
    private void handsUp(int... seats) {
        for (int seat : seats) hands.set(id(seat), HandState.UP);
    }

    private void startEarlyEndWithBoardOccupant() {
        session.players().forEach(player -> hands.set(player.id(), HandState.UP));
        nominateAndFinishVote(0, 1);
        assertTrue(session.meeting().boardOccupants().contains(id(1)));
        session.players().forEach(player -> hands.set(player.id(), HandState.DOWN));
        session.callEarlyEnd(id(0));
    }

}
