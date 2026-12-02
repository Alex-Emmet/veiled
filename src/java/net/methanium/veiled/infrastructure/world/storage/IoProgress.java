package net.methanium.veiled.infrastructure.world.storage;

public record IoProgress(String operation, Unit unit, long completed, long total, State state) {
    public enum Unit { NONE, ENTRIES, BLOCKS, BYTES }
    public enum State { QUEUED, RUNNING, CANCELLING, CLEANING }
}
