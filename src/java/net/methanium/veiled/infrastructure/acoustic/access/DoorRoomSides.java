package net.methanium.veiled.infrastructure.acoustic.access;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

public record DoorRoomSides(AcousticRoomId interior, AcousticRoomId exterior) {
    public DoorRoomSides {
        Objects.requireNonNull(interior);
        Objects.requireNonNull(exterior);
        if (interior.equals(exterior)) throw new IllegalArgumentException("Door must separate distinct rooms");
    }

    public static DoorRoomSides resolve(AcousticTopology topology, BlockPos lowerPos) {
        PortalDescriptor lower = topology.portalAt(lowerPos);
        PortalDescriptor upper = topology.portalAt(lowerPos.above());
        if (lower == null || lower.kind() != PortalKind.DOOR || lower.doorHalf() != DoubleBlockHalf.LOWER
                || upper == null || upper.kind() != PortalKind.DOOR || upper.doorHalf() != DoubleBlockHalf.UPPER
                || lower.referenceFace() != upper.referenceFace() || lower.closedPanelFace() != upper.closedPanelFace())
            throw new IllegalArgumentException("Invalid door assembly at " + lowerPos);
        SetBuilder interiors = new SetBuilder();
        SetBuilder exteriors = new SetBuilder();
        Direction exterior = lower.referenceFace();
        for (BlockPos pos : List.of(lowerPos, lowerPos.above())) {
            interiors.add(topology.nightRooms().roomAt(pos.relative(exterior.getOpposite())));
            exteriors.add(topology.nightRooms().roomAt(pos.relative(exterior)));
        }
        if (interiors.values.size() != 1 || exteriors.values.size() != 1)
            throw new IllegalArgumentException("Ambiguous door rooms at " + lowerPos);
        DoorRoomSides result = new DoorRoomSides(interiors.values.iterator().next(), exteriors.values.iterator().next());
        for (PortalDescriptor portal : List.of(lower, upper)) {
            AcousticRoomId expected = portal.closedPanelFace() == exterior ? result.interior() : result.exterior();
            if (!expected.equals(topology.nightRooms().roomAt(portal.position())))
                throw new IllegalStateException("Door free space belongs to wrong room at " + portal.position());
        }
        return result;
    }

    private static final class SetBuilder {
        private final java.util.Set<AcousticRoomId> values = new HashSet<>();
        private void add(AcousticRoomId value) { if (value != null) values.add(value); }
    }
}
