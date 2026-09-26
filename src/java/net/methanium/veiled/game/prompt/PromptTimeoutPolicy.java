package net.methanium.veiled.game.prompt;

import java.util.Optional;

@FunctionalInterface
public interface PromptTimeoutPolicy {
    Optional<PromptAnswer> resolve(PromptTimeoutContext context);

    default boolean guaranteesDisconnectedRecovery() { return false; }
}
