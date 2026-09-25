package net.methanium.veiled.game.prompt;

@FunctionalInterface
public interface PromptTimeoutPolicy {
    PromptAnswer resolve(PromptTimeoutContext context);
}
