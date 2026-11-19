package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.server.*;

import net.methanium.veiled.infrastructure.world.runtime.ClientRuntimeWorldFixture;

import net.methanium.veiled.server.connection.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.mixin.persistence.PlayerDataStorageAccess;
import net.methanium.veiled.mixin.persistence.PlayerListDataAccess;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftServerLevelLifecycle;
import net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerPlayer;

@SuppressWarnings("UnstableApiUsage")
public final class RuntimePlayerSaveClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            UUID playerId = ClientRuntimeWorldFixture.waitForPlayer(context);
            world.getServer().runOnServer(server -> {
                var fixture = ClientRuntimeWorldFixture.create(server, playerId, "save_test_");
                var player = fixture.player();
                var id = fixture.id();
                var root = fixture.root();
                var backend = fixture.backend();
                var runtime = fixture.runtime();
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
                    PlayerPersistenceAnchor anchor = PlayerPersistenceAnchor.from(ServerRuntime.get(server).publicLobby().recoveryLocation());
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
