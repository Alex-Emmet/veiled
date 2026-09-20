package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.death.AttackKind;

public record LethalAttempt(
    UUID source,
    UUID target,
    String abilityId,
    AttackKind attackKind,
    LethalPolicy policy
) {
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
