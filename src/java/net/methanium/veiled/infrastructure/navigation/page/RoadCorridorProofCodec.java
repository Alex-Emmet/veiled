package net.methanium.veiled.infrastructure.navigation.page;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.CorridorCrossing;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.CorridorTransition;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.CorridorWitness;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.DirectedCorridor;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Envelope;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Traversal;

final class RoadCorridorProofCodec {
    private static final int CONTEXT_BYTES = 18;
    private record Context(UUID corridor, Direction direction, int semantic) {}

    private RoadCorridorProofCodec() {}

    static byte[] encode(byte[] geometry, List<CorridorTransition> proofs, boolean envelopePage, DirectedCorridor envelope)
            throws IOException {
        var bytes = new ByteArrayOutputStream(geometry.length + CONTEXT_BYTES);
        var context = proofs.getFirst();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(geometry.length);
            out.write(geometry);
            writeContext(out, context);
            if (envelopePage) writeEnvelope(out, context, envelope);
            CorridorTransition previous = null;
            for (var proof : proofs) {
                if (previous != null) verifyContinuation(previous, proof);
                writeTransition(out, proof);
                previous = proof;
            }
        }
        return bytes.toByteArray();
    }

    static RoadIndex.Geometry decode(byte[] payload, boolean envelopePage, Runnable checkpoint) throws IOException {
        if (payload.length > RoadPageCodec.MAX_BYTES) throw invalid("Oversized road proof page");
        try (var in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int length = in.readInt();
            if (length <= 0 || length > in.available() - CONTEXT_BYTES)
                throw invalid("Invalid proof-bearing geometry extent");

            var geometry = PathAssetCodec.decodeChunk(in.readNBytes(length), true, true, checkpoint);
            var context = readContext(in);
            var envelope = envelopePage ? readEnvelope(in, context) : null;
            var proofs = new ArrayList<CorridorWitness>(geometry.pieces().size());
            CorridorTransition previous = null;
            for (var physical : geometry.witnesses()) {
                checkpoint.run();
                var proof = readTransition(in, context);
                if (previous != null) verifyContinuation(previous, proof);
                proofs.add(new CorridorWitness(physical, proof));
                previous = proof;
            }
            if (in.available() != 0) throw invalid("Trailing road corridor proof data");
            return new RoadIndex.Geometry(geometry.pieces(), proofs, envelope);
        } catch (EOFException | IllegalArgumentException malformed) {
            throw new InvalidNavigationArtifactException("Invalid road corridor proof", malformed);
        }
    }

    private static void writeEnvelope(DataOutputStream out, CorridorTransition context, DirectedCorridor corridor)
            throws IOException {
        out.writeByte(corridor == null ? 0 : 1);
        if (corridor == null) return;
        if (!context.corridor().equals(corridor.id()) || context.direction() != corridor.direction())
            throw invalid("Corridor envelope disagrees with its proof context");
        var traversals = corridor.traversals();
        int mask = (traversals.contains(Traversal.WALK) ? 1 : 0)
            | (traversals.contains(Traversal.CLIMB) ? 2 : 0) | (traversals.contains(Traversal.JUMP) ? 4 : 0);
        out.writeByte(mask);
        var envelope = corridor.envelope();
        out.writeDouble(envelope.halfWidth());
        out.writeDouble(envelope.belowFeet());
        out.writeDouble(envelope.aboveFeet());
        PathAssetCodec.writePosition(out, corridor.from());
        PathAssetCodec.writePosition(out, corridor.to());
        out.writeByte(corridor.waypoints().size());
        for (var waypoint : corridor.waypoints()) {
            PathAssetCodec.writeId(out, waypoint.id());
            PathAssetCodec.writePosition(out, waypoint.position());
        }
    }

    private static DirectedCorridor readEnvelope(DataInputStream in, Context context) throws IOException {
        int present = in.readUnsignedByte();
        if (present == 0) return null;
        if (present != 1) throw invalid("Unknown road corridor envelope encoding");
        int mask = in.readUnsignedByte();
        if (mask == 0 || (mask & ~7) != 0) throw invalid("Invalid corridor envelope traversals");
        var traversals = EnumSet.noneOf(Traversal.class);
        if ((mask & 1) != 0) traversals.add(Traversal.WALK);
        if ((mask & 2) != 0) traversals.add(Traversal.CLIMB);
        if ((mask & 4) != 0) traversals.add(Traversal.JUMP);
        var envelope = new Envelope(in.readDouble(), in.readDouble(), in.readDouble());
        var from = PathAssetCodec.readPosition(in);
        var to = PathAssetCodec.readPosition(in);
        int count = in.readUnsignedByte();
        if (count > RoadIndex.MAX_CORRIDOR_GATES) throw invalid("Oversized road corridor envelope");
        var waypoints = new ArrayList<RoadIndex.CorridorWaypoint>(count);
        for (int i = 0; i < count; i++)
            waypoints.add(new RoadIndex.CorridorWaypoint(PathAssetCodec.readId(in), PathAssetCodec.readPosition(in)));
        return new DirectedCorridor(context.corridor(), context.direction(), envelope, traversals, from, waypoints, to);
    }

    static void writeWitnessProof(DataOutputStream out, CorridorTransition proof) throws IOException {
        writeContext(out, proof);
        writeTransition(out, proof);
    }

    static CorridorTransition readWitnessProof(DataInputStream in) throws IOException {
        return readTransition(in, readContext(in));
    }

    private static Context readContext(DataInputStream in) throws IOException {
        var corridor = PathAssetCodec.readId(in);
        var direction = switch (in.readUnsignedByte()) {
            case 0 -> Direction.FORWARD;
            case 1 -> Direction.REVERSE;
            default -> throw invalid("Unknown road corridor direction");
        };
        return new Context(corridor, direction, in.readUnsignedByte());
    }

    private static void writeContext(DataOutputStream out, CorridorTransition proof) throws IOException {
        PathAssetCodec.writeId(out, proof.corridor());
        out.writeByte(proof.direction() == Direction.FORWARD ? 0 : 1);
        out.writeByte(proof.semantic());
    }

    private static CorridorTransition readTransition(DataInputStream in, Context context) throws IOException {
        int from = in.readUnsignedByte();
        int to = in.readUnsignedByte();
        if (from > to || to > RoadIndex.MAX_CORRIDOR_GATES) throw invalid("Invalid road corridor state range");
        var crossings = new ArrayList<CorridorCrossing>(to - from);
        for (int gate = from; gate < to; gate++) {
            crossings.add(new CorridorCrossing(PathAssetCodec.readId(in), in.readUnsignedByte()));
        }
        return new CorridorTransition(context.corridor(), context.direction(), context.semantic(), from, to, crossings);
    }

    private static void writeTransition(DataOutputStream out, CorridorTransition proof) throws IOException {
        out.writeByte(proof.fromSection());
        out.writeByte(proof.toSection());
        for (var crossing : proof.crossings()) {
            PathAssetCodec.writeId(out, crossing.waypoint());
            out.writeByte(crossing.segment());
        }
    }

    static void verifyContinuation(CorridorTransition previous, CorridorTransition current) throws IOException {
        if (!previous.corridor().equals(current.corridor()) || previous.direction() != current.direction()
                || previous.semantic() != current.semantic() || previous.toSection() != current.fromSection())
            throw invalid("Discontinuous road corridor proof");
    }

    private static InvalidNavigationArtifactException invalid(String message) {
        return new InvalidNavigationArtifactException(message);
    }
}
