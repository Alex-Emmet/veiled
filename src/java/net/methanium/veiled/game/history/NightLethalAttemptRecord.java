package net.methanium.veiled.game.history;

import java.util.UUID;

import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public record NightLethalAttemptRecord(int round, long tick, UUID actor, UUID abilityInstanceId,
        String abilityId, UUID target, AttackKind attackKind, Team sourceTeam,
        RoleArchetype sourceArchetype) {}
