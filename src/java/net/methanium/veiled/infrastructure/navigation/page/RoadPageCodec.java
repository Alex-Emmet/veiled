package net.methanium.veiled.infrastructure.navigation.page;

import net.methanium.veiled.spatial.navigation.format.NavigationFormat;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import static net.methanium.veiled.infrastructure.navigation.page.PathAssetCodec.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;

final class RoadPageCodec {
    static final int MAX_BYTES = NavigationFormat.MAX_ROAD_PAGE_BYTES;
    static final int BUNDLE_BYTES = 8 << 10;
    static final int BUNDLE_PAGES = 4;
    private static final int AUTHORED_TARGET_VERSION = 1;
    private record Extent(int size, boolean more) {}
    record BundledPage(RoadIndex.Page page, Map<RoadAssetKey, byte[]> assets) {
        RoadIndex.Transfer transfer(int format, Runnable checkpoint) throws IOException {
            if (assets.isEmpty()) return new RoadIndex.Transfer(page, Map.of());

            var bundled = new LinkedHashMap<RoadAssetKey, RoadIndex.Page>();
            for (var entry : assets.entrySet()) {
                checkpoint.run();
                bundled.put(entry.getKey(), decode(entry.getKey(), entry.getValue(), format, checkpoint));
            }
            return new RoadIndex.Transfer(page, Collections.unmodifiableMap(bundled));
        }
    }

    private RoadPageCodec() {}

    static BundledPage receive(byte[] header, RoadAssetKey key, byte[] bytes, Runnable checkpoint) throws IOException {
        int format = PagedNavigationFile.version(header);
        var proof = RoadAssetDirectory.receive(PhysicalRoutingHeader.roads(header), PhysicalRoutingHeader.pathStart(header, format),
            key, bytes, checkpoint);
        return decodeBundle(key, proof, format, checkpoint);
    }

    static RoadIndex.Page decode(RoadAssetKey key, RoadAssetDirectory.Proof proof, int format, Runnable checkpoint)
            throws IOException {
        return decodeBundle(key, proof, format, checkpoint).page();
    }

    static BundledPage decodeBundle(RoadAssetKey key, RoadAssetDirectory.Proof proof, int format, Runnable checkpoint)
            throws IOException {
        if (proof.payload() == null && (key instanceof RoadAssetKey.Spatial spatial && spatial.ordinal() == 0
                || key instanceof RoadAssetKey.Interior interior && interior.ordinal() == 0)) {
            var next = switch (proof.successor()) {
                case RoadAssetKey.Spatial successor when key instanceof RoadAssetKey.Spatial -> successor.coordinate();
                case RoadAssetKey.Interior successor when key instanceof RoadAssetKey.Interior -> successor.coordinate();
                case null, default -> null;
            };
            return new BundledPage(new RoadIndex.Absent(next), Map.of());
        }
        return decodeBundle(key, proof.payload(), format, checkpoint);
    }

