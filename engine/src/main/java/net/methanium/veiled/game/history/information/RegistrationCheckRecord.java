package net.methanium.veiled.game.history.information;

import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationResolution;

public record RegistrationCheckRecord(UUID actor, UUID abilityInstanceId, String abilityId,
        UUID subject, RegistrationResolution resolution) implements net.methanium.veiled.game.history.HistoryFact {}
