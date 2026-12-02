package net.methanium.veiled.game.meeting;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.model.GameConfigBuilder;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.game.development.DevelopmentAbilities;
import net.methanium.veiled.game.development.DevelopmentRoles;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteResolution;
import net.methanium.veiled.game.mechanics.meeting.VoteResolver;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteProgress;
import net.methanium.veiled.game.mechanics.meeting.VoteSession;
import net.methanium.veiled.game.mechanics.meeting.voting.state.LockedVote;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteLockContext;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;

class VoteResolverTest {
    @BeforeEach
    void setup() {
        DevelopmentAbilities.initialize();
        DevelopmentRoles.initialize();
    }

    @Test
    void devouredVoteUsesStatusProvenanceAtCountTime() {
        GameSession session = session(2);
        var source = session.players().getFirst();
        var voter = session.players().get(1);
        var vote = new VoteSession(source.id(), List.of(voter.id()));
        vote.lock(new LockedVote(voter.id(), VoteIntent.YES, true, true, false, 0, null, null, List.of()));
        var provenance = new net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance(source.id(), UUID.randomUUID(), "devourer_devour");
        session.statuses().apply(new net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication(source.id(), voter.id(),
            net.methanium.veiled.game.content.core.CoreStatuses.DEVOURED, 0), provenance);

        var evaluation = new VoteResolver().evaluate(session, vote);
        var change = evaluation.votes().getFirst().changes().getFirst();
        assertEquals(EffectiveVoteState.NO, change.after());
        assertEquals(source.id(), change.cause().sourcePlayer());
        assertEquals("devourer_devour", change.cause().sourceAbilityId());
        session.statuses().remove(voter, net.methanium.veiled.game.content.core.CoreStatuses.DEVOURED);
        assertEquals(source.id(), change.cause().sourcePlayer());
        assertEquals(EffectiveVoteState.YES, new VoteResolver().evaluate(session, vote).votes().getFirst().counted());
    }

    @Test
    void livingYesAndNoUseLockedIntents() {
        GameSession session = session(2);
        List<GamePlayer> players = session.players();
        VoteResolution resolution = resolve(session, players, Map.of(
            players.get(0).id(), VoteIntent.YES,
            players.get(1).id(), VoteIntent.NO
        ));

        assertTrue(resolution.baseVotes().get(players.get(0).id()));
        assertFalse(resolution.baseVotes().get(players.get(1).id()));
        assertEquals(1, resolution.yesCount());
    }

    @Test
    void requiredThresholdTracksCurrentLivingCount() {
        GameSession session = session(5);
        VoteSession vote = new VoteSession(session.players().getFirst().id(),
            session.players().stream().map(GamePlayer::id).toList());
        VoteResolver resolver = new VoteResolver();

        VoteProgress before = resolver.resolveProgress(session, vote);
        assertEquals(5, before.livingCount());
        assertEquals(3, before.requiredCount());

        session.players().getLast().markDead();
        VoteProgress after = resolver.resolveProgress(session, vote);
        assertEquals(4, after.livingCount());
        assertEquals(2, after.requiredCount());
    }

    @Test
    void deadYesContributesWithoutChangingLivingThreshold() {
        GameSession session = session(5);
        GamePlayer dead = session.players().getLast();
        dead.markDead();
        VoteSession vote = new VoteSession(session.players().getFirst().id(),
            session.players().stream().map(GamePlayer::id).toList());
        vote.lock(new LockedVote(dead.id(), VoteIntent.YES, false, true, true, 0,
            null, null, List.of()));

        VoteProgress progress = new VoteResolver().resolveProgress(session, vote);
        assertEquals(4, progress.livingCount());
        assertEquals(2, progress.requiredCount());
        assertEquals(1, progress.yesCount());
    }

