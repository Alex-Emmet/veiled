package net.methanium.veiled.game.role;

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
