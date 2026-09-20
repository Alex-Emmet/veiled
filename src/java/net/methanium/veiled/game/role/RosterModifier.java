package net.methanium.veiled.game.role;

@FunctionalInterface
public interface RosterModifier {
    RosterCounts modify(
        RosterCounts current
    );

    default boolean changesRoster() {
        return true;
    }
}
