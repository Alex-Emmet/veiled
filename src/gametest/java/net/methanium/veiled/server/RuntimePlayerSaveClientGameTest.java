package net.methanium.veiled.server;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.mixin.PlayerDataStorageAccess;
import net.methanium.veiled.mixin.PlayerListDataAccess;
import net.methanium.veiled.world.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.world.MinecraftServerLevelLifecycle;
import net.methanium.veiled.world.RuntimeDimensionIds;
import net.methanium.veiled.world.WorldSource;
import net.methanium.veiled.world.WorldTemplateStore;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerPlayer;

@SuppressWarnings("UnstableApiUsage")
public final class RuntimePlayerSaveClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null);
            UUID playerId = context.computeOnClient(client -> client.player.getUUID());
            world.getServer().runOnServer(server -> {
                ServerPlayer player = server.getPlayerList().getPlayer(playerId);
                if (player == null) throw new AssertionError("Server player is absent");

                String id = "save_test_" + UUID.randomUUID().toString().replace("-", "");
                Path root = FabricLoader.getInstance().getGameDir().resolve("veiled-worlds/gametest/" + id);
                var backend = new MinecraftDynamicDimensionBackend(server,
                    new MinecraftServerLevelLifecycle(server), new WorldTemplateStore(root.resolve("templates")),
                    root.resolve("runtime"));
                var runtime = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
                try {
                    MinecraftPlayerAdapter.teleport(player, runtime, new PositionRegion(0.5, 80, 0.5, 0, 0, 1));
                    if (!RuntimeDimensionIds.isRuntime(player.level())) {
                        throw new AssertionError("Player never entered runtime");
                    }

                    var playerStorage = ((PlayerListDataAccess) server.getPlayerList()).veiled$playerDataStorage();
                    playerStorage.save(player);
                    Path playerDirectory = ((PlayerDataStorageAccess) playerStorage)
                        .veiled$playerDirectory().toPath();
                    Path playerFile = playerDirectory.resolve(playerId + ".dat");
                    if (!Files.isRegularFile(playerFile)) throw new AssertionError("Player save was not written");

                    var tag = NbtIo.readCompressed(playerFile, NbtAccounter.unlimitedHeap());
                    String dimension = tag.getString("Dimension").orElseThrow(
                        () -> new AssertionError("Saved player has no Dimension"));
                    if (RuntimeDimensionIds.isRuntime(dimension)) {
                        throw new AssertionError("Real player save persisted disposable runtime " + dimension);
                    }
                    ServerPlayer.SavedPosition saved = tag.read(ServerPlayer.SavedPosition.MAP_CODEC)
                        .orElseThrow(() -> new AssertionError("SavedPosition is not decodable"));
                    PlayerPersistenceAnchor anchor = ServerRuntime.get(server).permanentPersistenceAnchor();
                    ServerPlayer.SavedPosition expected = anchor.savedPosition();
                    if (!saved.dimension().equals(expected.dimension())) {
                        throw new AssertionError("Saved dimension differs from anchor");
                    }
                    if (!saved.position().equals(expected.position())) {
                        throw new AssertionError("Saved position differs from anchor: "
                            + saved.position() + " != " + expected.position());
                    }
                    if (!saved.rotation().equals(expected.rotation())) {
                        throw new AssertionError("Saved rotation differs from anchor: "
                            + saved.rotation() + " != " + expected.rotation());
                    }

                    var lobbyLevel = server.getLevel(anchor.dimension());
                    if (lobbyLevel == null) throw new AssertionError("Lobby level is unavailable");
                    MinecraftPlayerAdapter.teleport(player, lobbyLevel, anchor.position());
                } catch (Exception failure) {
                    throw new IllegalStateException("Runtime save test failed", failure);
                } finally {
                    backend.deleteWorld(id);
                }
            });
        }
    }
}
