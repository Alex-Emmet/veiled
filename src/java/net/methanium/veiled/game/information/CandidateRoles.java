package net.methanium.veiled.game.information;

import java.util.List;
import java.util.TreeSet;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleFamilies;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

/** Publicly reachable identities, including roles created outside the starting roster. */
public final class CandidateRoles {
    private CandidateRoles() {}

    public static List<String> ids(GameSession session) {
        var ids = new TreeSet<>(session.possibleRoleIds());
        if (ids.contains("snake_charmer") && ids.stream().map(session.content()::role)
                .anyMatch(role -> role.archetype() == RoleArchetype.INSTIGATOR)) ids.add("lunatic");
        if (ids.stream().anyMatch(RoleFamilies.GOON::contains)) ids.add("goon");
        return List.copyOf(ids);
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
