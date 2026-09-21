package net.methanium.veiled.game.prompt;

import net.methanium.veiled.game.ability.AbilityTarget;

public sealed interface PromptAnswer {
    record Target(AbilityTarget value) implements PromptAnswer {}
    record Skipped() implements PromptAnswer {}
}
