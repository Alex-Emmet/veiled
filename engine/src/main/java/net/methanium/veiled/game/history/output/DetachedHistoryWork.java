package net.methanium.veiled.game.history.output;

import java.io.IOException;

@FunctionalInterface
public interface DetachedHistoryWork {
    void save() throws IOException;
}
