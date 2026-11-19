package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;

public final class AcousticTestGrid {
    private AcousticTestGrid() {}

    public static AcousticGrid line(int length, AcousticCellType type) {
        AcousticGrid grid = new AcousticGrid(0, length, 0, 1, 0, 1);
        for (int x = 0; x <= length; x++) grid.set(grid.index(x, 0, 0), type);
        return grid;
    }

    public static void set(AcousticGrid grid, BlockPos pos, AcousticCellType type) { grid.set(grid.index(pos), type); }

    public static NightRoomIndex rooms(AcousticGrid grid) {
        var builder = new NightRoomIndexBuilder(grid);
        while (!builder.complete()) builder.step(7);
        return builder.finish();
    }

    public static AcousticTopology topology(AcousticGrid grid) { return topology(grid, List.of()); }

    public static AcousticTopology topology(AcousticGrid grid, List<PortalDescriptor> descriptors) {
        var borders = new ArrayList<BlockPos>();
        var portals = new ArrayList<>(descriptors);
        for (int index = 0; index < grid.cellCount(); index++) {
            var pos = new BlockPos(grid.xAt(index), grid.yAt(index), grid.zAt(index));
            if (grid.typeAt(index) == AcousticCellType.ROOM_BORDER) borders.add(pos);
            if (grid.typeAt(index) == AcousticCellType.PORTAL && portals.stream().noneMatch(portal -> portal.position().equals(pos)))
                portals.add(new PortalDescriptor(pos, PortalKind.DOOR, net.minecraft.core.Direction.EAST, AcousticMedium.AIR));
        }
        return new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid, new PublishedAcousticGeometry(grid, portals)), borders, portals);
    }
}
