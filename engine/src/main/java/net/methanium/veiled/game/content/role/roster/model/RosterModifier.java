package net.methanium.veiled.game.content.role.roster.model;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


@FunctionalInterface
public interface RosterModifier {
    RosterCounts modify(
        RosterCounts current
    );

    default boolean changesRoster() {
        return true;
    }

    /** An exact additive delta, when available. Unknown transformations cannot use count-bound pruning. */
    default java.util.Optional<RosterCounts> countDelta() {
        return java.util.Optional.empty();
    }
}
