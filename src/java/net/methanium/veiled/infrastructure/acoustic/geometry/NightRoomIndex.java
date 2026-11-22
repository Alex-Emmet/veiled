package net.methanium.veiled.infrastructure.acoustic.geometry;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

import net.minecraft.core.BlockPos;

public final class NightRoomIndex {
    public static final int NO_ROOM = -1;
    private final AcousticGrid grid;
    private final int[] roomByCell;

    NightRoomIndex(AcousticGrid grid, int[] roomByCell) {
        this.grid = grid;
        this.roomByCell = roomByCell;
    }

    public AcousticRoomId roomAt(BlockPos pos) {
        int room = roomAtIndex(grid.index(pos));
        return room == NO_ROOM ? null : new AcousticRoomId(room);
    }

    public int roomAtIndex(int index) {
        return index < 0 || index >= roomByCell.length ? NO_ROOM : roomByCell[index];
    }

    int[] copyRooms() { return roomByCell.clone(); }
    void writeRooms(java.io.DataOutput output) throws java.io.IOException {
        for (int room : roomByCell) output.writeInt(room);
    }

    static NightRoomIndex fromRooms(AcousticGrid grid, int[] rooms) {
        return fromOwnedValidated(grid, rooms.clone(), () -> {});
    }
    static NightRoomIndex fromOwnedValidated(AcousticGrid grid, int[] rooms, Runnable checkpoint) {
        if (rooms.length != grid.cellCount()) throw new IllegalArgumentException("Room array size mismatch");
        for (int i = 0; i < rooms.length; i++) {
            if ((i & 4095) == 0) checkpoint.run();
            if (rooms[i] < NO_ROOM || rooms[i] >= rooms.length) throw new IllegalArgumentException("Invalid night room ID");
        }
        return new NightRoomIndex(grid, rooms);
    }
}
