package net.methanium.veiled.infrastructure.acoustic.access;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.observer.*;

import java.util.HashMap;
import java.util.Set;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import java.util.Map;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticClassifier;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.runtime.TrapdoorGeometry;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;

/** Owns only the disposable match world's physical entrance states. */
public final class MatchPortalStateController {
    private static final Map<ServerLevel, MatchPortalStateController> ACTIVE = new java.util.IdentityHashMap<>();
    private final ServerLevel level;
    private final Map<BlockPos, PortalDescriptor> entrances = new HashMap<>();
    private final Map<BlockPos, BlockState> boundaryStates = new HashMap<>();
    private final Map<BlockPos, BlockState> initialStates = new HashMap<>();
    private final Set<BlockPos> maintained = new java.util.HashSet<>();
    private final Set<BlockPos> breachedDoors = new java.util.HashSet<>();
    private Map<BlockPos, BlockState> authorizedChanges = Map.of();
    private ServerPlayer temporaryBypassPlayer;
    private BlockPos temporaryBypassDoor;
    private MatchPhase phase;
    private boolean locked;

    public MatchPortalStateController(ServerLevel level, AcousticTopology topology, RoomOwnership ownership) {
        this(level, topology, ownership, ownership.owners().keySet());
    }

    public MatchPortalStateController(ServerLevel level, AcousticTopology topology, RoomOwnership ownership,
            Set<AcousticRoomId> publishedHouseRooms) {
        this.level = level;
        var rooms = new PortalRoomIndex(topology);
        for (var portal : topology.portals()) {
            if (portal.decorative()) continue;
            var connected = rooms.rooms(portal.position());
            if (connected.stream().noneMatch(publishedHouseRooms::contains)) continue;
            AcousticRoomId inside;
            AcousticRoomId outside;
            if (portal.kind() == net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind.DOOR) {
                var sides = DoorRoomSides.resolve(topology, portal.doorHalf() == DoubleBlockHalf.UPPER
                    ? portal.position().below() : portal.position());
                inside = sides.interior();
                outside = sides.exterior();
            } else {
                inside = topology.nightRooms().roomAt(portal.position());
                outside = topology.nightRooms().roomAt(portal.position().relative(portal.referenceFace()));
            }
            if (connected.size() != 2 || inside == null || outside == null || inside.equals(outside)
                    || portal.kind() != net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind.TRAPDOOR && !publishedHouseRooms.contains(inside)) {
                net.methanium.veiled.Veiled.LOGGER.warn(
                    "Cannot protect entrance: position={}, kind={}, half={}, face={}, connectedRooms={}, owners={}",
                    portal.position().toShortString(), portal.kind(), portal.doorHalf(), portal.referenceFace(),
                    connected, ownership.owners());
                throw new IllegalStateException("Invalid published owned entrance at " + portal.position());
            }
            var state = level.getBlockState(portal.position());
            if (AcousticClassifier.portalKind(state) != portal.kind())
                throw new IllegalStateException("Published entrance is missing at " + portal.position());
            entrances.put(portal.position(), portal);
            initialStates.put(portal.position(), state);
        }
        if (ACTIVE.putIfAbsent(level, this) != null) throw new IllegalStateException("World already owns portal locks");
        net.methanium.veiled.Veiled.LOGGER.info("Registered {} protected portal cells in {} from {} published portals",
            entrances.size(), level.dimension().identifier(), topology.portals().size());
    }

    public void synchronize(MatchPhase phase) {
        if (this.phase == MatchPhase.FREE_DAY && phase != MatchPhase.FREE_DAY) breachedDoors.clear();
        boolean night = phase == MatchPhase.NIGHT_SELECTION || phase == MatchPhase.NIGHT_RESOLUTION;
        boolean entering = night && !locked;
        boolean leaving = !night && locked;
        if (entering) {
            var targets = new HashMap<BlockPos, BlockState>();
            for (var portal : entrances.values()) {
                var state = level.getBlockState(portal.position());
                if (maintained.contains(portal.position()) && (AcousticClassifier.portalKind(state) != portal.kind()
                    || state.getBlock() instanceof DoorBlock && (!DoorGeometry.closesBoundaryAxis(state, portal.referenceFace())
                            || DoorGeometry.closedPanelFace(state) != portal.closedPanelFace()
                            || state.getValue(DoorBlock.HALF) != portal.doorHalf()))) {
                    // Maintenance is temporary. Restore the published physical boundary rather than changing night topology.
                    state = initialStates.get(portal.position());
                    net.methanium.veiled.Veiled.LOGGER.info("Restoring administratively edited entrance at {} for night", portal.position());
                }
                if (AcousticClassifier.portalKind(state) != portal.kind())
                    throw new IllegalStateException("Published entrance is missing at " + portal.position());
                state = switch (portal.kind()) {
                    case DOOR -> closedDoorState(state, portal);
                    case TRAPDOOR -> TrapdoorGeometry.boundaryState(state, portal.referenceFace())
                        .setValue(BlockStateProperties.WATERLOGGED, portal.medium() == AcousticMedium.WATER);
                    case FENCE_GATE -> state.setValue(BlockStateProperties.OPEN, false);
                };
                targets.put(portal.position(), state.setValue(BlockStateProperties.POWERED, false));
            }
            boundaryStates.clear();
            boundaryStates.putAll(targets);
            locked = true;
            reconcilePhysicalStates();
        } else {
            locked = night;
            if (leaving) boundaryStates.clear();
        }
        this.phase = phase;
    }

