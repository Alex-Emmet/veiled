package net.methanium.veiled.game.mechanics.action.intent;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

public sealed interface NightChoice {
    record Unresolved() implements NightChoice {}
    record Selected(AbilityTarget target) implements NightChoice {}
    record Passed() implements NightChoice {}
}
