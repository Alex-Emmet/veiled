package net.methanium.veiled.game.action;

import java.util.UUID;

public record PlayerNoticeEffect(UUID recipient, String translationKey) {
    public PlayerNoticeEffect {
        java.util.Objects.requireNonNull(recipient);
        java.util.Objects.requireNonNull(translationKey);
    }
}
