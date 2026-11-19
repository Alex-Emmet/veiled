package net.methanium.veiled.game.mechanics.ability.definition;

import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetRule;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecResolver;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicy;

public record AbilityInputSpec(ActionWindow actionWindow, TargetRule targetRule, TargetSpec targetSpec,
        TargetSpecResolver targetSpecResolver, ChoiceRequirement choiceRequirement,
        PromptTimeoutPolicy promptTimeoutPolicy, AutomaticPassPolicy automaticPassPolicy) {
    public AbilityInputSpec { java.util.Objects.requireNonNull(automaticPassPolicy); }
}
