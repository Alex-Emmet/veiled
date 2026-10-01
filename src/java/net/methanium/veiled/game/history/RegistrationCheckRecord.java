package net.methanium.veiled.game.history;

import java.util.UUID;
import net.methanium.veiled.game.information.registration.RegistrationResolution;

public record RegistrationCheckRecord(UUID actor, UUID abilityInstanceId, String abilityId,
        UUID subject, RegistrationResolution resolution) {}
