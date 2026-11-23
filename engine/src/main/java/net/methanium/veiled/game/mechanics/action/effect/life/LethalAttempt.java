package net.methanium.veiled.game.mechanics.action.effect.life;

import net.methanium.veiled.game.mechanics.death.model.*;

import java.util.UUID;
import net.methanium.veiled.game.history.action.ActionExecutionId;

import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

public record LethalAttempt(
    UUID source,
    UUID target,
    String abilityId,
    AttackKind attackKind,
    LethalPolicy policy,
    SourceRole sourceRole,
    ActionExecutionId executionId,
    long factId
) implements net.methanium.veiled.game.history.HistoryFact {
    public record SourceRole(String roleId, Team team, RoleArchetype archetype) {}

    public LethalAttempt(UUID source, UUID target, String abilityId, AttackKind attackKind, LethalPolicy policy) {
        this(source, target, abilityId, attackKind, policy, null);
    }
    public LethalAttempt(UUID source, UUID target, String abilityId, AttackKind attackKind, LethalPolicy policy, SourceRole role) {
        this(source, target, abilityId, attackKind, policy, role, null);
    }

    public LethalAttempt(UUID source, UUID target, String abilityId, AttackKind attackKind, LethalPolicy policy,
            SourceRole role, ActionExecutionId executionId) {
        this(source, target, abilityId, attackKind, policy, role, executionId, 0);
    }

    public LethalAttempt withSourceRole(SourceRole role) {
        return new LethalAttempt(source, target, abilityId, attackKind, policy, role, executionId, factId);
    }

    public LethalAttempt targeting(UUID newTarget) {
        return new LethalAttempt(source, newTarget, abilityId, attackKind, policy, sourceRole, executionId, factId);
    }
    public LethalAttempt withExecutionId(ActionExecutionId id) {
        return new LethalAttempt(source, target, abilityId, attackKind, policy, sourceRole, id, factId);
    }

    public LethalAttempt withFactId(long id) {
        return new LethalAttempt(source, target, abilityId, attackKind, policy, sourceRole, executionId, id);
    }

    public LethalAttempt(UUID source, UUID target, String abilityId) {
        this(source, target, abilityId, AttackKind.ABILITY_KILL, LethalPolicy.NORMAL);
    }

    public LethalAttempt(UUID source, UUID target, String abilityId, LethalKind kind) {
        this(source, target, abilityId,
            kind == LethalKind.BAD_TEAM_NIGHT_KILL ? AttackKind.DEMON_NIGHT_KILL : AttackKind.ABILITY_KILL,
            LethalPolicy.NORMAL);
    }

    public LethalKind kind() {
        return attackKind == AttackKind.DEMON_NIGHT_KILL
            ? LethalKind.BAD_TEAM_NIGHT_KILL : LethalKind.ABILITY;
    }
}
