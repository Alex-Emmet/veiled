package net.methanium.veiled.game.meeting;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.TickMath;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.server.GameRuleException;

final class MeetingEarlyEndCoordinator {
    private final GameSession session;
    private final MeetingController meeting;
    EarlyEndVote earlyEndVote;
    final Map<UUID, Integer> earlyEndCalls = new HashMap<>();

    MeetingEarlyEndCoordinator(GameSession session, MeetingController meeting) {
        this.session = session;
        this.meeting = meeting;
    }

    void callEarlyEnd(UUID callerId) {
        if (session.phase() != MatchPhase.MEETING || meeting.state() != MeetingState.DISCUSSION) {
            throw new GameRuleException("EARLY_END_NOT_OPEN");
        }
        GamePlayer caller = session.findPlayer(callerId);
        if (caller == null) throw new GameRuleException("UNKNOWN_EARLY_END_CALLER");
        if (!session.participation().canCallEarlyEnd(caller)) throw new GameRuleException("EARLY_END_GHOST_CANNOT_CALL");
        if (!caller.connected()) throw new GameRuleException("EARLY_END_CALLER_DISCONNECTED");
        if (earlyEndVote != null) throw new GameRuleException("EARLY_END_ALREADY_ACTIVE");
        int calls = earlyEndCalls.getOrDefault(callerId, 0);
        if (calls >= session.config().maxEarlyEndCallsByPlayer()) {
            throw new GameRuleException("EARLY_END_CALL_LIMIT_REACHED");
        }
        earlyEndCalls.put(callerId, calls + 1);
        earlyEndVote = new EarlyEndVote(callerId,
            TickMath.deadline(session.currentTick(), session.config().earlyEndVoteTicks()));
        session.audit("early_end_called", callerId.toString());
        session.resolveEvent(new net.methanium.veiled.game.event.GameEvent.EarlyEndCalled(callerId));
        session.views().publishAll();
    }

    boolean earlyEndConsensusReached() {
        List<GamePlayer> electorate = session.players().stream()
            .filter(session.participation()::countsTowardVoteThreshold)
            .filter(GamePlayer::connected)
            .toList();

        if (electorate.isEmpty()) {
            return false;
        }

        int required = EarlyEndThresholds.requiredApprovals(electorate.size());
        UUID caller = earlyEndVote.caller();

        long approvals = electorate.stream()
            .filter(player -> player.id().equals(caller) || session.handState(player.id()) == HandState.UP)
            .count();

        return approvals >= required;
    }

    void completeEarlyEnd(long tick) {
        UUID caller = earlyEndVote.caller();
        earlyEndVote = null;
        session.audit("early_end_passed", caller.toString());
        meeting.startExecution(tick);
    }

    void cancelEarlyEndVote(String reason) {
        if (earlyEndVote == null) return;
        session.audit("early_end_cancelled", reason + ":" + earlyEndVote.caller());
        earlyEndVote = null;
    }

    boolean earlyEndVoteActive() { return earlyEndVote != null; }

    long earlyEndVoteRemainingTicks(long tick) {
        return earlyEndVote == null ? 0 : Math.max(0, earlyEndVote.endTick() - tick);
    }

    boolean canCallEarlyEnd(UUID playerId) {
        if (session.phase() != MatchPhase.MEETING || meeting.state() != MeetingState.DISCUSSION || earlyEndVote != null) return false;
        GamePlayer player = session.findPlayer(playerId);
        return player != null && session.participation().canCallEarlyEnd(player) && player.connected()
            && earlyEndCalls.getOrDefault(playerId, 0) < session.config().maxEarlyEndCallsByPlayer();
    }

}
