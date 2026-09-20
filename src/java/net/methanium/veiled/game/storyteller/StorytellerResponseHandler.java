package net.methanium.veiled.game.storyteller;

import java.util.List;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.AbilityResolution;

@FunctionalInterface
public interface StorytellerResponseHandler {
    List<AbilityResolution> handle(GameSession session, StorytellerRequest request, StorytellerAnswer answer);
}
