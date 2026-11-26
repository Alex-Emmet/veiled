package net.methanium.veiled.game.knowledge.information.domain;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.LongStream;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.search.PlayerCombinations;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

/** Information outcomes witnessed by a legal world consistent with the observer's knowledge. */
public final class PublicInformationDomains {
    private PublicInformationDomains() {}

    public static InformationDomain possibleRegisteredRole(UUID observer, UUID subject, boolean alive) {
        return InputInformationDomain.resumable((session, request) -> {
            var roles = CandidateRoles.ids(session);
            return PublicWorldQuery.beginCapture(session, observer, Set.of())
                .map(world -> new RegisteredRoleInputs(world, subject, alive, roles));
        });
    }

    record RegisteredRoleInputs(PublicWorldQuery.Inputs world, UUID subject, boolean alive,
            List<String> roles) implements DomainInputs.Streaming {
        @Override
        public ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
            return DomainSearch.visit(roles.iterator(), id -> new PublicWorldQuery(world)
                .registration(subject, alive, identity -> identity.roleId().equals(id)).beginWork(), InformationValue::role, visitor);
        }
    }

    public static InformationDomain jugglerCounts(UUID observer,
            List<net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess> guesses) {
        var captured = List.copyOf(guesses);
        if (captured.size() >= Long.SIZE - 1) throw new IllegalArgumentException("Too many Juggler guesses");
        return InputInformationDomain.resumable((session, request) -> PublicWorldQuery.beginCapture(session, observer, Set.of())
            .map(world -> new JugglerInputs(world, captured)));
    }

    record JugglerInputs(PublicWorldQuery.Inputs world,
            List<net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess> guesses) implements DomainInputs {
        JugglerInputs {
            guesses = List.copyOf(guesses);
        }

        @Override
        public ExactWork<List<InformationValue>> beginEnumeration() {
            return possibleMaskCounts(guesses.size(), mask -> {
                var query = new PublicWorldQuery(world);
                for (int index = 0; index < guesses.size(); index++) {
                    var guess = guesses.get(index);
                    boolean correct = (mask & 1L << index) != 0;
                    query.registration(guess.player(), identity -> identity.roleId().equals(guess.roleId()) == correct);
                }
                return query.beginWork();
            });
        }
    }

    static ExactWork<List<InformationValue>> possibleMaskCounts(int size, Function<Long, ExactWork<Boolean>> possible) {
        var masks = LongStream.range(0, 1L << size).iterator();
        var counts = new TreeSet<Integer>();
        return DomainSearch.visit(masks, possible, Long::bitCount, count -> {
            counts.add(count);
            return ExactWork.completed(null);
        }).map(ignored -> counts.stream().map(InformationValue::integer).toList());
    }

    public static InformationDomain sagePairs(UUID observer) {
        return InputInformationDomain.resumable((session, request) -> {
            var truth = request == null ? null : request.mechanicalValue();
            var alive = beginAliveBeforeNight(session, session.round());
            return PublicWorldQuery.beginCapture(session, observer, Set.of())
                .then(world -> alive.map(living -> new SageInputs(world, others(world, observer), living, truth)));
        });
    }

    record SageInputs(PublicWorldQuery.Inputs world, List<UUID> eligible, Set<UUID> aliveBeforeNight,
            InformationValue mechanicalValue) implements DomainInputs.Streaming {
        SageInputs {
            eligible = InformationDomains.requirePlayers(eligible, 2);
            aliveBeforeNight = Set.copyOf(aliveBeforeNight);
        }

        @Override
        public ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
            return DomainSearch.visit(new PlayerCombinations(eligible, 2),
                pair -> DomainSearch.any(pair.stream().filter(aliveBeforeNight::contains).iterator(),
                    player -> new PublicWorldQuery(world).roleBeforeNight(player, role ->
                        net.methanium.veiled.game.content.role.synergy.RoleCapabilities.has(role, world.content(),
                            net.methanium.veiled.game.content.role.synergy.RoleCapability.INSTIGATOR_NIGHT_KILL)).beginWork()),
                pair -> InformationDomains.presentPlayers(pair, mechanicalValue), visitor);
        }
    }

    private static List<UUID> others(PublicWorldQuery.Inputs world, UUID observer) {
        return world.seats().stream().filter(id -> !id.equals(observer)).toList();
    }

    // Matches aliveBeforeNight: the earliest death or revival from the selected night onward decides.
    public static ExactWork<Set<UUID>> beginAliveBeforeNight(GameSession session, int selectedRound) {
        var history = new HistoryPrefix(session.ledger());
        var current = new java.util.LinkedHashMap<UUID, Boolean>();
        session.playersBySeat().forEach(player -> current.put(player.id(), player.alive()));
        return new ExactWork<>() {
            private final java.util.Map<UUID, Boolean> decided = new java.util.HashMap<>();
            private Set<UUID> result;

            @Override
            public boolean advance(net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget) {
                if (result != null) return true;
                boolean scanned = history.visit(budget, fact -> {
                    if (fact.context().round() < selectedRound || fact.context().round() == selectedRound
                            && fact.context().phase() != MatchPhase.NIGHT_RESOLUTION) return;
                    if (fact.value() instanceof DeathRecord death) decided.putIfAbsent(death.victim(), true);
                    if (fact.value() instanceof net.methanium.veiled.game.history.life.RevivalRecord revival)
                        decided.putIfAbsent(revival.target(), false);
                });
                if (!scanned) return false;
                var living = new java.util.LinkedHashSet<UUID>();
                current.forEach((player, alive) -> {
                    if (decided.getOrDefault(player, alive)) living.add(player);
                });
                result = Set.copyOf(living);
                return true;
            }

            @Override
            public Set<UUID> completedValue() {
                if (result == null) throw new IllegalStateException("Life capture is incomplete");
                return result;
            }
        };
    }

    public static boolean aliveBeforeNight(net.methanium.veiled.game.session.state.GameSession session, UUID player) {
        return aliveBeforeNight(session, player, session.round());
    }

    public static boolean aliveBeforeNight(net.methanium.veiled.game.session.state.GameSession session, UUID player, int selectedRound) {
        boolean alive = session.player(player).alive();
        for (var fact : session.ledger().timeline().reversed()) {
            if (fact.context().round() < selectedRound || fact.context().round() == selectedRound
                    && fact.context().phase() != net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION) continue;
            if (fact.value() instanceof net.methanium.veiled.game.mechanics.death.model.DeathRecord death && death.victim().equals(player)) alive = true;
            if (fact.value() instanceof net.methanium.veiled.game.history.life.RevivalRecord revival && revival.target().equals(player)) alive = false;
        }
        return alive;
    }

    public static InformationDomain steward(UUID observer) {
        return InputInformationDomain.resumable((session, request) -> PublicWorldQuery.beginCapture(session, observer, Set.of())
            .map(world -> new StewardInputs(world, others(world, observer))));
    }

    record StewardInputs(PublicWorldQuery.Inputs world, List<UUID> eligible) implements DomainInputs.Streaming {
        @Override
        public ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
            return visitPossiblePlayers(eligible, player -> new PublicWorldQuery(world).registration(player,
                identity -> identity.team() == Team.GOOD).beginWork(), visitor);
        }
    }

    public static InformationDomain knight(UUID observer) {
        return withTruth(observer, (world, truth) -> new KnightInputs(world, others(world, observer), truth));
    }

    // A null truth is the explicit synchronous candidates(session, null) convenience.
    private static InformationDomain withTruth(UUID observer,
            java.util.function.BiFunction<PublicWorldQuery.Inputs, InformationValue, DomainInputs> inputs) {
        return InputInformationDomain.resumable((session, request) -> {
            var truth = request == null ? null : request.mechanicalValue();
            return PublicWorldQuery.beginCapture(session, observer, Set.of())
                .map(world -> inputs.apply(world, truth));
        });
    }

    record KnightInputs(PublicWorldQuery.Inputs world, List<UUID> eligible,
            InformationValue mechanicalValue) implements DomainInputs.Streaming {
        KnightInputs {
            eligible = InformationDomains.requirePlayers(eligible, 2);
        }

        @Override
        public ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
            return DomainSearch.visit(new PlayerCombinations(eligible, 2), pair -> {
                var query = new PublicWorldQuery(world);
                pair.forEach(player -> query.registration(player, identity -> identity.archetype() != RoleArchetype.INSTIGATOR));
                return query.beginWork();
            }, pair -> InformationDomains.presentPlayers(pair, mechanicalValue), visitor);
        }
    }

    public static InformationDomain noble(UUID observer) {
        return withTruth(observer, (world, truth) -> new NobleInputs(world, others(world, observer), truth));
    }

    public static InformationDomain possibleRoleHolder(UUID observer, String roleId, Predicate<GamePlayer> eligible) {
        return InputInformationDomain.resumable((session, request) -> {
            var players = session.playersBySeat().stream().filter(eligible).map(GamePlayer::id).toList();
            return PublicWorldQuery.beginCapture(session, observer, Set.of())
                .map(world -> new RoleHolderInputs(world, roleId, players));
        });
    }

    record RoleHolderInputs(PublicWorldQuery.Inputs world, String roleId, List<UUID> eligible) implements DomainInputs.Streaming {
        @Override
        public ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
            return visitPossiblePlayers(eligible, player -> new PublicWorldQuery(world).role(player,
                role -> role.id().equals(roleId)).beginWork(), visitor);
        }
    }

    private static ExactWork<Void> visitPossiblePlayers(List<UUID> players, Function<UUID, ExactWork<Boolean>> possible,
            Function<InformationValue, ExactWork<Void>> visitor) {
        return DomainSearch.visit(players.iterator(), possible, InformationValue::player, visitor);
    }

    public static InformationDomain possibleGoodRegistrationClaim(UUID observer) {
        return InputInformationDomain.resumable((session, request) -> {
            var goodRoles = session.possibleRoleIds().stream().sorted()
                .filter(id -> session.content().role(id).team() == Team.GOOD).toList();
            return PublicWorldQuery.beginCapture(session, observer, Set.of())
                .map(world -> new GoodClaimInputs(world, others(world, observer), goodRoles));
        });
    }

    record GoodClaimInputs(PublicWorldQuery.Inputs world, List<UUID> players, List<String> goodRoles) implements DomainInputs.Streaming {
        GoodClaimInputs {
            players = List.copyOf(players);
            goodRoles = List.copyOf(goodRoles);
        }

        @Override
        public ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
            var claims = LongStream.range(0, (long) players.size() * goodRoles.size()).mapToObj(index ->
                new PlayerRoleValue(players.get((int) (index / goodRoles.size())),
                    goodRoles.get((int) (index % goodRoles.size())))).iterator();
            return DomainSearch.visit(claims, claim -> new PublicWorldQuery(world).registration(claim.player(), identity ->
                    identity.team() == Team.GOOD && identity.roleId().equals(claim.roleId())).beginWork(),
                claim -> InformationValue.playerRoles(List.of(claim)), visitor);
        }
    }

    public static InformationDomain candidateRole(UUID observer, RoleArchetype archetype) {
        return InputInformationDomain.resumable((session, request) -> {
            var rolesOfArchetype = session.possibleRoleIds().stream().sorted()
                .filter(id -> session.content().role(id).archetype() == archetype).toList();
            return PublicWorldQuery.beginCapture(session, observer, Set.of())
                .map(world -> new CandidateRoleInputs(world, others(world, observer), archetype, rolesOfArchetype));
        });
    }

    record CandidateRoleInputs(PublicWorldQuery.Inputs world, List<UUID> players, RoleArchetype archetype,
            List<String> rolesOfArchetype) implements DomainInputs.Streaming {
        @Override
        public ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
            record Candidate(List<UUID> pair, String role) {}
            var noMatch = new PublicWorldQuery(world);
            players.forEach(player -> noMatch.registration(player, identity -> identity.archetype() != archetype));
            return noMatch.beginWork().then(none -> {
                var first = none ? visitor.apply(InformationValue.candidateNoMatch()) : ExactWork.<Void>completed(null);
                return first.then(ignored -> {
                    var candidates = new Iterator<Candidate>() {
                        private int role;
                        private Iterator<List<UUID>> pairs = rolesOfArchetype.isEmpty() ? null : new PlayerCombinations(players, 2);

                        @Override
                        public boolean hasNext() {
                            return role < rolesOfArchetype.size();
                        }

                        @Override
                        public Candidate next() {
                            if (!hasNext()) throw new NoSuchElementException();
                            var candidate = new Candidate(pairs.next(), rolesOfArchetype.get(role));
                            if (!pairs.hasNext() && ++role < rolesOfArchetype.size()) pairs = new PlayerCombinations(players, 2);
                            return candidate;
                        }
                    };
                    return DomainSearch.visit(candidates, candidate -> new PublicWorldQuery(world)
                            .someRegistration(candidate.pair(), identity -> identity.roleId().equals(candidate.role())).beginWork(),
                        candidate -> InformationValue.candidateRole(candidate.pair(), candidate.role()), visitor);
                });
            });
        }
    }

    public static InformationDomain dreamerPair(UUID observer, UUID target) {
        return InputInformationDomain.resumable((session, request) -> {
            var ids = CandidateRoles.ids(session);
            return PublicWorldQuery.beginCapture(session, observer, Set.of())
                .map(world -> new DreamerPairInputs(world, target, ids));
        });
    }

    record DreamerPairInputs(PublicWorldQuery.Inputs world, UUID target, List<String> roles) implements DomainInputs.Streaming {
        @Override
        public ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
            return DomainSearch.visit(InformationDomains.dreamerPairs(world.content(), roles), value -> {
                if (value == null) return ExactWork.completed(false);
                return new PublicWorldQuery(world)
                    .registration(target, identity -> value.roleIds().contains(identity.roleId())).beginWork();
            }, value -> value, visitor);
        }
    }

    public static InformationDomain lookoutTriples(UUID observer, UUID target) {
        return LookoutDomains.forTarget(observer, target);
    }
}
