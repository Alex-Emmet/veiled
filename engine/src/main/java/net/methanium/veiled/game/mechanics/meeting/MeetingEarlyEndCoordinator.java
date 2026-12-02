package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;


import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.random.TickMath;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.error.GameRuleException;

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
        if (!open()) {
            throw new GameRuleException("EARLY_END_NOT_OPEN");
        }
        GamePlayer caller = session.findPlayer(callerId);
        if (caller == null) throw new GameRuleException("UNKNOWN_EARLY_END_CALLER");
        if (!session.participation().canCallEarlyEnd(caller)) throw new GameRuleException("EARLY_END_GHOST_CANNOT_CALL");
        if (!caller.connected()) throw new GameRuleException("EARLY_END_CALLER_DISCONNECTED");
        if (earlyEndVote != null) throw new GameRuleException("EARLY_END_ALREADY_ACTIVE");
        int calls = earlyEndCalls.getOrDefault(callerId, 0);
        if (calls >= callLimit()) {
            throw new GameRuleException("EARLY_END_CALL_LIMIT_REACHED");
        }
        earlyEndCalls.put(callerId, calls + 1);
        earlyEndVote = new EarlyEndVote(callerId,
            TickMath.deadline(session.currentTick(), session.phase() == MatchPhase.FREE_DAY
                ? net.methanium.veiled.config.model.VeiledTicks.seconds(30) : session.config().earlyEndVoteTicks()));
        session.audit("early_end_called", callerId.toString());
        session.resolveEvent(new net.methanium.veiled.game.mechanics.event.GameEvent.EarlyEndCalled(callerId));
        session.views().publishAll();
    }

    boolean earlyEndConsensusReached() {
        List<GamePlayer> electorate = session.players().stream()
            .filter(player -> session.phase() == MatchPhase.FREE_DAY ? player.alive()
                : session.participation().countsTowardVoteThreshold(player))
            .filter(GamePlayer::connected)
            .toList();

        if (electorate.isEmpty()) {
            return false;
        }

        int required = EarlyEndThresholds.requiredApprovals(electorate.size());
        UUID caller = earlyEndVote.caller();

        long approvals = electorate.stream()
            .filter(player -> session.handState(player.id()) == HandState.UP
                || session.phase() != MatchPhase.FREE_DAY && player.id().equals(caller))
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
        if (!open() || earlyEndVote != null) return false;
        GamePlayer player = session.findPlayer(playerId);
        return player != null && session.participation().canCallEarlyEnd(player) && player.connected()
            && earlyEndCalls.getOrDefault(playerId, 0) < callLimit();
    }

    private boolean open() {
        return session.phase() == MatchPhase.FREE_DAY
            || session.phase() == MatchPhase.MEETING && meeting.state() == MeetingState.DISCUSSION;
    }

    private int callLimit() {
        return session.phase() == MatchPhase.FREE_DAY ? 1 : session.config().maxEarlyEndCallsByPlayer();
    }

}
