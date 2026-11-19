package net.methanium.veiled.infrastructure.acoustic.access;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.minecraft.core.BlockPos;

public final class PortalRoomIndex {
    private final Map<BlockPos, Set<AcousticRoomId>> roomsByPortal;

    public PortalRoomIndex(AcousticTopology topology) {
        var lookup = new HashMap<BlockPos, Set<AcousticRoomId>>();
        // Pair consecutive door cells bottom-up, including stacked physical doors.
        var portals = topology.portals().stream().sorted(Comparator.comparingInt(portal -> portal.position().getY())).toList();
        for (var portal : portals) {
            var pos = portal.position();
            if (lookup.containsKey(pos)) continue;
            var rooms = new HashSet<>(connectedRooms(topology, portal));
            var upper = topology.portalAt(pos.above());
            boolean doubleHeight = portal.kind() == PortalKind.DOOR && upper != null
                && portal.doorHalf() == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER
                && upper.kind() == PortalKind.DOOR && upper.doorHalf() == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
                && upper.referenceFace() == portal.referenceFace() && upper.closedPanelFace() == portal.closedPanelFace();
            if (doubleHeight) rooms.addAll(connectedRooms(topology, upper));
            var result = Set.copyOf(rooms);
            lookup.put(pos, result);
            if (doubleHeight) lookup.put(upper.position(), result);
        }
        roomsByPortal = Map.copyOf(lookup);
    }

    public Set<AcousticRoomId> rooms(BlockPos pos) { return roomsByPortal.getOrDefault(pos, Set.of()); }

    private static Set<AcousticRoomId> connectedRooms(AcousticTopology topology, PortalDescriptor portal) {
        var rooms = new HashSet<AcousticRoomId>();
        var pos = portal.position();
        var face = portal.referenceFace();
        if (portal.decorative()) {
            // Decorative portals join their room through any face, regardless of facing.
            add(rooms, topology.nightRooms().roomAt(pos));
        } else if (portal.kind() == PortalKind.DOOR) {
            add(rooms, topology.nightRooms().roomAt(pos.relative(face.getOpposite())));
            add(rooms, topology.nightRooms().roomAt(pos.relative(face)));
        } else {
            add(rooms, topology.nightRooms().roomAt(pos.relative(face)));
            add(rooms, topology.nightRooms().roomAt(pos));
        }
        return rooms;
    }

    private static void add(Set<AcousticRoomId> rooms, AcousticRoomId room) {
        if (room != null) rooms.add(room);
    }
}
