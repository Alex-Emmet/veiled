package net.methanium.veiled.server;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.PositionRegion;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

public final class PlayerDataSafety {
    private static final String RUNTIME_NAMESPACE = "veiled";
    private static final String RUNTIME_PREFIX = "runtime/";

    private PlayerDataSafety() {}

    public static boolean pointsAtRuntime(CompoundTag tag) {
        // Read the raw field: a broken Pos or Rotation must not hide a stale dimension.
        return tag.getString("Dimension").map(value -> value.startsWith(RUNTIME_NAMESPACE + ":" + RUNTIME_PREFIX))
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
        PositionRegion position = anchor.position();
        tag.remove("Dimension");
        tag.remove("Pos");
        tag.remove("Rotation");
        var saved = new ServerPlayer.SavedPosition(
            Optional.of(anchor.dimension()),
            Optional.of(new Vec3(position.x(), position.y(), position.z())),
            Optional.of(new Vec2(position.yaw(), position.pitch())));
        tag.store(ServerPlayer.SavedPosition.MAP_CODEC, NbtOps.INSTANCE, saved);
    }

    private static void logRepair(Path file, CompoundTag tag, PlayerPersistenceAnchor anchor) {
        Veiled.LOGGER.warn("Repairing player {} from disposable dimension {} to permanent lobby {}",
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
