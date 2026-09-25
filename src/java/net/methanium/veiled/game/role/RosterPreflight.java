package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.core.CoreRoleParameters;

public final class RosterPreflight {
    private RosterPreflight() {}

    public static List<String> validate(ArchetypePreset preset, RoleRoster roster, GameConfig config) {
        return validate(preset, roster, ContentCatalog.fromRegistries());
    }

    public static List<String> validate(ArchetypePreset preset, RoleRoster roster, GameConfig config, ContentCatalog content) {
        return validate(preset, roster, content);
    }

    public static List<String> validate(ArchetypePreset preset, RoleRoster roster,
            ContentCatalog content) {
        return validate(preset, roster, content.possibleRoleIds(preset), content);
    }

    public static List<String> validate(ArchetypePreset preset, RoleRoster roster,
            java.util.Set<String> rolePool, ContentCatalog content) {
        List<String> errors = new ArrayList<>();
        long absentVillagers = rolePool.stream().map(content::role)
            .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.VILLAGER)
            .filter(role -> !roster.containsRole(role.id())).count();
        long absentBurdeners = rolePool.stream().map(content::role)
            .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.BURDENER)
            .filter(role -> !role.id().equals("drunk"))
            .filter(role -> !roster.containsRole(role.id())).count();
        long drunkClaims = roster.assignments().values().stream()
            .filter(role -> role.id().equals("drunk"))
            .count();
        long instigatorClaims = roster.assignments().values().stream()
            .anyMatch(role -> role.archetype() == RoleArchetype.INSTIGATOR)
            ? CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT
            : 0;
        long availableInstigatorClaims = absentVillagers - drunkClaims + absentBurdeners;
        if (availableInstigatorClaims < instigatorClaims) {
            errors.add("Not enough absent Villager or Burdener roles for Instigator safe claims: "
                + availableInstigatorClaims + " available, " + instigatorClaims + " required.");
        }
        return List.copyOf(errors);
    }

    public static List<String> validate(ArchetypePreset preset, RoleRoster roster, GameConfig config,
            ContentCatalog content, java.util.Set<String> rolePool) {
        return validate(preset, roster, rolePool, content);
    }
}
