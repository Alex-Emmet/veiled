package net.methanium.veiled.game.content.role.transition;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.methanium.veiled.game.session.state.GameSession;

public final class AbsentGoodRoleReservations {
    private final GameSession session;
    private final Map<String, String> reservations = new HashMap<>();
    private long revision;
    public record ReservationPlan(String key, RoleDefinition role, long revision) {}

    public ReservationPlan prepare(String key, RoleDefinition owner, net.methanium.veiled.game.session.random.GameRandom random) {
        if (reservations.containsKey(key)) return new ReservationPlan(key, session.content().role(reservations.get(key)), revision);
        var eligible = eligibleRoles(owner, true);
        if (eligible.isEmpty()) throw new RoleAcquisitionService.AcquisitionRejected("APPARENT_IDENTITY_UNAVAILABLE");
        return new ReservationPlan(key, random.choose(eligible), revision);
    }

    public boolean current(ReservationPlan plan) {
        return plan.revision() == revision && (!reservations.containsKey(plan.key())
            || reservations.get(plan.key()).equals(plan.role().id()));
    }

    public void commit(ReservationPlan plan) {
        commitAll(List.of(plan));
    }

    public void commitAll(List<ReservationPlan> plans) {
        if (plans.stream().anyMatch(plan -> !current(plan))) throw new IllegalStateException("Absent identity reservation changed");
        if (plans.stream().allMatch(plan -> reservations.containsKey(plan.key()))) return;
        long next = Math.incrementExact(revision);
        for (var plan : plans) reservations.put(plan.key(), plan.role().id());
        revision = next;
    }

    public List<ReservationPlan> prepareSafeClaims(net.methanium.veiled.game.session.random.GameRandom random, ReservationPlan appearance) {
        var used = new java.util.HashSet<>(reservations.values());
        if (appearance != null) used.add(appearance.role().id());
        var result = new java.util.ArrayList<ReservationPlan>();
        for (int index = 0; index < net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT; index++) {
            String key = "safe_claim:" + index;
            var role = reservations.containsKey(key) ? session.content().role(reservations.get(key)) : null;
            if (role == null) {
                var eligible = session.possibleRoleIds().stream().sorted().map(session.content()::role)
                    .filter(candidate -> candidate.team() == Team.GOOD && candidate.archetype() == RoleArchetype.VILLAGER)
                    .filter(candidate -> !session.roster().containsRole(candidate.id()) && !used.contains(candidate.id())).toList();
                if (eligible.isEmpty()) throw new RoleAcquisitionService.AcquisitionRejected("SAFE_CLAIMS_UNAVAILABLE");
                role = random.choose(eligible);
            }
            used.add(role.id());
            result.add(new ReservationPlan(key, role, revision));
        }
        return List.copyOf(result);
    }

    public List<String> existingSafeClaims() {
        return java.util.stream.IntStream.range(0, net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT)
            .mapToObj(index -> reservations.get("safe_claim:" + index)).filter(java.util.Objects::nonNull).toList();
    }

    public AbsentGoodRoleReservations(GameSession session) { this.session = session; }

    public RoleDefinition reserve(String key, RoleDefinition owner) {
        return reserve(key, owner, true);
    }

    private RoleDefinition reserve(String key, RoleDefinition owner, boolean appearance) {
        if (reservations.containsKey(key)) return session.content().role(reservations.get(key));
        var eligible = eligibleRoles(owner, appearance);
        if (eligible.isEmpty()) throw new IllegalStateException("No unreserved absent Good Villager identity for " + key);
        var role = session.random(net.methanium.veiled.game.session.random.RandomDomain.SETUP_INFORMATION).choose(eligible);
        reservations.put(key, role.id());
        revision = Math.incrementExact(revision);
        return role;
    }

    private List<RoleDefinition> eligibleRoles(RoleDefinition owner, boolean appearance) {
        var context = new RoleSetupConstraintContext(owner, session.rosterConfiguration(), session.roster(), session.content());
        return session.possibleRoleIds().stream().sorted().map(session.content()::role)
            .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.VILLAGER)
            .filter(role -> !session.roster().containsRole(role.id()) && !reservations.containsValue(role.id()))
            .filter(role -> !appearance || RoleSetupConstraints.canAppearAs(context, role)).toList();
    }

    public List<String> reserveSafeClaims(int count, RoleDefinition instigator) {
        return java.util.stream.IntStream.range(0, count).mapToObj(index -> reserve("safe_claim:" + index, instigator, false).id()).toList();
    }

    public static boolean feasible(RosterConfiguration configuration, RoleRoster roster, net.methanium.veiled.game.content.ContentCatalog content) {
        var appearances = roster.selectedRoles().stream().filter(role -> role.id().equals("drunk") || role.id().equals("mummer")).toList();
        var absent = configuration.possibleRoleIds().stream().map(content::role)
            .filter(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.VILLAGER && !roster.containsRole(role.id())).toList();
        int claims = roster.selectedRoles().stream().anyMatch(role -> role.archetype() == RoleArchetype.INSTIGATOR)
            ? net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT : 0;
        return absent.size() >= appearances.size() + claims && matchAppearances(configuration, roster, content,
            appearances, absent, 0, new java.util.HashSet<>());
    }

    private static boolean matchAppearances(RosterConfiguration configuration, RoleRoster roster,
            net.methanium.veiled.game.content.ContentCatalog content, List<RoleDefinition> owners, List<RoleDefinition> absent,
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
