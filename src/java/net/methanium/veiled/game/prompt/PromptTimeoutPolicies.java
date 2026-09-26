package net.methanium.veiled.game.prompt;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTargetValidator;
import java.util.List;
import java.util.Optional;

public final class PromptTimeoutPolicies {
    private PromptTimeoutPolicies() {}

    public static final PromptTimeoutPolicy WAIT = context -> java.util.Optional.empty();

    public static final PromptTimeoutPolicy SKIP = context -> java.util.Optional.of(new PromptAnswer.Skipped());

    public static final PromptTimeoutPolicy RANDOM_VALID_PLAYER_OR_SKIP = context -> {
        var candidates = validPlayerCandidates(context);
        if (candidates.isEmpty()) return Optional.of(new PromptAnswer.Skipped());
        return Optional.of(new PromptAnswer.Target(context.session().random().choose(candidates)));
    };

    public static final PromptTimeoutPolicy RANDOM_VALID_PLAYER_OR_WAIT = context -> {
        var candidates = validPlayerCandidates(context);
        if (candidates.isEmpty()) return Optional.empty();
        return Optional.of(new PromptAnswer.Target(context.session().random().choose(candidates)));
    };

    /**
     * Required-choice policy. If a legal player target exists, the prompt remains pending
     * indefinitely after its timeout tick. If none exists, it skips the impossible choice.
     * Disconnect state deliberately does not affect this policy.
     */
    public static final PromptTimeoutPolicy WAIT_FOR_VALID_PLAYER_OR_SKIP_IF_NONE = context -> {
        if (validPlayerCandidates(context).isEmpty()) return Optional.of(new PromptAnswer.Skipped());
        return Optional.empty();
    };

    private static List<AbilityTarget.PlayerTarget> validPlayerCandidates(PromptTimeoutContext context) {
        return context.session().playersBySeat().stream()
            .map(player -> new AbilityTarget.PlayerTarget(player.id()))
            .filter(target -> AbilityTargetValidator.valid(context.session(), context.actor(),
                context.ability(), context.prompt().targetSpec(), target))
            .toList();
    }
}
