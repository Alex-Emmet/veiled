package net.methanium.veiled.network.view;

import java.util.UUID;

public record PublicActionView(
    int round,
    long tick,
    UUID actorId,
    PublicActionKind kind,
    AbilityTargetData target
) {}
