package net.methanium.veiled.game.storyteller;

import java.util.UUID;

public sealed interface StorytellerAnswer permits StorytellerAnswer.YesNo, StorytellerAnswer.Text,
        StorytellerAnswer.Player, StorytellerAnswer.Role {
    record YesNo(boolean value) implements StorytellerAnswer {}
    record Text(String value) implements StorytellerAnswer {}
    record Player(UUID player) implements StorytellerAnswer {}
    record Role(String roleId) implements StorytellerAnswer {}
}
