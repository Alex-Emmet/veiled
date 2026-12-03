package net.methanium.veiled.infrastructure.acoustic.access;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/** Verifies protected doors in the match clone without modifying their block states. */
public final class MatchPortalGeometryValidator {
    public record Entrance(PortalDescriptor portal, Set<AcousticRoomId> connected,
            AcousticRoomId interior, AcousticRoomId exterior) {}

    public record Plan(List<Entrance> entrances, List<PortalDescriptor> protectedDoors, Set<Long> entranceChunks,
            Map<BlockPos, AcousticTopology.KnownRoom> entranceRooms, Map<Address, List<Entrance>> doorPages) {
        public Plan {
            entrances = List.copyOf(entrances);
            protectedDoors = List.copyOf(protectedDoors);
            entranceChunks = Set.copyOf(entranceChunks);
            entranceRooms = Map.copyOf(entranceRooms);
            doorPages = Map.copyOf(doorPages);
        }
    }

    public static Plan plan(AcousticTopology topology, Set<AcousticRoomId> houseRooms) {
        var entrances = new ArrayList<Entrance>();
        var protectedDoors = new ArrayList<PortalDescriptor>();
        var entranceChunks = new HashSet<Long>();
        var entranceRooms = new HashMap<BlockPos, AcousticTopology.KnownRoom>();
        var doorPages = new HashMap<Address, List<Entrance>>();
        if (houseRooms.isEmpty()) return new Plan(entrances, protectedDoors, entranceChunks, entranceRooms, doorPages);
        topology.forEachPortal(() -> {
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("Portal planning cancelled");
        }, portal -> {
            if (portal.decorative()) return;
            var connected = topology.portalRooms().roomsOnWorker(portal);
            if (connected.stream().noneMatch(houseRooms::contains)) return;

            var pos = portal.position();
            entranceChunks.add(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
            AcousticRoomId interior;
            AcousticRoomId exterior;
            if (portal.kind() == PortalKind.DOOR) {
                var sides = DoorRoomSides.resolveOnWorker(topology,
                    portal.doorHalf() == DoubleBlockHalf.UPPER ? pos.below() : pos);
                interior = sides.interior();
                exterior = sides.exterior();
            } else {
                interior = topology.roomOnWorker(pos);
                exterior = topology.roomOnWorker(pos.relative(portal.referenceFace()));
            }
            var entrance = new Entrance(portal, connected, interior, exterior);
            entrances.add(entrance);
            if (portal.kind() == PortalKind.DOOR && portal.doorHalf() == DoubleBlockHalf.LOWER) {
                protectedDoors.add(portal);
                doorPages.computeIfAbsent(Address.containing(pos), ignored -> new ArrayList<>()).add(entrance);
            }
            var face = portal.referenceFace();
            for (var cell : List.of(pos, pos.relative(face), pos.relative(face.getOpposite())))
                entranceRooms.computeIfAbsent(cell, key -> new AcousticTopology.KnownRoom(topology.roomOnWorker(key)));
        });
        doorPages.replaceAll((address, page) -> List.copyOf(page));
        return new Plan(entrances, protectedDoors, entranceChunks, entranceRooms, doorPages);
    }

    public void validate(ServerLevel level, AcousticTopology topology, Set<AcousticRoomId> houseRooms) {
        requireServerThread(level);
        for (var portal : plan(topology, houseRooms).protectedDoors())
            validateDoor(level, portal);
    }

    private static void requireServerThread(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Portal validation requires server thread");
    }

    public static final class Job {
        private final ServerLevel level;
        private final List<PortalDescriptor> doors;
        private final Runnable requireOwner;
        private final CompletableFuture<Void> future = new CompletableFuture<>();
        private int checked;

        public Job(ServerLevel level, Plan plan, Runnable requireOwner) {
            this.level = level;
            doors = plan.protectedDoors();
            this.requireOwner = requireOwner;
        }

        public CompletableFuture<Void> future() { return future; }
        public int checked() { return checked; }
        public int total() { return doors.size(); }
        public void cancel() { future.cancel(false); }

        public void step(WorldWorkBudget budget, int maxChecks, long maxNanos) {
            requireServerThread(level);
            if (future.isDone()) return;
            try {
                requireOwner.run();
                long started = System.nanoTime();
                int end = checked + Math.min(maxChecks, doors.size() - checked);
                while (checked < end && System.nanoTime() - started < maxNanos && budget.tryProbe()) {
                    var portal = doors.get(checked);
                    validateDoor(level, portal);
                    checked++;
                }
                if (checked == doors.size()) future.complete(null);
            } catch (RuntimeException failure) {
                future.completeExceptionally(failure);
            }
        }
    }

    private static void validateDoor(ServerLevel level, PortalDescriptor portal) {
        var lowerPos = portal.position();
        var upperPos = lowerPos.above();
        var face = portal.referenceFace();
        requireChunk(level, lowerPos);
        BlockState lower = level.getBlockState(lowerPos), upper = level.getBlockState(upperPos);
        validatePhysicalPair(lower, upper, lowerPos);
        if (!DoorGeometry.closesBoundaryAxis(lower, face) || !DoorGeometry.closesBoundaryAxis(upper, face))
            throw new IllegalStateException("Runtime door collision axis disagrees with published boundary at " + lowerPos);
        var publishedFace = portal.closedPanelFace();
        if (DoorGeometry.closedPanelFace(lower) != publishedFace || DoorGeometry.closedPanelFace(upper) != publishedFace)
            throw new IllegalStateException("Runtime door panel face disagrees with published geometry at " + lowerPos);
    }

    private static void requireChunk(ServerLevel level, BlockPos pos) {
        if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null)
            throw new IllegalStateException("Entrance chunk is not prepared at " + pos);
    }

    private static void validatePhysicalPair(BlockState lower, BlockState upper, BlockPos position) {
        if (!(lower.getBlock() instanceof DoorBlock) || upper.getBlock() != lower.getBlock()
                || lower.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                || upper.getValue(DoorBlock.HALF) != DoubleBlockHalf.UPPER
                || lower.getValue(DoorBlock.FACING) != upper.getValue(DoorBlock.FACING)
                || lower.getValue(DoorBlock.HINGE) != upper.getValue(DoorBlock.HINGE)
                || lower.getValue(DoorBlock.OPEN) != upper.getValue(DoorBlock.OPEN)
                || lower.getValue(DoorBlock.POWERED) != upper.getValue(DoorBlock.POWERED))
            throw new IllegalStateException("Inconsistent runtime door halves at " + position);
    }

}
