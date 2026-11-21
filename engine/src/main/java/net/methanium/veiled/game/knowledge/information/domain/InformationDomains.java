package net.methanium.veiled.game.knowledge.information.domain;

import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.Team;

public final class InformationDomains {
    private InformationDomains() {}

    public static InformationDomain values(Collection<InformationValue> values) {
        List<InformationValue> copy = List.copyOf(values);
        if (copy.isEmpty()) throw new IllegalArgumentException("Information domain cannot be empty");
        return new LiteralDomain(new LiteralInputs(copy));
    }

    private static final class LiteralDomain extends InputInformationDomain {
        private final LiteralInputs inputs;

        private LiteralDomain(LiteralInputs inputs) {
            this.inputs = inputs;
        }

        @Override
        protected DomainInputs capture(GameSession session, ObservationRequest request) {
            return inputs;
        }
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

    public static InformationDomain anyPublicRole() { return publicRole(role -> true); }

    public static InformationDomain dreamerPair() {
        return (session, request) -> {
            var values = new java.util.LinkedHashSet<InformationValue>();
            for (String id : CandidateRoles.ids(session)) for (Team team : Team.values())
                if (CandidateRoles.canRegisterAs(session.content().role(id), team))
                    values.addAll(CandidateRoles.dreamerPairs(session, id, team));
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
            var truth = request == null ? null : request.mechanicalValue();
            return values.stream().map(value -> presentPlayers(value.players(), truth)).toList();
        };
    }

    static List<UUID> requirePlayers(List<UUID> players, int minimum) {
        if (players.size() < minimum) throw new IllegalStateException("Not enough players for information domain");
        return List.copyOf(players);
    }

    // Match the same player set without discarding a shuffled mechanical reading's order.
    static InformationValue presentPlayers(List<UUID> players, InformationValue truth) {
        if (truth != null && truth.type() == InformationValueType.PLAYERS
                && java.util.Set.copyOf(players).equals(java.util.Set.copyOf(truth.players()))) return truth;
        return InformationValue.players(players);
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
        return CandidateRoles.ids(session).stream().map(session.content()::role)
            .filter(predicate)
            .map(RoleDefinition::id).toList();
    }

    public static InformationDomain lookoutTriples() {
        return (session, request) -> enumerateLookoutTriples(
            CandidateRoles.ids(session).stream().map(id -> new LookoutInputs.RoleIdentity(
                id, session.content().role(id).team())).toList());
    }

    static List<InformationValue> enumerateLookoutTriples(List<LookoutInputs.RoleIdentity> roles) {
        var possible = roles.stream().map(LookoutInputs.RoleIdentity::id).collect(java.util.stream.Collectors.toSet());
        return new LookoutInputs(roles, possible).enumerate();
    }
}
