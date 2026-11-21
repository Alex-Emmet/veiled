package net.methanium.veiled.game.knowledge.information.domain;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.publicmodel.*;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

public final class PublicBooleanDomains {
    private PublicBooleanDomains() {}

    public record HistoricalSubject(UUID player, boolean alive, long factId) {
        public HistoricalSubject(UUID player, boolean alive) { this(player, alive, Long.MAX_VALUE); }
    }

    public static long eventId(GameSession session, Object event) {
        return session.ledger().timeline().stream().filter(fact -> fact.value() == event
                || event instanceof net.methanium.veiled.game.history.meeting.VoteRecord vote
                    && fact.context().round() == vote.round()
                    && fact.value() instanceof net.methanium.veiled.game.history.meeting.VoteLockedRecord locked
                    && locked.nominationId() == vote.nominationId() && locked.voter().equals(vote.voter()))
            .mapToLong(net.methanium.veiled.game.history.RecordedFact::id).findFirst().orElseThrow();
    }

    public static InformationDomain anyRegistration(UUID observer, List<HistoricalSubject> subjects, RoleArchetype archetype) {
        var captured = List.copyOf(subjects);
        var facts = captured.stream().map(HistoricalSubject::factId).collect(java.util.stream.Collectors.toSet());
        return InputInformationDomain.resumable((session, request) -> PublicWorldQuery.beginCapture(session, observer, facts)
            .map(world -> new AnyRegistrationInputs(world, captured, archetype)));
    }

    record AnyRegistrationInputs(PublicWorldQuery.Inputs world, List<HistoricalSubject> subjects,
            RoleArchetype archetype) implements DomainInputs {
        AnyRegistrationInputs {
            subjects = List.copyOf(subjects);
        }

        @Override
        public ExactWork<List<InformationValue>> beginEnumeration() {
            var no = new PublicWorldQuery(world);
            subjects.forEach(subject -> no.registrationAt(subject.player(), subject.alive(), subject.factId(),
                identity -> identity.archetype() != archetype));
            var yes = DomainSearch.any(subjects.iterator(), subject -> new PublicWorldQuery(world)
                .registrationAt(subject.player(), subject.alive(), subject.factId(), identity -> identity.archetype() == archetype)
                .beginWork());
            return no.beginWork().then(falsePossible -> yes.map(truePossible -> booleans(falsePossible, truePossible)));
        }
    }

    private static List<InformationValue> booleans(boolean falsePossible, boolean truePossible) {
        var values = new java.util.ArrayList<InformationValue>();
        if (falsePossible) values.add(InformationValue.yesNo(false));
        if (truePossible) values.add(InformationValue.yesNo(true));
        if (values.isEmpty()) throw new IllegalArgumentException("Information domain cannot be empty");
        return List.copyOf(values);
    }

    public static boolean aliveBeforeEvent(GameSession session, UUID player, long eventId) {
        boolean alive = true;
        for (var fact : session.ledger().timeline()) {
            if (fact.id() >= eventId) break;
            if (fact.value() instanceof net.methanium.veiled.game.mechanics.death.model.DeathRecord death && death.victim().equals(player)) alive = false;
            if (fact.value() instanceof net.methanium.veiled.game.history.life.RevivalRecord revival && revival.target().equals(player)) alive = true;
        }
        return alive;
    }

    public static InformationDomain sameTeam(UUID observer, UUID first, UUID second) {
        return InputInformationDomain.resumable((session, request) -> PublicWorldQuery.beginCapture(session, observer, Set.of())
            .map(world -> new SameTeamInputs(world, first, second)));
    }

    record SameTeamInputs(PublicWorldQuery.Inputs world, UUID first, UUID second) implements DomainInputs {
        @Override
        public ExactWork<List<InformationValue>> beginEnumeration() {
            return teams(false).then(different -> teams(true).map(same -> booleans(different, same)));
        }

