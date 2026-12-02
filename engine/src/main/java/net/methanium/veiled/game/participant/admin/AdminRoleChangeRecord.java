package net.methanium.veiled.game.participant.admin;

import java.util.UUID;
import net.methanium.veiled.game.content.role.definition.Team;

public record AdminRoleChangeRecord(long roleChangeFactId, AdminActor actor, UUID player,
    String previousRole, String newRole, Team previousTeam, Team newTeam, TeamPolicy teamPolicy, String reason) implements net.methanium.veiled.game.history.HistoryFact {}
