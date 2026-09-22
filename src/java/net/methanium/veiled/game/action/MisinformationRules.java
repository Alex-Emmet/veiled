package net.methanium.veiled.game.action;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.InformationValueType;
import net.methanium.veiled.game.information.PlayerRoleValue;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public final class MisinformationRules {
    private MisinformationRules() {}

    public static MisinformationRule forValue(InformationValue truth) {
        return (session, request) -> falseValue(session, request, truth);
    }

    private static InformationValue falseValue(GameSession session, ObservationRequest request,
            InformationValue truth) {
        return switch (truth.type()) {
            case BOOLEAN -> InformationValue.yesNo(!truth.booleanValue());
            case INTEGER -> integer(session, truth.integerValue());
            case ROLE -> InformationValue.role(session.random().choose(roleIds(session, truth.roleId())));
            case TEAM -> InformationValue.team(session.random().choose(names(Team.values(), truth.roleId())));
            case ARCHETYPE -> InformationValue.archetype(session.random().choose(names(RoleArchetype.values(), truth.roleId())));
            case PLAYER -> InformationValue.player(session.random().choose(playerIds(session, truth.player())));
            case PLAYERS -> InformationValue.players(replacePlayers(session, truth.players()));
            case ROLES -> InformationValue.roles(replaceRoles(session, truth.roleIds()));
            case PLAYER_ROLE_PAIRS -> InformationValue.playerRoles(truth.playerRoles().stream()
                .map(value -> new PlayerRoleValue(value.player(), session.random().choose(roleIds(session, value.roleId()))))
                .toList());
            case CANDIDATE_ROLE -> InformationValue.candidateRole(truth.candidateRole().players(),
                session.random().choose(roleIds(session, truth.candidateRole().roleId())));
            case TEXT, GRIMOIRE -> truth;
        };
    }

    private static InformationValue integer(GameSession session, int truth) {
        List<Integer> values = IntStream.rangeClosed(0, session.players().size())
            .filter(value -> value != truth).boxed().toList();
        return values.isEmpty() ? InformationValue.integer(truth) : InformationValue.integer(session.random().choose(values));
    }

    private static List<String> roleIds(GameSession session, String truth) {
        List<String> values = session.publicPreset().possibleRoleIds().stream().filter(value -> !value.equals(truth)).toList();
        return values.isEmpty() ? List.of(truth) : values;
    }

    private static List<String> names(Enum<?>[] values, String truth) {
        List<String> result = java.util.Arrays.stream(values).map(Enum::name).filter(value -> !value.equals(truth)).toList();
        return result.isEmpty() ? List.of(truth) : result;
    }

    private static List<UUID> playerIds(GameSession session, UUID truth) {
        List<UUID> values = session.players().stream().map(value -> value.id()).filter(value -> !value.equals(truth)).toList();
        return values.isEmpty() ? List.of(truth) : values;
    }

    private static List<UUID> replacePlayers(GameSession session, List<UUID> truth) {
        List<UUID> pool = session.players().stream().map(value -> value.id())
            .filter(value -> !truth.contains(value)).toList();
        if (pool.size() < truth.size()) return truth;
        return session.random().shuffled(pool).subList(0, truth.size());
    }

    private static List<String> replaceRoles(GameSession session, List<String> truth) {
        if (truth.isEmpty()) return truth;
        List<String> result = new java.util.ArrayList<>(truth);
        result.set(0, session.random().choose(roleIds(session, truth.getFirst())));
        return result;
    }
}
