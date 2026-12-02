package net.methanium.veiled.game.presentation;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;

/**
 * No production ability currently needs a text target, and the client has no
 * text picker. This invariant fails at development time if one is introduced,
 * instead of producing a dead interaction in-game.
 */
class TargetInputContentTest {
    @Test
    void noRegisteredAbilityCurrentlyRequiresTextTargetInput() {
        AbilityRegistry.initialize();
        assertTrue(AbilityRegistry.all().stream()
            .noneMatch(ability -> ability.targetSpec().kind() == TargetInputKind.TEXT));
    }
}
