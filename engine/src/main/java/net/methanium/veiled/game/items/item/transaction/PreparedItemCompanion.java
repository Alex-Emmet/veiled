package net.methanium.veiled.game.items.item.transaction;

public interface PreparedItemCompanion {
    /** Checks captured identities and revisions without mutating state. */
    void validateCurrent();

    /** Publishes precomputed changes without I/O, callbacks, reentry, or further validation. */
    void applyPrepared();
}
