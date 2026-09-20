package net.methanium.veiled.game.death;

import java.util.UUID;

import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public record DeathSource(UUID actor, String abilityId, AttackKind attackKind,
        Team actorTeam, RoleArchetype actorArchetype) {}
