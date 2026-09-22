package net.methanium.veiled.debug;

import java.nio.file.Path;

import net.fabricmc.loader.api.FabricLoader;

public final class AuditPaths {
    private AuditPaths() {}

    public static Path match(long seed) {
        return FabricLoader.getInstance().getConfigDir().resolve("veiled").resolve("logs")
            .resolve(seed + ".json");
    }
}
