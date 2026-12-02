package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.mechanics.meeting.nomination.NominationSession;
import net.methanium.veiled.game.mechanics.meeting.voting.state.LockedVote;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteEvaluation;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteProgress;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class VoteSession {
    private final NominationSession nomination;
    private final List<UUID> order;

    private final Map<UUID, LockedVote> lockedVotes =
        new LinkedHashMap<>();
    private VoteProgress progress = VoteProgress.empty();
    private VoteEvaluation evaluation = new VoteEvaluation(progress, List.of());
    private long nextLockSequence;
    private boolean settling;
    private boolean winCheckPending;

    private int currentIndex;
    private long currentTurnEndTick;

    public VoteSession(
        NominationSession nomination,
        List<UUID> order
    ) {
        this.nomination = nomination;
        this.order = List.copyOf(order);
    }

    public VoteSession(UUID nominee, List<UUID> order) {
        this(new NominationSession(0, null, nominee), order);
    }

    public UUID nominee() {
        return nomination.nominee();
    }

    public NominationSession nomination() { return nomination; }
    public List<UUID> order() { return order; }

    public UUID currentVoter() {
        if (complete()) {
            return null;
        }
        return order.get(currentIndex);
    }

    public boolean complete() {
        return currentIndex
            >= order.size();
    }

    public void lock(LockedVote vote) {
        lockedVotes.put(vote.voter(), vote);
    }

    public void advance() {
        currentIndex++;
    }

    public Map<UUID, LockedVote> lockedVotes() {
        return Map.copyOf(lockedVotes);
    }

    public long nextLockSequence() {
        return nextLockSequence++;
    }

    public VoteProgress progress() { return progress; }
    public void setProgress(VoteProgress progress) { this.progress = progress; }
    public VoteEvaluation evaluation() { return evaluation; }
    public void setEvaluation(VoteEvaluation evaluation) {
        this.evaluation = evaluation;
        this.progress = evaluation.progress();
    }
    public boolean settling() { return settling; }
    public void beginSettlement() { settling = true; }
    public void finishSettlement() { settling = false; }
    public void markWinCheckPending() { winCheckPending = true; }
    public boolean consumeWinCheckPending() {
        boolean pending = winCheckPending;
        winCheckPending = false;
        return pending;
    }

    public Map<UUID, VoteIntent> lockedIntents() {
        Map<UUID, VoteIntent> intents = new LinkedHashMap<>();
        lockedVotes.forEach((player, vote) -> intents.put(player, vote.intent()));
        return Map.copyOf(intents);
    }
}
