package net.methanium.veiled.game.action;

import java.util.UUID;

public record ExecutionEffect(UUID source, UUID victim, boolean countsTowardMeetingLimit) {}
