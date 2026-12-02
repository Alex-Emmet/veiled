package net.methanium.veiled.game.items.photography;

import java.util.UUID;

public record FilmState(UUID filmId, Type type, int remainingExposures) {
    public enum Type { BLACK_AND_WHITE, COLOR }

    public FilmState {
        if (filmId == null || type == null || remainingExposures < 0) throw new IllegalArgumentException("Invalid film state");
    }

    public FilmState consumeExposure() {
        if (remainingExposures < 1) throw new IllegalStateException("Film exhausted");
        return new FilmState(filmId, type, remainingExposures - 1);
    }
}