    @Test
    void discussionTimerFreezesDuringNominationAndVotingThenResumes() {
        GameSession session = session(2, 100, 0);
        var meeting = session.meeting();
        GamePlayer nominator = session.players().getFirst();
        GamePlayer nominee = session.players().get(1);
        session.players().forEach(player ->
            PlayerTestAccess.setRole(player, new RoleInstance(RoleRegistry.get("test_roster_modifier"))));
        long start = 0;

        meeting.beginDiscussion(start);
        meeting.tick(start + 40);
        long beforeNomination = meeting.discussionRemainingTicks();

        meeting.nominate(nominator.id(), nominee.id());
        long returnEnd = session.currentTick() + 400;
        meeting.tick(returnEnd);
        long voteStart = returnEnd + session.config().nominationDelayTicks();
        meeting.tick(voteStart);
        assertEquals(beforeNomination, meeting.discussionRemainingTicks());

        long tick = voteStart;
        while (meeting.state() == MeetingState.VOTING) {
            tick += 100;
            meeting.tick(tick);
        }

        assertEquals(MeetingState.DISCUSSION, meeting.state());
        assertEquals(beforeNomination, meeting.discussionRemainingTicks());

        meeting.tick(tick + 1);
        assertEquals(beforeNomination - 1, meeting.discussionRemainingTicks());
    }

    @Test
    void deadYesConsumesOnce() {
        GameSession session = session(2);
        GamePlayer dead = session.players().getFirst();
        dead.markDead();

        VoteResolution first = resolve(session, session.players(), Map.of(dead.id(), VoteIntent.YES));
        VoteResolution second = resolve(session, session.players(), Map.of(dead.id(), VoteIntent.YES));

        assertTrue(first.baseVotes().get(dead.id()));
        assertFalse(second.baseVotes().get(dead.id()));
    }

    @Test
    void deadNoConsumesNothing() {
        GameSession session = session(2);
        GamePlayer dead = session.players().getFirst();
        dead.markDead();

        resolve(session, session.players(), Map.of(dead.id(), VoteIntent.NO));
        VoteResolution next = resolve(session, session.players(), Map.of(dead.id(), VoteIntent.YES));

        assertTrue(next.baseVotes().get(dead.id()));
    }

    @Test
    void exhaustedDeadYesBecomesNo() {
        GameSession session = session(2);
        GamePlayer dead = session.players().getFirst();
        dead.markDead();
        dead.voting().consumeDeadYes();

        VoteResolution resolution = resolve(session, session.players(), Map.of(dead.id(), VoteIntent.YES));

        assertFalse(resolution.baseVotes().get(dead.id()));
    }

    @Test
    void aliveYesRemainsValidAfterVoterDies() {
        GameSession session = session(2);
        GamePlayer voter = session.players().getFirst();
        int deadYesBefore = voter.voting().deadYesVotesRemaining();
        VoteSession vote = new VoteSession(session.players().get(1).id(), List.of(voter.id()));
        vote.lock(new LockedVote(voter.id(), VoteIntent.YES, true, true, false, 0,
            null, null, List.of()));

        voter.markDead();
        var progress = new VoteResolver().resolveProgress(session, vote);

        assertEquals(EffectiveVoteState.YES, progress.effectiveVotes().get(voter.id()));
        assertEquals(deadYesBefore, voter.voting().deadYesVotesRemaining());
        assertEquals(1, progress.livingCount());
    }

    @Test
    void butlerFollowsMastersYes() {
        var fixture = butlerMasterVote(VoteIntent.YES);
        assertTrue(fixture.resolution().effectiveVotes().get(fixture.butler().id()));
    }

    @Test
    void butlerFollowsMastersNo() {
        var fixture = butlerMasterVote(VoteIntent.NO);
        assertFalse(fixture.resolution().effectiveVotes().get(fixture.butler().id()));
    }

    @Test
    void deadButlerModifierDoesNotRun() {
        GameSession session = butlerSession();
        GamePlayer butler = session.players().getFirst();
        GamePlayer master = session.players().get(1);
        butler.markDead();

        VoteResolution resolution = resolve(session, session.players(), Map.of(
            butler.id(), VoteIntent.YES,
            master.id(), VoteIntent.NO
        ));

        assertTrue(resolution.effectiveVotes().get(butler.id()));
    }

