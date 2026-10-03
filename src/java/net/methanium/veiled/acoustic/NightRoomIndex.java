package net.methanium.veiled.acoustic;

import java.util.Map;
import java.util.ArrayDeque;
import java.util.HashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class NightRoomIndex {
    private final Map<Long, AcousticRoomId> roomByCell;

    public NightRoomIndex(Map<Long, AcousticCellType> cells) {
        Map<Long, AcousticRoomId> rooms = new HashMap<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        int nextRoom = 0;
        // Stable iteration gives diagnostics reproducible component IDs.
        for (long seed : cells.keySet().stream().sorted().toList()) {
            AcousticCellType medium = cells.get(seed);
            if ((medium != AcousticCellType.AIR && medium != AcousticCellType.WATER) || rooms.containsKey(seed)) continue;
            AcousticRoomId room = new AcousticRoomId(nextRoom++);
            rooms.put(seed, room);
            queue.add(seed);
            while (!queue.isEmpty()) {
                BlockPos pos = BlockPos.of(queue.removeFirst());
                for (Direction direction : Direction.values()) {
                    long key = pos.relative(direction).asLong();
                    if (cells.get(key) == medium && rooms.putIfAbsent(key, room) == null) queue.add(key);
                }
            }
        }
        roomByCell = Map.copyOf(rooms);
    }

    public AcousticRoomId roomAt(BlockPos pos) { return roomByCell.get(pos.asLong()); }
}
