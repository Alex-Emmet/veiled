package net.methanium.veiled.game.storyteller;

import java.util.UUID;

public record StorytellerRequest(UUID id, UUID requestingPlayer, UUID abilityInstance,
        StorytellerResponseType type, String prompt, String handlerId) {
    public StorytellerRequest(UUID id, UUID requestingPlayer, UUID abilityInstance,
            StorytellerResponseType type, String prompt) {
        this(id, requestingPlayer, abilityInstance, type, prompt, "");
    }
}
