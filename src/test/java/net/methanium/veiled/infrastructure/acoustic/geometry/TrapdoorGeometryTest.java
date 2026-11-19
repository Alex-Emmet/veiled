package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.TrapdoorGeometry;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.properties.Half;

class TrapdoorGeometryTest {
    @BeforeAll static void bootstrap() { AcousticClassifierTest.loadActualClassificationTags(); }

    @Test void everyStateMatchesTheActualMinecraftShape() {
        for (boolean open : new boolean[]{false, true}) for (var half : Half.values()) {
            for (var facing : Direction.Plane.HORIZONTAL) {
                var state = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, open)
                    .setValue(TrapDoorBlock.HALF, half).setValue(TrapDoorBlock.FACING, facing);
                var face = TrapdoorGeometry.blockedFace(state);
                var bounds = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).bounds();
                var axis = face.getAxis();
                if (face.getAxisDirection() == Direction.AxisDirection.POSITIVE) {
                    assertEquals(13.0 / 16, bounds.min(axis), state.toString());
                    assertEquals(1, bounds.max(axis));
                } else {
                    assertEquals(0, bounds.min(axis));
                    assertEquals(3.0 / 16, bounds.max(axis), state.toString());
                }
                for (var direction : Direction.values())
                    assertEquals(direction == face, TrapdoorGeometry.blockedFaces(state).blocks(direction));
                assertEquals(AcousticMedium.AIR, TrapdoorGeometry.medium(state));
                assertEquals(AcousticMedium.WATER, TrapdoorGeometry.medium(state.setValue(TrapDoorBlock.WATERLOGGED, true)));
                var captured = PortalDescriptor.capture(BlockPos.ZERO, state);
                assertEquals(face, captured.referenceFace());
                assertEquals(PortalKind.TRAPDOOR, captured.kind());
            }
        }
    }
}
