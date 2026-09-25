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

    public static PromptTimeoutPolicy waitWhileConnectedThen(PromptTimeoutPolicy disconnectedFallback) {
        return context -> context.actor().connected() ? Optional.empty() : disconnectedFallback.resolve(context);
    }

    public static final PromptTimeoutPolicy DISCONNECTED_RANDOM_VALID_OR_SKIP =
        waitWhileConnectedThen(RANDOM_VALID_PLAYER_OR_SKIP);

    private static List<AbilityTarget.PlayerTarget> validPlayerCandidates(PromptTimeoutContext context) {
        return context.session().playersBySeat().stream()
            .map(player -> new AbilityTarget.PlayerTarget(player.id()))
            .filter(target -> AbilityTargetValidator.valid(context.session(), context.actor(),
                context.ability(), context.prompt().targetSpec(), target))
            .toList();
    }
}
