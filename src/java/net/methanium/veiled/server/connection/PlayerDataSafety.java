package net.methanium.veiled.server.connection;

import net.methanium.veiled.server.*;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerPlayer;

public final class PlayerDataSafety {
    private PlayerDataSafety() {}

    public static void repairServerDirectory(net.minecraft.server.MinecraftServer server,
            net.methanium.veiled.infrastructure.world.WorldLocation waitingAnchor) {
        var playerStorage = ((net.methanium.veiled.mixin.persistence.PlayerListDataAccess) server.getPlayerList())
            .veiled$playerDataStorage();
        java.nio.file.Path playerDirectory = ((net.methanium.veiled.mixin.persistence.PlayerDataStorageAccess)
            playerStorage).veiled$playerDirectory().toPath();
        ((MinecraftPlayerDataSave) playerStorage).veiled$persistence().repairBeforeUse(() -> {
            int repaired = repairDirectory(playerDirectory, PlayerPersistenceAnchor.from(waitingAnchor));
            if (repaired > 0) {
                Veiled.LOGGER.warn("Repaired {} player data file(s) that referenced disposable Veiled runtime dimensions", repaired);
            }
        });
    }

    public static boolean pointsAtRuntime(CompoundTag tag) {
        // Read the raw field: a broken Pos or Rotation must not hide a stale dimension.
        return tag.getString("Dimension").map(RuntimeDimensionIds::isRuntime)
            .orElse(false);
    }

    public static void rewriteToAnchor(Path playerFile, PlayerPersistenceAnchor anchor) {
        try {
            CompoundTag tag = NbtIo.readCompressed(playerFile, NbtAccounter.unlimitedHeap());
            if (!pointsAtRuntime(tag)) return;
            logRepair(playerFile, tag, anchor);
            rewritePosition(tag, anchor);
            backup(playerFile);
            writeAtomically(playerFile, tag);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not repair player data " + playerFile, exception);
        }
    }

    public static int repairDirectory(Path playerDirectory, PlayerPersistenceAnchor anchor) {
        if (!Files.isDirectory(playerDirectory)) return 0;
        int repaired = 0;
        try (var files = Files.list(playerDirectory)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                if (!name.endsWith(".dat") && !name.endsWith(".dat_old")) continue;
                try {
                    CompoundTag tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
                    if (!pointsAtRuntime(tag)) continue;
                    logRepair(file, tag, anchor);
                    rewritePosition(tag, anchor);
                    backup(file);
                    writeAtomically(file, tag);
                    repaired++;
                } catch (RuntimeException | IOException failure) {
                    Veiled.LOGGER.error("Could not inspect player data {}", file, failure);
                }
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Could not scan player data directory " + playerDirectory, exception);
        }
        return repaired;
    }

    public static void rewritePosition(CompoundTag tag, PlayerPersistenceAnchor anchor) {
        tag.remove("Dimension");
        tag.remove("Pos");
        tag.remove("Rotation");
        tag.store(ServerPlayer.SavedPosition.MAP_CODEC, NbtOps.INSTANCE, anchor.savedPosition());
    }

    private static void logRepair(Path file, CompoundTag tag, PlayerPersistenceAnchor anchor) {
        Veiled.LOGGER.warn("Repairing persisted player file {} from disposable dimension {} to permanent lobby {}",
            file.getFileName(), tag.getString("Dimension").orElse("<unknown>"),
            anchor.dimension().identifier());
    }

    private static void backup(Path target) throws IOException {
        Path backup = target.resolveSibling(target.getFileName() + ".pre-veiled-repair");
        if (!Files.exists(backup)) Files.copy(target, backup, StandardCopyOption.COPY_ATTRIBUTES);
    }

    private static void writeAtomically(Path target, CompoundTag tag) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), target.getFileName() + ".veiled-", ".tmp");
        try {
            NbtIo.writeCompressed(tag, temporary);
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
