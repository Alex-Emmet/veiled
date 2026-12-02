package net.methanium.veiled.game.items.item.transaction;

@FunctionalInterface
public interface PreparedItemWorldChange {
    /** Returns false only when the original world state is intact. Throws if it cannot be restored. */
    boolean apply();
}
