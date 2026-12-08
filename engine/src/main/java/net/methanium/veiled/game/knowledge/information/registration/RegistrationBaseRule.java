package net.methanium.veiled.game.knowledge.information.registration;

@FunctionalInterface
public interface RegistrationBaseRule {
    RegistrationBaseRule ACTUAL = context -> {
        var subject = context.subject();
        var role = subject.role().definition();
        return new RegistrationIdentity(role.id(), subject.effectiveTeam(), role.archetype());
    };

    RegistrationIdentity identity(RegistrationContext context);
}
