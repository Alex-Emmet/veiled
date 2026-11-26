package net.methanium.veiled.game.knowledge.information.domain;

import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.HashSet;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.function.Predicate;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleFamilies;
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

    public static InformationDomain.Resumable includingTruth(InformationDomain alternatives) {
        return (session, request) -> {
            var candidates = alternatives instanceof InformationDomain.Resumable resumable ? resumable.beginCandidates(session, request)
                : ExactWork.once(() -> alternatives.candidates(session, request));
            if (request == null) return candidates;

            var values = new SegmentedList.Builder<InformationValue>();
            var seen = new HashSet<InformationValue>();
            var truth = request.mechanicalValue();
            seen.add(truth);
            values.add(truth);
            return candidates.then(alternates -> ExactWork.forEach(alternates, value -> {
                if (seen.add(value)) values.add(value);
            })).map(ignored -> values.seal());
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

    public static InformationDomain.Resumable publicRole(Predicate<RoleDefinition> predicate) {
        return (session, request) -> ExactWork.sequence(CandidateRoles.ids(session), id -> {
            var role = session.content().role(id);
            return ExactWork.completed(predicate.test(role) ? InformationValue.role(role.id()) : null);
        }).map(values -> {
            if (values.isEmpty()) throw new IllegalStateException("Information domain contains no roles");
            return values;
        });
    }

    public static InformationDomain anyPublicRole() { return publicRole(role -> true); }

    public static InformationDomain.Resumable dreamerPair() {
        return (session, request) -> DomainSearch.filter(dreamerPairs(session.content(), CandidateRoles.ids(session)),
            pair -> ExactWork.completed(pair != null), pair -> pair);
    }

    static Iterator<InformationValue> dreamerPairs(ContentCatalog content, List<String> ids) {
        var teams = Team.values();
        var roles = ids.stream().map(content::role).toList();
        var publicIds = ids.stream().map(RoleFamilies::publicRoleId).toList();
        var aliases = new java.util.HashMap<String, List<Integer>>();
        for (int index = 0; index < publicIds.size(); index++) {
            aliases.computeIfAbsent(publicIds.get(index), ignored -> new ArrayList<>()).add(index);
        }
        return new Iterator<>() {
            private int registered;
            private int team;
            private int decoy;

            @Override
            public boolean hasNext() {
                return registered < ids.size();
            }

            @Override
            public InformationValue next() {
                if (!hasNext()) throw new NoSuchElementException();
                int roleIndex = registered;
                int teamIndex = team;
                int otherIndex = decoy++;
                if (decoy == ids.size()) {
                    decoy = 0;
                    if (++team == teams.length) {
                        team = 0;
                        registered++;
                    }
                }

                var roleTeam = teams[teamIndex];
                if (!legal(roleIndex, roleTeam, otherIndex)) return null;
                String good = publicIds.get(roleTeam == Team.GOOD ? roleIndex : otherIndex);
                String bad = publicIds.get(roleTeam == Team.GOOD ? otherIndex : roleIndex);
                if (hasEarlierPair(good, bad, roleIndex, teamIndex, otherIndex)) return null;
                return InformationValue.roles(List.of(good, bad));
            }

            private boolean legal(int first, Team firstTeam, int second) {
                Team secondTeam = firstTeam == Team.GOOD ? Team.BAD : Team.GOOD;
                return !ids.get(first).equals(ids.get(second)) && CandidateRoles.canRegisterAs(roles.get(first), firstTeam)
                    && CandidateRoles.canRegisterAs(roles.get(second), secondTeam);
            }

            private boolean hasEarlierPair(String good, String bad, int role, int team, int decoy) {
                for (int goodIndex : aliases.get(good)) {
                    for (int badIndex : aliases.get(bad)) {
                        for (int teamIndex = 0; teamIndex < teams.length; teamIndex++) {
                            var candidateTeam = teams[teamIndex];
                            int first = candidateTeam == Team.GOOD ? goodIndex : badIndex;
                            int second = candidateTeam == Team.GOOD ? badIndex : goodIndex;
                            if ((first < role || first == role && (teamIndex < team || teamIndex == team && second < decoy))
                                    && legal(first, candidateTeam, second)) return true;
                        }
                    }
                }
                return false;
            }
        };
    }

    public static InformationDomain.Resumable player(Predicate<GamePlayer> predicate) {
        return (session, request) -> ExactWork.sequence(session.playersBySeat(), player ->
            ExactWork.completed(predicate.test(player) ? InformationValue.player(player.id()) : null));
    }

    public static InformationDomain playerList(int amount, Predicate<GamePlayer> predicate) {
        return InputInformationDomain.resumable((session, request) -> ExactWork.sequence(session.playersBySeat(), player ->
            ExactWork.once(() -> predicate.test(player) ? player.id() : null))
                .map(eligible -> new PlayerListInputs(eligible, amount, request == null ? null : request.mechanicalValue())));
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
