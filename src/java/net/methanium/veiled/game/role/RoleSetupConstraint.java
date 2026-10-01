package net.methanium.veiled.game.role;

import java.util.Optional;

@FunctionalInterface
public interface RoleSetupConstraint {
    Optional<String> validate(RoleSetupConstraintContext context);
}
