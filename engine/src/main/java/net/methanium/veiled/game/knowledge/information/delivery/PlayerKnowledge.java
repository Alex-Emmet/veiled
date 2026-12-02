package net.methanium.veiled.game.knowledge.information.delivery;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class PlayerKnowledge {
    private final KnowledgeDeliveryHistory history = new KnowledgeDeliveryHistory();
    private final Set<UUID> deliveryIds = new HashSet<>();

    public void add(KnowledgeEntry entry) {
        history.add(entry);
    }

    public List<KnowledgeEntry> entries() {
        return history.currentEntries();
    }

    public KnowledgeDeliveryHistory history() {
        return history;
    }

    public void addOnce(UUID deliveryId, KnowledgeEntry entry) {
        if (deliveryIds.contains(deliveryId)) return;
        add(entry);
        deliveryIds.add(deliveryId);
    }
}
