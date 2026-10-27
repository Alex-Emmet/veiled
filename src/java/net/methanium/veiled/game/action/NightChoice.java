package net.methanium.veiled.game.action;

import net.methanium.veiled.game.ability.AbilityTarget;

public sealed interface NightChoice {
    record Unresolved() implements NightChoice {}
    record Selected(AbilityTarget target) implements NightChoice {}
    record Passed() implements NightChoice {}
}
