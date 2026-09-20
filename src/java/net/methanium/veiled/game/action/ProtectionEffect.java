package net.methanium.veiled.game.action;

import java.util.UUID;
import java.util.Set;

import net.methanium.veiled.game.death.AttackKind;

public record ProtectionEffect(
    UUID source,
    UUID target,
    String abilityId,
    Set<AttackKind> blockedKinds
) {
    public ProtectionEffect(UUID source, UUID target, String abilityId) {
        this(source, target, abilityId, Set.of(AttackKind.values()));
    }

    public ProtectionEffect {
        blockedKinds = Set.copyOf(blockedKinds);
    }

    public boolean blocks(AttackKind kind) { return blockedKinds.contains(kind); }
}
