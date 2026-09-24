package net.methanium.veiled.game.information;

import java.util.List;
import java.util.UUID;

public record GrimoireEntry(UUID player, String roleId, String team, String archetype,
        boolean alive, List<GrimoireMark> marks) {
    public GrimoireEntry {
        marks = List.copyOf(marks);
    }
}
