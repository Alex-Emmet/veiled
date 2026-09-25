package net.methanium.veiled.game.prompt;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTargetValidator;

public final class PromptTimeoutPolicies {
    private PromptTimeoutPolicies() {}

    public static final PromptTimeoutPolicy SKIP = context -> new PromptAnswer.Skipped();

    public static final PromptTimeoutPolicy RANDOM_VALID_PLAYER = context -> {
        var candidates = context.session().playersBySeat().stream()
            .map(player -> new AbilityTarget.PlayerTarget(player.id()))
            .filter(target -> AbilityTargetValidator.valid(context.session(), context.actor(),
                context.ability(), context.prompt().targetSpec(), target))
            .toList();
        if (candidates.isEmpty()) return new PromptAnswer.Skipped();
        return new PromptAnswer.Target(context.session().random().choose(candidates));
    };
}