    private static GameSession butlerSession() {
        var session = session(2);
        var master = session.players().get(1);
        PlayerTestAccess.setRole(session.players().getFirst(), new RoleInstance(butlerRole(master.id())));
        return session;
    }

    private record ButlerVote(GamePlayer butler, VoteResolution resolution) {}

    private static ButlerVote butlerMasterVote(VoteIntent masterVote) {
        GameSession session = butlerSession();
        GamePlayer butler = session.players().getFirst();
        GamePlayer master = session.players().get(1);
        VoteResolution resolution = resolve(session, session.players(), Map.of(
            butler.id(), VoteIntent.YES,
            master.id(), masterVote
        ));
        return new ButlerVote(butler, resolution);
    }

    private static VoteResolution resolve(
        GameSession session,
        List<GamePlayer> players,
        Map<UUID, VoteIntent> intents
    ) {
        VoteSession vote = new VoteSession(players.getFirst().id(), players.stream().map(GamePlayer::id).toList());
        for (GamePlayer player : players) {
            VoteIntent intent = intents.getOrDefault(player.id(), VoteIntent.NO);
            boolean aliveAtLock = player.alive();
            boolean baseYes = intent == VoteIntent.YES && aliveAtLock;
            boolean consumedDeadYes = intent == VoteIntent.YES && !aliveAtLock && player.voting().consumeDeadYes();
            baseYes |= consumedDeadYes;
            var snapshots = player.role() == null ? List.<net.methanium.veiled.game.mechanics.meeting.voting.state.VoteModifierSnapshot>of()
                : player.role().definition().voteModifiers().stream()
                    .filter(binding -> binding.active(session, player))
                    .map(RoleModifierBinding::modifier)
                    .map(modifier -> modifier.snapshot(new VoteLockContext(session, player))).toList();
            vote.lock(new LockedVote(player.id(), intent, aliveAtLock, baseYes, consumedDeadYes,
                vote.nextLockSequence(), null, null, snapshots));
        }
        var progress = new VoteResolver().resolveProgress(session, vote);
        Map<UUID, Boolean> base = vote.lockedVotes().entrySet().stream().collect(
            java.util.stream.Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().baseYes()));
        Map<UUID, Boolean> effective = progress.effectiveVotes().entrySet().stream().collect(
            java.util.stream.Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue() == EffectiveVoteState.YES));
        return new VoteResolution(base, effective, progress.yesCount(), progress.requiredCount());
    }

    private static RoleDefinition butlerRole(UUID master) {
        return new RoleDefinition(
            "test_butler", "", "", Team.GOOD, RoleArchetype.BURDENER,
            List.of(), RosterModifiers.NONE,
            List.of(lock -> (input, context) -> input != EffectiveVoteState.YES ? input
                : context.baseVote(master) == net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteState.YES
                    ? EffectiveVoteState.YES : EffectiveVoteState.NO)
        );
    }

    private static GameSession session(int count) {
        return session(count, 1, 1);
    }

    private static GameSession session(int count, long meetingTicks, long postNominationMinimumTicks) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) ids.add(UUID.randomUUID());

        var rosterConfiguration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
            new RosterCounts(count, 0, 0, 0), TestSessionFactory.allRoleIds());
        GameConfigBuilder b = TestSessionFactory.fastConfig();
        b.meetingTicks = meetingTicks;
        b.postNominationMinimumTicks = postNominationMinimumTicks;
        b.deadYesVoteLimit = 1;
        var config = b.build();
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(count, 0, 0, 0));
        var map = new MapDefinition(
            MapDefinition.CURRENT_SCHEMA, "test", "test", "minecraft:overworld", null, null,
            TestSessionFactory.playerSlots(count),
            List.of(new PositionRegion(0, 0, 0, 0, 0, 1)),
            net.methanium.veiled.config.model.GameConfigs.standard(), 0,
            new PositionRegion(0, 0, 0, 0, 0, count + 2)
        );
        return TestSessionFactory.create(MatchId.create(), config, rosterConfiguration, ids, map.matchMap(), roster);
    }
}
