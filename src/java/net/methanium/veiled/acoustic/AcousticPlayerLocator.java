package net.methanium.veiled.acoustic;

import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;

public final class AcousticPlayerLocator {
    private final AcousticTopology topology;
    private final Map<UUID, AcousticLocation> previousLocations = new HashMap<>();

    public AcousticPlayerLocator(AcousticTopology topology) { this.topology = topology; }

    public AcousticLocation locate(ServerPlayer player) {
        return locate(player.getUUID(), player.blockPosition(), BlockPos.containing(player.getEyePosition()),
            player.isEyeInFluid(FluidTags.WATER) ? AcousticMedium.WATER : AcousticMedium.AIR);
    }

    public AcousticLocation locate(UUID id, BlockPos body, BlockPos eye, AcousticMedium medium) {
        AcousticCellType compatible = medium == AcousticMedium.AIR ? AcousticCellType.AIR : AcousticCellType.WATER;
        BlockPos primary = medium == AcousticMedium.WATER ? eye : body;
        AcousticLocation next = normal(primary, medium, compatible);
        if (next == null && medium == AcousticMedium.AIR) next = normal(eye, medium, compatible);
        if (next == null && (boundary(primary) || boundary(eye))) {
            AcousticLocation previous = previousLocations.get(id);
            // Never retain a stale location after a teleport across the map.
            if (previous != null && previous.medium() == medium
                    && (adjacent(previous.pos(), primary) || adjacent(previous.pos(), eye))) next = previous;
            if (next == null) {
                for (Direction direction : Direction.values()) {
                    next = normal(primary.relative(direction), medium, compatible);
                    if (next != null) break;
                }
            }
        }
        if (next != null) previousLocations.put(id, next);
        else previousLocations.remove(id);
        return next;
    }

    private AcousticLocation normal(BlockPos pos, AcousticMedium medium, AcousticCellType compatible) {
        return topology.typeAt(pos) == compatible ? new AcousticLocation(pos, medium) : null;
    }
    private boolean boundary(BlockPos pos) {
        var type = topology.typeAt(pos);
        return type == AcousticCellType.PORTAL || type == AcousticCellType.ROOM_BORDER;
    }
    private static boolean adjacent(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) + Math.abs(a.getY() - b.getY()) + Math.abs(a.getZ() - b.getZ()) <= 1;
    }
    public void retainPlayers(Set<UUID> players) { previousLocations.keySet().retainAll(players); }
}
