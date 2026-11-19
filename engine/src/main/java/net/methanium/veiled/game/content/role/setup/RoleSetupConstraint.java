package net.methanium.veiled.game.content.role.setup;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.Optional;

@FunctionalInterface
public interface RoleSetupConstraint {
    Optional<String> validate(RoleSetupConstraintContext context);

    /** Checks an optimistic roster containing every role still available to the search. */
    default boolean canComplete(RoleSetupConstraintContext context) {
        return true;
    }
}
