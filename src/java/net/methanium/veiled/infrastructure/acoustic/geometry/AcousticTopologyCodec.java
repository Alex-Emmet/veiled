package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;


import java.io.*;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class AcousticTopologyCodec {
    private static final String MAGIC = "VEILED_ACOUSTICS";
    public static final int FORMAT_VERSION = 11;
    public static final String SEMANTICS = "acoustic-topology-v1";
    static final int MAX_CELLS = 64 * 1024 * 1024;

    private AcousticTopologyCodec() {}

    public static boolean hasHeader(DataInputStream input) throws IOException {
        return MAGIC.equals(input.readUTF()) && input.readInt() == FORMAT_VERSION;
    }

    public static void write(OutputStream output, AcousticTopology topology) throws IOException {
        var data = new DataOutputStream(new BufferedOutputStream(output));
        var grid = topology.grid();
        if (grid.cellCount() > MAX_CELLS)
            throw new InvalidAcousticArtifactException("Acoustic artifact exceeds maximum decoded cell count");
        data.writeUTF(MAGIC);
        data.writeInt(FORMAT_VERSION);
        data.writeBoolean(topology.requiresNavigation());
        data.writeBoolean(topology.requiresMatchTemplate());
        data.writeInt(grid.minX());
        data.writeInt(grid.minY());
        data.writeInt(grid.minZ());
        data.writeInt(grid.sizeX());
        data.writeInt(grid.sizeY());
        data.writeInt(grid.sizeZ());
        data.writeInt(grid.cellCount());
        grid.writeEncodedCells(data);
        data.writeInt(grid.cellCount());
        topology.nightRooms().writeRooms(data);
        data.writeInt(topology.roomBorderPositions().size());
        for (var border : topology.roomBorderPositions()) data.writeLong(border.asLong());
        data.writeInt(topology.portals().size());
        for (var portal : topology.portals()) {
            data.writeLong(portal.position().asLong());
            data.writeUTF(portal.kind().name());
            data.writeUTF(portal.referenceFace().name());
            data.writeUTF(portal.medium().name());
            data.writeUTF(portal.doorHalf() == null ? "" : portal.doorHalf().name());
            data.writeUTF(portal.classification().name());
            data.writeUTF(portal.closedPanelFace() == null ? "" : portal.closedPanelFace().name());
        }
        data.flush();
    }

    public static AcousticTopology read(InputStream input) throws IOException {
        return read(input, () -> {});
    }

    public static AcousticTopology read(InputStream input, Runnable checkpoint) throws IOException {
        var data = new DataInputStream(new BufferedInputStream(input));
        try {
            checkpoint.run();
            if (!MAGIC.equals(data.readUTF())) throw new InvalidAcousticArtifactException("Incorrect acoustic artifact magic");
            int version = data.readInt();
            if (version != FORMAT_VERSION)
                throw new InvalidAcousticArtifactException("Unsupported acoustic artifact version. Reopen and publish the map to rebuild its acoustics.");
            boolean navigationRequired = data.readBoolean();
            boolean matchTemplateRequired = data.readBoolean();
            int minX = data.readInt(), minY = data.readInt(), minZ = data.readInt();
            int sizeX = data.readInt(), sizeY = data.readInt(), sizeZ = data.readInt();
            if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) throw new InvalidAcousticArtifactException("Invalid acoustic bounds");
            int count = Math.multiplyExact(Math.multiplyExact(sizeX, sizeY), sizeZ);
            if (count > MAX_CELLS) throw new InvalidAcousticArtifactException("Acoustic artifact exceeds maximum decoded cell count");
            if (data.readInt() != count) throw new InvalidAcousticArtifactException("Acoustic cell count mismatch");
            // Read incrementally so a truncated file cannot allocate its claimed volume up front.
            byte[] cells = data.readNBytes(count);
            if (cells.length != count) throw new EOFException("Truncated acoustic cells");
            var grid = AcousticGrid.fromOwnedValidated(minX, minY, minZ, sizeX, sizeY, sizeZ, cells, checkpoint);
            if (data.readInt() != count) throw new InvalidAcousticArtifactException("Acoustic room count mismatch");
            int[] rooms = new int[count];
            for (int i = 0; i < count; i++) {
                if ((i & 4095) == 0) checkpoint.run();
                rooms[i] = data.readInt();
            }
            int borderCount = readLength(data, count);
            var borders = new ArrayList<BlockPos>();
            for (int i = 0; i < borderCount; i++) {
                if ((i & 4095) == 0) checkpoint.run();
                var border = BlockPos.of(data.readLong());
                if (grid.typeAt(border) != AcousticCellType.ROOM_BORDER) throw new InvalidAcousticArtifactException("Invalid acoustic border");
                borders.add(border);
            }
            int portalCount = readLength(data, count);
            var portals = new ArrayList<PortalDescriptor>();
            for (int i = 0; i < portalCount; i++) {
                if ((i & 4095) == 0) checkpoint.run();
                var pos = BlockPos.of(data.readLong());
                var kind = PortalKind.valueOf(data.readUTF());
                var face = Direction.valueOf(data.readUTF());
                var medium = AcousticMedium.valueOf(data.readUTF());
                var half = data.readUTF();
                var classification = PortalDescriptor.Classification.valueOf(data.readUTF());
                String physicalFaceName = data.readUTF();
                Direction physicalFace = physicalFaceName.isEmpty() ? null : Direction.valueOf(physicalFaceName);
                if (grid.typeAt(pos) != AcousticCellType.PORTAL) throw new InvalidAcousticArtifactException("Invalid acoustic portal");
                portals.add(new PortalDescriptor(pos, kind, face, medium, half.isEmpty() ? null
                    : net.minecraft.world.level.block.state.properties.DoubleBlockHalf.valueOf(half), classification, physicalFace));
            }
            var topology = new AcousticTopology(grid, NightRoomIndex.fromOwnedValidated(grid, rooms, checkpoint), borders, portals, checkpoint);
            for (int i = 0; i < count; i++) {
                if ((i & 4095) == 0) checkpoint.run();
                if (grid.typeAt(i) == AcousticCellType.PORTAL
                        && topology.portalAt(new BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i))) == null)
                    throw new InvalidAcousticArtifactException("Missing acoustic portal geometry");
            }
            topology.publishedGeometry().validateRooms(topology.nightRooms(), checkpoint);
            if (navigationRequired) topology = topology.requiringNavigation();
            if (data.read() != -1) throw new InvalidAcousticArtifactException("Trailing acoustic data");
            return matchTemplateRequired ? topology.requiringMatchTemplate() : topology;
        } catch (EOFException | UTFDataFormatException | IllegalArgumentException | ArithmeticException failure) {
            throw new InvalidAcousticArtifactException("Invalid acoustic topology", failure);
        }
    }

    private static int readLength(DataInputStream data, int maximum) throws IOException {
        int length = data.readInt();
        if (length < 0 || length > maximum) throw new InvalidAcousticArtifactException("Invalid acoustic array length");
        return length;
    }
}
