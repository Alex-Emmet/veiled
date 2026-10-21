package net.methanium.veiled.acoustic.access;

import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.acoustic.AcousticTopology;
import net.methanium.veiled.acoustic.TrapdoorGeometry;
import net.methanium.veiled.game.MatchPhase;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** Owns only the disposable match world's physical entrance states. */
public final class MatchPortalStateController {
    private static final Map<ServerLevel, MatchPortalStateController> ACTIVE = new java.util.IdentityHashMap<>();
    private final ServerLevel level;
    private final Map<BlockPos, BlockState> boundaryStates = new HashMap<>();
    private boolean locked;
    private boolean reconciling;

    public MatchPortalStateController(ServerLevel level, AcousticTopology topology, RoomOwnership ownership) {
        this.level = level;
        var rooms = new PortalRoomIndex(topology);
        for (var portal : topology.portals()) {
            var connected = rooms.rooms(portal.position());
            if (connected.size() < 2 || connected.stream().noneMatch(ownership.owners()::containsKey)) continue;
            var state = level.getBlockState(portal.position());
            if (net.methanium.veiled.acoustic.AcousticClassifier.portalKind(state) != portal.kind())
                throw new IllegalStateException("Published entrance is missing at " + portal.position());
            state = portal.kind() == net.methanium.veiled.acoustic.PortalKind.TRAPDOOR
                ? TrapdoorGeometry.boundaryState(state, portal.referenceFace()).setValue(BlockStateProperties.WATERLOGGED,
                    portal.medium() == net.methanium.veiled.acoustic.AcousticMedium.WATER)
                : state.setValue(BlockStateProperties.OPEN, false);
            boundaryStates.put(portal.position(), state.setValue(BlockStateProperties.POWERED, false));
        }
        if (ACTIVE.putIfAbsent(level, this) != null) throw new IllegalStateException("World already owns portal locks");
    }

    public void synchronize(MatchPhase phase) {
        boolean night = phase == MatchPhase.NIGHT_SELECTION || phase == MatchPhase.NIGHT_RESOLUTION;
        boolean entering = night && !locked;
        locked = night;
        if (entering) reconcilePhysicalStates();
    }

    public boolean isNightLocked(BlockPos pos) { return locked && boundaryStates.containsKey(pos); }

    /** Reject external writes before redstone or neighbor updates can briefly open a locked boundary. */
    public static boolean permitsChange(ServerLevel level, BlockPos pos, BlockState state) {
        var controller = ACTIVE.get(level);
        return controller == null || controller.reconciling || !controller.isNightLocked(pos)
            || controller.boundaryStates.get(pos).equals(state);
    }

    public void reconcilePhysicalStates() {
        if (!locked) return;
        reconciling = true;
        try {
            // Publish both door halves without neighbor callbacks observing a partially updated assembly.
            for (var entry : boundaryStates.entrySet()) {
                if (!level.getBlockState(entry.getKey()).equals(entry.getValue()))
                    level.setBlock(entry.getKey(), entry.getValue(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        } finally {
            reconciling = false;
        }
    }

    public void release() {
        locked = false;
        ACTIVE.remove(level, this);
        boundaryStates.clear();
    }
}
