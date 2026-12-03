package net.methanium.veiled.infrastructure.acoustic.access;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.observer.*;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.block.MountedDeviceEntity;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import java.util.Map;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticClassifier;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.DoorGeometry;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.runtime.TrapdoorGeometry;
import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.phys.Vec3;

/** Owns only the disposable match world's physical entrance states. */
public final class MatchPortalStateController {
    private static final int WEDGE_UNITS_PER_SLICE = 4;
    private static final Map<ServerLevel, MatchPortalStateController> ACTIVE = new java.util.IdentityHashMap<>();
    private final ServerLevel level;
    private final PreparationLimits limits;
    private final Map<BlockPos, PortalDescriptor> entrances = new HashMap<>();
    private final Set<BlockPos> entrancePositions;
    private Map<BlockPos, BlockState> boundaryStates = new HashMap<>();
    private final Map<BlockPos, BlockState> initialStates = new HashMap<>();
    private final Set<BlockPos> maintained = new java.util.HashSet<>();
    public record WedgePickup(BlockPos door, UUID item) {}

    private record Wedge(UUID item, BlockState lower, BlockState upper, MountedDeviceEntity display) {}

    private final LinkedHashMap<BlockPos, Wedge> wedges = new LinkedHashMap<>();
    private long policyRevision;
    private final Set<BlockPos> breachedDoors = new java.util.HashSet<>();
    private final Map<BlockPos, java.util.List<BlockPos>> units = new HashMap<>();
    private final Map<BlockPos, BlockPos> unitByCell = new HashMap<>();
    private final Map<Long, Set<BlockPos>> unitsByChunk = new HashMap<>();
    private Set<BlockPos> verifiedUnits = new java.util.HashSet<>();
    private final PortalRepairQueue<BlockPos> repairs;
    private boolean released;
    private boolean preparing;
    private boolean wedgeFirst;
    private long preparationSliceTick = Long.MIN_VALUE;
    private java.util.Iterator<Map.Entry<BlockPos, PortalDescriptor>> preparation;
    private Map.Entry<BlockPos, PortalDescriptor> preparationCell;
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
        this(level, ownership, publishedHouseRooms, MatchPortalGeometryValidator.plan(topology, publishedHouseRooms));
    }

    public MatchPortalStateController(ServerLevel level, RoomOwnership ownership, Set<AcousticRoomId> publishedHouseRooms,
            MatchPortalGeometryValidator.Plan plan) {
        this(level, ownership, publishedHouseRooms, plan, false, PreparationLimits.DEFAULT);
    }

    public static MatchPortalStateController prepare(ServerLevel level, RoomOwnership ownership,
            Set<AcousticRoomId> publishedHouseRooms, MatchPortalGeometryValidator.Plan plan) {
        return prepare(level, ownership, publishedHouseRooms, plan, PreparationLimits.DEFAULT);
    }

    public static MatchPortalStateController prepare(ServerLevel level, RoomOwnership ownership,
            Set<AcousticRoomId> publishedHouseRooms, MatchPortalGeometryValidator.Plan plan, PreparationLimits limits) {
        return new MatchPortalStateController(level, ownership, publishedHouseRooms, plan, true, limits);
    }

    private MatchPortalStateController(ServerLevel level, RoomOwnership ownership, Set<AcousticRoomId> publishedHouseRooms,
            MatchPortalGeometryValidator.Plan plan, boolean preparing, PreparationLimits limits) {
        this.level = level;
        this.preparing = preparing;
        this.limits = limits;
        for (var entrance : plan.entrances()) {
            var portal = entrance.portal();
            var connected = entrance.connected();
            var inside = entrance.interior();
            var outside = entrance.exterior();
            if (connected.size() != 2 || inside == null || outside == null || inside.equals(outside)
                    || portal.kind() != net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind.TRAPDOOR && !publishedHouseRooms.contains(inside)) {
                net.methanium.veiled.Veiled.LOGGER.warn(
                    "Cannot protect entrance: position={}, kind={}, half={}, face={}, connectedRooms={}, owners={}",
                    portal.position().toShortString(), portal.kind(), portal.doorHalf(), portal.referenceFace(),
                    connected, ownership.owners());
                throw new IllegalStateException("Invalid published owned entrance at " + portal.position());
            }
            entrances.put(portal.position(), portal);
            if (!preparing && available(portal.position())) capturePublished(portal);
        }
        for (var portal : java.util.List.copyOf(entrances.values())) {
            BlockPos base = portal.kind() == net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind.DOOR
                && portal.doorHalf() == DoubleBlockHalf.UPPER ? portal.position().below() : portal.position();
            var cells = portal.kind() == net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind.DOOR
                ? java.util.List.of(base, base.above()) : java.util.List.of(base);
            units.putIfAbsent(base, cells);
            for (var cell : cells) {
                unitByCell.put(cell, base);
                unitsByChunk.computeIfAbsent(net.minecraft.world.level.ChunkPos.pack(cell.getX() >> 4, cell.getZ() >> 4),
                    ignored -> new java.util.HashSet<>()).add(base);
                if (!entrances.containsKey(cell)) {
                    entrances.put(cell, new PortalDescriptor(cell, portal.kind(), portal.referenceFace(), portal.medium(),
                        cell.equals(base) ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER, portal.classification(), portal.closedPanelFace()));
                }
            }
        }
        entrancePositions = Set.copyOf(entrances.keySet());
        repairs = new PortalRepairQueue<>(units.keySet().stream().sorted(java.util.Comparator.comparingLong(BlockPos::asLong)).toList());
        preparation = preparing ? entrances.entrySet().iterator() : java.util.Collections.emptyIterator();
        if (ACTIVE.putIfAbsent(level, this) != null) throw new IllegalStateException("World already owns portal locks");
        net.methanium.veiled.Veiled.LOGGER.info("Registered {} protected portal cells in {}", entrances.size(), level.dimension().identifier());
    }

    public boolean prepareStep() { return prepareStep(limits.portalUnitsPerTick()); }

    public boolean prepareStep(int allowance) {
        if (!preparing || released || allowance < 1) throw new IllegalStateException("Portal preparation is unavailable");
        preparationSliceTick = level.getServer().getTickCount();
        var slice = new PortalSlice(allowance, limits.portalNanosPerTick());
        while (preparationCell != null || preparation.hasNext()) {
            if (!slice.take()) return false;
            if (preparationCell == null) preparationCell = preparation.next();
            var portal = preparationCell.getValue();
            if (!available(portal.position())) return false;
            capturePublished(portal);
            preparationCell = null;
        }
        if (locked) repairs.advance(slice.remaining, 0, slice::take, this::repairUnit);
        return readyForAdoption();
    }

    private void capturePublished(PortalDescriptor portal) {
        var state = level.getBlockState(portal.position());
        if (AcousticClassifier.portalKind(state) != portal.kind())
            throw new IllegalStateException("Published entrance is missing at " + portal.position());
        initialStates.put(portal.position(), state);
    }

    public long preparationCompleted() { return initialStates.size() + (long) verifiedUnits.size(); }
    public long preparationTotal() { return entrances.size() + (locked ? (long) units.size() : 0); }

    public boolean readyForAdoption() {
        return !released && preparationCell == null && !preparation.hasNext()
            && (!locked || verifiedUnits.size() == units.size());
    }

    public void adoptPrepared() {
        if (!preparing || !readyForAdoption()) throw new IllegalStateException("Portal preparation is incomplete");
        preparing = false;
    }

    public void synchronize(MatchPhase phase) {
        if (released) return;
        if (this.phase == MatchPhase.FREE_DAY && phase != MatchPhase.FREE_DAY) clearBreaches();
        boolean night = phase == MatchPhase.STARTING || phase == MatchPhase.NIGHT_SELECTION || phase == MatchPhase.NIGHT_RESOLUTION;
        boolean entering = night && !locked;
        boolean leaving = !night && locked;
        if (entering) {
            boundaryStates = new HashMap<>();
            verifiedUnits = new java.util.HashSet<>();
            locked = true;
            repairs.changedAll();
        } else {
            locked = night;
            if (leaving) {
                boundaryStates = new HashMap<>();
                verifiedUnits = new java.util.HashSet<>();
                repairs.clear();
            }
        }
        this.phase = phase;
    }

    private boolean available(BlockPos position) {
        return level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4) != null;
    }

    private BlockState targetState(PortalDescriptor portal) {
        var state = level.getBlockState(portal.position());
        initialStates.putIfAbsent(portal.position(), state);
        if (maintained.contains(portal.position()) && (AcousticClassifier.portalKind(state) != portal.kind()
                || state.getBlock() instanceof DoorBlock && (!DoorGeometry.closesBoundaryAxis(state, portal.referenceFace())
                    || DoorGeometry.closedPanelFace(state) != portal.closedPanelFace()
                    || state.getValue(DoorBlock.HALF) != portal.doorHalf()))) state = initialStates.get(portal.position());
        if (AcousticClassifier.portalKind(state) != portal.kind())
            throw new IllegalStateException("Published entrance is missing at " + portal.position());
        state = switch (portal.kind()) {
            case DOOR -> closedDoorState(state, portal);
            case TRAPDOOR -> TrapdoorGeometry.boundaryState(state, portal.referenceFace())
                .setValue(BlockStateProperties.WATERLOGGED, portal.medium() == AcousticMedium.WATER);
            case FENCE_GATE -> state.setValue(BlockStateProperties.OPEN, false);
        };
        return state.setValue(BlockStateProperties.POWERED, false);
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

    public long policyRevision() { return policyRevision; }

    public static MatchPortalStateController in(ServerLevel level) {
        return ACTIVE.get(level);
    }

    public boolean isWedged(BlockPos cell) {
        return !wedges.isEmpty() && (wedges.containsKey(cell) || wedges.containsKey(cell.below()));
    }

    public boolean holdsWedge(BlockPos cell) {
        if (wedges.isEmpty()) return false;
        if (wedges.containsKey(cell)) return wedgeHoldsAt(cell, phase);

        var base = cell.below();
        return wedges.containsKey(base) && wedgeHoldsAt(base, phase);
    }

    private boolean wedgeHoldsAt(BlockPos base, MatchPhase phase) {
        return phase == MatchPhase.FREE_DAY || doorDescriptor(base) == null;
    }

    public Direction wedgeFace(ServerPlayer player, BlockHitResult hit) {
        if (released || preparing || locked || phase != MatchPhase.FREE_DAY || player.level() != level
                || player.isSpectator()) return null;

        var base = hit.getBlockPos();
        if (!available(base) || !available(base.above())) return null;
        var lower = level.getBlockState(base);
        var upper = level.getBlockState(base.above());
        if (!(lower.getBlock() instanceof DoorBlock) || lower.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                || upper != lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER)) return null;

        var panel = DoorGeometry.panelGeometry(lower, false);
        var inside = panel.face().getOpposite();
        if (hit.getDirection() != inside) return null;

        return DoorSpaceResolver.classify(player.getBoundingBox(), base, panel.face(), panel.bounds()) == DoorSide.INTERIOR
            ? inside : null;
    }

    public boolean installWedge(ServerPlayer player, BlockHitResult hit, UUID item) {
        var base = hit.getBlockPos().immutable();
        var face = wedgeFace(player, hit);
        if (face == null || breachedDoors.contains(base) || wedges.containsKey(base)) return false;

        var lower = level.getBlockState(base);
        var upper = level.getBlockState(base.above());
        var bounds = DoorGeometry.panelGeometry(lower, false).bounds().move(base);
        var center = bounds.getCenter();
        var point = new Vec3(switch (face) {
            case WEST -> bounds.minX;
            case EAST -> bounds.maxX;
            default -> center.x;
        }, base.getY(), switch (face) {
            case NORTH -> bounds.minZ;
            case SOUTH -> bounds.maxZ;
            default -> center.z;
        });

        long revision = Math.incrementExact(policyRevision);
        var display = spawnWedge(point, face);
        if (display == null) return false;

        wedges.put(base, new Wedge(item, lower, upper, display));
        policyRevision = revision;
        return true;
    }

    private MountedDeviceEntity spawnWedge(Vec3 point, Direction face) {
        if (!available(BlockPos.containing(point))) return null;

        var display = MountedDeviceEntity.createWedge(level, point, face);
        var bounds = display.getBoundingBox();
        boolean added = false;
        try {
            if (!level.getWorldBorder().isWithinBounds(bounds)) return null;

            var min = BlockPos.containing(bounds.minX, bounds.minY, bounds.minZ);
            var max = BlockPos.containing(bounds.maxX, bounds.maxY, bounds.maxZ);
            for (var cell : BlockPos.betweenClosed(min, max)) {
                if (!level.isInWorldBounds(cell) || !available(cell)) return null;
            }

            var boxes = display.modelBoxes();
            if (boxes.stream().anyMatch(box -> level.getBlockCollisions(null, box).iterator().hasNext())
                    || !level.getEntitiesOfClass(MountedDeviceEntity.class, bounds,
                        entity -> entity.modelBoxes().stream().anyMatch(part -> boxes.stream().anyMatch(part::intersects))).isEmpty()) {
                return null;
            }

            added = level.addFreshEntity(display);
            return added ? display : null;
        } finally {
            if (!added) display.discard();
        }
    }

    public WedgePickup targetWedge(ServerPlayer player, MountedDeviceEntity entity, Vec3 clicked) {
        if (released || locked || phase != MatchPhase.FREE_DAY || !entity.isTargetedBy(player, clicked)) return null;

        for (var entry : wedges.entrySet()) {
            var wedge = entry.getValue();
            if (wedge.display() == entity) return new WedgePickup(entry.getKey(), wedge.item());
        }
        return null;
    }

    public boolean removeWedge(BlockPos base, UUID item) {
        var wedge = wedges.get(base);
        if (released || locked || phase != MatchPhase.FREE_DAY || wedge == null || !wedge.item().equals(item)) return false;
        long revision = Math.incrementExact(policyRevision);
        wedge.display().discard();
        wedges.remove(base);
        policyRevision = revision;
        return true;
    }

    public boolean isBreached(BlockPos position) {
        if (!(level.getBlockState(position).getBlock() instanceof DoorBlock)) return false;
        BlockPos base = normalizeDoor(position);
        return breachedDoors.contains(base);
    }

    public boolean breach(BlockPos position) {
        if (phase != MatchPhase.FREE_DAY || locked) return false;
        BlockPos base = normalizeDoor(position);
        if (doorDescriptor(base) == null || isWedged(base)) return false;
        if (!breachedDoors.add(base)) return false;
        policyRevision = Math.incrementExact(policyRevision);
        return true;
    }

    public boolean mayOperate(ServerPlayer player, BlockPos position, MatchPortalAccessService access) {
        return mayOperate(player, position, player.position(), access);
    }

    public boolean mayOperate(ServerPlayer player, BlockPos position, net.minecraft.world.phys.Vec3 openingPosition,
            MatchPortalAccessService access) {
        if (locked || phase != MatchPhase.FREE_DAY && phase != MatchPhase.RETURN_HOME) return false;
        if (holdsWedge(position)) return false;
        if (phase == MatchPhase.RETURN_HOME) return access.mayOperate(player, position, openingPosition);
        if (isBreached(position)) return true;
        if (player == temporaryBypassPlayer && level.getBlockState(position).getBlock() instanceof DoorBlock
                && normalizeDoor(position).equals(temporaryBypassDoor)) return true;
        return access.mayOperate(player, position, openingPosition);
    }

    public boolean openOnceWithBypass(ServerPlayer player, BlockPos position, MatchPortalAccessService access) {
        if (locked || phase != MatchPhase.FREE_DAY || isWedged(position) || doorDescriptor(normalizeDoor(position)) == null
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
        return controller == null || !controller.locked ? Set.of() : controller.entrancePositions;
    }

    public static void administrativeChange(ServerLevel level, BlockPos pos) {
        var controller = ACTIVE.get(level);
        if (controller == null || !controller.entrances.containsKey(pos)) return;
        controller.maintained.add(pos.immutable());
        committedChange(level, pos);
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
        var controller = ACTIVE.get(level);
        if (controller == null) return true;
        if (controller.isWedged(pos) && !state.equals(level.getBlockState(pos)) && !state.equals(controller.authorizedChanges.get(pos))) return false;
        if (!controller.entrances.containsKey(pos)) return true;
        if (controller.preparing && !state.equals(level.getBlockState(pos))
                && !state.equals(controller.authorizedChanges.get(pos))) return false;
        if (net.methanium.veiled.server.observer.ObserverMaintenancePolicy.authorizedActor(level) != null) {
            controller.captureInitial(pos);
            return true;
        }
        var current = level.getBlockState(pos);
        if (state.equals(current)) return true;
        if (state.equals(controller.authorizedChanges.get(pos))) {
            controller.captureInitial(pos);
            return true;
        }
        if (controller.locked || controller.phase == MatchPhase.FREE_DAY) return false;
        return preservesDoorGeometry(current, state);
    }

    private void captureInitial(BlockPos cell) {
        var unit = unitByCell.get(cell);
        for (var member : units.get(unit)) {
            if (available(member)) initialStates.putIfAbsent(member, level.getBlockState(member));
        }
    }

    private static boolean preservesDoorGeometry(BlockState current, BlockState replacement) {
        if (!(current.getBlock() instanceof DoorBlock)) return true;
        return replacement.getBlock() == current.getBlock()
            && replacement.getValue(DoorBlock.FACING) == current.getValue(DoorBlock.FACING)
            && replacement.getValue(DoorBlock.HINGE) == current.getValue(DoorBlock.HINGE)
            && replacement.getValue(DoorBlock.HALF) == current.getValue(DoorBlock.HALF);
    }

    public void reconcilePhysicalStates() {
        if (released || preparationSliceTick == level.getServer().getTickCount()) return;

        var slice = new PortalSlice(limits.portalUnitsPerTick(), limits.portalNanosPerTick());
        if (locked && !units.isEmpty() && !wedges.isEmpty()) wedgeFirst = !wedgeFirst;

        if (wedgeFirst) reconcileWedges(slice);
        if (locked) repairs.advance(slice.remaining, Math.min(4, slice.remaining), slice::take, this::repairUnit);
        if (!wedgeFirst) reconcileWedges(slice);
    }

    private static final class PortalSlice {
        private final long started = System.nanoTime();
        private final long nanos;
        private int remaining;
        private boolean startedWork;

        PortalSlice(int units, long nanos) {
            remaining = units;
            this.nanos = nanos;
        }

        boolean take() {
            if (remaining == 0 || startedWork && System.nanoTime() - started >= nanos) return false;
            startedWork = true;
            remaining--;
            return true;
        }
    }

    private void reconcileWedges(PortalSlice slice) {
        int available = locked && !units.isEmpty() ? Math.min(wedges.size(), WEDGE_UNITS_PER_SLICE) : wedges.size();
        for (int inspected = 0; inspected < available && slice.take(); inspected++) {
            var entry = wedges.firstEntry();
            PerformanceRegistry.shared.add(PerformanceCounter.PORTAL_REPAIR_UNITS_EXAMINED, 1);
            var wedge = reconcileWedge(entry.getKey(), entry.getValue());
            if (released) {
                if (!wedge.display().isRemoved()) wedge.display().discard();
                return;
            }
            wedges.putLast(entry.getKey(), wedge);
        }
    }

    private Wedge reconcileWedge(BlockPos base, Wedge wedge) {
        if (!wedgeHoldsAt(base, phase)) {
            if (!wedge.display().isRemoved()) wedge.display().discard();
            return wedge;
        }
        if (!available(base) || !available(base.above())) return wedge;

        if (level.getBlockState(base) != wedge.lower() || level.getBlockState(base.above()) != wedge.upper()) {
            writeStates(Map.of(base, wedge.lower(), base.above(), wedge.upper()));
        }
        if (released || !wedge.display().isRemoved()) return wedge;

        var replacement = spawnWedge(wedge.display().position(), wedge.display().face());
        return replacement == null ? wedge : new Wedge(wedge.item(), wedge.lower(), wedge.upper(), replacement);
    }

    public boolean physicallySettled(BlockPos cell) {
        BlockPos unit = unitByCell.get(cell);
        return !released && (!locked || unit != null && verifiedUnits.contains(unit));
    }

    private boolean repairUnit(BlockPos unit) {
        if (released || !locked) return true;
        PerformanceRegistry.shared.add(PerformanceCounter.PORTAL_REPAIR_UNITS_EXAMINED, 1);
        var cells = units.get(unit);
        if (cells.stream().anyMatch(cell -> !available(cell))) {
            verifiedUnits.remove(unit);
            cells.forEach(boundaryStates::remove);
            return !preparing;
        }
        var targets = new HashMap<BlockPos, BlockState>();
        for (var cell : cells) {
            var target = boundaryStates.get(cell);
            if (target == null) target = targetState(entrances.get(cell));
            targets.put(cell, target);
        }
        boundaryStates.putAll(targets);
        boolean verified = writeStates(targets);
        if (released) return true;
        if (verified) verifiedUnits.add(unit);
        else verifiedUnits.remove(unit);
        return verified;
    }

    private boolean writeStates(Map<BlockPos, BlockState> targets) {
        var previous = authorizedChanges;
        authorizedChanges = Map.copyOf(targets);
        boolean written = true;
        boolean changed = false;
        try {
            for (var entry : targets.entrySet()) {
                var cell = entry.getKey();
                var target = entry.getValue();
                if (!level.getBlockState(cell).equals(target)) {
                    initialStates.putIfAbsent(cell, level.getBlockState(cell));
                    if (level.setBlock(cell, target, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE)) changed = true;
                    else written = false;
                    if (released) return true;
                }
            }
        } finally {
            authorizedChanges = released ? Map.of() : previous;
            if (changed) PerformanceRegistry.shared.add(PerformanceCounter.PORTAL_REPAIR_UNITS_CHANGED, 1);
        }
        return written && targets.entrySet().stream()
            .allMatch(entry -> level.getBlockState(entry.getKey()).equals(entry.getValue()));
    }

    public static void committedChange(ServerLevel level, BlockPos cell) {
        var controller = ACTIVE.get(level);
        if (controller == null || controller.released) return;
        BlockPos unit = controller.unitByCell.get(cell);
        if (unit == null) return;
        controller.verifiedUnits.remove(unit);
        controller.repairs.changed(unit);
    }

    public static void chunkChanged(ServerLevel level, int x, int z, boolean loaded) {
        var controller = ACTIVE.get(level);
        if (controller == null || controller.released) return;
        for (var unit : controller.unitsByChunk.getOrDefault(net.minecraft.world.level.ChunkPos.pack(x, z), Set.of())) {
            controller.verifiedUnits.remove(unit);
            if (loaded) controller.repairs.changed(unit);
            else {
                controller.repairs.unavailable(unit);
                controller.units.get(unit).forEach(controller.boundaryStates::remove);
            }
        }
    }

    public void release() {
        released = true;
        repairs.clear();
        verifiedUnits.clear();
        units.clear();
        unitByCell.clear();
        unitsByChunk.clear();
        locked = false;
        phase = null;
        ACTIVE.remove(level, this);
        entrances.clear();
        boundaryStates.clear();
        initialStates.clear();
        maintained.clear();
        wedges.values().forEach(wedge -> wedge.display().discard());
        wedges.clear();
        clearBreaches();
        authorizedChanges = Map.of();
        temporaryBypassPlayer = null;
        temporaryBypassDoor = null;
    }

    private void clearBreaches() {
        if (breachedDoors.isEmpty()) return;
        breachedDoors.clear();
        policyRevision = Math.incrementExact(policyRevision);
    }
}
