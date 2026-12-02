package net.methanium.veiled.game.mechanics.prompt;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

public sealed interface PromptAnswer {
    record Target(AbilityTarget value) implements PromptAnswer {}
    record Skipped() implements PromptAnswer {}
}
