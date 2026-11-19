package net.methanium.veiled.game.mechanics.death.model;

import java.util.UUID;

import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

public record DeathSource(UUID actor, String abilityId, AttackKind attackKind,
        Team actorTeam, RoleArchetype actorArchetype) {}
