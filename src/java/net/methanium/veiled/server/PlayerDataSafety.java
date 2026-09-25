package net.methanium.veiled.server;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.world.WorldLocation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

public final class PlayerDataSafety {
    private static final String RUNTIME_NAMESPACE = "veiled";
    private static final String RUNTIME_PREFIX = "runtime/";

    private PlayerDataSafety() {}

    public static boolean pointsAtRuntime(CompoundTag tag) {
        Optional<ServerPlayer.SavedPosition> saved = tag.read(ServerPlayer.SavedPosition.MAP_CODEC);
        return saved.flatMap(ServerPlayer.SavedPosition::dimension)
            .map(ResourceKey::identifier)
            .map(identifier -> identifier.getNamespace().equals(RUNTIME_NAMESPACE)
                && identifier.getPath().startsWith(RUNTIME_PREFIX))
            .orElse(false);
    }

    public static void rewriteToAnchor(Path playerFile, WorldLocation anchor) {
        try {
            CompoundTag tag = NbtIo.readCompressed(playerFile, NbtAccounter.unlimitedHeap());
            if (!pointsAtRuntime(tag)) return;
            logRepair(playerFile, tag, anchor);
            rewritePosition(tag, anchor);
            writeAtomically(playerFile, tag);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not repair player data " + playerFile, exception);
        }
    }

    public static int repairDirectory(Path playerDirectory, WorldLocation anchor) {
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

    public static void rewritePosition(CompoundTag tag, WorldLocation anchor) {
        PositionRegion position = anchor.position();
        var saved = new ServerPlayer.SavedPosition(
            Optional.of(anchor.level().dimension()),
            Optional.of(new Vec3(position.x(), position.y(), position.z())),
            Optional.of(new Vec2(position.yaw(), position.pitch())));
        tag.store(ServerPlayer.SavedPosition.MAP_CODEC, NbtOps.INSTANCE, saved);
    }

    private static void logRepair(Path file, CompoundTag tag, WorldLocation anchor) {
        var oldPosition = tag.read(ServerPlayer.SavedPosition.MAP_CODEC);
        Veiled.LOGGER.warn("Repairing player {} from disposable dimension {} to permanent lobby {}",
            file.getFileName(), oldPosition.flatMap(ServerPlayer.SavedPosition::dimension)
                .map(key -> key.identifier().toString()).orElse("<unknown>"),
            anchor.level().dimension().identifier());
    }

    private static void writeAtomically(Path target, CompoundTag tag) throws IOException {
        Path temporary = target.resolveSibling(target.getFileName() + ".veiled.tmp");
        NbtIo.writeCompressed(tag, temporary);
        try {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
