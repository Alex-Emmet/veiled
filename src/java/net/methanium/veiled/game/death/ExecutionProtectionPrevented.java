package net.methanium.veiled.game.death;

import java.util.UUID;

/** Only an actually applied protection creates this fact, never an invalid execution. */
public record ExecutionProtectionPrevented(UUID victim, UUID source, String ruleId) {}
