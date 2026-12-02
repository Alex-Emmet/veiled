package net.methanium.veiled.game.mechanics.prompt;

import java.util.Optional;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;

@FunctionalInterface
public interface PromptTimeoutPolicy {
    Optional<PromptAnswer> resolve(PromptTimeoutContext context);

    default boolean guaranteesDisconnectedRecovery() { return false; }

    default boolean supportsDisconnectedRecovery(TargetInputKind kind) { return false; }
}