    static byte[] encode(RoadIndex.Page page) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            switch (page) {
                case RoadIndex.Absent ignored -> throw invalid("Cannot persist road index absence");
                case RoadIndex.Point(var point, var gate) -> {
                    writePoint(out, point);
                    if (gate != null) {
                        writeId(out, gate.id());
                        out.writeDouble(gate.horizontalRadius());
                        out.writeDouble(gate.verticalTolerance());
                    }
                }
                case RoadIndex.Spatial(var points, var more) -> {
                    out.writeBoolean(more);
                    out.writeInt(points.size());
                    for (var point : points) writePoint(out, point);
                }
                case RoadIndex.EntryJoin(var region, var point, var outgoing, var passage, var witness, var origin, var min, var max) -> {
                    writeId(out, region);
                    writeId(out, point);
                    out.writeLong(outgoing);
                    out.writeLong(passage);
                    ShardedNavigationPageCodec.writeRef(out, witness.from());
                    out.writeLong(witness.outgoingOrdinal());
                    writePosition(out, origin);
                    writePosition(out, min);
                    writePosition(out, max);
                }
                case RoadIndex.EntryOrigin(var bindings, var more) -> {
                    out.writeBoolean(more);
                    out.writeInt(bindings.size());
                    for (var binding : bindings) writeId(out, binding);
                }
                case RoadIndex.Outgoing(var routes, var more) -> {
                    out.writeBoolean(more);
                    out.writeInt(routes.size());
                    for (var route : routes) writeDescriptor(out, route);
                }
                case RoadIndex.Interior(var entries, var more) -> {
                    out.writeBoolean(more);
                    out.writeInt(entries.size());
                    for (var entry : entries) writeEntry(out, entry);
                }
                case RoadIndex.InteriorRange(var first, var last) -> {
                    out.writeLong(first);
                    out.writeLong(last);
                }
                case RoadIndex.Destination(var target, var hints, var policyPages, var ignored) -> {
                    if (target == null) out.writeByte(0);
                    else writeAuthoredTarget(out, target);
                    if (policyPages > 0) out.writeLong(policyPages);
                    else if (!hints.isEmpty()) writeHints(out, hints);
                }
                case RoadIndex.Policy policy -> writePolicy(out, policy);
                case RoadIndex.Approach(var route) -> writeDescriptor(out, route);
                case RoadIndex.Dependencies(var positions, var more, var lastPieces) -> {
                    out.writeBoolean(more);
                    out.writeInt(positions.size());
                    for (var position : positions) out.writeLong(position.asLong());
                    for (long lastPiece : lastPieces) out.writeLong(lastPiece);
                }
                case RoadIndex.Suffix(var costs) -> {
                    out.writeInt(costs.size());
                    for (double cost : costs) out.writeDouble(cost);
                }
                case RoadIndex.Geometry ignored -> throw invalid("Geometry requires physical witnesses");
            }
        }
        return bytes.toByteArray();
    }

    static byte[] encode(RoadIndex.Page page, Map<RoadAssetKey, byte[]> bundled) throws IOException {
        byte[] primary = encode(page);
        if (bundled.isEmpty()) return primary;
        var bytes = new ByteArrayOutputStream(primary.length + BUNDLE_BYTES);
        bytes.writeBytes(primary);
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(bundled.size());
            for (var entry : bundled.entrySet()) {
                switch (entry.getKey()) {
                    case RoadAssetKey.Geometry(var passage, var ignored) -> { out.writeBoolean(true); out.writeLong(passage); }
                    case RoadAssetKey.Dependencies(var passage, var ignored) -> { out.writeBoolean(false); out.writeLong(passage); }
                    default -> throw invalid("Unexpected bundled road asset");
                }
                out.writeShort(entry.getValue().length);
                out.write(entry.getValue());
            }
        }
        return bytes.toByteArray();
    }

    static RoadIndex.Page decode(RoadAssetKey key, byte[] bytes, Runnable checkpoint) throws IOException {
        return decode(key, bytes, false, checkpoint);
    }

    static RoadIndex.Page decode(RoadAssetKey key, byte[] bytes, boolean stableDestinations, Runnable checkpoint)
            throws IOException {
        return decode(key, bytes, stableDestinations ? PagedNavigationFile.STABLE_DESTINATION_FORMAT
            : PagedNavigationFile.SHARDED_ROUTED_FORMAT, checkpoint);
    }

    static RoadIndex.Page decode(RoadAssetKey key, byte[] bytes, int format, Runnable checkpoint) throws IOException {
        return decodeBundle(key, bytes, format, checkpoint).page();
    }

    static BundledPage decodeBundle(RoadAssetKey key, byte[] bytes, int format, Runnable checkpoint) throws IOException {
        requireKeyFormat(key, format);
        if (bytes == null) return new BundledPage(new RoadIndex.Absent(), Map.of());
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw invalid("Invalid road index payload length");
        if (key instanceof RoadAssetKey.Geometry geometryKey) {
            boolean envelopePage = PagedNavigationFile.corridorEnvelopes(format) && geometryKey.ordinal() == 0;
            var geometry = MapCompatibility.authoredProofFormat(format) ? RoadCorridorProofCodec.decode(bytes, envelopePage, checkpoint)
                : new RoadIndex.Geometry(PathAssetCodec.decodeChunk(bytes, true, true, checkpoint).pieces());
            return new BundledPage(geometry, Map.of());
        }

        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var page = switch (key) {
                case RoadAssetKey.Point(var id) -> {
                    var point = readPoint(in);
                    if (!point.id().equals(id)) throw invalid("Road point belongs to another key");
                    var gate = PagedNavigationFile.nodeGateProofs(format)
                        ? new RoadIndex.NodeGate(readId(in), in.readDouble(), in.readDouble()) : null;
                    yield new RoadIndex.Point(point, gate);
                }
                case RoadAssetKey.Spatial spatial -> readSpatial(in, spatial, checkpoint);
                case RoadAssetKey.EntryJoin ignored -> {
                    if (!PagedNavigationFile.corridorEnvelopes(format)) throw invalid("Unexpected road entry join");
                    yield new RoadIndex.EntryJoin(readId(in), readId(in), in.readLong(), in.readLong(),
                        new PhysicalArcRef(ShardedNavigationPageCodec.readRef(in), in.readLong()),
                        readPosition(in), readPosition(in), readPosition(in));
                }
                case RoadAssetKey.EntryOrigin ignored -> {
                    if (!PagedNavigationFile.corridorEnvelopes(format)) throw invalid("Unexpected road entry origin");
                    var extent = pageExtent(in, RoadIndex.RECORDS_PER_PAGE);
                    var bindings = new ArrayList<UUID>(extent.size());
                    for (int i = 0; i < extent.size(); i++) {
                        checkpoint.run();
                        bindings.add(readId(in));
                    }
                    yield new RoadIndex.EntryOrigin(bindings, extent.more());
                }
                case RoadAssetKey.Outgoing outgoing -> readOutgoing(in, outgoing, checkpoint);
                case RoadAssetKey.Interior interior -> readInterior(in, interior, checkpoint);
                case RoadAssetKey.InteriorOrigin ignored -> new RoadIndex.InteriorRange(in.readLong(), in.readLong());
                case RoadAssetKey.Destination(var destination) -> {
                    if (PagedNavigationFile.stableDestinations(format)) {
                        var target = readAuthoredTarget(in);
                        if (!destination.equals(DestinationKey.authored(target)))
                            throw invalid("Destination marker belongs to another road index key");
                        boolean ranged = PagedNavigationFile.indexedDestinationPolicies(format);
                        if ((ranged || PagedNavigationFile.corridorEnvelopes(format)) && in.available() == Long.BYTES)
                            yield new RoadIndex.Destination(target, List.of(), positive(in.readLong()), ranged);
                        if (ranged && in.available() != 0) throw invalid("Unexpected inline destination policy");
                        yield new RoadIndex.Destination(target, format >= PagedNavigationFile.DESTINATION_HINTS_FORMAT
                            ? readDestinationHints(in, checkpoint) : List.of());
                    }
                    if (in.readUnsignedByte() != 0) throw invalid("Invalid destination marker");
                    yield new RoadIndex.Destination();
                }
                case RoadAssetKey.Approach(var point, var destination) -> {
                    var route = readDescriptor(in, PagedNavigationFile.stableDestinations(format));
                    if (!point.equals(route.fromId()) || !destination.equals(route.destination()))
                        throw invalid("Approach belongs to another road index key");
                    yield new RoadIndex.Approach(route);
                }
                case RoadAssetKey.Policy(var ignored, var ordinal) -> readPolicy(in, format, ordinal, checkpoint);
                case RoadAssetKey.Dependencies ignored -> readDependencies(in, format, checkpoint);
                case RoadAssetKey.Suffix ignored -> {
                    if (!PagedNavigationFile.corridorEnvelopes(format)) throw invalid("Unexpected road suffix page");
                    int count = count(in, RoadIndex.PIECES_PER_PAGE);
                    var costs = new ArrayList<Double>(count);
                    for (int i = 0; i < count; i++) {
                        checkpoint.run();
                        costs.add(in.readDouble());
                    }
                    yield new RoadIndex.Suffix(costs);
                }
                case RoadAssetKey.Geometry ignored -> throw new IllegalStateException();
            };
            var bundle = format >= PagedNavigationFile.CROSSING_HIERARCHY_FORMAT && in.available() != 0
                ? readBundledAssets(page, in) : Map.<RoadAssetKey, byte[]>of();
            if (in.read() != -1) throw invalid("Trailing road payload data");
            return new BundledPage(page, bundle);
        } catch (EOFException | IllegalArgumentException malformed) {
            throw new InvalidNavigationArtifactException("Invalid road page", malformed);
        }
    }

    static void requireKeyFormat(RoadAssetKey key, int format) throws IOException {
        if (key instanceof RoadAssetKey.InteriorOrigin && !PagedNavigationFile.indexedDestinationPolicies(format))
            throw invalid("Unexpected road interior origin");
    }

    private static Map<RoadAssetKey, byte[]> readBundledAssets(RoadIndex.Page page, DataInputStream in) throws IOException {
        List<RoadIndex.Descriptor> routes = switch (page) {
            case RoadIndex.Outgoing outgoing -> outgoing.routes();
            case RoadIndex.Approach approach -> List.of(approach.route());
            default -> throw invalid("Unexpected road asset bundle");
        };
        if (in.available() > BUNDLE_BYTES) throw invalid("Oversized road asset bundle");
        int count = in.readUnsignedByte();
        if (count == 0 || count > BUNDLE_PAGES) throw invalid("Invalid road asset bundle count");
        var bundled = new LinkedHashMap<RoadAssetKey, byte[]>();
        for (int i = 0; i < count; i++) {
            int kind = in.readUnsignedByte();
            long passage = in.readLong();
            if (kind > 1 || routes.stream().noneMatch(route ->
                    passage == route.id() && (kind == 1 ? route.chunks() > 0 : route.dependencies() > 0)))
                throw invalid("Bundled asset belongs to another road passage");
            RoadAssetKey key = kind == 1 ? new RoadAssetKey.Geometry(passage, 0) : new RoadAssetKey.Dependencies(passage, 0);
            int length = in.readUnsignedShort();
            if (length == 0 || length > in.available() || bundled.putIfAbsent(key, in.readNBytes(length)) != null)
                throw invalid("Invalid bundled road asset extent");
        }
        return bundled;
    }

    private static List<RoadIndex.DestinationHint> readDestinationHints(DataInputStream in, Runnable checkpoint)
            throws IOException {
        if (in.available() == 0) return List.of();
        var hints = readHintList(in, RoadIndex.MAX_DESTINATION_HINTS, checkpoint);
        if (hints.isEmpty()) throw invalid("Empty road destination hints");
        return hints;
    }

    private static void writeHints(DataOutputStream out, List<RoadIndex.DestinationHint> hints) throws IOException {
        out.writeInt(hints.size());
        for (var hint : hints) {
            writeId(out, hint.point());
            out.writeDouble(hint.cost());
            out.writeLong(hint.nextPassage());
            out.writeBoolean(hint.hasApproach());
            out.writeLong(hint.nextRoadPage());
            if (hint.nextPoint() != null) writeId(out, hint.nextPoint());
        }
    }

    private static void writePolicy(DataOutputStream out, RoadIndex.Policy policy) throws IOException {
        out.writeLong(policy.pages());
        if (policy.pages() == 0) out.writeBoolean(!policy.ranges().isEmpty());
        if (policy.ranges().isEmpty()) {
            writeHints(out, policy.hints());
        } else {
            out.writeInt(policy.ranges().size());
            for (var range : policy.ranges()) {
                writeId(out, range.firstPoint());
                out.writeLong(range.page());
            }
        }
    }

    private static RoadIndex.Policy readPolicy(DataInputStream in, int format, long ordinal, Runnable checkpoint)
            throws IOException {
        boolean ranged = PagedNavigationFile.indexedDestinationPolicies(format);
        if (!ranged && !PagedNavigationFile.corridorEnvelopes(format)) throw invalid("Unexpected destination policy page");
        long pages = in.readLong();
        if (ranged) {
            if (pages != 0) throw invalid("Unexpected hash-based destination policy");
            if (!in.readBoolean()) return new RoadIndex.Policy(0, readHintList(in, RoadIndex.POLICY_RECORDS_PER_PAGE, checkpoint));
            int count = count(in, RoadIndex.POLICY_RECORDS_PER_PAGE);
            var ranges = new ArrayList<RoadIndex.PolicyRange>(count);
            for (int i = 0; i < count; i++) {
                checkpoint.run();
                var range = new RoadIndex.PolicyRange(readId(in), in.readLong());
                if (range.page() >= ordinal) throw invalid("Destination policy child must precede its parent");
                ranges.add(range);
            }
            return new RoadIndex.Policy(0, List.of(), ranges);
        }

        positive(pages);
        var hints = readHintList(in, RoadIndex.POLICY_RECORDS_PER_PAGE, checkpoint);
        if (ordinal >= pages || hints.stream().anyMatch(hint -> RoadIndex.policyPage(hint.point(), pages) != ordinal))
            throw invalid("Destination policy entry belongs to another page");
        return new RoadIndex.Policy(pages, hints);
    }

    private static long positive(long value) throws IOException {
        if (value <= 0) throw invalid("Invalid destination policy page count");
        return value;
    }

    private static List<RoadIndex.DestinationHint> readHintList(DataInputStream in, int limit, Runnable checkpoint)
            throws IOException {
        int size = count(in, limit);
        var hints = new ArrayList<RoadIndex.DestinationHint>(size);
        for (int i = 0; i < size; i++) {
            checkpoint.run();
            var point = readId(in);
            double cost = in.readDouble();
            long passage = in.readLong();
            boolean approach = in.readBoolean();
            long roadPage = in.readLong();
            hints.add(new RoadIndex.DestinationHint(point, cost, passage, approach,
                roadPage >= 0 ? readId(in) : null, roadPage));
        }
        return hints;
    }

    private static RoadIndex.Interior readInterior(DataInputStream in, RoadAssetKey.Interior key, Runnable checkpoint)
            throws IOException {
        var extent = pageExtent(in, RoadIndex.RECORDS_PER_PAGE);
        var entries = new ArrayList<RoadIndex.Entry>(extent.size());
        for (int i = 0; i < extent.size(); i++) {
            checkpoint.run();
            var entry = readEntry(in);
            if (!entry.witness().page().equals(key.coordinate())) throw invalid("Road entry outside spatial bucket");
            entries.add(entry);
        }
        return new RoadIndex.Interior(entries, extent.more());
    }

    static void writeEntry(DataOutputStream out, RoadIndex.Entry entry) throws IOException {
        ShardedNavigationPageCodec.writeRef(out, entry.witness());
        writePosition(out, entry.position());
        writeId(out, entry.fromId());
        out.writeLong(entry.outgoingPage());
        out.writeInt(entry.outgoingOffset());
        out.writeLong(entry.firstPiece());
    }

    static RoadIndex.Entry readEntry(DataInputStream in) throws IOException {
        return new RoadIndex.Entry(ShardedNavigationPageCodec.readRef(in), readPosition(in), readId(in),
            in.readLong(), in.readInt(), in.readLong());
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

    private static RoadIndex.Dependencies readDependencies(DataInputStream in, int format, Runnable checkpoint) throws IOException {
        var extent = pageExtent(in, RoadIndex.PORTALS_PER_PAGE);
        var positions = new ArrayList<BlockPos>(extent.size());
        for (int i = 0; i < extent.size(); i++) {
            checkpoint.run();
            var position = BlockPos.of(in.readLong());
            if (i > 0 && positions.getLast().compareTo(position) >= 0) throw invalid("Unsorted road dependencies");
            positions.add(position);
        }
        var lastPieces = new ArrayList<Long>();
        if (PagedNavigationFile.corridorEnvelopes(format) && in.available() != 0) {
            if (in.available() != Long.BYTES * extent.size()) throw invalid("Invalid road dependency occurrence extent");
            for (int i = 0; i < extent.size(); i++) {
                checkpoint.run();
                lastPieces.add(in.readLong());
            }
        }
        return new RoadIndex.Dependencies(positions, extent.more(), lastPieces);
    }

    private static Extent pageExtent(DataInputStream in, int capacity) throws IOException {
        boolean more = in.readBoolean();
        int size = count(in, capacity);
        if (size == 0 || more && size != capacity) throw invalid("Invalid road page continuation size");
        return new Extent(size, more);
    }

    static void writePoint(DataOutputStream out, CompiledPathNetwork.Point point) throws IOException {
        writeId(out, point.id());
        writePosition(out, point.position());
        ShardedNavigationPageCodec.writeRef(out, point.binding());
    }

    static CompiledPathNetwork.Point readPoint(DataInputStream in) throws IOException {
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
        if (terminal) {
            var target = route.target();
            if (target.objectId() == null) writeTarget(out, target);
            else writeAuthoredTarget(out, target);
        } else {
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
        return readDescriptor(in, false);
    }

    private static RoadIndex.Descriptor readDescriptor(DataInputStream in, boolean stableDestinations) throws IOException {
        long id = in.readLong();
        var fromId = readId(in);
        boolean terminal = in.readBoolean();
        PositionRegion target = null;
        DestinationKey destination = null;
        if (terminal) {
            target = stableDestinations ? readAuthoredTarget(in) : readTarget(in);
            destination = stableDestinations ? DestinationKey.authored(target) : DestinationKey.of(target);
        }
        var link = terminal ? null : readId(in);
        var toId = terminal ? null : readId(in);
        return new RoadIndex.Descriptor(id, link, fromId, toId, destination, target,
            readPosition(in), readPosition(in), in.readDouble(), in.readLong(), in.readLong(), in.readLong(),
            HexFormat.of().formatHex(in.readNBytes(32)));
    }

    private static void writeAuthoredTarget(DataOutputStream out, PositionRegion target) throws IOException {
        out.writeByte(AUTHORED_TARGET_VERSION);
        writeId(out, target.objectId());
        writeTarget(out, target);
    }

    private static PositionRegion readAuthoredTarget(DataInputStream in) throws IOException {
        if (in.readUnsignedByte() != AUTHORED_TARGET_VERSION) throw invalid("Unsupported authored road target version");
        var id = readId(in);
        return new PositionRegion(readTarget(in).target(), id);
    }

    private static InvalidNavigationArtifactException invalid(String reason) { return new InvalidNavigationArtifactException(reason); }
}
