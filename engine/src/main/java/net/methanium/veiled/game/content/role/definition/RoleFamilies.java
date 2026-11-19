package net.methanium.veiled.game.content.role.definition;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.List;
import java.util.Set;

public final class RoleFamilies {
    public static final Set<String> POTENTIAL_MAN = Set.of("potential_man_villager", "potential_man_burdener", "potential_man_accomplice");
    public static final Set<String> GOON = Set.of("goon", "goon_burdener");
    private static final java.util.Map<String, String> PAIRS = java.util.Map.of("good_twin", "evil_twin", "evil_twin", "good_twin");
    private RoleFamilies() {}

    /** Slot variants are allocator details, never distinct investigative identities. */
    public static String publicRoleId(String id) { return "goon_burdener".equals(id) ? "goon" : id; }

    public static RoleArchetype publicArchetype(String id, RoleArchetype archetype) {
        return id != null && GOON.contains(id) ? RoleArchetype.NEUTRAL : archetype;
    }

    public static Set<String> expand(Set<String> pool) {
        var result = new java.util.HashSet<>(pool);
        if (!java.util.Collections.disjoint(pool, POTENTIAL_MAN)) result.addAll(POTENTIAL_MAN);
        if (!java.util.Collections.disjoint(pool, GOON)) result.addAll(GOON);
        return result;
    }

    public static boolean partialValid(List<RoleDefinition> roles) {
        return List.of(POTENTIAL_MAN, GOON).stream().allMatch(family -> roles.stream()
            .filter(role -> family.contains(role.id())).count() <= 1);
    }

    public static boolean completeValid(List<RoleDefinition> roles) {
        boolean good = roles.stream().anyMatch(role -> role.id().equals("good_twin"));
        boolean evil = roles.stream().anyMatch(role -> role.id().equals("evil_twin"));
        return partialValid(roles) && good == evil;
    }

    public static Set<String> requiredCompanions(List<RoleDefinition> roles) {
        var selected = roles.stream().map(RoleDefinition::id).collect(java.util.stream.Collectors.toSet());
        return selected.stream().filter(PAIRS::containsKey).map(PAIRS::get).filter(id -> !selected.contains(id))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
