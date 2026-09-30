package net.methanium.veiled.config;

import static net.methanium.veiled.config.VeiledTicks.*;

public final class GameConfigs {
    private GameConfigs() {}

    public static GameConfig standard() {
        return new GameConfig(
            seconds(2), minutesAndSeconds(6, 30), seconds(30), minutesAndSeconds(3, 30),
            seconds(10), seconds(2), seconds(4), 5, seconds(30), seconds(10),
            0, seconds(2), 0.15, 1, 2, seconds(2), seconds(20), seconds(5), seconds(5),
            seconds(5), seconds(3), seconds(1), seconds(2), 3, 3, 1, seconds(5)
        );
    }
}
