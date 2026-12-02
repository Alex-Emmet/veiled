package net.methanium.veiled.server.observer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.meeting.BallotCheckpointRecord;
import net.methanium.veiled.game.history.meeting.BallotCloseRecord;
import net.methanium.veiled.game.history.meeting.VoteLockedRecord;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.mechanics.meeting.board.BoardUpdate;
import net.methanium.veiled.network.view.observer.ObserverEvent;

public final class ObserverEventProjector {
    private static final int SCAN_BUDGET = 256;
    private static final int WINDOW = 128;
    private final ArrayDeque<ObserverEvent> window = new ArrayDeque<>();
    private final Map<Long, RecordedFact<VoteOutcomeRecord>> outcomes = new LinkedHashMap<>();
    private long cursor;
    private long revision;
    private List<ObserverEvent> snapshot = List.of();

    public void advance(MatchLedger ledger) {
        long end = Math.min(ledger.latestFactId(), cursor + SCAN_BUDGET);
        boolean changed = false;
        while (cursor < end) {
            var fact = ledger.fact(++cursor).orElseThrow();
            Object value = fact.value();
            if (value instanceof VoteLockedRecord vote) {
                append(event(fact, new ObserverEvent.LockedVote(vote.nominationId(), vote.voter(), vote.shown(), vote.sequence())));
                changed = true;
            } else if (value instanceof BallotCheckpointRecord checkpoint) {
                var rows = checkpoint.votes().stream().map(row -> new ObserverEvent.Row(row.voter(), row.shown(), row.counted(),
                    row.baseCause(), row.changes().stream().map(change -> change.cause().reasonId()).toList())).toList();
                append(event(fact, new ObserverEvent.Checkpoint(checkpoint.nominationId(), rows)));
                changed = true;
            } else if (value instanceof VoteOutcomeRecord outcome) {
                outcomes.put(outcome.nominationId(), new RecordedFact<>(fact.id(), fact.context(), outcome));
                if (outcomes.size() > WINDOW) outcomes.remove(outcomes.keySet().iterator().next());
            } else if (value instanceof BallotCloseRecord close) {
                var outcome = outcomes.remove(close.nominationId());
                if (close.status() == BallotCloseRecord.Status.INTERRUPTED_BY_MATCH_END) {
                    append(event(fact, new ObserverEvent.Interrupted(close.nominationId())));
                    changed = true;
                } else if (outcome != null && close.boardUpdate() != null) {
                    var result = outcome.value();
                    var board = close.boardUpdate() instanceof BoardUpdate.Added ? ObserverEvent.BoardDisposition.ADDED
                        : close.boardUpdate() instanceof BoardUpdate.Replaced ? ObserverEvent.BoardDisposition.REPLACED
                        : ObserverEvent.BoardDisposition.REJECTED;
                    append(event(outcome, new ObserverEvent.Outcome(result.nominationId(), result.nominee(), result.yesVotes(),
                        result.requiredVotes(), result.qualified(), result.placementScore(), board)));
                    changed = true;
                }
            } else if (value instanceof ActionResolutionRecord action) {
                append(event(fact, new ObserverEvent.ActionResolution(action.executionId().value(), action.actor(),
                    action.abilityId(), action.status(), action.interruption() != null && action.interruption().effectsApplied())));
                changed = true;
            }
        }
        if (changed) { snapshot = List.copyOf(window); revision++; }
    }

    private static ObserverEvent event(RecordedFact<?> fact, ObserverEvent.Detail detail) {
        return new ObserverEvent(fact.id(), fact.context().round(), fact.context().phase(), detail);
    }
    private void append(ObserverEvent event) {
        window.addLast(event);
        if (window.size() > WINDOW) window.removeFirst();
    }
    public long revision() { return revision; }
    public List<ObserverEvent> snapshot() { return snapshot; }
}
