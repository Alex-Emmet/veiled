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
        boolean hasInstigator = roster.assignments().values().stream()
            .anyMatch(role -> role.archetype() == RoleArchetype.INSTIGATOR);
        if (hasInstigator && absentVillagers < config.instigatorSafeClaimCount()) {
            errors.add("Not enough absent Villager roles for Instigator safe claims: " + absentVillagers
                + " available, " + config.instigatorSafeClaimCount() + " required.");
        }
        if (roster.containsRole("drunk") && absentVillagers == 0) {
            errors.add("Drunk requires at least one possible Villager role to remain unselected.");
        }
        return List.copyOf(errors);
    }
}
