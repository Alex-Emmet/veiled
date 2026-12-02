package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.nio.ByteBuffer;
import java.util.ArrayList;

final class AcousticPageCodec {
    private static final AcousticCellType[] CELL_TYPES = {
        AcousticCellType.SOLID, AcousticCellType.AIR, AcousticCellType.WATER, AcousticCellType.ROOM_BORDER, AcousticCellType.PORTAL
    };
    private static final Direction[] DIRECTIONS = {
        Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
    };
    private static final PortalKind[] KINDS = {PortalKind.DOOR, PortalKind.FENCE_GATE, PortalKind.TRAPDOOR};
    private static final AcousticMedium[] MEDIA = {AcousticMedium.AIR, AcousticMedium.WATER};
    private static final DoubleBlockHalf[] HALVES = {null, DoubleBlockHalf.LOWER, DoubleBlockHalf.UPPER};
    private static final PortalDescriptor.Classification[] CLASSIFICATIONS = {
        PortalDescriptor.Classification.BOUNDARY, PortalDescriptor.Classification.DECORATIVE
    };
    static final int MIN_BYTES = AcousticPageKey.CELL_COUNT;
    static final int MAX_BYTES = AcousticPageKey.CELL_COUNT * (1 + Long.BYTES + 6);

    private AcousticPageCodec() {}

    static ByteBuffer encode(AcousticTopologyPage page) {
        var bytes = ByteBuffer.allocate(MAX_BYTES);
        for (int i = 0; i < AcousticPageKey.CELL_COUNT; i++) {
            var type = page.typeAt(i);
            put(bytes, CELL_TYPES, type);
            if (type == AcousticCellType.AIR || type == AcousticCellType.WATER || type == AcousticCellType.PORTAL)
                bytes.putLong(page.roomAt(i));
            if (type != AcousticCellType.PORTAL) continue;
            var portal = page.portalAt(i);
            put(bytes, KINDS, portal.kind());
            put(bytes, DIRECTIONS, portal.referenceFace());
            put(bytes, MEDIA, portal.medium());
            put(bytes, HALVES, portal.doorHalf());
            put(bytes, CLASSIFICATIONS, portal.classification());
            if (portal.closedPanelFace() == null) bytes.put((byte) DIRECTIONS.length);
            else put(bytes, DIRECTIONS, portal.closedPanelFace());
        }
        return bytes.flip();
    }

    static AcousticTopologyPage decode(AcousticPageKey key, ByteBuffer bytes) throws InvalidAcousticArtifactException {
        var cells = new AcousticCellType[AcousticPageKey.CELL_COUNT];
        var rooms = new long[AcousticPageKey.CELL_COUNT];
        var portals = new ArrayList<PortalDescriptor>();
        try {
            for (int i = 0; i < cells.length; i++) {
                var type = get(bytes, CELL_TYPES);
                cells[i] = type;
                rooms[i] = switch (type) {
                    case AIR, WATER, PORTAL -> bytes.getLong();
                    case SOLID, ROOM_BORDER -> AcousticTopologyPage.NO_ROOM;
                };
                if (type != AcousticCellType.PORTAL) continue;
                var kind = get(bytes, KINDS);
                var direction = get(bytes, DIRECTIONS);
                var medium = get(bytes, MEDIA);
                var half = get(bytes, HALVES);
                var classification = get(bytes, CLASSIFICATIONS);
                int panel = Byte.toUnsignedInt(bytes.get());
                portals.add(new PortalDescriptor(key.position(i), kind, direction, medium, half, classification,
                    panel == DIRECTIONS.length ? null : DIRECTIONS[panel]));
            }
            if (bytes.hasRemaining()) throw new InvalidAcousticArtifactException("Trailing acoustic section data");
            return new AcousticTopologyPage(key, cells, rooms, portals);
        } catch (IllegalArgumentException | java.nio.BufferUnderflowException | IndexOutOfBoundsException failure) {
            throw new InvalidAcousticArtifactException("Invalid acoustic section " + key, failure);
        }
    }

    private static <T> void put(ByteBuffer bytes, T[] values, T value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == value) {
                bytes.put((byte) i);
                return;
            }
        }
        throw new IllegalArgumentException("Unencodable acoustic value " + value);
    }

    private static <T> T get(ByteBuffer bytes, T[] values) {
        return values[Byte.toUnsignedInt(bytes.get())];
    }
}
