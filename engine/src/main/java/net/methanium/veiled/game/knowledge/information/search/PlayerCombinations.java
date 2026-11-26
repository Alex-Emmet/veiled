package net.methanium.veiled.game.knowledge.information.search;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;

public final class PlayerCombinations implements Iterator<List<UUID>> {
    private final List<UUID> players;
    private final int[] indexes;
    private boolean available;

    public PlayerCombinations(List<UUID> players, int size) {
        this.players = SegmentedList.freeze(players);
        if (size < 0 || size > players.size())
            throw new IllegalArgumentException("Invalid combination size");
        indexes = new int[size];
        for (int index = 0; index < size; index++) indexes[index] = index;
        available = true;
    }

    @Override
    public boolean hasNext() {
        return available;
    }

    @Override
    public List<UUID> next() {
        if (!available) throw new NoSuchElementException();
        var result = new ArrayList<UUID>(indexes.length);
        for (int index : indexes) result.add(players.get(index));
        advanceIndexes();
        return List.copyOf(result);
    }

    private void advanceIndexes() {
        int index = indexes.length - 1;
        while (index >= 0
                && indexes[index] == players.size() - indexes.length + index) {
            index--;
        }
        if (index < 0) {
            available = false;
            return;
        }
        indexes[index]++;
        for (int next = index + 1; next < indexes.length; next++)
            indexes[next] = indexes[next - 1] + 1;
    }
}
