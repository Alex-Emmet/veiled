package net.methanium.veiled.game.mechanics.action.effect.life;

import java.util.UUID;

public record ExecutionEffect(UUID source, UUID victim, boolean countsTowardMeetingLimit, Long nominationId) {
    public ExecutionEffect(UUID source, UUID victim, boolean countsTowardMeetingLimit) {
        this(source, victim, countsTowardMeetingLimit, null);
    }
}