    private static BlockState closedDoorState(BlockState state, PortalDescriptor portal) {
        var closed = state.setValue(DoorBlock.OPEN, false);
        if (!DoorGeometry.closesBoundaryAxis(closed, portal.referenceFace()))
            throw new IllegalStateException("Runtime door collision axis does not match published boundary at " + portal.position());
        if (DoorGeometry.closedPanelFace(closed) != portal.closedPanelFace())
            throw new IllegalStateException("Runtime door panel face does not match published boundary at " + portal.position());
        return closed;
    }

    public boolean isNightLocked(BlockPos pos) { return locked && entrances.containsKey(pos); }

    public boolean isBreached(BlockPos position) {
        if (!(level.getBlockState(position).getBlock() instanceof DoorBlock)) return false;
        BlockPos base = normalizeDoor(position);
        return breachedDoors.contains(base);
    }

    public boolean breach(BlockPos position) {
        if (phase != MatchPhase.FREE_DAY || locked) return false;
        BlockPos base = normalizeDoor(position);
        if (doorDescriptor(base) == null) return false;
        return breachedDoors.add(base);
    }

    public boolean mayOperate(ServerPlayer player, BlockPos position, MatchPortalAccessService access) {
        return mayOperate(player, position, player.position(), access);
    }

    public boolean mayOperate(ServerPlayer player, BlockPos position, net.minecraft.world.phys.Vec3 openingPosition,
            MatchPortalAccessService access) {
        if (locked || phase != MatchPhase.FREE_DAY && phase != MatchPhase.RETURN_HOME) return false;
        if (phase == MatchPhase.RETURN_HOME) return access.mayOperate(player, position, openingPosition);
        if (isBreached(position)) return true;
        if (player == temporaryBypassPlayer && level.getBlockState(position).getBlock() instanceof DoorBlock
                && normalizeDoor(position).equals(temporaryBypassDoor)) return true;
        return access.mayOperate(player, position, openingPosition);
    }

    public boolean openOnceWithBypass(ServerPlayer player, BlockPos position, MatchPortalAccessService access) {
        if (locked || phase != MatchPhase.FREE_DAY || doorDescriptor(normalizeDoor(position)) == null
                || level.getBlockState(position).getValue(DoorBlock.OPEN)) return false;
        BlockPos base = normalizeDoor(position);
        BlockPos portalPosition = entrances.containsKey(base) ? base : base.above();
        ServerPlayer previousPlayer = temporaryBypassPlayer;
        BlockPos previousDoor = temporaryBypassDoor;
        temporaryBypassPlayer = player;
        temporaryBypassDoor = base;
        try {
            operate(player, new BlockHitResult(new net.minecraft.world.phys.Vec3(
                portalPosition.getX() + 0.5, portalPosition.getY() + 0.5, portalPosition.getZ() + 0.5),
                net.minecraft.core.Direction.UP, portalPosition, false), access);
            return level.getBlockState(base).getValue(DoorBlock.OPEN);
        } finally {
            temporaryBypassPlayer = previousPlayer;
            temporaryBypassDoor = previousDoor;
        }
    }

    private PortalDescriptor doorDescriptor(BlockPos base) {
        PortalDescriptor portal = entrances.get(base);
        if (portal == null) portal = entrances.get(base.above());
        return portal != null && portal.kind() == net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind.DOOR ? portal : null;
    }

    private BlockPos normalizeDoor(BlockPos position) {
        BlockState state = level.getBlockState(position);
        if (!(state.getBlock() instanceof DoorBlock)) throw new IllegalArgumentException("Not a door");
        return state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? position.below() : position;
    }

    public static boolean isNightLocked(ServerLevel level, BlockPos pos) {
        var controller = ACTIVE.get(level);
        return controller != null && controller.isNightLocked(pos);
    }

    public static Set<BlockPos> lockedPositions(ServerLevel level) {
        var controller = ACTIVE.get(level);
        return controller == null || !controller.locked ? Set.of() : java.util.Collections.unmodifiableSet(controller.entrances.keySet());
    }

    public static void administrativeChange(ServerLevel level, BlockPos pos) {
        var controller = ACTIVE.get(level);
        if (controller != null && controller.entrances.containsKey(pos)) controller.maintained.add(pos.immutable());
    }

