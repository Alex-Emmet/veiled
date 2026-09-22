package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.Team;

public final class InformationDomains {
    private InformationDomains() {}

    public static InformationDomain booleanResult() {
        return booleans(true, true);
    }

    public static InformationDomain values(Collection<InformationValue> values) {
        List<InformationValue> copy = List.copyOf(values);
        if (copy.isEmpty()) throw new IllegalArgumentException("Information domain cannot be empty");
        return (session, request) -> copy;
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
            List<String> roles = session.publicPreset().possibleRoleIds().stream().map(RoleRegistry::get)
                .filter(predicate).map(RoleDefinition::id).toList();
            if (roles.isEmpty()) throw new IllegalStateException("Information domain contains no roles");
            return roles.stream().map(InformationValue::role).toList();
        };
    }

    public static InformationDomain anyPublicRole() { return publicRole(role -> true); }

    public static InformationDomain dreamerPair() {
        return (session, request) -> {
            List<String> good = possibleRoles(session, role -> role.team() == Team.GOOD);
            List<String> bad = possibleRoles(session, role -> role.team() == Team.BAD);
            if (good.isEmpty() || bad.isEmpty()) throw new IllegalStateException("Dreamer requires Good and Bad roles");
            List<InformationValue> values = new ArrayList<>();
            for (String goodRole : good) for (String badRole : bad) {
                values.add(InformationValue.roles(List.of(goodRole, badRole)));
            }
            return values;
        };
    }

    public static InformationDomain playerList(int amount, Predicate<GamePlayer> predicate) {
        return (session, request) -> {
            List<UUID> eligible = session.players().stream().filter(predicate).map(GamePlayer::id).toList();
            if (eligible.size() < amount) throw new IllegalStateException("Not enough players for information domain");
            List<InformationValue> values = new ArrayList<>();
            combinations(eligible, amount, 0, new ArrayList<>(), values);
            return values;
        };
    }

    public static InformationDomain goodPlayerRoleClaim() {
        return (session, request) -> {
            List<GamePlayer> players = session.players().stream().filter(player -> !player.id().equals(request.observer())).toList();
            List<String> roles = possibleRoles(session, role -> role.team() == Team.GOOD);
            if (players.isEmpty() || roles.isEmpty()) throw new IllegalStateException("Cannot create player-role claim");
            List<InformationValue> values = new ArrayList<>();
            for (GamePlayer player : players) for (String role : roles) {
                values.add(InformationValue.playerRoles(List.of(new PlayerRoleValue(player.id(), role))));
            }
            return values;
        };
    }

    public static InformationDomain candidateRole(GameSession session, RoleArchetype archetype, int registeredHolderCount) {
        if (registeredHolderCount == 0) return values(List.of(InformationValue.candidateNone()));
        List<UUID> players = session.playersBySeat().stream().map(GamePlayer::id).toList();
        List<String> roles = possibleRoles(session, role -> role.archetype() == archetype);
        List<InformationValue> legal = new ArrayList<>();
        for (String role : roles) for (int first = 0; first < players.size(); first++)
            for (int second = first + 1; second < players.size(); second++)
                legal.add(InformationValue.candidateRole(List.of(players.get(first), players.get(second)), role));
        return values(legal);
    }

    public static InformationDomain candidateRole(RoleArchetype archetype, boolean allowNone) {
        return (session, request) -> {
            List<String> roles = possibleRoles(session, role -> role.archetype() == archetype);
            List<UUID> players = session.players().stream().map(GamePlayer::id).toList();
            List<InformationValue> legal = new ArrayList<>();
            if (allowNone) legal.add(InformationValue.candidateNone());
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

    private static List<String> possibleRoles(GameSession session, Predicate<RoleDefinition> predicate) {
        return session.publicPreset().possibleRoleIds().stream().map(RoleRegistry::get).filter(predicate).map(RoleDefinition::id).toList();
    }
}
