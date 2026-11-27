package net.methanium.veiled.game.knowledge.information.publicmodel;

import java.util.List;
import java.util.TreeSet;
import java.util.Set;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleFamilies;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.session.state.GameSession;

/** Publicly reachable identities, including roles created outside the starting roster. */
public final class CandidateRoles {
    private CandidateRoles() {}

    public static List<String> ids(GameSession session) {
        return session.publicRoleDomain().orderedIds();
    }

    public static List<String> ids(ContentCatalog content, RosterConfiguration configuration) {
        var configured = Set.copyOf(configuration.possibleRoleIds());
        var reachable = new TreeSet<>(configured);
        reachable.forEach(content::role);
        boolean changed;
        do {
            changed = false;
            for (String owner : List.copyOf(reachable)) {
                for (var expansion : content.role(owner).setup().publicExpansions()) {
                    if (expansion.enabled(content, owner, configured, reachable)) {
                        expansion.producedRoleIds().forEach(content::role);
                        changed |= reachable.addAll(expansion.producedRoleIds());
                    }
                }
            }
        } while (changed);
        return List.copyOf(reachable);
    }

    public static boolean canRegisterAs(RoleDefinition role, Team team) {
        return role.team() == team || RoleFamilies.GOON.contains(role.id())
            || role.id().equals("apprentice") || role.id().equals("heir");
    }

    public static List<InformationValue> dreamerPairs(GameSession session, String registeredRole, Team registeredTeam) {
        Team decoyTeam = registeredTeam == Team.GOOD ? Team.BAD : Team.GOOD;
        return ids(session).stream().map(session.content()::role)
            .filter(role -> canRegisterAs(role, decoyTeam) && !role.id().equals(registeredRole))
            .map(role -> InformationValue.roles(registeredTeam == Team.GOOD
                ? List.of(registeredRole, role.id()) : List.of(role.id(), registeredRole))).toList();
    }
}
