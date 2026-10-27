package net.methanium.veiled.game.role;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.methanium.veiled.game.GameSession;

public final class AbsentGoodRoleReservations {
    private final GameSession session;
    private final Map<String, String> reservations = new HashMap<>();

    public AbsentGoodRoleReservations(GameSession session) { this.session = session; }

    public RoleDefinition reserve(String key, RoleDefinition owner) {
        return reserve(key, owner, true);
    }

    private RoleDefinition reserve(String key, RoleDefinition owner, boolean appearance) {
        if (reservations.containsKey(key)) return session.content().role(reservations.get(key));
        var context = new RoleSetupConstraintContext(owner, session.rosterConfiguration(), session.roster(), session.content());
        var eligible = session.possibleRoleIds().stream().sorted().map(session.content()::role)
            .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.VILLAGER)
            .filter(role -> !session.roster().containsRole(role.id()) && !reservations.containsValue(role.id()))
            .filter(role -> !appearance || RoleSetupConstraints.canAppearAs(context, role)).toList();
        if (eligible.isEmpty()) throw new IllegalStateException("No unreserved absent Good Villager identity for " + key);
        var role = session.random(net.methanium.veiled.game.RandomDomain.SETUP_INFORMATION).choose(eligible);
        reservations.put(key, role.id());
        return role;
    }

    public List<String> reserveSafeClaims(int count, RoleDefinition instigator) {
        return java.util.stream.IntStream.range(0, count).mapToObj(index -> reserve("safe_claim:" + index, instigator, false).id()).toList();
    }

    public static boolean feasible(RosterConfiguration configuration, RoleRoster roster, net.methanium.veiled.game.ContentCatalog content) {
        var appearances = roster.selectedRoles().stream().filter(role -> role.id().equals("drunk") || role.id().equals("mummer")).toList();
        var absent = configuration.possibleRoleIds().stream().map(content::role)
            .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.VILLAGER && !roster.containsRole(role.id())).toList();
        int claims = roster.selectedRoles().stream().anyMatch(role -> role.archetype() == RoleArchetype.INSTIGATOR)
            ? net.methanium.veiled.game.core.CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT : 0;
        return absent.size() >= appearances.size() + claims && matchAppearances(configuration, roster, content,
            appearances, absent, 0, new java.util.HashSet<>());
    }

    private static boolean matchAppearances(RosterConfiguration configuration, RoleRoster roster,
            net.methanium.veiled.game.ContentCatalog content, List<RoleDefinition> owners, List<RoleDefinition> absent,
            int index, java.util.Set<String> used) {
        if (index == owners.size()) return true;
        var context = new RoleSetupConstraintContext(owners.get(index), configuration, roster, content);
        for (var role : absent) {
            if (used.contains(role.id()) || !RoleSetupConstraints.canAppearAs(context, role)) continue;
            used.add(role.id());
            if (matchAppearances(configuration, roster, content, owners, absent, index + 1, used)) return true;
            used.remove(role.id());
        }
        return false;
    }
}
