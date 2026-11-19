package net.methanium.veiled.game.knowledge.information.publicmodel;

import net.methanium.veiled.game.session.state.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleModifierLifePolicy;

/** Searches complete legal rosters, without using other players' server-side identities. */
public final class PublicWorldQuery {
    private final GameSession session;
    private final UUID observer;
    private final Map<UUID, Predicate<RoleDefinition>> roles = new LinkedHashMap<>();
    private record RegistrationSubject(UUID player, boolean alive, long factId) {}
    private final Map<RegistrationSubject, Predicate<RegistrationIdentity>> registrations = new LinkedHashMap<>();
    private record RoleWitness(List<UUID> players, java.util.function.BiPredicate<UUID, RoleDefinition> predicate) {}
    private final List<RoleWitness> witnesses = new java.util.ArrayList<>();

    public PublicWorldQuery(GameSession session, UUID observer) {
        this.session = session;
        this.observer = observer;
        var viewer = session.player(observer);
        String apparentRole = viewer.role().apparentDefinition().id();
        var apparent = viewer.role().apparentDefinition();
        boolean villagerAppearance = apparent.team() == net.methanium.veiled.game.content.role.definition.Team.GOOD
            && apparent.archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.VILLAGER;
        role(observer, candidate -> candidate.id().equals(apparentRole) || villagerAppearance
            && candidate.id().equals("mummer"));
        if (viewer.effectiveTeam() == net.methanium.veiled.game.content.role.definition.Team.BAD) {
            for (var player : session.playersBySeat()) {
                if (player.effectiveTeam() != net.methanium.veiled.game.content.role.definition.Team.BAD) continue;
                if (net.methanium.veiled.game.content.role.definition.RoleFamilies.GOON.contains(player.role().definition().id())) {
                    role(player.id(), candidate -> net.methanium.veiled.game.content.role.definition.RoleFamilies.GOON.contains(candidate.id())
                        || candidate.team() == net.methanium.veiled.game.content.role.definition.Team.BAD
                            && candidate.archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.ACCOMPLICE);
                    continue;
                }
                var archetype = player.role().definition().archetype();
                boolean recruited = player.effectiveTeam() != player.role().definition().team();
                role(player.id(), candidate -> (recruited || candidate.team() == net.methanium.veiled.game.content.role.definition.Team.BAD)
                    && candidate.archetype() == archetype);
            }
        }
    }

    public PublicWorldQuery role(UUID player, Predicate<RoleDefinition> predicate) {
        roles.merge(player, starting -> predicate.test(currentRole(player, starting)), Predicate::and);
        return this;
    }

    /** Replay role changes over a candidate starting identity, rather than consuming another starting slot. */
    private RoleDefinition currentRole(UUID player, RoleDefinition starting) {
        return roleAt(player, starting, Integer.MAX_VALUE);
    }

    private RoleDefinition roleAt(UUID player, RoleDefinition starting, int selectedRound) {
        var role = starting;
        for (var fact : session.ledger().roleChangesFor(player)) {
            if (fact.context().round() > selectedRound || fact.context().round() == selectedRound
                    && fact.context().phase() == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION) continue;
            var change = fact.value();
            if (change.previousRole().equals(role.id())) {
                role = session.content().role(change.newRole());
            }
        }
        return role;
    }

    public PublicWorldQuery roleBeforeNight(UUID player, Predicate<RoleDefinition> predicate) {
        return roleBeforeNight(player, session.round(), predicate);
    }

    public PublicWorldQuery roleBeforeNight(UUID player, int selectedRound, Predicate<RoleDefinition> predicate) {
        roles.merge(player, starting -> predicate.test(roleAt(player, starting, selectedRound)), Predicate::and);
        return this;
    }

    public PublicWorldQuery somePlayer(List<UUID> players, Predicate<RoleDefinition> predicate) {
        witnesses.add(new RoleWitness(List.copyOf(players), (player, role) -> predicate.test(currentRole(player, role))));
        return this;
    }

    public PublicWorldQuery somePlayerBeforeNight(List<UUID> players, Predicate<RoleDefinition> predicate) {
        return somePlayerBeforeNight(players, session.round(), predicate);
    }

    public PublicWorldQuery somePlayerBeforeNight(List<UUID> players, int selectedRound, Predicate<RoleDefinition> predicate) {
        witnesses.add(new RoleWitness(List.copyOf(players), (player, role) -> predicate.test(roleAt(player, role, selectedRound))));
        return this;
    }

    public PublicWorldQuery someRegistration(List<UUID> players, Predicate<RegistrationIdentity> predicate) {
        witnesses.add(new RoleWitness(List.copyOf(players), (player, role) ->
            identities(currentRole(player, role), session.player(player).alive()).stream().anyMatch(predicate)));
        return this;
    }

    public PublicWorldQuery registration(UUID player, Predicate<RegistrationIdentity> predicate) {
        return registration(player, session.player(player).alive(), predicate);
    }

    public PublicWorldQuery registration(UUID player, boolean alive, Predicate<RegistrationIdentity> predicate) {
        return registrationAt(player, alive, Long.MAX_VALUE, predicate);
    }

    public PublicWorldQuery registrationAt(UUID player, boolean alive, long factId, Predicate<RegistrationIdentity> predicate) {
        registrations.merge(new RegistrationSubject(player, alive, factId), predicate, Predicate::and);
        return this;
    }