    /** Invoke vanilla operation with permission only for its exact expected writes, including the other door half. */
    public InteractionResult operate(ServerPlayer player, BlockHitResult hit, MatchPortalAccessService access) {
        var pos = hit.getBlockPos();
        if (!entrances.containsKey(pos) || phase != MatchPhase.FREE_DAY && phase != MatchPhase.RETURN_HOME) return InteractionResult.PASS;
        if (player.level() != level || player.isSpectator() || !player.isWithinBlockInteractionRange(pos, 0.0)
                || !mayOperate(player, pos, access)) return InteractionResult.FAIL;
        var state = level.getBlockState(pos);
        if (state.getBlock() instanceof DoorBlock) {
            PortalDescriptor descriptor = entrances.get(pos);
            if (descriptor == null || !DoorGeometry.closesBoundaryAxis(state, descriptor.referenceFace())
                    || DoorGeometry.closedPanelFace(state) != descriptor.closedPanelFace())
                return InteractionResult.FAIL;
        }
        var target = state.cycle(BlockStateProperties.OPEN);
        if (state.getBlock() instanceof FenceGateBlock && target.getValue(BlockStateProperties.OPEN)
                && state.getValue(FenceGateBlock.FACING) == player.getDirection().getOpposite())
            target = target.setValue(FenceGateBlock.FACING, player.getDirection());
        var changes = new HashMap<BlockPos, BlockState>();
        changes.put(pos, target);
        if (state.getBlock() instanceof DoorBlock) {
            var other = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? pos.above() : pos.below();
            changes.put(other, target.setValue(DoorBlock.HALF, state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                ? DoubleBlockHalf.UPPER : DoubleBlockHalf.LOWER));
        }
        var previous = authorizedChanges;
        authorizedChanges = Map.copyOf(changes);
        InteractionResult result;
        try {
            result = state.useWithoutItem(level, player, hit);
        } finally {
            authorizedChanges = previous;
        }
        if (result == InteractionResult.SUCCESS && state.getBlock() instanceof DoorBlock door) {
            var updated = level.getBlockState(pos);
            if (updated.getBlock() == door && updated.getValue(DoorBlock.OPEN) != state.getValue(DoorBlock.OPEN))
                sendConfirmedDoorSound(player, pos, door, updated.getValue(DoorBlock.OPEN));
        }
        return result;
    }

    private void sendConfirmedDoorSound(ServerPlayer player, BlockPos pos, DoorBlock door, boolean opened) {
        var sound = opened ? door.type().doorOpen() : door.type().doorClose();
        var holder = BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound);
        float pitch = 0.9F + level.getRandom().nextFloat() * 0.1F;
        player.connection.send(new ClientboundSoundPacket(holder, SoundSource.BLOCKS,
            pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 1.0F, pitch, level.getRandom().nextLong()));
    }

    /** Reject external writes before redstone or neighbor updates can briefly open a locked boundary. */
    public static boolean permitsChange(ServerLevel level, BlockPos pos, BlockState state) {
        if (net.methanium.veiled.server.observer.ObserverMaintenancePolicy.authorizedActor(level) != null) return true;
        var controller = ACTIVE.get(level);
        if (controller == null || !controller.entrances.containsKey(pos)) return true;
        var current = level.getBlockState(pos);
        if (state.equals(current) || state.equals(controller.authorizedChanges.get(pos))) return true;
        if (controller.locked || controller.phase == MatchPhase.FREE_DAY) return false;
        return preservesDoorGeometry(current, state);
    }

    private static boolean preservesDoorGeometry(BlockState current, BlockState replacement) {
        if (!(current.getBlock() instanceof DoorBlock)) return true;
        return replacement.getBlock() == current.getBlock()
            && replacement.getValue(DoorBlock.FACING) == current.getValue(DoorBlock.FACING)
            && replacement.getValue(DoorBlock.HINGE) == current.getValue(DoorBlock.HINGE)
            && replacement.getValue(DoorBlock.HALF) == current.getValue(DoorBlock.HALF);
    }

    public void reconcilePhysicalStates() {
        if (!locked) return;
        for (var entry : boundaryStates.entrySet()) writeState(entry.getKey(), entry.getValue());
    }

    private void writeState(BlockPos pos, BlockState target) {
        if (level.getBlockState(pos).equals(target)) return;
        var previous = authorizedChanges;
        authorizedChanges = Map.of(pos, target);
        try {
            level.setBlock(pos, target, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        } finally {
            authorizedChanges = previous;
        }
    }

    public void release() {
        locked = false;
        phase = null;
        ACTIVE.remove(level, this);
        entrances.clear();
        boundaryStates.clear();
        initialStates.clear();
        maintained.clear();
        breachedDoors.clear();
        authorizedChanges = Map.of();
        temporaryBypassPlayer = null;
        temporaryBypassDoor = null;
    }
}
