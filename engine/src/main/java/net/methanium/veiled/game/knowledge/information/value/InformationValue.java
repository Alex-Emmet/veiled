package net.methanium.veiled.game.knowledge.information.value;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.grimoire.*;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;

import java.util.List;
import java.util.UUID;

public record InformationValue(
        InformationValueType type,
        Boolean booleanValue,
        Integer integerValue,
        String textValue,
        UUID player,
        List<UUID> players,
        String roleId,
        List<String> roleIds,
        List<PlayerRoleValue> playerRoles,
        List<GrimoireEntry> grimoire,
        CandidateRoleValue candidateRole,
        ReceivedInformationValue receivedInformation) {
    public InformationValue(InformationValueType type, Boolean booleanValue, Integer integerValue,
            String textValue, UUID player, List<UUID> players, String roleId, List<String> roleIds,
            List<PlayerRoleValue> playerRoles, List<GrimoireEntry> grimoire) {
        this(type, booleanValue, integerValue, textValue, player, players, roleId, roleIds,
            playerRoles, grimoire, null, null);
    }

    public InformationValue(InformationValueType type, Boolean booleanValue, Integer integerValue,
            String textValue, UUID player, List<UUID> players, String roleId, List<String> roleIds,
            List<PlayerRoleValue> playerRoles, List<GrimoireEntry> grimoire, CandidateRoleValue candidateRole) {
        this(type, booleanValue, integerValue, textValue, player, players, roleId, roleIds, playerRoles,
            grimoire, candidateRole, null);
    }

    public InformationValue {
        if (type == InformationValueType.ROLE) roleId = net.methanium.veiled.game.content.role.definition.RoleFamilies.publicRoleId(roleId);
        players = players == null ? List.of() : SegmentedList.freeze(players);
        roleIds = roleIds == null ? List.of() : roleIds.stream()
            .map(net.methanium.veiled.game.content.role.definition.RoleFamilies::publicRoleId).distinct().toList();
        playerRoles = playerRoles == null ? List.of() : List.copyOf(playerRoles);
        grimoire = grimoire == null ? List.of() : SegmentedList.freeze(grimoire);
    }

    public static InformationValue yesNo(boolean value) {
        return new InformationValue(InformationValueType.BOOLEAN, value, null, null,
            null, null, null, null, null, null, null);
    }

    public static InformationValue integer(int value) {
        return new InformationValue(InformationValueType.INTEGER, null, value, null,
            null, null, null, null, null, null, null);
    }

    public static InformationValue text(String value) {
        return new InformationValue(InformationValueType.TEXT, null, null, value,
            null, null, null, null, null, null, null);
    }

    public static InformationValue role(String value) {
        return new InformationValue(InformationValueType.ROLE, null, null, null,
            null, null, value, null, null, null, null);
    }

    public static InformationValue team(String value) {
        return new InformationValue(InformationValueType.TEAM, null, null, null,
            null, null, value, null, null, null, null);
    }

    public static InformationValue archetype(String value) {
        return new InformationValue(InformationValueType.ARCHETYPE, null, null, null,
            null, null, value, null, null, null, null);
    }

    public static InformationValue player(UUID value) {
        return new InformationValue(InformationValueType.PLAYER, null, null, null,
            value, null, null, null, null, null, null);
    }

    public static InformationValue players(List<UUID> value) {
        return new InformationValue(InformationValueType.PLAYERS, null, null, null,
            null, value, null, null, null, null, null);
    }

    public static InformationValue roles(List<String> value) {
        return new InformationValue(InformationValueType.ROLES, null, null, null,
            null, null, null, value, null, null, null);
    }

    public static InformationValue playerRoles(List<PlayerRoleValue> value) {
        return new InformationValue(InformationValueType.PLAYER_ROLE_PAIRS, null, null, null,
            null, null, null, null, value, null, null);
    }

    public static InformationValue grimoire(List<GrimoireEntry> value) {
        return new InformationValue(InformationValueType.GRIMOIRE, null, null, null,
            null, null, null, null, null, value, null);
    }

    public static InformationValue receivedInformation(ReceivedInformationValue value) {
        return new InformationValue(InformationValueType.RECEIVED_INFORMATION, null, null, null,
            null, null, null, null, null, null, null, value);
    }

    public static InformationValue candidateRole(List<UUID> players, String roleId) {
        return new InformationValue(InformationValueType.CANDIDATE_ROLE, null, null, null,
            null, players, null, null, null, null, CandidateRoleValue.candidates(players, roleId));
    }

    public static InformationValue candidateNoMatch() {
        return new InformationValue(InformationValueType.CANDIDATE_ROLE, null, null, null,
            null, List.of(), null, null, null, null, CandidateRoleValue.noMatch());
    }
}
