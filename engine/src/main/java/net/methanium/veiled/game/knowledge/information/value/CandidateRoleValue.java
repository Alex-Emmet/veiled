package net.methanium.veiled.game.knowledge.information.value;

import java.util.List;
import java.util.UUID;

public record CandidateRoleValue(List<UUID> players, String roleId, boolean noMatchingRegistration) {
    public CandidateRoleValue {
        roleId = net.methanium.veiled.game.content.role.definition.RoleFamilies.publicRoleId(roleId);
        players = List.copyOf(players);
        if (noMatchingRegistration ? !players.isEmpty() || roleId != null : players.size() != 2 || roleId == null) {
            throw new IllegalArgumentException("Invalid candidate role claim");
        }
    }

    public static CandidateRoleValue noMatch() { return new CandidateRoleValue(List.of(), null, true); }
    public static CandidateRoleValue candidates(List<UUID> players, String roleId) {
        return new CandidateRoleValue(players, roleId, false);
    }
}
