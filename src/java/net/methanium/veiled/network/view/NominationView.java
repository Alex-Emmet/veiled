package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.TargetSpec;

public record NominationView(boolean available, int remainingNominations, TargetSpec targetSpec,
        List<UUID> blockedTargets) {}