    public boolean possible() {
        var configuration = session.rosterConfiguration();
        var absent = new java.util.HashSet<String>();
        for (var entry : session.player(observer).knowledge().entries()) {
            if (entry.source().equals("instigator_safe_claims") || entry.source().equals("snitch_safe_claims"))
                absent.addAll(entry.value().roleIds());
        }
        var pool = configuration.possibleRoleIds().stream().map(session.content()::role).toList();
        var constraints = session.playersBySeat().stream().map(player -> {
            Predicate<RoleDefinition> predicate = roles.getOrDefault(player.id(), role -> true);
            for (var entry : registrations.entrySet()) {
                if (entry.getKey().player().equals(player.id())) predicate = predicate.and(role ->
                    identities(roleAtFact(player.id(), role, entry.getKey().factId()), entry.getKey().alive(),
                        entry.getKey().factId()).stream().anyMatch(entry.getValue()));
            }
            return pool.stream().filter(role -> !absent.contains(role.id())).filter(predicate)
                .map(RoleDefinition::id).collect(java.util.stream.Collectors.toSet());
        }).toList();
        return possibleWithWitnesses(configuration, constraints, 0);
    }

    private boolean possibleWithWitnesses(net.methanium.veiled.game.content.role.roster.model.RosterConfiguration configuration,
            List<java.util.Set<String>> constraints, int index) {
        if (index == witnesses.size()) {
            String apparent = session.player(observer).role().apparentDefinition().id();
            int observerIndex = session.playersBySeat().indexOf(session.player(observer));
            for (String identity : constraints.get(observerIndex)) {
                var narrowed = new java.util.ArrayList<>(constraints);
                narrowed.set(observerIndex, java.util.Set.of(identity));
                String current = currentRole(observer, session.content().role(identity)).id();
                if (!current.equals(apparent) && current.equals("mummer")) {
                    for (int subject = 0; subject < narrowed.size(); subject++) {
                        var allowed = new java.util.HashSet<>(narrowed.get(subject));
                        allowed.remove(apparent);
                        narrowed.set(subject, java.util.Set.copyOf(allowed));
                    }
                }
                if (session.information().publicWorldPossible(configuration, narrowed)) return true;
            }
            return false;
        }
        var witness = witnesses.get(index);
        var players = session.playersBySeat();
        for (UUID player : witness.players()) {
            int seat = java.util.stream.IntStream.range(0, players.size()).filter(slot -> players.get(slot).id().equals(player))
                .findFirst().orElseThrow();
            var allowed = constraints.get(seat).stream().filter(id -> witness.predicate().test(player, session.content().role(id)))
                .collect(java.util.stream.Collectors.toSet());
            if (allowed.isEmpty()) continue;
            var narrowed = new java.util.ArrayList<>(constraints);
            narrowed.set(seat, allowed);
            if (possibleWithWitnesses(configuration, narrowed, index + 1)) return true;
        }
        return false;
    }

    private List<RegistrationIdentity> identities(RoleDefinition role, boolean alive) {
        return identities(role, alive, Long.MAX_VALUE);
    }

    private List<RegistrationIdentity> identities(RoleDefinition role, boolean alive, long factId) {
        var pool = CandidateRoles.ids(session).stream().map(session.content()::role).toList();
        List<RegistrationIdentity> values = List.of(new RegistrationIdentity(role.id(), role.team(), role.archetype()));
        for (var binding : role.registrationModifiers()) {
            if (!alive && binding.lifePolicy() != RoleModifierLifePolicy.ALIVE_OR_DEAD) continue;
            values = values.stream().flatMap(identity -> binding.modifier().publicPossibilities(pool, identity).stream())
                .distinct().toList();
        }
        var expanded = new java.util.LinkedHashSet<>(values);
        if (role.id().equals("apprentice") || role.id().equals("heir")) {
            for (var team : net.methanium.veiled.game.content.role.definition.Team.values())
                expanded.add(new RegistrationIdentity(role.id(), team, role.archetype()));
        }
        if (net.methanium.veiled.game.content.role.definition.RoleFamilies.GOON.contains(role.id())) {
            for (var team : net.methanium.veiled.game.content.role.definition.Team.values())
                expanded.add(new RegistrationIdentity("goon", team, net.methanium.veiled.game.content.role.definition.RoleArchetype.NEUTRAL));
            expanded.removeIf(identity -> identity.roleId().equals("goon_burdener"));
        }
        if (role.id().equals("mummer")) {
            expanded.clear();
            pool.stream().filter(candidate -> candidate.team() == net.methanium.veiled.game.content.role.definition.Team.GOOD
                && candidate.archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.VILLAGER)
                .forEach(candidate -> expanded.add(new RegistrationIdentity(candidate.id(), candidate.team(), candidate.archetype())));
        }
        var phase = factId == Long.MAX_VALUE ? session.phase() : session.ledger().fact(factId).orElseThrow().context().phase();
        if (phase == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION && session.possibleRoleIds().contains("forger"))
            pool.stream().filter(candidate -> candidate.team() == net.methanium.veiled.game.content.role.definition.Team.GOOD)
                .forEach(candidate -> expanded.add(new RegistrationIdentity(candidate.id(), candidate.team(), candidate.archetype())));
        if (role.id().equals("mimic") && session.ledger().anyDeathBefore(factId))
            pool.forEach(candidate -> expanded.add(new RegistrationIdentity(candidate.id(), candidate.team(), candidate.archetype())));
        return List.copyOf(expanded);
    }

    private RoleDefinition roleAtFact(UUID player, RoleDefinition starting, long factId) {
        var role = starting;
        for (var fact : session.ledger().roleChangesFor(player)) {
            if (fact.id() >= factId) break;
            var change = fact.value();
            if (change.previousRole().equals(role.id()))
                role = session.content().role(change.newRole());
        }
        return role;
    }
}
