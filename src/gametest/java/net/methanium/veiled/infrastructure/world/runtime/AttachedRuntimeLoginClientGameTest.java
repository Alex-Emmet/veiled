package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.server.*;

import java.nio.file.Path;
import java.util.UUID;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftServerLevelLifecycle;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

/** A player joins a server with an attached runtime without ever entering it. */
@SuppressWarnings("UnstableApiUsage")
public final class AttachedRuntimeLoginClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort())) {
            String id = "attached_login_" + UUID.randomUUID().toString().replace("-", "");
            Path root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
            MinecraftDynamicDimensionBackend[] backend = new MinecraftDynamicDimensionBackend[1];
            world.runOnServer(server -> {
                backend[0] = new MinecraftDynamicDimensionBackend(server,
                    new MinecraftServerLevelLifecycle(server), new WorldTemplateStore(root.resolve("templates")),
                    root.resolve("runtime"));
                backend[0].cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
            });
            try {
                try (var connection = world.connect()) {
                    context.waitFor(client -> client.player != null);
                    world.runOnServer(server -> {
                        var player = server.getPlayerList().getPlayers().stream().findFirst()
                            .orElseThrow(() -> new AssertionError("Player was not admitted with runtime attached"));
                        if (!player.level().dimension().equals(ServerRuntime.get(server).lobbyAccess().lobbyDimension())) {
                            throw new AssertionError("Player joined unexpected dimension "
                                + player.level().dimension().identifier());
                        }
                    });
                }
            } finally {
                world.runOnServer(server -> backend[0].deleteWorld(id));
            }
        }
    }
}
