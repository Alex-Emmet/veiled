package net.methanium.veiled.infrastructure.acoustic.geometry;

import java.util.Arrays;
import net.minecraft.core.Direction;

public final class NightRoomIndexBuilder {
    private static final Direction[] DIRECTIONS = Direction.values();
    private final AcousticGrid grid;
    private final PublishedAcousticGeometry geometry;
    private final int[] rooms;
    private final IntQueue queue = new IntQueue();
    private int nextSeed;
    private int nextRoom;
    private int activeRoom = NightRoomIndex.NO_ROOM;
    private long processed;

    public NightRoomIndexBuilder(AcousticGrid grid) {
        this(grid, new PublishedAcousticGeometry(grid, java.util.List.of()));
    }

    public NightRoomIndexBuilder(AcousticGrid grid, PublishedAcousticGeometry geometry) {
        this.grid = grid;
        this.geometry = geometry;
        rooms = new int[grid.cellCount()];
        Arrays.fill(rooms, NightRoomIndex.NO_ROOM);
    }

    public boolean complete() { return nextSeed >= grid.cellCount() && queue.isEmpty(); }
    public long processed() { return processed; }
    public int seedsProcessed() { return nextSeed; }

    public int step(int budget) {
        if (budget <= 0) throw new IllegalArgumentException("Room budget must be positive");
        int used = 0;
        while (used < budget && !complete()) {
            if (queue.isEmpty()) findNextSeed();
            else expandOne();
            used++;
        }
        processed += used;
        return used;
    }

    // Inspect exactly one seed per budget unit, including solid and previously visited cells.
    private void findNextSeed() {
        int seed = nextSeed++;
        if (rooms[seed] != NightRoomIndex.NO_ROOM) return;
        if (geometry.mediumAt(seed) == null) return;
        activeRoom = nextRoom++;
        rooms[seed] = activeRoom;
        queue.add(seed);
    }

    private void expandOne() {
        int current = queue.remove();
        for (Direction direction : DIRECTIONS) {
            int next = grid.neighbor(current, direction);
            if (next < 0 || rooms[next] != NightRoomIndex.NO_ROOM || !geometry.canCross(current, next, direction)) continue;
            rooms[next] = activeRoom;
            queue.add(next);
        }
    }

    public NightRoomIndex finish() {
        if (!complete()) throw new IllegalStateException("Night rooms are not complete");
        return new NightRoomIndex(grid, rooms);
    }

    public static NightRoomIndex buildAll(AcousticGrid grid) {
        return buildAll(grid, new PublishedAcousticGeometry(grid, java.util.List.of()));
    }

    public static NightRoomIndex buildAll(AcousticGrid grid, PublishedAcousticGeometry geometry) {
        return buildAll(grid, geometry, () -> {});
    }

    static NightRoomIndex buildAll(AcousticGrid grid, PublishedAcousticGeometry geometry, Runnable checkpoint) {
        var builder = new NightRoomIndexBuilder(grid, geometry);
        while (!builder.complete()) {
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("Room build cancelled");
            checkpoint.run();
            builder.step(4096);
        }
        return builder.finish();
    }
}
