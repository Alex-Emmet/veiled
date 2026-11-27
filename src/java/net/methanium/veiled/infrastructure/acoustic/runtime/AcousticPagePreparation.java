package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticPageKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

final class AcousticPagePreparation {
    private final ServerLevel level;
    private final AcousticTopology topology;
    private final Executor pageWorker;
    private final Runnable rejected;
    private CompletableFuture<Void> pageRead = CompletableFuture.completedFuture(null);

    AcousticPagePreparation(ServerLevel level, AcousticTopology topology, Executor pageWorker, Runnable rejected) {
        this.level = level;
        this.topology = topology;
        this.pageWorker = pageWorker;
        this.rejected = rejected;
    }

    CompletableFuture<Void> workersFinished() { return pageRead.handle((ignored, failure) -> null); }

    void requestPortalGeometry(BlockPos base) {
        var needed = new HashSet<AcousticPageKey>();
        for (int y = 0; y <= 1; y++) {
            var door = base.above(y);
            for (var pos : java.util.List.of(door, door.north(), door.south(), door.east(), door.west())) {
                addPendingPage(needed, pos);
            }
        }
        requestPages(needed);
    }

    boolean preparePlayers(Collection<ServerPlayer> players) {
        if (!topology.paged()) return true;

        var needed = new HashSet<AcousticPageKey>();
        var bounds = topology.bounds();
        for (var player : players) {
            if (player.level() != level) continue;
            var box = player.getBoundingBox().inflate(1);
            int minX = Math.max(bounds.minX(), net.minecraft.util.Mth.floor(box.minX));
            int minY = Math.max(bounds.minY(), net.minecraft.util.Mth.floor(box.minY));
            int minZ = Math.max(bounds.minZ(), net.minecraft.util.Mth.floor(box.minZ));
            int maxX = Math.min(bounds.maxX(), net.minecraft.util.Mth.floor(box.maxX));
            int maxY = Math.min(bounds.maxY(), net.minecraft.util.Mth.floor(box.maxY));
            int maxZ = Math.min(bounds.maxZ(), net.minecraft.util.Mth.floor(box.maxZ));
            if (minX > maxX || minY > maxY || minZ > maxZ) continue;
            for (int x = minX >> 4; x <= maxX >> 4; x++) {
                for (int z = minZ >> 4; z <= maxZ >> 4; z++) {
                    for (int y = minY >> 4; y <= maxY >> 4; y++) {
                        var key = new AcousticPageKey(x, y, z);
                        if (!topology.pageResident(key)) needed.add(key);
                    }
                }
            }
        }
        if (needed.isEmpty()) return true;
        requestPages(needed);
        return false;
    }

    void requestDevicePages(Collection<BlockPos> positions) {
        if (!topology.paged() || positions.isEmpty()) return;

        var needed = new HashSet<AcousticPageKey>();
        positions.forEach(pos -> addPendingPage(needed, pos));
        requestPages(needed);
    }

    private void addPendingPage(Set<AcousticPageKey> needed, BlockPos pos) {
        if (!topology.bounds().contains(pos.getX(), pos.getY(), pos.getZ())) return;
        var key = AcousticPageKey.containing(pos);
        if (!topology.pageResident(key)) needed.add(key);
    }

    private void requestPages(Set<AcousticPageKey> needed) {
        if (!needed.isEmpty() && pageRead.isDone()) {
            var source = topology;
            try {
                pageRead = CompletableFuture.runAsync(() -> {
                    for (var key : needed) {
                        try { source.loadPage(key); }
                        catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
                    }
                }, pageWorker);
            } catch (java.util.concurrent.RejectedExecutionException busy) {
                rejected.run();
            }
        }
    }
}
