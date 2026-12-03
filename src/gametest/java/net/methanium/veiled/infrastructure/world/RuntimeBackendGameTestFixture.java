package net.methanium.veiled.infrastructure.world;

import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.infrastructure.world.preparation.MinecraftWorldHost;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftServerLevelLifecycle;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.position.PositionRegion;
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

    public static void deleteRuntimesAndShutdown(MinecraftDynamicDimensionBackend backend, String... runtimeIds) {
        for (var id : runtimeIds) backend.deleteWorld(id);
        backend.shutdown();
    }

    public static MinecraftWorldHost host(MinecraftServer server, DynamicDimensionBackend backend) {
        var lobby = new PositionRegion(0.5, 80, 0.5, 0, 0, 1);
        return new MinecraftWorldHost(server, backend, new VeiledWorldConfig("minecraft:overworld", lobby, "minecraft:overworld"));
    }
}
