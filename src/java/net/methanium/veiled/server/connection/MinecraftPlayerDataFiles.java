package net.methanium.veiled.server.connection;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.util.Util;

public final class MinecraftPlayerDataFiles {
    private MinecraftPlayerDataFiles() {}

    public static PlayerPersistenceCoordinator coordinator(Path directory) {
        return new PlayerPersistenceCoordinator(data -> write(directory, data));
    }

    private static void write(Path directory, DetachedPlayerTag data) throws IOException {
        String name = data.playerId().toString();
        Path temporary = Files.createTempFile(directory, name + "-", ".dat.tmp");
        boolean compressed = false;
        try {
            data.writeCompressed(temporary);
            compressed = true;
            if (!Util.safeReplaceOrMoveFile(directory.resolve(name + ".dat"), temporary,
                    directory.resolve(name + ".dat_old"), false)) {
                throw new IOException("Could not replace player data. Compressed snapshot: " + temporary);
            }
        } finally {
            if (!compressed) Files.deleteIfExists(temporary);
        }
    }
}
