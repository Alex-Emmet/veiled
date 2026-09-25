package net.methanium.veiled.network.view;

import java.util.UUID;

import net.methanium.veiled.game.ability.TargetSpec;

public record AbilityView(
    UUID instanceId,
    String id,
    String name,
    String description,
    String presentationId,
    boolean menuBinding,
    boolean hotbarBinding,
    int usesRemaining,
    TargetSpec targetSpec,
    AbilityTargetData selectedTarget,
    boolean selectionLocked,
    boolean manual,
    boolean availableNow
) {}
