package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCodec;

import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;

class AcousticTopologyCodecTest {
    @Test void trailingBytesAndTruncatedArtifactsAreRejected() throws Exception {
        var output = new ByteArrayOutputStream();
        AcousticTopologyCodec.write(output, topology());
        byte[] valid = output.toByteArray();
        byte[] trailing = java.util.Arrays.copyOf(valid, valid.length + 1);
        assertThrows(IOException.class, () -> AcousticTopologyCodec.read(new ByteArrayInputStream(trailing)));
        for (int length = 0; length < valid.length; length++) {
            byte[] truncated = java.util.Arrays.copyOf(valid, length);
            assertThrows(IOException.class, () -> AcousticTopologyCodec.read(new ByteArrayInputStream(truncated)));
        }
    }
    @Test void requiredNavigationCapabilitySurvivesArtifactDecoding() throws Exception {
        var bytes = new ByteArrayOutputStream();
        AcousticTopologyCodec.write(bytes, topology().requiringNavigation());
        var decoded = AcousticTopologyCodec.read(new ByteArrayInputStream(bytes.toByteArray()));
        assertTrue(decoded.requiresNavigation());
        assertNull(decoded.navigation(), "The separate graph artifact must still be loaded and validated");
    }
    private static AcousticTopology topology() {
        var grid = new AcousticGrid(-2, 5, -1, 1, 0, 0);
        for (int x = -2; x <= 5; x++) grid.set(grid.index(x, 0, 0), AcousticCellType.AIR);
        grid.set(grid.index(-1, 0, 0), AcousticCellType.WATER);
        grid.set(grid.index(0, 0, 0), AcousticCellType.ROOM_BORDER);
        var portals = List.of(new PortalDescriptor(new BlockPos(1, 0, 0), PortalKind.DOOR, net.minecraft.core.Direction.EAST, AcousticMedium.AIR),
            new PortalDescriptor(new BlockPos(2, 0, 0), PortalKind.FENCE_GATE, net.minecraft.core.Direction.NORTH, AcousticMedium.AIR),
            new PortalDescriptor(new BlockPos(3, 0, 0), PortalKind.TRAPDOOR, net.minecraft.core.Direction.DOWN, AcousticMedium.WATER));
        for (var portal : portals) grid.set(grid.index(portal.position()), AcousticCellType.PORTAL);
        return AcousticTestGrid.topology(grid, portals);
    }

    @Test void roundTripPreservesCellsRoomsBoundsBordersAndPortalKinds() throws Exception {
        var original = topology();
        var bytes = new ByteArrayOutputStream();
        AcousticTopologyCodec.write(bytes, original);
        var decoded = AcousticTopologyCodec.read(new ByteArrayInputStream(bytes.toByteArray()));
        var grid = original.grid();
        assertEquals(grid.minX(), decoded.grid().minX());
        assertEquals(grid.minY(), decoded.grid().minY());
        assertEquals(grid.minZ(), decoded.grid().minZ());
        assertEquals(grid.cellCount(), decoded.grid().cellCount());
        for (int i = 0; i < grid.cellCount(); i++) {
            assertEquals(grid.typeAt(i), decoded.grid().typeAt(i));
            assertEquals(original.nightRooms().roomAtIndex(i), decoded.nightRooms().roomAtIndex(i));
        }
        assertEquals(original.roomBorderPositions(), decoded.roomBorderPositions());
        assertEquals(original.portals(), decoded.portals());
        assertThrows(IllegalStateException.class, () -> decoded.grid().set(0, AcousticCellType.AIR));
    }

    @Test void previousBoundaryInferenceFormatIsRejected() throws Exception {
        var output = new ByteArrayOutputStream();
        AcousticTopologyCodec.write(output, topology());
        var input = new DataInputStream(new ByteArrayInputStream(output.toByteArray()));
        String magic = input.readUTF();
        input.readInt();
        byte[] remaining = input.readAllBytes();
        var old = new ByteArrayOutputStream();
        var data = new DataOutputStream(old);
        data.writeUTF(magic);
        data.writeInt(9);
        data.write(remaining);
        data.flush();
        assertThrows(IOException.class, () -> AcousticTopologyCodec.read(new ByteArrayInputStream(old.toByteArray())));
    }

    @Test void corruptHeadersLengthsKindsAndTruncationAreRejected() throws Exception {
        for (String problem : List.of("magic", "version", "legacy", "version2", "version3", "cells", "rooms", "borders", "kind", "encoding", "direction", "vertical", "medium", "water", "membership")) {
            var bytes = new ByteArrayOutputStream();
            var data = new DataOutputStream(bytes);
            data.writeUTF(problem.equals("magic") ? "OTHER" : "VEILED_ACOUSTICS");
            data.writeInt(problem.equals("version") ? 99 : problem.equals("legacy") ? 1
                : problem.equals("version2") ? 2 : problem.equals("version3") ? 3 : 4);
            data.writeBoolean(false);
            for (int i = 0; i < 3; i++) data.writeInt(0);
            for (int i = 0; i < 3; i++) data.writeInt(1);
            data.writeInt(problem.equals("cells") ? -1 : 1);
            data.writeByte(problem.equals("encoding") ? 99 : 4);
            data.writeInt(problem.equals("rooms") ? 0 : 1);
            data.writeInt(problem.equals("membership") ? -1 : 0);
            data.writeInt(problem.equals("borders") ? -1 : 0);
            data.writeInt(1);
            data.writeLong(0);
            data.writeUTF(problem.equals("kind") ? "UNKNOWN" : "DOOR");
            data.writeUTF(problem.equals("direction") ? "UNKNOWN" : problem.equals("vertical") ? "UP" : "NORTH");
            data.writeUTF(problem.equals("medium") ? "UNKNOWN" : problem.equals("water") ? "WATER" : "AIR");
            data.writeUTF("LOWER");
            assertThrows(IOException.class, () -> AcousticTopologyCodec.read(new ByteArrayInputStream(bytes.toByteArray())), problem);
        }
        assertThrows(IOException.class, () -> AcousticTopologyCodec.read(new ByteArrayInputStream(new byte[0])));
    }
}
