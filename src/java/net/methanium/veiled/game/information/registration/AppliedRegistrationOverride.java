package net.methanium.veiled.game.information.registration;

import java.util.UUID;

public record AppliedRegistrationOverride(UUID source, UUID subject, String sourceAbility,
        RegistrationIdentity identity, RegistrationPurpose purpose, int fromRound, int throughRound,
        int precedence, Integer ownerRoleGeneration) {}
