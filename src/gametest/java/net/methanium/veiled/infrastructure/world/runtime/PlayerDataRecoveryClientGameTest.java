package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.server.*;

import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.DirectoryLock;
import net.minecraft.world.level.storage.LevelResource;

@SuppressWarnings("UnstableApiUsage")
public final class PlayerDataRecoveryClientGameTest implements FabricClientGameTest {
    private static volatile WriterGate writerGate;

    public static void beforeWrite(Path directory) {
        var gate = writerGate;
        if (gate == null || !directory.equals(gate.playerDirectory())) return;
        gate.entered().countDown();
        try {
            if (!gate.resume().await(60, TimeUnit.SECONDS)) throw new AssertionError("Player writer gate timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while holding the final player writer", interrupted);
        }
    }

    private record WriterGate(Path playerDirectory, CountDownLatch entered, CountDownLatch resume) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        try {
            TestWorldSave save;
            UUID playerId;
            Path playerFile;
            Path saveDirectory;
            try {
                try (TestSingleplayerContext world = context.worldBuilder().create()) {
                    context.waitFor(client -> client.player != null);
                    playerId = context.computeOnClient(client -> client.player.getUUID());
                    Path playerDirectory = world.getServer().computeOnServer(server ->
                        ((net.methanium.veiled.mixin.persistence.PlayerDataStorageAccess)
                            ((net.methanium.veiled.mixin.persistence.PlayerListDataAccess) server.getPlayerList())
                                .veiled$playerDataStorage()).veiled$playerDirectory().toPath());
                    saveDirectory = world.getServer().computeOnServer(server -> server.getWorldPath(LevelResource.ROOT));
                    playerFile = playerDirectory.resolve(playerId + ".dat");
                    save = world.getWorldSave();
                    writerGate = new WriterGate(playerDirectory, new CountDownLatch(1), new CountDownLatch(1));
                }

                if (!writerGate.entered().await(5, TimeUnit.SECONDS)) throw new AssertionError("Final writer did not start");
                if (!locked(saveDirectory)) throw new AssertionError("The save can be opened while the final writer is held");
            } finally {
                var gate = writerGate;
                writerGate = null;
                if (gate != null) gate.resume().countDown();
            }
            waitForUnlock(saveDirectory);
            waitForFile(playerFile, Duration.ofSeconds(5));
            CompoundTag tag = NbtIo.readCompressed(playerFile, NbtAccounter.unlimitedHeap());
            tag.putString("Dimension", "veiled:runtime/stale_login_test");
            tag.putString("VeiledRecoverySentinel", "preserve-me");
            NbtIo.writeCompressed(tag, playerFile);
            Path backup = playerFile.resolveSibling(playerFile.getFileName() + ".pre-veiled-repair");
            Files.deleteIfExists(backup);

            try (TestSingleplayerContext reopened = save.open()) {
                CompoundTag migrated = NbtIo.readCompressed(playerFile, NbtAccounter.unlimitedHeap());
                if (RuntimeDimensionIds.isRuntime(migrated.getString("Dimension").orElse("<missing>"))) {
                    throw new AssertionError("Startup migration left a disposable runtime in the player file");
                }
                if (!"preserve-me".equals(migrated.getString("VeiledRecoverySentinel").orElse(null))) {
                    throw new AssertionError("Startup migration lost unrelated player NBT");
                }
                context.waitFor(client -> client.player != null);
                UUID reopenedId = context.computeOnClient(client -> client.player.getUUID());
                if (!Objects.equals(playerId, reopenedId)) {
                    throw new AssertionError("Reopened world used a different player identity");
                }
                reopened.getServer().runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(playerId);
                    if (player == null) throw new AssertionError("Server player was not admitted after recovery");
                    var current = player.level().dimension();
                    var lobby = ServerRuntime.get(server).lobbyAccess().lobbyDimension();
                    if (!current.equals(lobby)) throw new AssertionError("Recovered player joined "
                        + current.identifier() + ", expected lobby " + lobby.identifier());
                });
                if (!Files.exists(backup)) throw new AssertionError("Startup repair did not create backup " + backup);
            }

            CompoundTag finalTag = NbtIo.readCompressed(playerFile, NbtAccounter.unlimitedHeap());
            String finalDimension = finalTag.getString("Dimension").orElseThrow(
                () -> new AssertionError("Final player data has no Dimension"));
            if (RuntimeDimensionIds.isRuntime(finalDimension)) {
                throw new AssertionError("Player data was persisted back into a disposable runtime: " + finalDimension);
            }
            CompoundTag backupTag = NbtIo.readCompressed(backup, NbtAccounter.unlimitedHeap());
            if (!"veiled:runtime/stale_login_test".equals(backupTag.getString("Dimension").orElse(null))) {
                throw new AssertionError("Recovery backup did not preserve original stale dimension");
            }
        } catch (Exception exception) {
            throw new IllegalStateException("Player-data recovery GameTest failed", exception);
        }
    }

    private static boolean locked(Path saveDirectory) throws Exception {
        try {
            return DirectoryLock.isLocked(saveDirectory);
        } catch (OverlappingFileLockException heldInThisProcess) {
            return true;
        }
    }

    private static void waitForUnlock(Path saveDirectory) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            if (!locked(saveDirectory)) return;
            Thread.sleep(25L);
        }
        throw new AssertionError("Save lock remained held after the writer finished");
    }

    private static void waitForFile(Path path, Duration timeout) throws Exception {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (Files.isRegularFile(path) && Files.size(path) > 0) return;
            Thread.sleep(25L);
        }
        throw new AssertionError("Timed out waiting for player data " + path);
    }
}
