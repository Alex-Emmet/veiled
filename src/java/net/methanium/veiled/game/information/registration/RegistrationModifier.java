package net.methanium.veiled.game.information.registration;

import java.util.List;

@FunctionalInterface
public interface RegistrationModifier {
    List<RegistrationIdentity> possibilities(RegistrationContext context, RegistrationIdentity current);
}
