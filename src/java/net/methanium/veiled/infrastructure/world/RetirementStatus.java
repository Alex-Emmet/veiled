package net.methanium.veiled.infrastructure.world;

public record RetirementStatus(String runtimeId, Stage stage, Blocker blocker,
        long firstBlockedTick, long lastProgressTick, String failureType) {
    public enum Stage {
        EVACUATING, RELEASING_PREPARATION, WAITING_FOR_WORK, RELEASING_SOURCE,
        PREPARING_LEVEL_FLUSH, UNREGISTERING_LEVEL, CLOSING_LEVEL, RELEASING_STORAGE
    }

    public enum Blocker {
        NONE, OCCUPANTS, CHUNK_RETIREMENT, WORK_PENDING, WORK_FAILED, SOURCE_SNAPSHOT,
        SOURCE_DISPOSAL, LEVEL_CLOSE, STORAGE_RELEASE, FOREIGN_IDENTITY
    }
}
