package net.methanium.veiled.infrastructure.world.preparation;

public record ChunkPlanIdentity(String runtimeId, long generation) {
    public ChunkPlanIdentity {
        java.util.Objects.requireNonNull(runtimeId);
        if (generation < 0) throw new IllegalArgumentException("Negative plan generation");
    }
}
