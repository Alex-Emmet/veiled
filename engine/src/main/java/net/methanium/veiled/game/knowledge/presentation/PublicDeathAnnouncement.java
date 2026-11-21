package net.methanium.veiled.game.knowledge.presentation;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record PublicDeathAnnouncement(
        long sequence, int round, List<UUID> players, String titleTranslationKey, String argument) {
    public PublicDeathAnnouncement {
        if (sequence < 0 || round < 0) throw new IllegalArgumentException("Invalid announcement identity");
        players = List.copyOf(players);
        if (players.isEmpty()) throw new IllegalArgumentException("Announcement has no players");
        Objects.requireNonNull(titleTranslationKey);
        Objects.requireNonNull(argument);
    }
}
