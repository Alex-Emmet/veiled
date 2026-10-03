package net.methanium.veiled.acoustic;

import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.map.MapDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

public final class AcousticTopologyBuilder {
    public AcousticTopology build(ServerLevel level, MapDefinition map) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic compilation requires the server thread");
        var area = map.playArea();
        AcousticClassifier classifier = new AcousticClassifier();
        Map<Long, AcousticCellType> cells = new HashMap<>();
        Map<Long, PortalDescriptor> portals = new HashMap<>();
        var outsideBorders = new java.util.ArrayList<BlockPos>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minX = Math.floorDiv((int) Math.floor(area.centerX() - area.radius()), 16) * 16;
        int maxX = Math.floorDiv((int) Math.floor(area.centerX() + area.radius()), 16) * 16 + 15;
        int minZ = Math.floorDiv((int) Math.floor(area.centerZ() - area.radius()), 16) * 16;
        int maxZ = Math.floorDiv((int) Math.floor(area.centerZ() + area.radius()), 16) * 16 + 15;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                boolean inside = area.contains(x, z);
                for (int y = level.getMinY(); y <= level.getMaxY(); y++) {
                    pos.set(x, y, z);
                    var state = level.getBlockState(pos);
                    if (!inside) {
                        if (state.is(net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER)) outsideBorders.add(pos.immutable());
                        continue;
                    }
                    AcousticCellType type = classifier.classify(state);
                    if (type != AcousticCellType.SOLID) cells.put(pos.asLong(), type);
                    if (type == AcousticCellType.PORTAL) {
                        if (!state.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN))
                            throw new IllegalStateException("Invalid portal state at " + pos.toShortString());
                        portals.put(pos.asLong(), new PortalDescriptor(pos, AcousticClassifier.portalKind(state)));
                    }
                }
            }
        }
        return new AcousticTopology(cells, portals, outsideBorders);
    }
}
