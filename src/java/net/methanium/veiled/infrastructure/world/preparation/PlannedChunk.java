package net.methanium.veiled.infrastructure.world.preparation;

public record PlannedChunk(long packed, ChunkPriority priority) {
    public PlannedChunk { java.util.Objects.requireNonNull(priority); }
}
