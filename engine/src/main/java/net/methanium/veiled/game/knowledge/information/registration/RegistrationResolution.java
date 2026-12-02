package net.methanium.veiled.game.knowledge.information.registration;

import java.util.UUID;

public record RegistrationResolution(UUID subject, RegistrationIdentity actualIdentity,
        RegistrationIdentity registeredIdentity, String sourceRoleId,
        AppliedRegistrationOverride override, RegistrationPurpose purpose) {
    public RegistrationResolution(UUID subject, RegistrationIdentity actualIdentity,
            RegistrationIdentity registeredIdentity, String sourceRoleId) {
        this(subject, actualIdentity, registeredIdentity, sourceRoleId, null, RegistrationPurpose.INFORMATION);
    }
    public boolean changed() { return !actualIdentity.equals(registeredIdentity); }
}
