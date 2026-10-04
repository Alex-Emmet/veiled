package net.methanium.veiled.server;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PlayerSlot;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.methanium.veiled.world.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.world.MinecraftServerLevelLifecycle;
import net.methanium.veiled.world.WorldLocation;
import net.methanium.veiled.world.WorldPurpose;
import net.methanium.veiled.world.WorldSource;
import net.methanium.veiled.world.WorldTemplateStore;
import net.minecraft.server.level.ServerPlayer;

@SuppressWarnings("UnstableApiUsage")
public final class RuntimeMatchShutdownClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null);
            UUID playerId = context.computeOnClient(client -> client.player.getUUID());
            world.getServer().runOnServer(server -> {
                ServerPlayer player = server.getPlayerList().getPlayer(playerId);
                if (player == null) throw new AssertionError("GameTest player is absent from the server");

                String id = "shutdown_test_" + UUID.randomUUID().toString().replace("-", "");
                Path root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
                var backend = new MinecraftDynamicDimensionBackend(server,
                    new MinecraftServerLevelLifecycle(server), new WorldTemplateStore(root.resolve("templates")),
                    root.resolve("runtime"));
                var runtime = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
                PositionRegion lobbyPosition = new PositionRegion(0.5, 80, 0.5, 0, 0, 1);
                PositionRegion runtimePosition = new PositionRegion(0.5, 80, 0.5, 0, 0, 1);
                var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "shutdown-test", "Shutdown test",
                    "minecraft:overworld", null, null,
                    List.of(new PlayerSlot(runtimePosition, runtimePosition)), List.of(runtimePosition),
                    net.methanium.veiled.config.GameConfigs.standard(), 1);
                RuntimeMap runtimeMap = new RuntimeMap(definition, id, runtime, WorldPurpose.MATCH);
                var grid = new net.methanium.veiled.acoustic.AcousticGrid(0, 0, 0, 0, 0, 0);
                var rooms = new net.methanium.veiled.acoustic.NightRoomIndexBuilder(grid);
                rooms.step(1);
                var topology = new net.methanium.veiled.acoustic.AcousticTopology(grid, rooms.finish(), java.util.List.of(), java.util.List.of());
                var prepared = new net.methanium.veiled.world.PreparedMatchRuntime(runtimeMap,
                    new net.methanium.veiled.acoustic.AcousticRuntime(runtime, topology),
                    new net.methanium.veiled.position.RuntimePositionPlan(java.util.Map.of()));
                MinecraftMatchHost matchHost = new MinecraftMatchHost(server, prepared,
                    new WorldLocation(server.overworld(), lobbyPosition), java.util.Map.of(playerId, player.getName().getString()),
                    ServerRuntime.get(server).voice());
                try {
                    MinecraftPlayerAdapter.teleport(player, runtime, runtimePosition);
                    if (!player.level().dimension().equals(runtime.dimension())) {
                        throw new AssertionError("Player never entered runtime world");
                    }

                    matchHost.releaseParticipant(playerId);

                    if (!player.level().dimension().equals(server.overworld().dimension())) {
                        throw new AssertionError("Participant was not evacuated to the lobby");
                    }
                    if (!runtime.players().isEmpty()) {
                        throw new AssertionError("Runtime still contains players");
                    }

                    backend.deleteWorld(id);
                    if (server.getLevel(runtime.dimension()) != null) {
                        throw new AssertionError("Runtime level remained attached after release");
                    }
                    if (Files.exists(root.resolve("runtime").resolve(id))) {
                        throw new AssertionError("Runtime directory remained after release");
                    }
                } catch (Throwable failure) {
                    try {
                        if (player.level() == runtime) matchHost.releaseParticipant(playerId);
                    } catch (Throwable cleanup) {
                        failure.addSuppressed(cleanup);
                    }
                    try {
                        backend.deleteWorld(id);
                    } catch (Throwable cleanup) {
                        failure.addSuppressed(cleanup);
                    }
                    throw failure;
                }
            });
        }
    }
}
