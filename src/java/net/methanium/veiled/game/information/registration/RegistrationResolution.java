package net.methanium.veiled.game.information.registration;

import java.util.UUID;

public record RegistrationResolution(UUID subject, RegistrationIdentity actualIdentity,
        RegistrationIdentity registeredIdentity, String sourceRoleId) {
    public boolean changed() { return !actualIdentity.equals(registeredIdentity); }
}
