package net.methanium.veiled.infrastructure.world;

import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftServerLevelLifecycle;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.minecraft.server.MinecraftServer;

public final class RuntimeBackendGameTestFixture {
    private RuntimeBackendGameTestFixture() {}

    public static Path root(String id) {
        return FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
    }

    public static MinecraftDynamicDimensionBackend backend(MinecraftServer server, Path root) {
        return new MinecraftDynamicDimensionBackend(server, new MinecraftServerLevelLifecycle(server),
            new WorldTemplateStore(root.resolve("templates")), root.resolve("runtime"));
    }
}
