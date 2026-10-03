package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

/** Information outcomes witnessed by a legal world consistent with the observer's knowledge. */
public final class PublicInformationDomains {
    private PublicInformationDomains() {}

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
            var players = session.playersBySeat().stream().map(GamePlayer::id).toList();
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
            var possibleRoles = session.possibleRoleIds().stream().filter(id -> new PublicWorldQuery(session, observer)
                .role(target, role -> role.id().equals(id)).possible()).collect(java.util.stream.Collectors.toSet());
            return InformationDomains.lookoutTriples().candidates(session, request).stream()
                .filter(value -> value.roleIds().stream().anyMatch(possibleRoles::contains)).toList();
        };
    }
}
