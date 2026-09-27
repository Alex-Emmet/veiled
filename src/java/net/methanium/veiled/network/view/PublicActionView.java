package net.methanium.veiled.network.view;

import java.util.UUID;

public record PublicActionView(
    int round,
    long tick,
    UUID actorId,
    String abilityId,
    String presentationId,
    PublicActionKind kind,
    AbilityTargetData target
) {}
