package net.methanium.veiled.game.content.role.synergy;

import net.methanium.veiled.game.content.*;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;

public final class RoleSynergyQueries {
    private final ContentCatalog content;
    private final RosterPlanner planner;

    public RoleSynergyQueries(ContentCatalog content, RosterPlanner planner) {
        this.content = content;
        this.planner = planner;
    }

    public ContentCatalog content() { return content; }

    public boolean canAppearWithAny(RosterConfiguration configuration, int playerCount,
            String affectedRole, Set<String> producerRoles) {
        var affected = content.roles().get(affectedRole);
        if (affected == null || !configuration.possibleRoleIds().contains(affectedRole)) return false;
        for (String producerId : producerRoles.stream().sorted().toList()) {
            if (producerId.equals(affectedRole) || !configuration.possibleRoleIds().contains(producerId)) continue;
            var producer = content.roles().get(producerId);
            if (producer != null && planner.findWithForcedRoles(configuration, playerCount,
                    List.of(affected, producer)).isPresent()) return true;
        }
        return false;
    }

    public boolean canAppearWithoutAll(RosterConfiguration configuration, int playerCount,
            String affectedRole, Set<String> producerRoles) {
        if (playerCount < 1) return false;
        // The affected player's slot was exempt from producer exclusion in the assignment query.
        var excluded = new java.util.HashSet<>(producerRoles);
        excluded.remove(affectedRole);
        return planner.findConstrained(configuration, playerCount, Set.of(affectedRole), excluded).isPresent();
    }

    public boolean canHaveDistinctSubjects(RosterConfiguration configuration, int playerCount, String affectedRole,
            List<java.util.function.Predicate<net.methanium.veiled.game.content.role.definition.RoleDefinition>> subjects) {
        if (!configuration.possibleRoleIds().contains(affectedRole) || subjects.size() + 1 > playerCount) return false;
        var constraints = new java.util.ArrayList<java.util.function.Predicate<net.methanium.veiled.game.content.role.definition.RoleDefinition>>();
        constraints.add(role -> role.id().equals(affectedRole));
        constraints.addAll(subjects);
        while (constraints.size() < playerCount) constraints.add(role -> true);
        return planner.findMatching(configuration, constraints).isPresent();
    }
}
