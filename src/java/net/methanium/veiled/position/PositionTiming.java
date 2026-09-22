package net.methanium.veiled.position;

import net.methanium.veiled.config.GameConfig;

public record PositionTiming(long graceTicks, long pullTicks) {
    public static PositionTiming standard(GameConfig config) {
        return new PositionTiming(config.positionGraceTicks(), config.positionPullTicks());
    }
}
