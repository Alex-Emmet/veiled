package net.methanium.veiled.acoustic;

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

    int roomAtIndex(int index) {
        return index < 0 || index >= roomByCell.length ? NO_ROOM : roomByCell[index];
    }
}
