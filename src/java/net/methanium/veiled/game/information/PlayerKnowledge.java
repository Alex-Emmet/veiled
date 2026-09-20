package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.List;

public final class PlayerKnowledge {
    private final List<KnowledgeEntry> entries =
        new ArrayList<>();

    public void add(
        KnowledgeEntry entry
    ) {
        entries.add(entry);
    }

    public List<KnowledgeEntry> entries() {
        return List.copyOf(entries);
    }
}