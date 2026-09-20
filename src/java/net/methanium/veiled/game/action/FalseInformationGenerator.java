package net.methanium.veiled.game.action;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.information.CandidateRoleValue;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.Observation;
import net.methanium.veiled.game.information.PlayerRoleValue;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.Team;

public final class FalseInformationGenerator {
    public Observation replaceWithRandomFalseValue(GameSession session, Observation observation) {
        InformationValue truth = observation.trueValue();
        InformationValue replacement = switch (truth.type()) {
            case BOOLEAN -> InformationValue.yesNo(!truth.booleanValue());
            case INTEGER -> InformationValue.integer(truth.integerValue() + 1);
            case ROLE -> InformationValue.role(roleIdExcept(session, truth.roleId()));
            case TEAM -> InformationValue.team(enumNameExcept(session, Team.values(), truth.roleId()));
            case ARCHETYPE -> InformationValue.archetype(enumNameExcept(session, RoleArchetype.values(), truth.roleId()));
            case PLAYER -> InformationValue.player(otherPlayer(session, truth.player()));
            case PLAYERS -> InformationValue.players(otherPlayers(session, truth.players()));
            case ROLES -> InformationValue.roles(List.of(roleIdExcept(session,
                truth.roleIds().isEmpty() ? null : truth.roleIds().getFirst())));
            case PLAYER_ROLE_PAIRS -> InformationValue.playerRoles(falseRoles(session, truth.playerRoles()));
            case CANDIDATE_ROLE -> {
                CandidateRoleValue candidate = truth.candidateRole();
                yield InformationValue.candidateRole(candidate.players(), roleIdExcept(session, candidate.roleId()));
            }
            case TEXT -> InformationValue.text(truth.textValue() + "?");
            case GRIMOIRE -> truth;
        };
        return observation.withDeliveredValue(replacement);
    }

    private String roleIdExcept(GameSession session, String except) {
        List<String> roleIds = RoleRegistry.all().stream().map(role -> role.id())
            .filter(id -> !id.equals(except)).toList();
        return roleIds.isEmpty() ? "unknown_role" : session.random().choose(roleIds);
    }

    private String enumNameExcept(GameSession session, Enum<?>[] values, String except) {
        List<String> names = Arrays.stream(values).map(Enum::name).filter(name -> !name.equals(except)).toList();
        return names.isEmpty() ? except : session.random().choose(names);
    }

    private UUID otherPlayer(GameSession session, UUID except) {
        List<UUID> ids = session.players().stream().map(value -> value.id())
            .filter(id -> !id.equals(except)).toList();
        return ids.isEmpty() ? except : session.random().choose(ids);
    }

    private List<UUID> otherPlayers(GameSession session, List<UUID> except) {
        List<UUID> ids = session.players().stream().map(value -> value.id())
            .filter(id -> !except.contains(id)).toList();
        if (ids.size() < except.size()) return except;
        return session.random().shuffled(ids).subList(0, except.size());
    }

    private List<PlayerRoleValue> falseRoles(GameSession session, List<PlayerRoleValue> values) {
        if (values.isEmpty()) return values;
        List<PlayerRoleValue> result = new java.util.ArrayList<>(values);
        PlayerRoleValue first = result.getFirst();
        result.set(0, new PlayerRoleValue(first.player(), roleIdExcept(session, first.roleId())));
        return result;
    }
}
