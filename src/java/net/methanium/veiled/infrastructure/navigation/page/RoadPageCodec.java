package net.methanium.veiled.infrastructure.navigation.page;

import static net.methanium.veiled.infrastructure.navigation.page.PathAssetCodec.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HexFormat;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;

final class RoadPageCodec {
    static final int MAX_BYTES = 64 << 10;
    private record Extent(int size, boolean more) {}

    private RoadPageCodec() {}

    static byte[] encode(RoadIndex.Page page) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            switch (page) {
                case RoadIndex.Absent ignored -> throw invalid("Cannot persist road index absence");
                case RoadIndex.Point(var point) -> writePoint(out, point);
                case RoadIndex.Spatial(var points, var more) -> {
                    out.writeBoolean(more);
                    out.writeInt(points.size());
                    for (var point : points) writePoint(out, point);
                }
                case RoadIndex.Outgoing(var routes, var more) -> {
                    out.writeBoolean(more);
                    out.writeInt(routes.size());
                    for (var route : routes) writeDescriptor(out, route);
                }
                case RoadIndex.Destination ignored -> out.writeByte(0);
                case RoadIndex.Approach(var route) -> writeDescriptor(out, route);
                case RoadIndex.Dependencies(var positions, var more) -> {
                    out.writeBoolean(more);
                    out.writeInt(positions.size());
                    for (var position : positions) out.writeLong(position.asLong());
                }
                case RoadIndex.Geometry ignored -> throw invalid("Geometry requires physical witnesses");
            }
        }
        return bytes.toByteArray();
    }

    static RoadIndex.Page decode(RoadAssetKey key, byte[] bytes, Runnable checkpoint) throws IOException {
        if (bytes == null) return new RoadIndex.Absent();
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw invalid("Invalid road index payload length");
        if (key instanceof RoadAssetKey.Geometry)
            return new RoadIndex.Geometry(PathAssetCodec.decodeChunk(bytes, true, true, checkpoint).pieces());

        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var page = switch (key) {
                case RoadAssetKey.Point(var id) -> {
                    var point = readPoint(in);
                    if (!point.id().equals(id)) throw invalid("Road point belongs to another key");
                    yield new RoadIndex.Point(point);
                }
                case RoadAssetKey.Spatial spatial -> readSpatial(in, spatial, checkpoint);
                case RoadAssetKey.Outgoing outgoing -> readOutgoing(in, outgoing, checkpoint);
                case RoadAssetKey.Destination ignored -> {
                    if (in.readUnsignedByte() != 0) throw invalid("Invalid destination marker");
                    yield new RoadIndex.Destination();
                }
                case RoadAssetKey.Approach(var point, var destination) -> {
                    var route = readDescriptor(in);
                    if (!point.equals(route.fromId()) || !destination.equals(route.destination()))
                        throw invalid("Approach belongs to another road index key");
                    yield new RoadIndex.Approach(route);
                }
                case RoadAssetKey.Dependencies ignored -> readDependencies(in, checkpoint);
                case RoadAssetKey.Geometry ignored -> throw new IllegalStateException();
            };
            if (in.read() != -1) throw invalid("Trailing road payload data");
            return page;
        } catch (IllegalArgumentException malformed) {
            throw new InvalidNavigationArtifactException("Invalid road page", malformed);
        }
    }

    private static RoadIndex.Spatial readSpatial(DataInputStream in, RoadAssetKey.Spatial spatial, Runnable checkpoint)
            throws IOException {
        var extent = pageExtent(in, RoadIndex.RECORDS_PER_PAGE);
        var points = new ArrayList<CompiledPathNetwork.Point>(extent.size());
        for (int i = 0; i < extent.size(); i++) {
            checkpoint.run();
            var point = readPoint(in);
            if (!point.binding().page().equals(spatial.coordinate())) throw invalid("Road point outside spatial bucket");
            points.add(point);
        }
        return new RoadIndex.Spatial(points, extent.more());
    }

    private static RoadIndex.Outgoing readOutgoing(DataInputStream in, RoadAssetKey.Outgoing outgoing, Runnable checkpoint)
            throws IOException {
        var extent = pageExtent(in, RoadIndex.RECORDS_PER_PAGE);
        var routes = new ArrayList<RoadIndex.Descriptor>(extent.size());
        for (int i = 0; i < extent.size(); i++) {
            checkpoint.run();
            var route = readDescriptor(in);
            if (!route.fromId().equals(outgoing.point()) || route.destination() != null)
                throw invalid("Invalid directed adjacency page owner");
            routes.add(route);
        }
        return new RoadIndex.Outgoing(routes, extent.more());
    }

    private static RoadIndex.Dependencies readDependencies(DataInputStream in, Runnable checkpoint) throws IOException {
        var extent = pageExtent(in, RoadIndex.PORTALS_PER_PAGE);
        var positions = new ArrayList<BlockPos>(extent.size());
        for (int i = 0; i < extent.size(); i++) {
            checkpoint.run();
            var position = BlockPos.of(in.readLong());
            if (i > 0 && positions.getLast().compareTo(position) >= 0) throw invalid("Unsorted road dependencies");
            positions.add(position);
        }
        return new RoadIndex.Dependencies(positions, extent.more());
    }

    private static Extent pageExtent(DataInputStream in, int capacity) throws IOException {
        boolean more = in.readBoolean();
        int size = count(in, capacity);
        if (size == 0 || more && size != capacity) throw invalid("Invalid road page continuation size");
        return new Extent(size, more);
    }

    private static void writePoint(DataOutputStream out, CompiledPathNetwork.Point point) throws IOException {
        writeId(out, point.id());
        writePosition(out, point.position());
        ShardedNavigationPageCodec.writeRef(out, point.binding());
    }

    private static CompiledPathNetwork.Point readPoint(DataInputStream in) throws IOException {
        var id = readId(in);
        var position = readPosition(in);
        var ref = ShardedNavigationPageCodec.readRef(in);
        if (ref.localId() >= ShardedNavigationPage.NODES_PER_SHARD) throw invalid("Road point exceeds its physical shard");
        return new CompiledPathNetwork.Point(id, position, ref);
    }

    static void writeDescriptor(DataOutputStream out, RoadIndex.Descriptor route) throws IOException {
        out.writeLong(route.id());
        writeId(out, route.fromId());
        boolean terminal = route.destination() != null;
        out.writeBoolean(terminal);
        if (terminal) writeTarget(out, route.target());
        else {
            writeId(out, route.linkId());
            writeId(out, route.toId());
        }
        writePosition(out, route.from());
        writePosition(out, route.to());
        out.writeDouble(route.cost());
        out.writeLong(route.pieces());
        out.writeLong(route.chunks());
        out.writeLong(route.dependencies());
        out.write(HexFormat.of().parseHex(route.portalDigest()));
    }

    static RoadIndex.Descriptor readDescriptor(DataInputStream in) throws IOException {
        long id = in.readLong();
        var fromId = readId(in);
        boolean terminal = in.readBoolean();
        var target = terminal ? readTarget(in) : null;
        var link = terminal ? null : readId(in);
        var toId = terminal ? null : readId(in);
        return new RoadIndex.Descriptor(id, link, fromId, toId, target == null ? null : DestinationKey.of(target), target,
            readPosition(in), readPosition(in), in.readDouble(), in.readLong(), in.readLong(), in.readLong(),
            HexFormat.of().formatHex(in.readNBytes(32)));
    }

    private static InvalidNavigationArtifactException invalid(String reason) { return new InvalidNavigationArtifactException(reason); }
}
