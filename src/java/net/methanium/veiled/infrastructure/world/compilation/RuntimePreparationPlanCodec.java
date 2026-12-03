package net.methanium.veiled.infrastructure.world.compilation;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalGeometryValidator.Entrance;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.position.boundary.PreparedBoundaryPolygon;
import net.methanium.veiled.server.spatial.PlayerMovementPlan;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

public final class RuntimePreparationPlanCodec {
    public static final int FORMAT_VERSION = 2;
    public static final String SEMANTICS = "runtime-preparation-v2";

    private static final int MAGIC = 0x56525050;
    private static final int MAX_CONNECTED_ROOMS = 4;
    private static final Comparator<Entrance> ENTRANCE_ORDER = Comparator.comparingLong(entrance -> entrance.portal().position().asLong());

    private RuntimePreparationPlanCodec() {}

    public static void write(OutputStream output, RuntimePreparationCompiler.Plan plan) throws IOException {
        var data = new DataOutputStream(new BufferedOutputStream(output));
        data.writeInt(MAGIC);
        data.writeInt(FORMAT_VERSION);
        var boundary = plan.boundary();
        data.writeBoolean(boundary != null);
        if (boundary != null && boundary.source().geometry() instanceof PolygonArea) {
            PreparedBoundaryPolygon.write(data, boundary);
        }

        var rooms = plan.positions().houseRooms();
        data.writeInt(rooms.size());
        for (int slot = 0; slot < rooms.size(); slot++) {
            var room = rooms.get(slot);
            if (room == null) throw new IOException("Missing runtime preparation house room for slot " + slot);
            data.writeLong(room.value());
        }

        var portals = plan.portals();
        data.writeInt(portals.entrances().size());
        for (var entrance : portals.entrances().stream().sorted(ENTRANCE_ORDER).toList()) {
            data.writeLong(entrance.portal().position().asLong());
            var connected = entrance.connected().stream().mapToLong(AcousticRoomId::value).sorted().toArray();
            requireCount(connected.length, MAX_CONNECTED_ROOMS, "connected rooms");
            data.writeByte(connected.length);
            for (long room : connected) data.writeLong(room);
            writeRoom(data, entrance.interior());
            writeRoom(data, entrance.exterior());
        }

        requireCount(portals.entranceRooms().size(), 3L * portals.entrances().size(), "entrance cells");
        data.writeInt(portals.entranceRooms().size());
        var cells = portals.entranceRooms();
        for (var cell : cells.keySet().stream().sorted(Comparator.comparingLong(BlockPos::asLong)).toList()) {
            data.writeLong(cell.asLong());
            writeRoom(data, cells.get(cell).room());
        }
        data.flush();
    }

