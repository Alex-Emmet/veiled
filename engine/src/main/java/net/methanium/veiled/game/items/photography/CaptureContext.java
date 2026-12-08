package net.methanium.veiled.game.items.photography;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;

public record CaptureContext(long tick, MatchPhase phase, String dimension, double x, double y, double z,
        float yaw, float pitch, UUID targetEntityId) {
    public CaptureContext {
        Objects.requireNonNull(phase);
        Objects.requireNonNull(dimension);
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            throw new IllegalArgumentException("Invalid capture context");
        }
    }
}
