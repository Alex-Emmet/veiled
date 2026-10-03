package net.methanium.veiled.game.role;

import java.util.Optional;

@FunctionalInterface
public interface RoleSetupConstraint {
    Optional<String> validate(RoleSetupConstraintContext context);

    /** Checks an optimistic roster containing every role still available to the search. */
    default boolean canComplete(RoleSetupConstraintContext context) {
        return true;
    }
}
