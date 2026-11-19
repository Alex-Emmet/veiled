package net.methanium.veiled.game.knowledge.information.domain;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.publicmodel.*;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;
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
        return (session, request) -> {
            var no = new PublicWorldQuery(session, observer);
            subjects.forEach(subject -> no.registrationAt(subject.player(), subject.alive(), subject.factId(), identity -> identity.archetype() != archetype));
            boolean yes = subjects.stream().anyMatch(subject -> new PublicWorldQuery(session, observer)
                .registrationAt(subject.player(), subject.alive(), subject.factId(), identity -> identity.archetype() == archetype).possible());
            return InformationDomains.booleans(no.possible(), yes).candidates(session, request);
        };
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
        return (session, request) -> {
            boolean same = false;
            boolean different = false;
            for (Team firstTeam : Team.values()) for (Team secondTeam : Team.values()) {
                boolean possible = new PublicWorldQuery(session, observer)
                    .registration(first, identity -> identity.team() == firstTeam)
                    .registration(second, identity -> identity.team() == secondTeam).possible();
                if (firstTeam == secondTeam) same |= possible;
                else different |= possible;
            }
            return InformationDomains.booleans(different, same).candidates(session, request);
        };
    }

    public static InformationDomain fortuneTeller(UUID observer, List<UUID> targets) {
        return (session, request) -> {
            boolean yes = targets.stream().anyMatch(target -> new PublicWorldQuery(session, observer)
                .registration(target, identity -> identity.archetype() == RoleArchetype.INSTIGATOR).possible()
                || new PublicWorldQuery(session, observer).role(target, role -> role.team() == Team.GOOD).possible());
            boolean no = false;
            // A red herring, when available, must be an actual other Good player outside this pair.
            for (var player : session.playersBySeat()) {
                if (player.id().equals(observer) || targets.contains(player.id())) continue;
                var world = new PublicWorldQuery(session, observer)
                    .role(player.id(), role -> role.team() == Team.GOOD);
                targets.forEach(target -> world.registration(target, identity -> identity.archetype() != RoleArchetype.INSTIGATOR));
                no |= world.possible();
            }
            var noRedHerring = new PublicWorldQuery(session, observer);
            session.playersBySeat().stream().filter(player -> !player.id().equals(observer))
                .forEach(player -> noRedHerring.role(player.id(), role -> role.team() != Team.GOOD));
            targets.forEach(target -> noRedHerring.registration(target, identity -> identity.archetype() != RoleArchetype.INSTIGATOR));
            return InformationDomains.booleans(no || noRedHerring.possible(), yes).candidates(session, request);
        };
    }

    public static InformationDomain nearestEvilDirection(UUID observer) {
        return (session, request) -> InformationDomains.booleans(directionPossible(session, observer, false),
            directionPossible(session, observer, true)).candidates(session, request);
    }

    private static boolean directionPossible(GameSession session, UUID observer, boolean clockwise) {
        int seats = session.players().size();
        for (var player : session.playersBySeat()) {
            if (player.id().equals(observer)) continue;
            int distance = session.seats().clockwiseDistance(observer, player.id());
            if (!clockwise) distance = seats - distance;
            var world = new PublicWorldQuery(session, observer)
                .registration(player.id(), identity -> identity.team() == Team.BAD);
            for (var other : session.playersBySeat()) {
                if (other.id().equals(observer)) continue;
                int otherClockwise = session.seats().clockwiseDistance(observer, other.id());
                int sameDirection = clockwise ? otherClockwise : seats - otherClockwise;
                int oppositeDirection = clockwise ? seats - otherClockwise : otherClockwise;
                if (sameDirection < distance || oppositeDirection < distance)
                    world.registration(other.id(), identity -> identity.team() != Team.BAD);
            }
            if (world.possible()) return true;
        }
        return false;
    }
}
