package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigBuilder;
import net.methanium.veiled.debug.InMemoryMatchAuditStore;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.server.HandStateService;

class MeetingMovementTimingTest {
    private static final long EXECUTION_TICKS = 9;
    private static final long GENERIC_GRACE_TICKS = 40;
    private static final long STANDARD_RETURN_TO_SEATS_TICKS = 400;
    private static final long RETURN_TO_SEATS_TICKS = 7;

    private GameSession session;
    private HandStateService hands;

    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        hands = new HandStateService();
        GameConfigBuilder builder = TestSessionFactory.fastConfig();
        builder.meetingTicks = 100;
        builder.positionCorrectionGraceTicks = GENERIC_GRACE_TICKS;
        builder.configuredExecutionSlots = 4;
        builder.deadYesVoteLimit = 0;
        builder.executionPositioningTicks = EXECUTION_TICKS;
        builder.nominationReturnToSeatsTicks = STANDARD_RETURN_TO_SEATS_TICKS;
        session = sessionWithConfig(builder.build());

        int seat = 0;
        for (GamePlayer player : session.players()) player.setSeatIndex(seat++);

        assign(0, "chef");
        assign(1, "imp");
        assign(2, "chef");
        assign(3, "chef");
    }

    private GameSession sessionWithConfig(GameConfig config) {
        GameSession base = TestSessionFactory.create(4);
        var slots = java.util.stream.IntStream.range(0, 4)
            .mapToObj(ignored -> new net.methanium.veiled.map.PlayerSlot(
                new net.methanium.veiled.map.PositionRegion(0, 0, 0, 0, 0, 1),
                new net.methanium.veiled.map.PositionRegion(1, 0, 1, 0, 0, 1)))
            .toList();
        var map = new net.methanium.veiled.map.MapDefinition(net.methanium.veiled.map.MapDefinition.CURRENT_SCHEMA,
            "timing", "timing", "minecraft:overworld", null, null, slots,
            java.util.List.of(new net.methanium.veiled.map.PositionRegion(2, 0, 2, 0, 0, 1)), config, 0,
            new net.methanium.veiled.map.PositionRegion(0, 0, 0, 0, 0, 10));
        var players = new java.util.LinkedHashMap<UUID, GamePlayer>();
        base.players().forEach(player -> players.put(player.id(), player));
        return new GameSession(base.matchId(), new FakeMatchHost(), config, base.rosterConfiguration(),
            map, players, base.roster(), 0L, hands, new InMemoryMatchAuditStore(),
            ContentCatalog.fromRegistries());
    }

    @Test
    void boardPlacementUsesExecutionTimingWhileOtherPlayersMoveFreely() {
        GamePlayer nominator = session.players().getFirst();
        GamePlayer nominee = session.players().get(1);

        session.beginMeetingForTesting(100);
        session.beginMeetingDiscussion();
        session.nominate(nominator.id(), nominee.id());
        hands.set(nominator.id(), HandState.UP);
        hands.set(session.players().get(2).id(), HandState.UP);

        long tick = 500;
        meetingTick(tick);
        tick++;
        meetingTick(tick);
        while (session.meeting().state() == MeetingState.VOTING) {
            meetingTick(++tick);
        }

        var transition = session.positionController().transition(nominee.id());
        assertEquals(PositionKind.EXECUTION_SLOT, session.positionFor(nominee.id()).kind());
        assertEquals(tick + EXECUTION_TICKS, transition.deadlineTick());
        assertNotEquals(tick + GENERIC_GRACE_TICKS, transition.deadlineTick());
        assertEquals(PositionKind.FREE, session.positionFor(nominator.id()).kind());
        assertEquals(session.map().meetingArea(), session.positionFor(nominator.id()).target());

        var block = session.positionFor(nominee.id());
        session.tick(tick);
        var blockTransition = session.positionController().transition(nominee.id());
        session.nominate(nominator.id(), session.players().get(2).id());
        assertEquals(block, session.positionFor(nominee.id()));
        assertEquals(blockTransition, session.positionController().transition(nominee.id()));
        session.tick(tick + 400);
        assertEquals(MeetingState.NOMINATION_PENDING, session.meeting().state());
        assertEquals(block, session.positionFor(nominee.id()));
        session.tick(tick + 401);
        assertEquals(MeetingState.VOTING, session.meeting().state());
        assertEquals(block, session.positionFor(nominee.id()));
    }

    @Test
    void deadBoardOccupantKeepsFreeMovementDuringDiscussion() {
        GamePlayer nominator = session.players().getFirst();
        GamePlayer nominee = session.players().get(1);

        session.beginMeetingForTesting(100);
        session.beginMeetingDiscussion();
        session.nominate(nominator.id(), nominee.id());
        hands.set(nominator.id(), HandState.UP);
        hands.set(session.players().get(2).id(), HandState.UP);

        long tick = 500;
        meetingTick(tick);
        tick++;
        meetingTick(tick);
        while (session.meeting().state() == MeetingState.VOTING) {
            meetingTick(++tick);
        }

        session.tick(tick + 1);
        nominee.markDead();
        session.meeting().removeDeadExecutionBoardOccupants();

        var transition = session.positionController().transition(nominee.id());
        assertEquals(PositionKind.FREE, session.positionFor(nominee.id()).kind());
        assertNull(transition);
    }

    @Test
    void nominationUsesConfiguredReturnToSeatDeadline() {
        GameConfigBuilder builder = TestSessionFactory.fastConfig();
        builder.nominationReturnToSeatsTicks = RETURN_TO_SEATS_TICKS;
        builder.nominationDelayTicks = 50;
        builder.positionCorrectionGraceTicks = 100;
        session = sessionWithConfig(builder.build());
        int seat = 0;
        for (GamePlayer player : session.players()) player.setSeatIndex(seat++);
        String[] roles = {"chef", "imp", "chef", "chef"};
        for (int index = 0; index < roles.length; index++) {
            session.players().get(index).setRole(new RoleInstance(RoleRegistry.get(roles[index])));
        }

        GamePlayer nominator = session.players().getFirst();
        GamePlayer nominee = session.players().get(1);
        long tick = 500;

        session.beginMeetingForTesting(tick);
        session.beginMeetingDiscussion();
        session.nominate(nominator.id(), nominee.id());

        var transition = session.positionController().transition(nominator.id());
        assertNotNull(transition);
        assertEquals(tick + RETURN_TO_SEATS_TICKS, transition.deadlineTick());

        meetingTick(tick + RETURN_TO_SEATS_TICKS - 1);
        assertEquals(MeetingState.RETURNING_TO_SEATS, session.meeting().state());

        meetingTick(tick + RETURN_TO_SEATS_TICKS);
        assertEquals(MeetingState.NOMINATION_PENDING, session.meeting().state());
    }

    private void meetingTick(long tick) {
        session.meeting().tick(tick);
    }

    @Test
    void returnHomeAnnouncesNightOnlyAfterArrivalDeadlineAndLocksRooms() {
        var host = (FakeMatchHost) session.host();
        session.beginMeetingForTesting(100);
        session.onMeetingFinished();
        assertEquals(MatchPhase.RETURN_HOME, session.phase());
        assertTrue(host.publicSplashes.isEmpty());
        long deadline = 100 + session.config().returnHomeTicks();
        for (var player : session.players()) {
            assertEquals(deadline, session.positionController().transition(player.id()).deadlineTick());
        }
        session.tick(deadline - 1);
        assertEquals(MatchPhase.RETURN_HOME, session.phase());
        session.tick(deadline);
        assertEquals(MatchPhase.NIGHT_SELECTION, session.phase());
        assertEquals("splash.veiled.night.title", host.publicSplashes.getLast().title());
        assertEquals(net.methanium.veiled.position.PositionLockMode.HARD, session.positionFor(session.players().getFirst().id()).lockMode());
    }

    private void assign(int index, String roleId) {
        session.players().get(index).setRole(new RoleInstance(RoleRegistry.get(roleId)));
    }
}
