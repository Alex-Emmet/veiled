package net.methanium.veiled.game.admin;

import java.util.UUID;
import net.methanium.veiled.game.role.Team;

public record AdminRoleChangeRecord(long roleChangeFactId, AdminActor actor, UUID player,
    String previousRole, String newRole, Team previousTeam, Team newTeam, TeamPolicy teamPolicy, String reason) {}
