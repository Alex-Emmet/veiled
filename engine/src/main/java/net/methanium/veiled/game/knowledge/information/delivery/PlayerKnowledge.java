package net.methanium.veiled.game.knowledge.information.delivery;

import java.util.ArrayList;
import java.util.List;

public final class PlayerKnowledge {
    private final List<KnowledgeEntry> entries =
        new ArrayList<>();
    private final java.util.Set<java.util.UUID> deliveryIds = new java.util.HashSet<>();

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

    public void addOnce(java.util.UUID deliveryId, KnowledgeEntry entry) {
        if (deliveryIds.contains(deliveryId)) return;
        add(entry);
        deliveryIds.add(deliveryId);
    }
}
