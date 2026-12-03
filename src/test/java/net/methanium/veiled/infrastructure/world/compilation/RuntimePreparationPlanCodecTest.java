package net.methanium.veiled.infrastructure.world.compilation;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.boundary.BoundaryBox;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.Test;

class RuntimePreparationPlanCodecTest {
    @Test void matchesCompilerForLegacyAndIndexedBoundaries() throws Exception {
        var topology = topology();
        for (boolean indexed : List.of(false, true)) {
            var definition = definition(indexed);
            var expected = RuntimePreparationCompiler.compile(definition, topology);
            assertFalse(expected.portals().entrances().isEmpty());

            byte[] encoded = encode(expected);
            RuntimePreparationPlanCodec.validate(new ByteArrayInputStream(encoded), definition, topology, () -> {});
            var actual = RuntimePreparationPlanCodec.read(new ByteArrayInputStream(encoded), definition, topology, () -> {});

            assertEquals(expected.positions(), actual.positions());
            assertEquals(expected.portals(), actual.portals());
            if (indexed) {
                assertEquals(expected.boundary().source(), actual.boundary().source());
                assertEquals(expected.boundary().contract(), actual.boundary().contract());
                assertEquals(expected.boundary().contour(), actual.boundary().contour());
            } else {
                assertNull(actual.boundary());
            }
            assertArrayEquals(encoded, encode(actual));
            var portals = expected.portals();
            var reversed = new MatchPortalGeometryValidator.Plan(portals.entrances().reversed(), portals.protectedDoors(),
                portals.entranceChunks(), portals.entranceRooms(), portals.doorPages());
            assertArrayEquals(encoded, encode(new RuntimePreparationCompiler.Plan(expected.positions(), reversed, expected.boundary())));
        }
    }

    @Test void rejectsMalformedBytesAndMissingCompiledEntrances() throws Exception {
        var topology = topology();
        var definition = definition(false);
        var expected = RuntimePreparationCompiler.compile(definition, topology);
        byte[] encoded = encode(expected);
        byte[] truncated = Arrays.copyOf(encoded, encoded.length - 1);
        byte[] trailing = Arrays.copyOf(encoded, encoded.length + 1);
        for (byte[] bytes : List.of(truncated, trailing)) {
            assertThrows(IOException.class,
                () -> RuntimePreparationPlanCodec.read(new ByteArrayInputStream(bytes), definition, topology, () -> {}));
        }

        var empty = new MatchPortalGeometryValidator.Plan(List.of(), List.of(), Set.of(), Map.of(), Map.of());
        byte[] incomplete = encode(new RuntimePreparationCompiler.Plan(expected.positions(), empty, null));
        assertThrows(IOException.class, () -> RuntimePreparationPlanCodec.validate(
            new ByteArrayInputStream(incomplete), definition, topology, () -> {}));
    }

    @Test void persistsIndexedPolygonAndRejectsAnIncompleteDecompositionAtAdmission() throws Exception {
        var polygon = new PolygonArea(List.of(new MapPoint(-3, -3), new MapPoint(10, -3), new MapPoint(10, 10),
            new MapPoint(8, 10), new MapPoint(8, 4), new MapPoint(6, 4), new MapPoint(6, 10), new MapPoint(-3, 10)));
        var definition = definition(true, polygon);
        var topology = topology();
        var expected = RuntimePreparationCompiler.compile(definition, topology);
        byte[] encoded = encode(expected);
        var restored = RuntimePreparationPlanCodec.validate(new ByteArrayInputStream(encoded), definition, topology, () -> {});
        assertArrayEquals(encoded, encode(restored));
        assertFalse(restored.boundary().contains(new BoundaryBox(7, 5, 8, 6)));

        int solidCountOffset = 2 * Integer.BYTES + Byte.BYTES;
        int solidsOffset = solidCountOffset + Integer.BYTES;
        int count = ByteBuffer.wrap(encoded).getInt(solidCountOffset);
        assertEquals(1, count);
        int solidBytes = 4 * Double.BYTES;
        byte[] missingSolid = new byte[encoded.length - solidBytes];
        System.arraycopy(encoded, 0, missingSolid, 0, solidCountOffset);
        System.arraycopy(encoded, solidsOffset + solidBytes, missingSolid, solidsOffset, encoded.length - solidsOffset - solidBytes);
        assertThrows(IOException.class, () -> RuntimePreparationPlanCodec.validate(
            new ByteArrayInputStream(missingSolid), definition, topology, () -> {}));

        ByteBuffer.wrap(encoded).putInt(solidCountOffset, Integer.MAX_VALUE);
        assertThrows(IOException.class,
            () -> RuntimePreparationPlanCodec.read(new ByteArrayInputStream(encoded), definition, topology, () -> {}));
    }

    private static byte[] encode(RuntimePreparationCompiler.Plan plan) throws IOException {
        var output = new ByteArrayOutputStream();
        RuntimePreparationPlanCodec.write(output, plan);
        return output.toByteArray();
    }

    private static MapDefinition definition(boolean indexed) {
        return definition(indexed, new CircularPlayArea(0, 0, 5));
    }

    private static MapDefinition definition(boolean indexed, PlayArea playArea) {
        var house = new PositionRegion(0.5, 0, 0.5, 0, 0, 1);
        var legacy = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "entrance", "Entrance", "test",
            playArea, house, List.of(new PlayerSlot(house, house)), List.of(house), GameConfigs.standard(), 1);
        return indexed ? new MapDefinition(legacy.schemaVersion(), legacy.id(), legacy.displayName(), legacy.worldTemplateId(),
            legacy.playArea(), legacy.verticalBounds(), legacy.daySpawn(), legacy.playerSlots(), legacy.executionPositions(),
            legacy.gameDefaults(), legacy.revision(), legacy.meetingArea(), legacy.cartography(), legacy.artifactRevision(),
            legacy.kind(), legacy.spatial(), legacy.panorama(), legacy.paths(), BoundaryGeometryContract.V2.compilerVersion()) : legacy;
    }

    private static AcousticTopology topology() {
        var grid = new AcousticGrid(-1, 3, -1, 2, -1, 1);
        var door = BlockPos.ZERO.east();
        for (int height = 0; height < 2; height++) {
            var cell = door.above(height);
            AcousticTestGrid.set(grid, cell, AcousticCellType.PORTAL);
            AcousticTestGrid.set(grid, cell.west(), AcousticCellType.AIR);
            AcousticTestGrid.set(grid, cell.east(), AcousticCellType.AIR);
        }
        return AcousticTestGrid.topology(grid, List.of(
            new PortalDescriptor(door, PortalKind.DOOR, Direction.EAST, AcousticMedium.AIR, DoubleBlockHalf.LOWER),
            new PortalDescriptor(door.above(), PortalKind.DOOR, Direction.EAST, AcousticMedium.AIR, DoubleBlockHalf.UPPER)));
    }
}
