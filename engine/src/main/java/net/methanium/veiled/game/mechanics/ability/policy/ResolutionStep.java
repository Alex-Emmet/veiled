package net.methanium.veiled.game.mechanics.ability.policy;

/**
 * Night-resolution stage.
 *
 * All abilities assigned to one step resolve against the game state that exists when the step begins.
 * Their produced effects are applied only after every ability and automatic event in that step has resolved.
 * Effects from an earlier ResolutionStep are visible to later steps. Effects from another ability in the same
 * step are not.
 */
public enum ResolutionStep {
    INFORMATION_MODIFIERS,
    CONTROL,
    PROTECTION_AND_LETHAL,
    DEATH_EFFECTS,
    POST_LETHAL,
    NIGHT_END,
    INFORMATION
}
