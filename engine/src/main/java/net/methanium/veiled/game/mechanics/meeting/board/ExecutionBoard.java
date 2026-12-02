package net.methanium.veiled.game.mechanics.meeting.board;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public final class ExecutionBoard {
    private final int capacity;
    private final List<BoardEntry> entries = new ArrayList<>();

    public ExecutionBoard(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Execution board capacity must be positive");
        }
        this.capacity = capacity;
    }

    public int capacity() { return capacity; }

    public boolean contains(UUID player) {
        return entries.stream().anyMatch(entry -> entry.nominee().equals(player));
    }

    public void clear() {
        entries.clear();
    }

    public boolean remove(UUID player) {
        return entries.removeIf(entry -> entry.nominee().equals(player));
    }

    public BoardUpdate consider(BoardEntry candidate) {
        if (contains(candidate.nominee())) {
            return new BoardUpdate.Rejected(BoardUpdate.RejectionReason.ALREADY_ON_BOARD, null);
        }
        if (entries.size() < capacity) {
            entries.add(candidate);
            return new BoardUpdate.Added(candidate);
        }

        BoardEntry weakest = entries.stream()
            .min(Comparator.comparingInt(BoardEntry::placementScore)
                .thenComparing(BoardEntry::nominationId, Comparator.reverseOrder()))
            .orElseThrow();
        if (candidate.placementScore() <= weakest.placementScore()) return new BoardUpdate.Rejected(
            BoardUpdate.RejectionReason.PLACEMENT_SCORE_TOO_LOW, weakest.placementScore() + 1);
        entries.remove(weakest);
        entries.add(candidate);
        return new BoardUpdate.Replaced(weakest, candidate);
    }

    public List<BoardEntry> executionOrder() {
        return entries.stream()
            .sorted(Comparator.comparingInt(BoardEntry::placementScore).reversed()
                .thenComparingLong(BoardEntry::nominationId))
            .toList();
    }
}