        private ExactWork<Boolean> teams(boolean same) {
            record Pair(Team first, Team second) {}
            var pairs = java.util.Arrays.stream(Team.values()).flatMap(left -> java.util.Arrays.stream(Team.values())
                .map(right -> new Pair(left, right))).filter(pair -> (pair.first() == pair.second()) == same).iterator();
            return DomainSearch.any(pairs, pair -> new PublicWorldQuery(world)
                .registration(first, identity -> identity.team() == pair.first())
                .registration(second, identity -> identity.team() == pair.second()).beginWork());
        }
    }

    public static InformationDomain fortuneTeller(UUID observer, List<UUID> targets) {
        var pair = List.copyOf(targets);
        return InputInformationDomain.resumable((session, request) -> PublicWorldQuery.beginCapture(session, observer, Set.of())
            .map(world -> new FortuneTellerInputs(world, observer, pair)));
    }

    record FortuneTellerInputs(PublicWorldQuery.Inputs world, UUID observer, List<UUID> targets) implements DomainInputs {
        FortuneTellerInputs {
            targets = List.copyOf(targets);
        }

        @Override
        public ExactWork<List<InformationValue>> beginEnumeration() {
            var yes = DomainSearch.any(targets.iterator(), target -> new PublicWorldQuery(world)
                .registration(target, identity -> identity.archetype() == RoleArchetype.INSTIGATOR).beginWork()
                .then(instigator -> instigator ? ExactWork.completed(true)
                    : new PublicWorldQuery(world).role(target, role -> role.team() == Team.GOOD).beginWork()));
            // A red herring, when available, must be an actual other Good player outside this pair.
            var redHerrings = world.seats().stream().filter(player -> !player.equals(observer) && !targets.contains(player)).iterator();
            var no = DomainSearch.any(redHerrings, player -> {
                var query = new PublicWorldQuery(world).role(player, role -> role.team() == Team.GOOD);
                targets.forEach(target -> query.registration(target, identity -> identity.archetype() != RoleArchetype.INSTIGATOR));
                return query.beginWork();
            }).then(found -> {
                if (found) return ExactWork.completed(true);
                var noRedHerring = new PublicWorldQuery(world);
                world.seats().stream().filter(player -> !player.equals(observer))
                    .forEach(player -> noRedHerring.role(player, role -> role.team() != Team.GOOD));
                targets.forEach(target -> noRedHerring.registration(target, identity -> identity.archetype() != RoleArchetype.INSTIGATOR));
                return noRedHerring.beginWork();
            });
            return yes.then(truePossible -> no.map(falsePossible -> booleans(falsePossible, truePossible)));
        }
    }

    public static InformationDomain nearestEvilDirection(UUID observer) {
        return InputInformationDomain.resumable((session, request) -> {
            var clockwise = new java.util.LinkedHashMap<UUID, Integer>();
            for (var player : session.playersBySeat()) {
                if (!player.id().equals(observer)) clockwise.put(player.id(), session.seats().clockwiseDistance(observer, player.id()));
            }
            int seats = session.players().size();
            return PublicWorldQuery.beginCapture(session, observer, Set.of())
                .map(world -> new NearestEvilInputs(world, clockwise, seats));
        });
    }

    record NearestEvilInputs(PublicWorldQuery.Inputs world, java.util.Map<UUID, Integer> clockwise, int seats) implements DomainInputs {
        NearestEvilInputs {
            clockwise = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(clockwise));
        }

        @Override
        public ExactWork<List<InformationValue>> beginEnumeration() {
            return direction(false).then(counter -> direction(true).map(forward -> booleans(counter, forward)));
        }

        private ExactWork<Boolean> direction(boolean forward) {
            return DomainSearch.any(clockwise.keySet().iterator(), player -> {
                int distance = forward ? clockwise.get(player) : seats - clockwise.get(player);
                var query = new PublicWorldQuery(world).registration(player, identity -> identity.team() == Team.BAD);
                clockwise.forEach((other, otherClockwise) -> {
                    int sameDirection = forward ? otherClockwise : seats - otherClockwise;
                    int oppositeDirection = forward ? seats - otherClockwise : otherClockwise;
                    if (sameDirection < distance || oppositeDirection < distance)
                        query.registration(other, identity -> identity.team() != Team.BAD);
                });
                return query.beginWork();
            });
        }
    }
}
