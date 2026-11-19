package net.methanium.veiled.game.history.life;

import net.methanium.veiled.game.mechanics.death.model.*;

import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

public record NightLethalAttemptRecord(int round, long tick, UUID actor, UUID abilityInstanceId,
        String abilityId, UUID target, AttackKind attackKind, Team sourceTeam,
        RoleArchetype sourceArchetype) implements net.methanium.veiled.game.history.HistoryFact {}
