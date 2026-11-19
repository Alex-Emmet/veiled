package net.methanium.veiled.game.knowledge.information.domain;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

/** Information outcomes witnessed by a legal world consistent with the observer's knowledge. */
public final class PublicInformationDomains {
    private PublicInformationDomains() {}

    public static InformationDomain possibleRegisteredRole(UUID observer, UUID subject, boolean alive) {
        return (session, request) -> CandidateRoles.ids(session).stream()
            .filter(id -> new PublicWorldQuery(session, observer)
                .registration(subject, alive, identity -> identity.roleId().equals(id)).possible())
            .map(InformationValue::role).toList();
    }

    public static InformationDomain jugglerCounts(UUID observer,
            List<net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess> guesses) {
        return (session, request) -> {
            var counts = new java.util.TreeSet<Integer>();
            for (int mask = 0; mask < 1 << guesses.size(); mask++) {
                var world = new PublicWorldQuery(session, observer);
                for (int index = 0; index < guesses.size(); index++) {
                    var guess = guesses.get(index);
                    boolean correct = (mask & 1 << index) != 0;
                    world.registration(guess.player(), identity -> identity.roleId().equals(guess.roleId()) == correct);
                }
                if (world.possible()) counts.add(Integer.bitCount(mask));
            }
            return counts.stream().map(InformationValue::integer).toList();
        };
    }

    public static InformationDomain sagePairs(UUID observer) {
        return (session, request) -> InformationDomains.playerList(2, player -> !player.id().equals(observer))
            .candidates(session, request).stream().filter(value -> {
                var killers = value.players().stream()
                    .filter(player -> aliveBeforeNight(session, player)).toList();
                return killers.stream().anyMatch(player -> new PublicWorldQuery(session, observer)
                    .roleBeforeNight(player, role -> net.methanium.veiled.game.content.role.synergy.RoleCapabilities.has(
                        role, session.content(), net.methanium.veiled.game.content.role.synergy.RoleCapability.INSTIGATOR_NIGHT_KILL)).possible());
            }).toList();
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
        return (session, request) -> session.playersBySeat().stream().filter(player -> !player.id().equals(observer))
            .filter(player -> new PublicWorldQuery(session, observer)
                .registration(player.id(), identity -> identity.team() == Team.GOOD).possible())
            .map(player -> InformationValue.player(player.id())).toList();
    }

    public static InformationDomain knight(UUID observer) {
        return (session, request) -> InformationDomains.playerList(2, player -> !player.id().equals(observer))
            .candidates(session, request).stream().filter(value -> {
                var world = new PublicWorldQuery(session, observer);
                value.players().forEach(player -> world.registration(player, identity -> identity.archetype() != RoleArchetype.INSTIGATOR));
                return world.possible();
            }).toList();
    }

    public static InformationDomain noble(UUID observer) {
        return (session, request) -> InformationDomains.playerList(3, player -> !player.id().equals(observer))
            .candidates(session, request).stream().filter(value -> value.players().stream().anyMatch(evil -> {
                var world = new PublicWorldQuery(session, observer);
                value.players().forEach(player -> world.registration(player,
                    identity -> identity.team() == (player.equals(evil) ? Team.BAD : Team.GOOD)));
                return world.possible();
            })).toList();
    }

    public static InformationDomain possibleRoleHolder(UUID observer, String roleId, Predicate<GamePlayer> eligible) {
        return (session, request) -> session.playersBySeat().stream().filter(eligible)
            .filter(player -> new PublicWorldQuery(session, observer)
                .role(player.id(), role -> role.id().equals(roleId)).possible())
            .map(player -> InformationValue.player(player.id())).toList();
    }

    public static InformationDomain possibleGoodRegistrationClaim(UUID observer) {
        return (session, request) -> {
            List<InformationValue> values = new ArrayList<>();
            var goodRoles = session.possibleRoleIds().stream().sorted().map(session.content()::role)
                .filter(role -> role.team() == Team.GOOD).toList();
            for (var player : session.playersBySeat()) {
                if (player.id().equals(observer)) continue;
                for (var role : goodRoles) {
                    if (new PublicWorldQuery(session, observer).registration(player.id(), identity ->
                            identity.team() == Team.GOOD && identity.roleId().equals(role.id())).possible()) {
                        values.add(InformationValue.playerRoles(List.of(new PlayerRoleValue(player.id(), role.id()))));
                    }
                }
            }
            return List.copyOf(values);
        };
    }

    public static InformationDomain candidateRole(UUID observer, RoleArchetype archetype) {
        return (session, request) -> {
            List<InformationValue> values = new ArrayList<>();
            var players = session.playersBySeat().stream().map(GamePlayer::id)
                .filter(player -> !player.equals(observer)).toList();
            var noMatch = new PublicWorldQuery(session, observer);
            players.forEach(player -> noMatch.registration(player, identity -> identity.archetype() != archetype));
            if (noMatch.possible()) values.add(InformationValue.candidateNoMatch());
            var roles = session.possibleRoleIds().stream().sorted().map(session.content()::role)
                .filter(role -> role.archetype() == archetype).toList();
            for (var role : roles) for (int first = 0; first < players.size(); first++) {
                for (int second = first + 1; second < players.size(); second++) {
                    var pair = List.of(players.get(first), players.get(second));
                    if (new PublicWorldQuery(session, observer).someRegistration(pair,
                            identity -> identity.roleId().equals(role.id())).possible()) {
                        values.add(InformationValue.candidateRole(pair, role.id()));
                    }
                }
            }
            return List.copyOf(values);
        };
    }

    public static InformationDomain dreamerPair(UUID observer, UUID target) {
        return (session, request) -> InformationDomains.dreamerPair().candidates(session, request).stream()
            .filter(value -> new PublicWorldQuery(session, observer)
                .registration(target, identity -> value.roleIds().contains(identity.roleId())).possible()).toList();
    }

    public static InformationDomain lookoutTriples(UUID observer, UUID target) {
        return (session, request) -> {
            var possibleRoles = CandidateRoles.ids(session).stream().filter(id -> new PublicWorldQuery(session, observer)
                .role(target, role -> role.id().equals(id)).possible()).collect(java.util.stream.Collectors.toSet());
            return InformationDomains.lookoutTriples().candidates(session, request).stream()
                .filter(value -> value.roleIds().stream().anyMatch(possibleRoles::contains)).toList();
        };
    }
}
