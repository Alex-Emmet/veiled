package net.methanium.veiled.game.information;

import java.util.List;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;

public record GrimoireEntry(UUID player, String roleId, String team, String archetype,
        boolean alive, List<GrimoireMark> marks) {
    public GrimoireEntry {
        if (net.methanium.veiled.game.role.RoleFamilies.GOON.contains(roleId)) {
            roleId = "goon";
            archetype = net.methanium.veiled.game.role.RoleArchetype.VILLAGER.name();
        }
        marks = marks.stream().distinct()
            .sorted(Comparator.comparing((GrimoireMark mark) -> mark.type().ordinal())
                .thenComparing(mark -> Objects.toString(mark.detailId(), "")))
            .toList();
    }
}
