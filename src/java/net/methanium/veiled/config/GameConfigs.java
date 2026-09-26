package net.methanium.veiled.config;

import static net.methanium.veiled.config.VeiledTicks.*;

public final class GameConfigs {
    private GameConfigs() {}

    public static GameConfig standard() {
        return new GameConfig(
            40, minutesAndSeconds(6, 30), seconds(30), minutesAndSeconds(3, 30),
            seconds(10), seconds(5), seconds(10), seconds(30), seconds(10), minutes(6),
            seconds(2), 0.15, 1, 2, seconds(2), seconds(30), seconds(5), seconds(5),
            seconds(5), seconds(3)
        );
    }
}
