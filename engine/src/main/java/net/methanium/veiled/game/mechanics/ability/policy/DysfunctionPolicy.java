package net.methanium.veiled.game.mechanics.ability.policy;

public enum DysfunctionPolicy {
    /** A dysfunctional ability appears to resolve but creates no ability effect. */
    NO_EFFECT,

    /** Informational output remains plausible but may not be truthful. */
    UNRELIABLE_INFORMATION,

    /** Structural rules resolve normally even when the owner is poisoned or the ability is a dud. */
    UNAFFECTED
}
