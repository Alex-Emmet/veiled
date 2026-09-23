package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.GameConfig;

public final class RosterPreflight {
    private RosterPreflight() {}

    public static List<String> validate(ArchetypePreset preset, RoleRoster roster, GameConfig config) {
        List<String> errors = new ArrayList<>();
        long absentVillagers = preset.possibleRoleIds().stream().map(RoleRegistry::get)
            .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.VILLAGER)
            .filter(role -> !roster.containsRole(role.id())).count();
        long drunkClaims = roster.assignments().values().stream()
            .filter(role -> role.id().equals("drunk"))
            .count();
        long instigatorClaims = roster.assignments().values().stream()
            .anyMatch(role -> role.archetype() == RoleArchetype.INSTIGATOR)
            ? config.instigatorSafeClaimCount()
            : 0;
        long requiredAbsentVillagers = drunkClaims + instigatorClaims;
        if (absentVillagers < requiredAbsentVillagers) {
            errors.add("Not enough absent Villager roles for Drunk identities and Instigator safe claims: "
                + absentVillagers + " available, " + requiredAbsentVillagers + " required.");
        }
        return List.copyOf(errors);
    }
}
