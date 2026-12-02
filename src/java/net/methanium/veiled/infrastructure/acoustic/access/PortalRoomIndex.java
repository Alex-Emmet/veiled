package net.methanium.veiled.infrastructure.acoustic.access;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

public final class PortalRoomIndex {
    private final Map<BlockPos, Set<AcousticRoomId>> roomsByPortal;
    private final AcousticTopology topology;

    public PortalRoomIndex(AcousticTopology topology) {
        this(topology, () -> {});
    }

    public PortalRoomIndex(AcousticTopology topology, Runnable checkpoint) {
        this.topology = topology;
        if (topology.paged()) {
            roomsByPortal = Map.of();
            return;
        }

        var lookup = new HashMap<BlockPos, Set<AcousticRoomId>>();
        for (var portal : topology.portals()) {
            checkpoint.run();
            var pos = portal.position();
            if (lookup.containsKey(pos)) continue;
            PortalDescriptor other = pairedHalf(topology::portalAt, portal);
            var rooms = new HashSet<>(connectedRooms(topology::roomOnWorker, portal));
            if (other != null) rooms.addAll(connectedRooms(topology::roomOnWorker, other));
            var result = Set.copyOf(rooms);
            lookup.put(pos, result);
            if (other != null) lookup.put(other.position(), result);
        }
        roomsByPortal = Map.copyOf(lookup);
    }

    private static PortalDescriptor pairedHalf(Function<BlockPos, PortalDescriptor> portalAt, PortalDescriptor portal) {
        if (portal.kind() != PortalKind.DOOR || portal.doorHalf() == null) return null;
        var pos = portal.position();
        var other = portalAt.apply(portal.doorHalf() == DoubleBlockHalf.LOWER ? pos.above() : pos.below());
        return other != null && other.kind() == PortalKind.DOOR && other.doorHalf() != null
            && other.doorHalf() != portal.doorHalf() && other.referenceFace() == portal.referenceFace()
            && other.closedPanelFace() == portal.closedPanelFace() ? other : null;
    }

    public Set<AcousticRoomId> rooms(BlockPos pos) {
        return roomsIfReady(pos).orElseGet(Set::of);
    }

    java.util.Optional<Set<AcousticRoomId>> roomsIfReady(BlockPos pos) {
        if (!topology.paged()) return java.util.Optional.of(roomsByPortal.getOrDefault(pos, Set.of()));
        if (!(topology.sampleAt(pos) instanceof AcousticTopology.Ready ready)) return java.util.Optional.empty();
        var portal = ready.portal();
        if (portal == null) return java.util.Optional.of(Set.of());

        var pending = new boolean[1];
        var rooms = connectedRooms(portal, position -> {
            if (topology.sampleAt(position) instanceof AcousticTopology.Ready sample) return sample.portal();
            pending[0] = true;
            return null;
        }, position -> {
            if (topology.lookupRoom(position) instanceof AcousticTopology.KnownRoom room) return room.room();
            pending[0] = true;
            return null;
        });
        return pending[0] ? java.util.Optional.empty() : java.util.Optional.of(rooms);
    }

    public Set<AcousticRoomId> roomsOnWorker(PortalDescriptor portal) {
        return topology.paged() ? connectedRooms(portal, topology::portalOnWorker, topology::roomOnWorker)
            : rooms(portal.position());
    }

    private static Set<AcousticRoomId> connectedRooms(PortalDescriptor portal, Function<BlockPos, PortalDescriptor> portalAt,
            Function<BlockPos, AcousticRoomId> roomAt) {
        if (portal == null) return Set.of();
        var rooms = connectedRooms(roomAt, portal);
        var other = pairedHalf(portalAt, portal);
        if (other != null) rooms.addAll(connectedRooms(roomAt, other));
        return Set.copyOf(rooms);
    }

    public static Set<AcousticRoomId> connectedRooms(Function<BlockPos, AcousticRoomId> roomAt, PortalDescriptor portal) {
        var rooms = new HashSet<AcousticRoomId>();
        var pos = portal.position();
        var face = portal.referenceFace();
        if (portal.decorative()) {
            // Decorative portals join their room through any face, regardless of facing.
            add(rooms, roomAt.apply(pos));
        } else if (portal.kind() == PortalKind.DOOR) {
            add(rooms, roomAt.apply(pos.relative(face.getOpposite())));
            add(rooms, roomAt.apply(pos.relative(face)));
        } else {
            add(rooms, roomAt.apply(pos.relative(face)));
            add(rooms, roomAt.apply(pos));
        }
        return rooms;
    }

    private static void add(Set<AcousticRoomId> rooms, AcousticRoomId room) {
        if (room != null) rooms.add(room);
    }
}
