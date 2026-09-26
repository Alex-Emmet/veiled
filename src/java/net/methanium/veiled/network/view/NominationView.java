package net.methanium.veiled.network.view;

import net.methanium.veiled.game.ability.TargetSpec;

public record NominationView(boolean available, TargetSpec targetSpec) {}