    // The admitting artifact validator establishes semantic equivalence before runtime decode.
    public static RuntimePreparationCompiler.Plan read(InputStream input, MapDefinition definition, AcousticTopology topology,
            Runnable checkpoint) throws IOException {
        var data = new DataInputStream(new BufferedInputStream(input));
        checkpoint.run();
        if (data.readInt() != MAGIC || data.readInt() != FORMAT_VERSION)
            throw new IOException("Unsupported runtime preparation header");
        boolean boundary = readFlag(data);
        if (boundary != RuntimePreparationCompiler.hasBoundary(definition))
            throw new IOException("Runtime preparation boundary does not match map definition");
        var compiledBoundary = boundary && definition.playArea() instanceof PolygonArea
            ? PreparedBoundaryPolygon.read(data, PlayerMovementPlan.mapVolume(definition), definition.boundaryContract(), checkpoint)
            : RuntimePreparationCompiler.compileBoundary(definition);

        int slots = data.readInt();
        if (slots != definition.playerSlots().size()) throw new IOException("Runtime preparation slot count mismatch");
        var roomBySlot = new HashMap<Integer, AcousticRoomId>();
        for (int slot = 0; slot < slots; slot++) {
            checkpoint.run();
            roomBySlot.put(slot, new AcousticRoomId(data.readLong()));
        }
        var houseRooms = new HashSet<>(roomBySlot.values());
        if (houseRooms.size() != slots) throw new IOException("Duplicate runtime preparation house room");

        int entranceCount = data.readInt();
        if (entranceCount < 0) throw new IOException("Invalid runtime preparation entrances count");
        var entrances = new ArrayList<Entrance>();
        var doors = new ArrayList<PortalDescriptor>();
        var chunks = new HashSet<Long>();
        var pages = new HashMap<Address, List<Entrance>>();
        var cells = new HashSet<BlockPos>();
        long previous = 0;
        for (int i = 0; i < entranceCount; i++) {
            checkpoint.run();
            long position = ordered(data.readLong(), previous, i, "entrances");
            previous = position;
            var pos = BlockPos.of(position);
            var portal = topology.portalOnWorker(pos);
            if (portal == null || portal.decorative()) throw new IOException("Unknown runtime preparation entrance at " + pos);
            var connected = readConnected(data);
            var entrance = new Entrance(portal, connected, readRoom(data), readRoom(data));
            if (connected.size() != 2 || entrance.interior() == null || entrance.exterior() == null
                    || !connected.contains(entrance.interior()) || !connected.contains(entrance.exterior())
                    || entrance.interior().equals(entrance.exterior()) || connected.stream().noneMatch(houseRooms::contains)
                    || portal.kind() != PortalKind.TRAPDOOR && !houseRooms.contains(entrance.interior()))
                throw new IOException("Invalid runtime preparation entrance rooms at " + pos);
            entrances.add(entrance);
            chunks.add(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
            if (portal.kind() == PortalKind.DOOR && portal.doorHalf() == DoubleBlockHalf.LOWER) {
                doors.add(portal);
                pages.computeIfAbsent(Address.containing(pos), ignored -> new ArrayList<>()).add(entrance);
            }
            var face = portal.referenceFace();
            cells.add(pos);
            cells.add(pos.relative(face));
            cells.add(pos.relative(face.getOpposite()));
        }
        pages.replaceAll((key, entrancesOnPage) -> List.copyOf(entrancesOnPage));

        int cellCount = data.readInt();
        if (cellCount != cells.size()) throw new IOException("Runtime preparation entrance cell count mismatch");
        var entranceRooms = new HashMap<BlockPos, AcousticTopology.KnownRoom>();
        for (int i = 0; i < cellCount; i++) {
            checkpoint.run();
            long position = ordered(data.readLong(), previous, i, "entrance cells");
            previous = position;
            var pos = BlockPos.of(position);
            if (pos.asLong() != position || !cells.remove(pos))
                throw new IOException("Unexpected runtime preparation entrance cell at " + pos);
            entranceRooms.put(pos, new AcousticTopology.KnownRoom(readRoom(data)));
        }
        if (data.read() != -1) throw new IOException("Trailing runtime preparation data");

        var portals = new MatchPortalGeometryValidator.Plan(entrances, doors, chunks, entranceRooms, pages);
        return new RuntimePreparationCompiler.Plan(new RuntimePositionPlan(roomBySlot), portals, compiledBoundary);
    }

    public static RuntimePreparationCompiler.Plan validate(InputStream input, MapDefinition definition, AcousticTopology topology,
            Runnable checkpoint) throws Exception {
        var actual = read(input, definition, topology, checkpoint);
        checkpoint.run();
        requireEquivalent(actual, RuntimePreparationCompiler.compile(definition, topology));
        return actual;
    }

    static void requireEquivalent(RuntimePreparationCompiler.Plan actual, RuntimePreparationCompiler.Plan expected)
            throws IOException {
        if (!PreparedBoundaryPolygon.equivalent(actual.boundary(), expected.boundary()))
            throw new IOException("Runtime preparation boundary does not match the admitted map");
        if (!actual.positions().equals(expected.positions())
                || !actual.portals().entrances().equals(expected.portals().entrances().stream().sorted(ENTRANCE_ORDER).toList())
                || !actual.portals().entranceRooms().equals(expected.portals().entranceRooms()))
            throw new IOException("Runtime preparation does not match the admitted map and acoustic topology");
    }

    private static Set<AcousticRoomId> readConnected(DataInputStream data) throws IOException {
        int count = requireCount(data.readUnsignedByte(), MAX_CONNECTED_ROOMS, "connected rooms");
        var rooms = new HashSet<AcousticRoomId>();
        long previous = 0;
        for (int i = 0; i < count; i++) {
            long room = ordered(data.readLong(), previous, i, "connected rooms");
            previous = room;
            rooms.add(new AcousticRoomId(room));
        }
        return Set.copyOf(rooms);
    }

    private static void writeRoom(DataOutputStream data, AcousticRoomId room) throws IOException {
        data.writeBoolean(room != null);
        if (room != null) data.writeLong(room.value());
    }

    private static AcousticRoomId readRoom(DataInputStream data) throws IOException {
        return readFlag(data) ? new AcousticRoomId(data.readLong()) : null;
    }

    private static boolean readFlag(DataInputStream data) throws IOException {
        int flag = data.readUnsignedByte();
        if (flag > 1) throw new IOException("Invalid runtime preparation flag");
        return flag == 1;
    }

    private static int requireCount(int count, long max, String field) throws IOException {
        if (count < 0 || count > max) throw new IOException("Invalid runtime preparation " + field + " count");
        return count;
    }

    private static long ordered(long value, long previous, int index, String field) throws IOException {
        if (index > 0 && value <= previous) throw new IOException("Unordered or duplicate runtime preparation " + field);
        return value;
    }
}
