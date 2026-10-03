package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.List;

public final class PlayerKnowledge {
    private final List<KnowledgeEntry> entries =
        new ArrayList<>();

    public void add(
        KnowledgeEntry entry
    ) {
        // Spy readings occupy a single slot, including unreliable readings.
        if ("spy_grimoire".equals(entry.source())) {
            entries.removeIf(previous -> entry.source().equals(previous.source()));
        }
        entries.add(entry);
    }

    public List<KnowledgeEntry> entries() {
        return List.copyOf(entries);
    }
}
