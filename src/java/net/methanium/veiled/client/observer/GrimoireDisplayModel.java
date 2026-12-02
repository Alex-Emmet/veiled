package net.methanium.veiled.client.observer;

import net.methanium.veiled.game.knowledge.information.grimoire.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireEntry;

public record GrimoireDisplayModel(UUID matchId, Map<UUID, String> names, List<GrimoireEntry> entries,
        long revision, long publicRevision) {
    public GrimoireDisplayModel {
        names = Map.copyOf(names);
        entries = List.copyOf(entries);
    }
}
