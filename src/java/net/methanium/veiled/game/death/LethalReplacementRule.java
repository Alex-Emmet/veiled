package net.methanium.veiled.game.death;

@FunctionalInterface
public interface LethalReplacementRule {
    LethalReplacement resolve(LethalReplacementContext context, DeathRequest request);
    /** Lower priorities resolve first, then seat order and declaration order. */
    default int priority() { return 0; }
}
