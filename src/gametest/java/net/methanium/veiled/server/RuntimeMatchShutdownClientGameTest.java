package net.methanium.veiled.server;

import net.methanium.veiled.infrastructure.world.runtime.ClientRuntimeWorldFixture;

import net.methanium.veiled.server.connection.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftServerLevelLifecycle;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.minecraft.server.level.ServerPlayer;

@SuppressWarnings("UnstableApiUsage")
public final class RuntimeMatchShutdownClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            UUID playerId = ClientRuntimeWorldFixture.waitForPlayer(context);
            world.getServer().runOnServer(server -> {
                var fixture = ClientRuntimeWorldFixture.create(server, playerId, "shutdown_test_");
                var player = fixture.player();
                var id = fixture.id();
                var root = fixture.root();
                var backend = fixture.backend();
                var runtime = fixture.runtime();
                PositionRegion lobbyPosition = new PositionRegion(0.5, 80, 0.5, 0, 0, 1);
                PositionRegion runtimePosition = new PositionRegion(0.5, 80, 0.5, 0, 0, 1);
                var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "shutdown-test", "Shutdown test",
                    "minecraft:overworld", null, null,
                    List.of(new PlayerSlot(runtimePosition, runtimePosition)), List.of(runtimePosition),
                    net.methanium.veiled.config.model.GameConfigs.standard(), 1);
                RuntimeMap runtimeMap = new RuntimeMap(definition, id, runtime, WorldPurpose.MATCH);
                var topology = net.methanium.veiled.game.session.state.AcousticSessionFixture.emptyTopology();
                var prepared = new net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime(runtimeMap,
                    new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime(runtime, topology),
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
