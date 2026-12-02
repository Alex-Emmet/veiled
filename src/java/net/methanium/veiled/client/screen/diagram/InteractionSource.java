package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.UUID;

sealed interface InteractionSource {
    record Ability(UUID abilityInstance) implements InteractionSource {}
    record Prompt(UUID promptId) implements InteractionSource {}
    record Nomination() implements InteractionSource {}
}
