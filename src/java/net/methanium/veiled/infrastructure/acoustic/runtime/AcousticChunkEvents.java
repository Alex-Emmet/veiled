package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.minecraft.server.level.FullChunkStatus;
import static net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime.ChunkTransition.*;

public final class AcousticChunkEvents {
    private AcousticChunkEvents() {}

    public static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
            AcousticRuntime.chunkChanged(level, chunk, LOAD);
            net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController.chunkChanged(level, chunk.getPos().x(), chunk.getPos().z(), true);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            AcousticRuntime.chunkChanged(level, chunk, REMOVAL);
            net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController.chunkChanged(level, chunk.getPos().x(), chunk.getPos().z(), false);
        });
        ServerChunkEvents.FULL_CHUNK_STATUS_CHANGE.register((level, chunk, previous, next) -> {
            if (next == FullChunkStatus.INACCESSIBLE) {
                AcousticRuntime.chunkChanged(level, chunk, REMOVAL);
                net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController.chunkChanged(level, chunk.getPos().x(), chunk.getPos().z(), false);
            } else if (previous == FullChunkStatus.INACCESSIBLE) {
                AcousticRuntime.chunkChanged(level, chunk, PROMOTION);
                net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController.chunkChanged(level, chunk.getPos().x(), chunk.getPos().z(), true);
            }
        });
        ServerLevelEvents.UNLOAD.register((server, level) -> AcousticRuntime.release(level));
    }
}
