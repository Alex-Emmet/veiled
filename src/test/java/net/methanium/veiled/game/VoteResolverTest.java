package net.methanium.veiled.game;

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

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.game.development.DevelopmentAbilities;
import net.methanium.veiled.game.development.DevelopmentRoles;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.meeting.VoteResolution;
import net.methanium.veiled.game.meeting.VoteResolutionInput;
import net.methanium.veiled.game.meeting.VoteResolver;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;

class VoteResolverTest {
    @BeforeEach
    void setup() {
        DevelopmentAbilities.initialize();
        DevelopmentRoles.initialize();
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
    void discussionTimerFreezesDuringNominationAndVotingThenResumes() {
        GameSession session = session(2, 100, 0);
        var meeting = session.meeting();
        GamePlayer nominator = session.players().getFirst();
        GamePlayer nominee = session.players().get(1);
        session.players().forEach(player ->
            player.setRole(new RoleInstance(RoleRegistry.get("test_villager_d"))));
        long start = 0;

        meeting.beginDiscussion(start);
        meeting.tick(start + 40);
        long beforeNomination = meeting.discussionRemainingTicks();

        meeting.nominate(nominator.id(), nominee.id());
        long voteStart = start + 40 + session.config().nominationDelayTicks();
        meeting.tick(voteStart);
        assertEquals(beforeNomination, meeting.discussionRemainingTicks());

        while (meeting.state() == MeetingState.VOTING) {
            meeting.tick(voteStart);
        }

        assertEquals(MeetingState.DISCUSSION, meeting.state());
        assertEquals(beforeNomination, meeting.discussionRemainingTicks());

        meeting.tick(voteStart + 1);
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
    void butlerFollowsMastersYes() {
        GameSession session = session(2);
        GamePlayer butler = session.players().getFirst();
        GamePlayer master = session.players().get(1);
        butler.setRole(new RoleInstance(butlerRole(master.id())));

        VoteResolution resolution = resolve(session, session.players(), Map.of(
            butler.id(), VoteIntent.YES,
            master.id(), VoteIntent.YES
        ));

        assertTrue(resolution.effectiveVotes().get(butler.id()));
    }

    @Test
    void butlerFollowsMastersNo() {
        GameSession session = session(2);
        GamePlayer butler = session.players().getFirst();
        GamePlayer master = session.players().get(1);
        butler.setRole(new RoleInstance(butlerRole(master.id())));

        VoteResolution resolution = resolve(session, session.players(), Map.of(
            butler.id(), VoteIntent.YES,
            master.id(), VoteIntent.NO
        ));

        assertFalse(resolution.effectiveVotes().get(butler.id()));
    }

    @Test
    void deadButlerModifierDoesNotRun() {
        GameSession session = session(2);
        GamePlayer butler = session.players().getFirst();
        GamePlayer master = session.players().get(1);
        butler.setRole(new RoleInstance(butlerRole(master.id())));
        butler.markDead();

        VoteResolution resolution = resolve(session, session.players(), Map.of(
            butler.id(), VoteIntent.YES,
            master.id(), VoteIntent.NO
        ));

        assertTrue(resolution.effectiveVotes().get(butler.id()));
    }

    private static VoteResolution resolve(
        GameSession session,
        List<GamePlayer> players,
        Map<UUID, VoteIntent> intents
    ) {
        return new VoteResolver().resolve(
            session,
            new VoteResolutionInput(players.getFirst().id(), players, intents)
        );
    }

    private static RoleDefinition butlerRole(UUID master) {
        return new RoleDefinition(
            "test_butler", "", "", Team.GOOD, RoleArchetype.BURDENER,
            List.of(), RosterModifiers.NONE,
            List.of((voter, baseVote, context) -> context.baseVotes().getOrDefault(master, false))
        );
    }

    private static GameSession session(int count) {
        return session(count, 1, 1);
    }

    private static GameSession session(int count, long meetingTicks, long postNominationMinimumTicks) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) ids.add(UUID.randomUUID());

        var preset = new ArchetypePreset(
            "test", Map.of(count, new RosterCounts(count, 0, 0, 0)), Set.of());
        var config = new GameConfig(1, 1, 1, meetingTicks, postNominationMinimumTicks, 1, 1, 1, 1, 1, 1, 1,
            1.0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(count, 0, 0, 0));
        var map = new MapDefinition(
            "test", "test", "minecraft:overworld", null, null, null,
            List.of(), List.of(), List.of(new PositionRegion("minecraft:overworld", 0, 0, 0, 0, 0, 1)), 1
        );
        return GameSession.create(null, new WaitingConfig(null, "test", config), preset, ids, map, roster);
    }
}
