package net.methanium.veiled.infrastructure.navigation.page;

import net.methanium.veiled.spatial.navigation.format.NavigationFormat;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.PathCatalogue;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class PathAssetCodec {
    static final int PIECES_PER_CHUNK = 64;
    static final int MAX_BYTES = NavigationFormat.MAX_PATH_ASSET_BYTES;
    private static final int CATALOGUE_PREFIX_BYTES = Integer.BYTES * 3;
    private static final int POINT_BYTES = 52;
    private static final int CONNECTION_BYTES = 96;
    private static final int TERMINAL_BYTES = 168;
    private static final int MAX_CONNECTIONS = PathNetworkDefinition.MAX_LINKS * 2;
    static final int MAX_TERMINALS = (MAX_BYTES - CATALOGUE_PREFIX_BYTES - POINT_BYTES * PathNetworkDefinition.MAX_POINTS
        - CONNECTION_BYTES * MAX_CONNECTIONS) / TERMINAL_BYTES;

    record Chunk(List<CompiledPathPiece> pieces, List<PhysicalArcRef> witnesses) {}

    private PathAssetCodec() {}

    static byte[] encodeCatalogue(PathCatalogue catalogue, Runnable checkpoint) throws IOException {
        return encodeCatalogue(catalogue, false, checkpoint);
    }

    static byte[] encodeCatalogue(PathCatalogue catalogue, boolean sharded, Runnable checkpoint) throws IOException {
        if (catalogue.terminals().size() > MAX_TERMINALS) throw invalid("Too many path terminal approaches");
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(catalogue.points().size());
            out.writeInt(catalogue.connections().size());
            out.writeInt(catalogue.terminals().size());
            for (var point : catalogue.points()) {
                checkpoint.run();
                writeId(out, point.id());
                writePosition(out, point.position());
                writeRef(out, point.binding(), sharded);
            }
            for (var connection : catalogue.connections()) {
                checkpoint.run();
                writeId(out, connection.linkId());
                writeId(out, connection.fromId());
                writeId(out, connection.toId());
                writePassage(out, connection.cost(), connection.pieceCount(), connection.chunkCount(), connection.portalDigest());
            }
            for (var terminal : catalogue.terminals()) {
                checkpoint.run();
                writeId(out, terminal.pointId());
                out.write(HexFormat.of().parseHex(terminal.destination().digest()));
                writeTarget(out, terminal.target());
                writePosition(out, terminal.endpoint());
                writePassage(out, terminal.cost(), terminal.pieceCount(), terminal.chunkCount(), terminal.portalDigest());
            }
        }
        return bytes.toByteArray();
    }

    static PathCatalogue decodeCatalogue(byte[] bytes, Runnable checkpoint) throws IOException {
        return decodeCatalogue(bytes, false, checkpoint);
    }

    static PathCatalogue decodeCatalogue(byte[] bytes, boolean sharded, Runnable checkpoint) throws IOException {
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int pointCount = count(in, PathNetworkDefinition.MAX_POINTS);
            int connectionCount = count(in, MAX_CONNECTIONS);
            int terminalCount = count(in, MAX_TERMINALS);
            if ((POINT_BYTES + (sharded ? Long.BYTES : 0)) * pointCount
                    + CONNECTION_BYTES * connectionCount + TERMINAL_BYTES * terminalCount != in.available())
                throw invalid("Invalid path catalogue extent");
            var points = new ArrayList<CompiledPathNetwork.Point>(pointCount);
            var connections = new ArrayList<PathCatalogue.Connection>(connectionCount);
            var terminals = new ArrayList<PathCatalogue.Terminal>(terminalCount);
            for (int i = 0; i < pointCount; i++) {
                checkpoint.run();
                points.add(new CompiledPathNetwork.Point(readId(in), readPosition(in), readRef(in, sharded)));
            }
            for (int i = 0; i < connectionCount; i++) {
                checkpoint.run();
                connections.add(new PathCatalogue.Connection(readId(in), readId(in), readId(in),
                    in.readDouble(), in.readInt(), in.readInt(), HexFormat.of().formatHex(in.readNBytes(32))));
            }
            for (int i = 0; i < terminalCount; i++) {
                checkpoint.run();
                terminals.add(new PathCatalogue.Terminal(readId(in), new DestinationKey(HexFormat.of().formatHex(in.readNBytes(32))),
                    readTarget(in), readPosition(in), in.readDouble(), in.readInt(), in.readInt(), HexFormat.of().formatHex(in.readNBytes(32))));
            }
            return new PathCatalogue(points, connections, terminals);
        } catch (IllegalArgumentException failure) {
            throw new InvalidNavigationArtifactException("Invalid path catalogue", failure);
        }
    }

    static byte[] encodeChunk(List<CompiledPathPiece> pieces, List<PhysicalArcRef> witnesses, Runnable checkpoint)
            throws IOException {
        return encodeChunk(pieces, witnesses, false, checkpoint);
    }

    static byte[] encodeChunk(List<CompiledPathPiece> pieces, List<PhysicalArcRef> witnesses, boolean sharded,
            Runnable checkpoint) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(pieces.size());
            for (int i = 0; i < pieces.size(); i++) {
                checkpoint.run();
                if (!witnesses.isEmpty()) {
                    var witness = witnesses.get(i);
                    writeRef(out, witness.from(), sharded);
                    if (sharded) out.writeLong(witness.outgoingOrdinal());
                    else {
                        if (witness.outgoingOrdinal() > Integer.MAX_VALUE) throw invalid("Historical physical arc ordinal exceeds its representation");
                        out.writeInt((int) witness.outgoingOrdinal());
                    }
                }
                var piece = pieces.get(i);
                writePosition(out, piece.from());
                out.writeByte(piece.traversal().id());
                out.writeDouble(piece.cost());
                out.writeByte(piece.passage().size());
                for (var point : piece.passage()) writePosition(out, point);
                out.writeByte(piece.portals().size());
                for (var portal : piece.portals()) out.writeLong(portal.asLong());
            }
        }
        return bytes.toByteArray();
    }

    static Chunk decodeChunk(byte[] bytes, boolean routed, Runnable checkpoint) throws IOException {
        return decodeChunk(bytes, routed, false, checkpoint);
    }

    static Chunk decodeChunk(byte[] bytes, boolean routed, boolean sharded, Runnable checkpoint) throws IOException {
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int pieceCount = count(in, PIECES_PER_CHUNK);
            long minimumPieceBytes = sharded ? 87 : routed ? 75 : 59;
            if (pieceCount == 0 || minimumPieceBytes * pieceCount > in.available())
                throw invalid("Invalid path chunk extent");
            var pieces = new ArrayList<CompiledPathPiece>(pieceCount);
            var witnesses = new ArrayList<PhysicalArcRef>(routed ? pieceCount : 0);
            for (int i = 0; i < pieceCount; i++) {
                checkpoint.run();
                if (routed) {
                    var ref = readRef(in, sharded);
                    witnesses.add(new PhysicalArcRef(ref, sharded ? in.readLong() : in.readInt()));
                }
                var from = readPosition(in);
                var traversal = TraversalType.fromId(in.readUnsignedByte());
                double cost = in.readDouble();
                int pointCount = in.readUnsignedByte();
                if (pointCount == 0 || pointCount > 4) throw invalid("Invalid path piece traversal");
                var points = new ArrayList<Vec3>(pointCount);
                for (int j = 0; j < pointCount; j++) points.add(readPosition(in));
                int portalCount = in.readUnsignedByte();
                if (portalCount > 16) throw invalid("Too many path piece portals");
                var portals = new ArrayList<BlockPos>(portalCount);
                for (int j = 0; j < portalCount; j++) portals.add(BlockPos.of(in.readLong()));
                var piece = new CompiledPathPiece(from, traversal, cost, points, portals);
                if (!piece.portals().equals(portals)) throw invalid("Invalid path portal order");
                pieces.add(piece);
            }
            if (in.available() != 0) throw invalid("Trailing path chunk bytes");
            return new Chunk(List.copyOf(pieces), List.copyOf(witnesses));
        } catch (IllegalArgumentException failure) {
            throw new InvalidNavigationArtifactException("Invalid path chunk", failure);
        }
    }

    private static void writeRef(DataOutputStream out, NavigationNodeRef ref, boolean sharded) throws IOException {
        if (sharded) {
            if (ref.localId() >= ShardedNavigationPage.NODES_PER_SHARD) throw invalid("Physical reference exceeds its shard");
            ShardedNavigationPageCodec.writeRef(out, ref);
        } else NavigationPageCodec.writeHistoricalRef(out, ref);
    }

    private static NavigationNodeRef readRef(DataInputStream in, boolean sharded) throws IOException {
        if (!sharded) return new NavigationNodeRef(new NavigationPageId(in.readLong()), in.readInt());
        var ref = ShardedNavigationPageCodec.readRef(in);
        if (ref.localId() >= ShardedNavigationPage.NODES_PER_SHARD) throw invalid("Physical reference exceeds its shard");
        return ref;
    }

    static int count(DataInputStream in, int limit) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > limit) throw invalid("Invalid path record count");
        return count;
    }

    private static InvalidNavigationArtifactException invalid(String message) {
        return new InvalidNavigationArtifactException(message);
    }

    private static void writePassage(DataOutputStream out, double cost, int pieces, int chunks, String portalDigest)
            throws IOException {
        out.writeDouble(cost);
        out.writeInt(pieces);
        out.writeInt(chunks);
        out.write(HexFormat.of().parseHex(portalDigest));
    }

    static void writeId(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    static UUID readId(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    static void writePosition(DataOutputStream out, Vec3 position) throws IOException {
        out.writeDouble(position.x);
        out.writeDouble(position.y);
        out.writeDouble(position.z);
    }

    static Vec3 readPosition(DataInputStream in) throws IOException {
        return new Vec3(in.readDouble(), in.readDouble(), in.readDouble());
    }

    static void writeTarget(DataOutputStream out, PositionRegion target) throws IOException {
        out.writeDouble(target.x());
        out.writeDouble(target.y());
        out.writeDouble(target.z());
        out.writeFloat(target.yaw());
        out.writeFloat(target.pitch());
        out.writeDouble(target.target().horizontalRadius());
        out.writeDouble(target.target().verticalTolerance());
    }

    static PositionRegion readTarget(DataInputStream in) throws IOException {
        return new PositionRegion(new PositionTarget(new PositionAnchor(in.readDouble(), in.readDouble(), in.readDouble(),
            in.readFloat(), in.readFloat()), in.readDouble(), in.readDouble()));
    }
}
