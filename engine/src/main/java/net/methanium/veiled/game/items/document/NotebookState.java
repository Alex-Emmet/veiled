package net.methanium.veiled.game.items.document;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

public record NotebookState(UUID itemId, List<UUID> pageIds) {
    public NotebookState {
        if (itemId == null || pageIds == null || pageIds.size() != 20) {
            throw new IllegalArgumentException("Notebook must have 20 page positions");
        }
        pageIds = Collections.unmodifiableList(new ArrayList<>(pageIds));
    }

    public NotebookState tearOut(int index) {
        if (index < 0 || index >= pageIds.size() || pageIds.get(index) == null) {
            throw new IllegalArgumentException("Page is not attached");
        }
        var next = new ArrayList<>(pageIds);
        next.set(index, null);
        return new NotebookState(itemId, next);
    }
}
