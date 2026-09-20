package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.storyteller.StorytellerResponseType;

public record StorytellerRequestEffect(UUID source, StorytellerResponseType type, String handlerId, String prompt) {}
