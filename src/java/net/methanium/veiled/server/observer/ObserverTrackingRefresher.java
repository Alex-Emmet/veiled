package net.methanium.veiled.server.observer;

import net.methanium.veiled.server.*;

import net.minecraft.server.level.ServerPlayer;

public final class ObserverTrackingRefresher {
    private ObserverTrackingRefresher() {}

    public static void refreshViewer(ServerPlayer viewer) {
        // ChunkMap.move reevaluates all pairings even when the section has not changed.
        viewer.level().getChunkSource().move(viewer);
    }
}
