package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
            Set<String> rolePool, ContentCatalog content) {
        List<String> errors = new ArrayList<>();
        Set<String> selectedIds = new HashSet<>();
        RosterCounts expected = preset.supports(roster.actualCounts().total())
            ? preset.countsFor(roster.actualCounts().total()) : null;
        if (expected == null) errors.add("Preset does not support the roster size.");
        for (RoleDefinition role : roster.selectedRoles()) {
            if (!selectedIds.add(role.id()) || !rolePool.contains(role.id())
                    || !role.equals(content.roles().get(role.id()))) {
                errors.add("Selected role is duplicated or not in the effective pool: " + role.id());
            }
        }
        if (expected != null) {
            for (RoleDefinition role : roster.selectedRoles().stream()
                    .sorted(java.util.Comparator.comparing(RoleDefinition::id)).toList()) {
                if (role.rosterModifier().changesRoster()) expected = role.rosterModifier().modify(expected);
            }
        }
        if ((expected != null && !expected.equals(roster.actualCounts()))
                || roster.selectedRoles().size() != roster.actualCounts().total()) {
            errors.add("Selected roles do not match the roster counts.");
        }
        for (RoleArchetype archetype : RoleArchetype.values()) {
            long selected = roster.selectedRoles().stream().filter(role -> role.archetype() == archetype).count();
            if (roster.actualCounts().get(archetype) < 0 || selected != roster.actualCounts().get(archetype)) {
                errors.add("Selected roles do not match " + archetype + " count.");
            }
        }
        long absentVillagers = rolePool.stream().map(content::role)
            .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.VILLAGER)
            .filter(role -> !roster.containsRole(role.id())).count();
        long absentBurdeners = rolePool.stream().map(content::role)
            .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.BURDENER)
            .filter(role -> !role.id().equals("drunk"))
            .filter(role -> !roster.containsRole(role.id())).count();
        long drunkClaims = roster.selectedRoles().stream()
            .filter(role -> role.id().equals("drunk"))
            .count();
        long instigatorClaims = roster.selectedRoles().stream()
            .anyMatch(role -> role.archetype() == RoleArchetype.INSTIGATOR)
            ? CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT
            : 0;
        if (absentVillagers < drunkClaims) {
            errors.add("Not enough absent Villager roles for Drunk apparent identities: "
                + absentVillagers + " available, " + drunkClaims + " required.");
        }
        long availableInstigatorClaims = absentVillagers + absentBurdeners;
        if (availableInstigatorClaims < instigatorClaims) {
            errors.add("Not enough absent Good roles for Instigator safe claims: "
                + availableInstigatorClaims + " available, " + instigatorClaims + " required.");
        }
        return List.copyOf(errors);
    }

    public static List<String> validate(ArchetypePreset preset, RoleRoster roster, GameConfig config,
            ContentCatalog content, java.util.Set<String> rolePool) {
        return validate(preset, roster, rolePool, content);
    }
}
