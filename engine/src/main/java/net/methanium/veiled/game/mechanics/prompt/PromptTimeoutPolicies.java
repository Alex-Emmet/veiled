package net.methanium.veiled.game.mechanics.prompt;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetFeasibility;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecValidator;
import java.util.List;
import java.util.Optional;

public final class PromptTimeoutPolicies {
    private PromptTimeoutPolicies() {}

    public static final PromptTimeoutPolicy WAIT = context -> java.util.Optional.empty();

    public static final PromptTimeoutPolicy SKIP = disconnectedSafe(
        java.util.EnumSet.allOf(TargetInputKind.class), context -> Optional.of(new PromptAnswer.Skipped()));

    public static final PromptTimeoutPolicy RANDOM_VALID_PLAYER_OR_SKIP = disconnectedSafe(
        java.util.Set.of(TargetInputKind.PLAYER), context -> {
        var candidates = validPlayerCandidates(context);
        if (candidates.isEmpty()) return Optional.of(new PromptAnswer.Skipped());
        return Optional.of(new PromptAnswer.Target(context.session().random().choose(candidates)));
    });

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

    public static final PromptTimeoutPolicy WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE = disconnectedSafe(
        java.util.Set.of(TargetInputKind.PLAYER), context -> {
        var candidates = validPlayerCandidates(context);
        if (candidates.isEmpty()) return Optional.of(new PromptAnswer.Skipped());
        if (context.actor().connected() && context.reason() != net.methanium.veiled.game.mechanics.choice.ChoiceRecoveryReason.ADMINISTRATOR)
            return Optional.empty();
        return Optional.of(new PromptAnswer.Target(context.session().random().choose(candidates)));
    });

    private static PromptTimeoutPolicy disconnectedSafe(java.util.Set<TargetInputKind> supportedKinds,
            java.util.function.Function<PromptTimeoutContext, Optional<PromptAnswer>> resolver) {
        return new PromptTimeoutPolicy() {
            @Override public Optional<PromptAnswer> resolve(PromptTimeoutContext context) { return resolver.apply(context); }
            @Override public boolean guaranteesDisconnectedRecovery() { return true; }
            @Override public boolean supportsDisconnectedRecovery(TargetInputKind kind) {
                return supportedKinds.contains(kind);
            }
        };
    }

    public static Optional<PromptAnswer> randomLegalTarget(PromptTimeoutContext context) {
        var prompt = context.prompt();
        if (prompt.targetSpec().kind() == TargetInputKind.PLAYER)
            return RANDOM_VALID_PLAYER_OR_SKIP.resolve(context);
        var candidates = TargetFeasibility.candidates(context.session(), context.actor(), context.ability(), prompt.targetSpec(), true);
        while (candidates.hasNext()) {
            var candidate = candidates.next();
            boolean valid = prompt.route() == PromptRoute.HYDRA_HOLDER_HANDOFF
                ? TargetSpecValidator.valid(context.session(), context.actor(), prompt.targetSpec(), candidate)
                : AbilityTargetValidator.valid(context.session(), context.actor(), context.ability(), prompt.targetSpec(), candidate);
            if (valid) return Optional.of(new PromptAnswer.Target(candidate));
        }
        return Optional.of(new PromptAnswer.Skipped());
    }

    static List<AbilityTarget.PlayerTarget> validPlayerCandidates(PromptTimeoutContext context) {
        return context.session().playersBySeat().stream()
            .map(player -> new AbilityTarget.PlayerTarget(player.id()))
            .filter(target -> AbilityTargetValidator.valid(context.session(), context.actor(),
                context.ability(), context.prompt().targetSpec(), target))
            .toList();
    }
}
