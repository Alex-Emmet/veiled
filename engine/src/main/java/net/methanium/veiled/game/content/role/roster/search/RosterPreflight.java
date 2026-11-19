package net.methanium.veiled.game.content.role.roster.search;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters;

public final class RosterPreflight {
    private RosterPreflight() {}

    public static List<String> validateAssignments(RosterConfiguration configuration, RoleRoster roster,
            ContentCatalog content, List<java.util.UUID> participants, java.util.Map<java.util.UUID, String> pins) {
        var errors = new ArrayList<>(validate(configuration, roster, content));
        var expected = new HashSet<>(participants);
        if (expected.size() != participants.size()) errors.add("Participant IDs are duplicated.");
        if (!roster.assignments().keySet().equals(expected)) errors.add("Assignments do not cover exactly the participants.");
        var assigned = new java.util.HashMap<String, Integer>();
        for (var role : roster.assignments().values()) {
            if (role == null || !role.equals(content.roles().get(role.id()))) {
                errors.add("Invalid assigned role definition.");
                continue;
            }
            assigned.merge(role.id(), 1, Integer::sum);
        }
        var selected = new java.util.HashMap<String, Integer>();
        roster.selectedRoles().forEach(role -> selected.merge(role.id(), 1, Integer::sum));
        if (!assigned.equals(selected)) errors.add("Assigned roles differ from selected roster.");
        pins.forEach((player, id) -> {
            var role = roster.assignments().get(player);
            if (role == null || !role.id().equals(id)) errors.add("Reserved role not assigned to " + player);
        });
        return List.copyOf(errors);
    }

    public static List<String> validate(RosterConfiguration configuration, RoleRoster roster, ContentCatalog content) {
        List<String> errors = new ArrayList<>();
        if (!RoleFamilies.completeValid(roster.selectedRoles())) errors.add("Role family or Twin pairing constraint is not satisfied.");
        Set<String> rolePool = configuration.possibleRoleIds();
        Set<String> selectedIds = new HashSet<>();
        RosterCounts expected = configuration.publicCounts();
        if (expected.total() != roster.actualCounts().total()) errors.add("Public roster count does not match roster size.");
        for (RoleDefinition role : roster.selectedRoles()) {
            if (!selectedIds.add(role.id()) || !rolePool.contains(role.id())
                    || !role.equals(content.roles().get(role.id()))) {
                errors.add("Selected role is duplicated or not in the configured role pool: " + role.id());
            }
        }
        for (RoleDefinition role : roster.selectedRoles().stream()
                .sorted(java.util.Comparator.comparing(RoleDefinition::id)).toList()) {
            if (role.rosterModifier().changesRoster()) expected = role.rosterModifier().modify(expected);
        }
        if (!expected.equals(roster.actualCounts())
                || roster.selectedRoles().size() != roster.actualCounts().total()) {
            errors.add("Selected roles do not match the roster counts.");
        }
        for (RoleArchetype archetype : RoleArchetype.values()) {
            long selected = roster.selectedRoles().stream().filter(role -> role.rosterArchetype() == archetype).count();
            if (roster.actualCounts().get(archetype) < 0 || selected != roster.actualCounts().get(archetype)) {
                errors.add("Selected roles do not match " + archetype + " count.");
            }
        }
        long absentVillagers = rolePool.stream().map(content::role)
            .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.VILLAGER)
            .filter(role -> !roster.containsRole(role.id())).count();
        long drunkClaims = roster.selectedRoles().stream()
            .filter(role -> role.id().equals("drunk") || role.id().equals("mummer"))
            .count();
        long instigatorClaims = roster.selectedRoles().stream()
            .anyMatch(role -> role.archetype() == RoleArchetype.INSTIGATOR)
            ? CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT
            : 0;
        long requiredAbsentVillagers = drunkClaims + instigatorClaims;
        if (absentVillagers < requiredAbsentVillagers) {
            errors.add("Not enough absent Villager roles for Drunk identity and Instigator safe claims: "
                + absentVillagers + " available, " + requiredAbsentVillagers + " required.");
        }
        if (!AbsentGoodRoleReservations.feasible(configuration, roster, content))
            errors.add("Absent Villager identities cannot be reserved disjointly for apparent roles and safe claims.");
        for (RoleDefinition role : roster.selectedRoles()) {
            var context = new RoleSetupConstraintContext(role, configuration, roster, content);
            for (RoleSetupConstraint constraint : role.setupConstraints()) {
                constraint.validate(context).ifPresent(errors::add);
            }
        }
        return List.copyOf(errors);
    }

}
