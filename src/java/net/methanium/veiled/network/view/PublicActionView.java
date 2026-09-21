package net.methanium.veiled.network.view;

import java.util.UUID;

public record PublicActionView(
    int round,
    long tick,
    UUID actorId,
    String abilityId,
    AbilityTargetData target
) {}
