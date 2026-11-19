package net.methanium.veiled.infrastructure.acoustic.runtime;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticLocation;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

import net.methanium.veiled.infrastructure.acoustic.search.AcousticTraversal;

import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;

public final class AcousticPlayerLocator {
    private final AcousticTopology topology;
    private final AcousticTraversal traversal;
    private final AcousticListeningProfile profile;
    private final Map<UUID, AcousticLocation> previousLocations = new HashMap<>();

    public AcousticPlayerLocator(AcousticTopology topology) {
        this(topology, new AcousticTraversal(topology, new PortalStateTracker(topology.portals(), ignored -> PortalRuntimeState.invalid())));
    }

    public AcousticPlayerLocator(AcousticTopology topology, AcousticTraversal traversal) {
        this(topology, traversal, AcousticListeningProfile.PARTICIPANT);
    }

    public AcousticPlayerLocator(AcousticTopology topology, AcousticTraversal traversal, AcousticListeningProfile profile) {
        this.topology = topology;
        this.traversal = traversal;
        this.profile = profile;
    }

    public AcousticLocation locate(ServerPlayer player, AcousticMode mode) {
        return locate(player.getUUID(), player.blockPosition(), BlockPos.containing(player.getEyePosition()),
            player.getBoundingBox(), player.isEyeInFluid(FluidTags.WATER) ? AcousticMedium.WATER : AcousticMedium.AIR, mode);
    }

    public AcousticLocation locate(UUID id, BlockPos body, BlockPos eye, AcousticMedium medium) {
        return locate(id, body, eye, new AABB(body), medium, AcousticMode.NIGHT);
    }

    public AcousticLocation locate(UUID id, BlockPos body, BlockPos eye, AABB bounds, AcousticMedium medium, AcousticMode mode) {
        BlockPos primary = medium == AcousticMedium.WATER ? eye : body;
        AcousticLocation next = normal(primary, medium, mode);
        if (next == null && medium == AcousticMedium.AIR) next = normal(eye, medium, mode);
        if (next == null && (boundary(primary) || boundary(eye))) {
            AcousticLocation previous = previousLocations.get(id);
            // Never retain a stale location after a teleport across the map.
            if (previous != null && previous.medium() == medium
                    && (adjacent(previous.pos(), primary) || adjacent(previous.pos(), eye)))
                next = normal(previous.pos(), medium, mode);
            if (next == null) {
                for (Direction direction : Direction.values()) {
                    next = normal(primary.relative(direction), medium, mode);
                    if (next != null) break;
                }
            }
        }
        if (next == null) next = hitboxFallback(id, bounds, medium, mode);
        if (next != null) previousLocations.put(id, next);
        else previousLocations.remove(id);
        return next;
    }

    private AcousticLocation normal(BlockPos pos, AcousticMedium medium, AcousticMode mode) {
        return traversal.mediumAt(pos, mode, profile) == medium ? new AcousticLocation(pos, medium) : null;
    }

    private AcousticLocation hitboxFallback(UUID id, AABB box, AcousticMedium medium, AcousticMode mode) {
        var candidates = intersectedCompatibleCells(box, medium, mode);
        var previous = previousLocations.get(id);
        if (profile.requiresSameNightRoom() && previous != null && previous.medium() == medium) {
            var oldRoom = topology.nightRooms().roomAt(previous.pos());
            if (oldRoom != null) {
                var sameRoom = candidates.stream().filter(pos -> oldRoom.equals(topology.nightRooms().roomAt(pos)))
                    .max(candidateOrder(box));
                if (sameRoom.isPresent()) return new AcousticLocation(sameRoom.get(), medium);
            }
        }
        return candidates.stream().max(candidateOrder(box)).map(pos -> new AcousticLocation(pos, medium)).orElse(null);
    }

    public AcousticRoomId physicalOverlapRoom(ServerPlayer player, AcousticMode mode) {
        return physicalOverlapRoom(player.getBoundingBox(),
            player.isEyeInFluid(FluidTags.WATER) ? AcousticMedium.WATER : AcousticMedium.AIR, mode);
    }

    // Ambiguous overlap cannot establish a physical room for the night voice guard.
    AcousticRoomId physicalOverlapRoom(AABB box, AcousticMedium medium, AcousticMode mode) {
        AcousticRoomId room = null;
        for (var pos : intersectedCompatibleCells(box, medium, mode)) {
            var candidate = topology.nightRooms().roomAt(pos);
            if (candidate == null) continue;
            if (room != null && !room.equals(candidate)) return null;
            room = candidate;
        }
        return room;
    }

    private List<BlockPos> intersectedCompatibleCells(AABB box, AcousticMedium medium, AcousticMode mode) {
        var candidates = new ArrayList<BlockPos>();
        var grid = topology.grid();
        for (int y = Math.max(grid.minY(), Mth.floor(box.minY)); y < Math.min((long) grid.minY() + grid.sizeY(), Mth.ceil(box.maxY)); y++) {
            for (int z = Math.max(grid.minZ(), Mth.floor(box.minZ)); z < Math.min((long) grid.minZ() + grid.sizeZ(), Mth.ceil(box.maxZ)); z++) {
                for (int x = Math.max(grid.minX(), Mth.floor(box.minX)); x < Math.min((long) grid.minX() + grid.sizeX(), Mth.ceil(box.maxX)); x++) {
                    var pos = new BlockPos(x, y, z);
                    if (traversal.mediumAt(pos, mode, profile) == medium && overlapVolume(box, pos) > 0) candidates.add(pos);
                }
            }
        }
        return candidates;
    }

    private static Comparator<BlockPos> candidateOrder(AABB box) {
        return Comparator.<BlockPos>comparingDouble(pos -> overlapVolume(box, pos))
            .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getZ);
    }

    static double overlapVolume(AABB box, BlockPos cell) {
        double dx = Math.max(0, Math.min(box.maxX, cell.getX() + 1.0) - Math.max(box.minX, cell.getX()));
        double dy = Math.max(0, Math.min(box.maxY, cell.getY() + 1.0) - Math.max(box.minY, cell.getY()));
        double dz = Math.max(0, Math.min(box.maxZ, cell.getZ() + 1.0) - Math.max(box.minZ, cell.getZ()));
        return dx * dy * dz;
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
