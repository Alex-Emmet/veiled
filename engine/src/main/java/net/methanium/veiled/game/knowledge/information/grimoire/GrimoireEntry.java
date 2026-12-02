package net.methanium.veiled.game.knowledge.information.grimoire;

import java.util.List;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;

public record GrimoireEntry(UUID player, String roleId, String team, String archetype,
        boolean alive, List<GrimoireMark> marks) {
    public GrimoireEntry {
        if (net.methanium.veiled.game.content.role.definition.RoleFamilies.GOON.contains(roleId)) {
            roleId = "goon";
            archetype = net.methanium.veiled.game.content.role.definition.RoleArchetype.NEUTRAL.name();
        }
        marks = marks.stream().distinct()
            .sorted(Comparator.comparing((GrimoireMark mark) -> mark.type().ordinal())
                .thenComparing(mark -> Objects.toString(mark.detailId(), "")))
            .toList();
    }
}
