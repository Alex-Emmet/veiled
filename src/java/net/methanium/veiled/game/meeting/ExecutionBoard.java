package net.methanium.veiled.game.meeting;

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

    public BoardUpdate consider(BoardEntry candidate, int requiredVotes) {
        if (candidate.yesVotes() < requiredVotes || contains(candidate.nominee())) {
            return new BoardUpdate.Rejected();
        }
        if (entries.size() < capacity) {
            entries.add(candidate);
            return new BoardUpdate.Added(candidate);
        }

        BoardEntry weakest = entries.stream()
            .min(Comparator.comparingInt(BoardEntry::yesVotes)
                .thenComparing(BoardEntry::nominationSequence, Comparator.reverseOrder()))
            .orElseThrow();
        if (candidate.yesVotes() <= weakest.yesVotes()) return new BoardUpdate.Rejected();
        entries.remove(weakest);
        entries.add(candidate);
        return new BoardUpdate.Replaced(weakest, candidate);
    }

    public List<BoardEntry> executionOrder() {
        return entries.stream()
            .sorted(Comparator.comparingInt(BoardEntry::yesVotes).reversed()
                .thenComparingLong(BoardEntry::nominationSequence))
            .toList();
    }
}
