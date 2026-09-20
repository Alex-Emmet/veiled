package net.methanium.veiled.game.information.registration;

@FunctionalInterface
public interface RegistrationModifier {
    RegistrationIdentity modify(RegistrationContext context, RegistrationIdentity current);
}
