package net.methanium.veiled.game.session.lifecycle;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.random.TickMath;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.position.PositionConstraint;
import net.methanium.veiled.position.PositionTiming;

final class MatchMovementLifecycle {
    private final GameSession session;
    private long returnHomeArrivalDeadline;
    private long returnHomeForceDeadline;

    MatchMovementLifecycle(GameSession session) { this.session = session; }

    void beginFreeDay() {
        for (GamePlayer player : session.players()) {
            session.positionController().assign(player.id(),
                PositionAssignments.free(PositionKind.FREE, session.map().daySpawn()));
        }
        session.positionController().clearLocks();
    }

    boolean allPlayersAtMeeting() {
        var area = new PositionConstraint.Horizontal(session.map().meetingArea().horizontalRegion());
        return session.positionController().allConnectedPlayersInside(session.players(), area);
    }

    void startReturnHome(long tick) {
        returnHomeArrivalDeadline = TickMath.deadline(tick, session.config().returnHomeTicks());
        returnHomeForceDeadline = returnHomeArrivalDeadline;
        PositionTiming timing = new PositionTiming(session.config().returnHomeTicks());
        for (GamePlayer player : session.players()) {
            session.positionController().assignAndTransition(player.id(),
                PositionAssignments.free(PositionKind.HOUSE, session.slot(player).house()), tick, timing);
        }
        session.views().publishAll();
    }

    boolean tickReturnHome(long tick) {
        boolean changed = false;
        for (GamePlayer player : session.players()) {
            if (session.home(player.id())) continue;
            var room = session.runtimePositions().houseRoom(player.seatIndex());
            if (!session.positionController().inside(player.id(), new net.methanium.veiled.position.PositionConstraint.Room(room))) continue;
            session.positionController().assign(player.id(), PositionAssignments.hardRoom(
                PositionKind.HOUSE, session.slot(player).house(), room));
            changed = true;
        }
        if (changed) session.views().publishAll();
        if (session.players().stream().filter(GamePlayer::connected).allMatch(player -> session.home(player.id()))
                && session.players().stream().anyMatch(GamePlayer::connected)) {
            lockPlayersInHouses();
            return true;
        } else if (tick >= returnHomeForceDeadline) {
            session.positionController().forceAllIntoPosition();
            lockPlayersInHouses();
            return true;
        }
        return false;
    }

    void lockPlayersInHouses() {
        for (GamePlayer player : session.players()) {
            session.positionController().assign(player.id(), PositionAssignments.hardRoom(
                PositionKind.HOUSE, session.slot(player).house(), session.runtimePositions().houseRoom(player.seatIndex())));
        }
    }

}
