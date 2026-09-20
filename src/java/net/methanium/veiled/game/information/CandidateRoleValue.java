package net.methanium.veiled.game.information;

import java.util.List;
import java.util.UUID;

public record CandidateRoleValue(List<UUID> players, String roleId) {
    public CandidateRoleValue { players = List.copyOf(players); }
}
