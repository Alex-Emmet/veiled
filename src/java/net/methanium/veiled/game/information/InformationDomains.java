package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.Team;

public final class InformationDomains {
    private InformationDomains() {}

    public static InformationDomain values(Collection<InformationValue> values) {
        List<InformationValue> copy = List.copyOf(values);
        if (copy.isEmpty()) throw new IllegalArgumentException("Information domain cannot be empty");
        return (session, request) -> copy;
    }

    public static InformationDomain includingTruth(InformationDomain alternatives) {
        return (session, request) -> {
            if (request == null) return alternatives.candidates(session, null);
            java.util.LinkedHashSet<InformationValue> values = new java.util.LinkedHashSet<>();
            values.add(request.mechanicalValue());
            values.addAll(alternatives.candidates(session, request));
            return List.copyOf(values);
        };
    }

    public static InformationDomain integers(Collection<Integer> values) {
        return values(values.stream().distinct().sorted().map(InformationValue::integer).toList());
    }

    public static InformationDomain integerRange(int minimum, int maximum) {
        if (minimum > maximum) throw new IllegalArgumentException("Invalid information range: " + minimum + ".." + maximum);
        return integers(java.util.stream.IntStream.rangeClosed(minimum, maximum).boxed().toList());
    }

    public static InformationDomain booleans(boolean falsePossible, boolean truePossible) {
        List<InformationValue> values = new ArrayList<>();
        if (falsePossible) values.add(InformationValue.yesNo(false));
        if (truePossible) values.add(InformationValue.yesNo(true));
        return values(values);
    }

    public static InformationDomain publicRole(Predicate<RoleDefinition> predicate) {
        return (session, request) -> {
            List<String> roles = publicRoleIds(session, predicate);
            if (roles.isEmpty()) throw new IllegalStateException("Information domain contains no roles");
            return roles.stream().map(InformationValue::role).toList();
        };
    }

    public static InformationDomain anyPublicRole() { return includingTruth(publicRole(role -> true)); }

    public static InformationDomain dreamerPair() {
        return (session, request) -> {
            List<String> good = publicRoleIds(session, role -> role.team() == Team.GOOD
                || net.methanium.veiled.game.role.RoleFamilies.GOON.contains(role.id()));
            List<String> bad = publicRoleIds(session, role -> role.team() == Team.BAD
                || net.methanium.veiled.game.role.RoleFamilies.GOON.contains(role.id()));
            if (good.isEmpty() || bad.isEmpty()) throw new IllegalStateException("Dreamer requires Good and Bad roles");
            List<InformationValue> values = new ArrayList<>();
            for (String goodRole : good) for (String badRole : bad) {
                var value = InformationValue.roles(List.of(goodRole, badRole));
                if (value.roleIds().size() == 2) values.add(value);
            }
            return List.copyOf(values);
        };
    }

    public static InformationDomain player(Predicate<GamePlayer> predicate) {
        return (session, request) -> session.playersBySeat().stream().filter(predicate)
            .map(GamePlayer::id).map(InformationValue::player).toList();
    }

    public static InformationDomain playerList(int amount, Predicate<GamePlayer> predicate) {
        return (session, request) -> {
            List<UUID> eligible = session.playersBySeat().stream().filter(predicate).map(GamePlayer::id).toList();
            if (eligible.size() < amount) throw new IllegalStateException("Not enough players for information domain");
            List<InformationValue> values = new ArrayList<>();
            combinations(eligible, amount, 0, new ArrayList<>(), values);
            // Match the same player set without discarding a shuffled mechanical reading's order.
            if (request != null && request.mechanicalValue().type() == InformationValueType.PLAYERS) {
                var truth = java.util.Set.copyOf(request.mechanicalValue().players());
                return values.stream().map(value -> java.util.Set.copyOf(value.players()).equals(truth)
                    ? request.mechanicalValue() : value).toList();
            }
            return values;
        };
    }

    public static InformationDomain goodPlayerRoleClaim() {
        return (session, request) -> {
            List<GamePlayer> players = session.playersBySeat().stream().filter(player -> !player.id().equals(request.observer())).toList();
            List<String> roles = publicRoleIds(session, role -> role.team() == Team.GOOD);
            if (players.isEmpty() || roles.isEmpty()) throw new IllegalStateException("Cannot create player-role claim");
            List<InformationValue> values = new ArrayList<>();
            for (GamePlayer player : players) for (String role : roles) {
                values.add(InformationValue.playerRoles(List.of(new PlayerRoleValue(player.id(), role))));
            }
            return values;
        };
    }

    public static InformationDomain candidateRole(RoleArchetype archetype, Predicate<GameSession> allowNone) {
        return (session, request) -> {
            List<String> roles = publicRoleIds(session, role -> role.archetype() == archetype);
            List<UUID> players = session.playersBySeat().stream().map(GamePlayer::id)
                .filter(player -> !player.equals(request.observer())).toList();
            List<InformationValue> legal = new ArrayList<>();
            if (allowNone.test(session)) legal.add(InformationValue.candidateNoMatch());
            for (String role : roles) for (int first = 0; first < players.size(); first++)
                for (int second = first + 1; second < players.size(); second++)
                    legal.add(InformationValue.candidateRole(List.of(players.get(first), players.get(second)), role));
            if (legal.isEmpty()) throw new IllegalStateException("Candidate information domain is empty");
            return legal;
        };
    }

    private static void combinations(List<UUID> source, int amount, int next, List<UUID> current,
            List<InformationValue> result) {
        if (current.size() == amount) {
            result.add(InformationValue.players(List.copyOf(current)));
            return;
        }
        for (int index = next; index <= source.size() - (amount - current.size()); index++) {
            current.add(source.get(index));
            combinations(source, amount, index + 1, current, result);
            current.removeLast();
        }
    }

    private static List<String> publicRoleIds(GameSession session, Predicate<RoleDefinition> predicate) {
        return session.possibleRoleIds().stream().sorted().map(session.content()::role)
            .filter(predicate)
            .map(RoleDefinition::id).toList();
    }

    public static InformationDomain lookoutTriples() {
        return (session, request) -> {
            var roles = session.possibleRoleIds().stream().collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new));
            request.mechanicalValue().roleIds().forEach(roles::add);
            List<String> ids = List.copyOf(roles);
            List<InformationValue> values = new ArrayList<>();
            for (int first = 0; first < ids.size(); first++) {
                for (int second = first + 1; second < ids.size(); second++) {
                    for (int third = second + 1; third < ids.size(); third++) {
                        List<String> triple = List.of(ids.get(first), ids.get(second), ids.get(third));
                        boolean good = triple.stream().map(session.content()::role)
                            .anyMatch(role -> role.team() == Team.GOOD);
                        boolean bad = triple.stream().map(session.content()::role)
                            .anyMatch(role -> role.team() == Team.BAD);
                        if (!good || !bad) continue;
                        permuteRoles(triple, new ArrayList<>(), new boolean[3], values);
                    }
                }
            }
            return List.copyOf(values);
        };
    }

    private static void permuteRoles(List<String> triple, List<String> current, boolean[] used,
            List<InformationValue> result) {
        if (current.size() == triple.size()) {
            result.add(InformationValue.roles(current));
            return;
        }
        for (int index = 0; index < triple.size(); index++) {
            if (used[index]) continue;
            used[index] = true;
            current.add(triple.get(index));
            permuteRoles(triple, current, used, result);
            current.removeLast();
            used[index] = false;
        }
    }
}
