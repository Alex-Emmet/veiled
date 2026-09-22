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
        return (session, request) -> InformationValue.yesNo(session.random().choose(List.of(false, true)));
    }

    public static InformationDomain integerRange(int minimum, int maximum) {
        if (minimum > maximum) throw new IllegalArgumentException("Invalid information range: " + minimum + ".." + maximum);
        return (session, request) -> InformationValue.integer(session.random().betweenInclusive(minimum, maximum));
    }

    public static InformationDomain integerChoices(Collection<Integer> values) {
        List<Integer> legal = values.stream().distinct().sorted().toList();
        if (legal.isEmpty()) throw new IllegalArgumentException("Integer information domain is empty");
        return (session, request) -> InformationValue.integer(session.random().choose(legal));
    }

    public static InformationDomain publicRole(Predicate<RoleDefinition> predicate) {
        return (session, request) -> {
            List<String> roles = possibleRoles(session, role -> predicate.test(role)
                && PublicRosterPossibilities.roleCanBePresent(session, role.id())
                && !role.id().equals(ownApparentRole(session, request)));
            if (roles.isEmpty()) throw new IllegalStateException("Information domain contains no roles");
            return InformationValue.role(session.random().choose(roles));
        };
    }

    public static InformationDomain anyPlausiblePublicRole() { return publicRole(role -> true); }
    public static InformationDomain anyPublicRole() { return anyPlausiblePublicRole(); }

    public static InformationDomain dreamerPair() {
        return (session, request) -> {
            String ownRole = ownApparentRole(session, request);
            List<String> good = possibleRoles(session, role -> role.team() == Team.GOOD && !role.id().equals(ownRole));
            List<String> bad = possibleRoles(session, role -> role.team() == Team.BAD && !role.id().equals(ownRole));
            if (good.isEmpty() || bad.isEmpty()) throw new IllegalStateException("Dreamer requires Good and Bad roles");
            return InformationValue.roles(List.of(session.random().choose(good), session.random().choose(bad)));
        };
    }

    public static InformationDomain playerList(int amount, Predicate<GamePlayer> predicate) {
        return (session, request) -> {
            List<UUID> eligible = session.players().stream().filter(predicate).map(GamePlayer::id).toList();
            if (eligible.size() < amount) throw new IllegalStateException("Not enough players for information domain");
            return InformationValue.players(session.random().shuffled(eligible).subList(0, amount));
        };
    }

    public static InformationDomain goodPlayerRoleClaim() {
        return (session, request) -> {
            String ownRole = ownApparentRole(session, request);
            List<GamePlayer> players = session.players().stream().filter(player -> !player.id().equals(request.observer())).toList();
            List<String> roles = possibleRoles(session, role -> role.team() == Team.GOOD
                && !role.id().equals(ownRole) && PublicRosterPossibilities.roleCanBePresent(session, role.id()));
            if (players.isEmpty() || roles.isEmpty()) throw new IllegalStateException("Cannot create plausible Grandmother claim");
            return InformationValue.playerRoles(List.of(new PlayerRoleValue(session.random().choose(players).id(), session.random().choose(roles))));
        };
    }

    public static InformationDomain candidateRole(RoleArchetype archetype, Predicate<GameSession> allowNone) {
        return (session, request) -> {
            String ownRole = ownApparentRole(session, request);
            List<String> roles = possibleRoles(session, role -> role.archetype() == archetype
                && !role.id().equals(ownRole) && PublicRosterPossibilities.roleCanBePresent(session, role.id()));
            List<UUID> players = session.players().stream().map(GamePlayer::id).toList();
            List<InformationValue> legal = new ArrayList<>();
            if (allowNone.test(session)) legal.add(InformationValue.candidateNone());
            for (String role : roles) for (int first = 0; first < players.size(); first++)
                for (int second = first + 1; second < players.size(); second++)
                    legal.add(InformationValue.candidateRole(List.of(players.get(first), players.get(second)), role));
            if (legal.isEmpty()) throw new IllegalStateException("Candidate information domain is empty");
            return session.random().choose(legal);
        };
    }

    public static InformationDomain candidateRole(RoleArchetype archetype, boolean allowNone) {
        return candidateRole(archetype, ignored -> allowNone);
    }

    private static String ownApparentRole(GameSession session, ObservationRequest request) {
        return session.player(request.observer()).role().apparentDefinition().id();
    }

    private static List<String> possibleRoles(GameSession session, Predicate<RoleDefinition> predicate) {
        return session.publicPreset().possibleRoleIds().stream().map(RoleRegistry::get)
            .filter(predicate)
            .filter(role -> PublicRosterPossibilities.roleCanBePresent(session, role.id()))
            .map(RoleDefinition::id).toList();
    }
}
