package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.infrastructure.navigation.compilation.AuthoredCorridorInputs;
import net.methanium.veiled.infrastructure.navigation.compilation.CorridorProofValidation;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.path.RoutedCostChecks;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Configuration;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.PathSourceScan;
import org.h2.mvstore.MVMap;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class RoadArtifactValidation {
    private static final byte[] PRESENT = new byte[0];
    private static final Allowance PAGE = new Allowance(64, 64 * 1024, 128);

    @FunctionalInterface
    private interface Expectations {
        void read() throws IOException;
    }

    private final RoadAssetDirectory.Reader reader;
    private final ShardedNavigationFile physical;
    private final Path scratch;
    private final Runnable checkpoint;
    private final int format;
    private final boolean stableDestinations;
    private final RoadDestinationHints destinationHints;
    private final boolean pagedPolicies;
    private final boolean indexedPolicies;
    private RoadPolicyCompiler destinationPolicies;
    private View proofSource;
    private NavigationScratchIndex index;
    private MVMap<String, byte[]> expectedPoints;
    private MVMap<String, byte[]> indexedSpatially;
    private MVMap<String, byte[]> directions;
    private MVMap<String, byte[]> destinations;
    private MVMap<String, byte[]> unclaimed;
    private MVMap<String, byte[]> automatic;
    private MVMap<String, byte[]> explicit;
    private MVMap<String, byte[]> approvals;
    private long pointCount;
    private UUID outgoingOwner;
    private NavigationPageId spatialOwner;
    private long outgoingOrdinal, spatialOrdinal;
    private boolean outgoingMore, spatialMore;
    private long expectedPayloads, payloads, interiorPages, interiorOriginPages, entryOriginPages;
    private long policyPages, policyDestinations, passageCount, suffixedPassages;
    private int hintedDestinations;

    RoadArtifactValidation(RoadAssetDirectory.Reader reader, ShardedNavigationFile physical, Path scratch,
            int format, Runnable checkpoint) {
        this.reader = reader;
        this.physical = physical;
        this.scratch = scratch;
        this.format = format;
        stableDestinations = PagedNavigationFile.stableDestinations(format);
        pagedPolicies = PagedNavigationFile.corridorEnvelopes(format);
        indexedPolicies = PagedNavigationFile.indexedDestinationPolicies(format);
        destinationHints = !indexedPolicies && format >= PagedNavigationFile.DESTINATION_HINTS_FORMAT
            ? new RoadDestinationHints(pagedPolicies) : null;
        this.checkpoint = checkpoint;
    }

    void verify(NavigationValidationInput input) throws IOException {
        if (stableDestinations) throw invalid("Stable road destinations require their pinned source");
        verify(() -> {
            for (var point : input.paths().points()) expect(point);
            for (var link : input.paths().links()) expect(link);
            for (var target : input.destinations()) add(destinations, DestinationKey.of(target).digest());
            try {
                for (var entry : input.approvedApproaches().entrySet()) {
                    String key = entry.getKey().digest();
                    if (!destinations.containsKey(key)) throw invalid("Unrecognized explicit road destination");
                    add(explicit, key);
                    for (var point : entry.getValue()) add(approvals, approvalKey(entry.getKey(), point));
                }
            } catch (IllegalArgumentException rejected) {
                throw invalid(rejected.getMessage());
            }
        });
    }

    void verify(View source) throws IOException {
        boolean strict = !source.routingPolicy().permitsPhysicalFallback();
        if (strict != MapCompatibility.authoredProofFormat(format))
            throw invalid("Road archive proof format disagrees with source routing policy");
        proofSource = strict ? source : null;
        verify(() -> {
            visit(source, source::points, this::expect);
            visit(source, source::links, this::expect);
            visit(source, source::destinations, destination -> {
                var target = stableDestinations
                    ? DestinationKey.authored(new PositionRegion(destination.target().target(), destination.id()))
                    : DestinationKey.of(destination.target());
                String key = target.digest();
                boolean unique = add(destinations, key);
                if (!unique && explicit.containsKey(key)) throw invalid("Ambiguous explicit road target");
                if (source.policy(destination.id()).map(policy -> policy.configuration() == Configuration.EXPLICIT).orElse(false)) {
                    if (!unique || !add(explicit, key)) throw invalid("Ambiguous explicit road target");
                    var scan = new PathSourceScan<>(source.revision(),
                        (after, allowance) -> source.approaches(destination.id(), after, allowance), PAGE);
                    boolean found = false;
                    while (!scan.exhausted()) {
                        checkpoint.run();
                        for (var approval : scan.nextPage()) {
                            var id = approval.id();
                            var value = ByteBuffer.allocate(16).putLong(id.getMostSignificantBits())
                                .putLong(id.getLeastSignificantBits()).array();
                            if (!add(approvals, approvalKey(target, approval.pointId()), value)) {
                                throw invalid("Repeated explicit road approval");
                            }
                            found = true;
                        }
                    }
                    if (!found) throw invalid("Missing explicit road approvals");
                }
            });
        });
    }

    private <T> void visit(View source, PathSourceScan.Read<T> read, PathSourceScan.Row<T> expect) throws IOException {
        new PathSourceScan<>(source.revision(), read, PAGE).visitRows(checkpoint, expect);
    }

    private void expect(PathPoint point) throws IOException {
        var position = ByteBuffer.allocate(3 * Double.BYTES).putDouble(point.x()).putDouble(point.y()).putDouble(point.z());
        if (expectedPoints.putIfAbsent(NavigationScratchIndex.key(point.id()), position.array()) != null) {
            throw invalid("Repeated source road point");
        }
        index.changed();
    }

    private void expect(PathLink link) throws IOException {
        if (!add(directions, directionKey(link.id(), link.fromId(), link.toId()), new byte[]{0})
                || link.direction() == PathLink.Direction.BOTH
                    && !add(directions, directionKey(link.id(), link.toId(), link.fromId()), new byte[]{1})) {
            throw invalid("Repeated source road connection");
        }
    }

    private boolean add(MVMap<String, byte[]> map, String key) {
        return add(map, key, PRESENT);
    }

    private boolean add(MVMap<String, byte[]> map, String key, byte[] value) {
        if (map.putIfAbsent(key, value) != null) return false;
        index.changed();
        return true;
    }

    private byte[] remove(MVMap<String, byte[]> map, String key) {
        var result = map.remove(key);
        if (result != null) index.changed();
        return result;
    }

    private static String directionKey(UUID link, UUID from, UUID to) {
        return NavigationScratchIndex.key(link) + NavigationScratchIndex.key(from) + NavigationScratchIndex.key(to);
    }

    private boolean hasDestinationMarker(RoadIndex.Descriptor route) throws IOException {
        var marker = new RoadIndex.Destination(stableDestinations ? route.target() : null);
        return Arrays.equals(destinations.get(route.destination().digest()), RoadPageCodec.encode(marker));
    }

    private static String approvalKey(DestinationKey destination, UUID point) {
        return destination.digest() + NavigationScratchIndex.key(point);
    }

    private void verify(Expectations expectations) throws IOException {
        try (var scratchIndex = new NavigationScratchIndex(scratch)) {
            index = scratchIndex;
            expectedPoints = index.map("expected-points");
            indexedSpatially = index.map("spatial-points");
            directions = index.map("expected-directions");
            destinations = index.map("expected-destinations");
            unclaimed = index.map("unclaimed-markers");
            automatic = index.map("automatic-targets");
            explicit = index.map("explicit-targets");
            approvals = index.map("expected-approvals");
            destinationPolicies = indexedPolicies ? new RoadPolicyCompiler(index, checkpoint) : null;
            expectations.read();
            verifyRecords();
        }
    }

    private void verifyRecords() throws IOException {
        try (var ids = new SortedRoadRecords(scratch, Long.BYTES, Arrays::compareUnsigned, checkpoint);
                var entries = new RoadEntryPages(scratch, indexedPolicies, checkpoint);
                var origins = pagedPolicies ? new RoadEntryOriginPages(scratch, checkpoint) : null) {
            reader.visit(scratch, (key, payload) -> verifyPage(key, payload, ids, entries, origins));
            entries.visit((key, page) -> {
                if (!page.equals(RoadPageCodec.decode(key, reader.read(key), format, checkpoint)))
                    throw invalid("Road entry index differs from physical witnesses");
                if (key instanceof RoadAssetKey.Interior) interiorPages--;
                else interiorOriginPages--;
            });
            if (origins != null) origins.visit((key, page) -> {
                if (!page.equals(RoadPageCodec.decode(key, reader.read(key), format, checkpoint)))
                    throw invalid("Road entry origin index differs from its proofs");
                entryOriginPages--;
            });
            var next = ByteBuffer.allocate(Long.BYTES);
            ids.visit(bytes -> {
                long id = next.getLong(0);
                if (ByteBuffer.wrap(bytes).getLong() != id) throw invalid("Repeated or missing road passage ID");
                next.putLong(0, Math.incrementExact(id));
            });
        }
        if (!expectedPoints.isEmpty() || indexedSpatially.sizeAsLong() != pointCount || !directions.isEmpty()
                || !unclaimed.isEmpty() || !approvals.isEmpty()
                || spatialMore || outgoingMore || expectedPayloads != payloads || interiorPages != 0
                || interiorOriginPages != 0 || entryOriginPages != 0)
            throw invalid("Incomplete or unreferenced road index records");
        if ((suffixedPassages != 0 || pagedPolicies && policyDestinations != 0) && suffixedPassages != passageCount)
            throw invalid("Incomplete road suffix summary coverage");

        if (destinationPolicies != null) {
            verifyIndexedPolicies();
        } else if (destinationHints != null) {
            for (var destination : destinationHints.destinations()) {
                var key = new RoadAssetKey.Destination(destination);
                if (!(RoadPageCodec.decode(key, reader.read(key), format, checkpoint) instanceof RoadIndex.Destination marker))
                    throw invalid("Missing road destination");
                if (marker.policyPages() > 0) {
                    verifyPolicy(destination, marker.policyPages());
                    policyDestinations--;
                } else if (!pagedPolicies || !marker.hints().isEmpty()) {
                    var expected = destinationHints.forDestination(destination, checkpoint);
                    if (!expected.equals(marker.hints())) throw invalid("Road destination hints differ from directed passages");
                    if (!expected.isEmpty()) hintedDestinations--;
                }
            }
        }
        if (hintedDestinations != 0 || policyPages != 0 || policyDestinations != 0)
            throw invalid("Unexpected road destination policies");
    }

    private void verifyIndexedPolicies() throws IOException {
        var records = destinations.keyIterator(null);
        while (records.hasNext()) {
            checkpoint.run();
            var digest = records.next();
            if (destinations.get(digest).length == 0) continue;
            var destination = new DestinationKey(digest);
            var markerKey = new RoadAssetKey.Destination(destination);
            if (!(RoadPageCodec.decode(markerKey, reader.read(markerKey), format, checkpoint) instanceof RoadIndex.Destination marker))
                throw invalid("Missing road destination");
            long count = destinationPolicies.compile(destination, (page, expected) -> {
                var key = new RoadAssetKey.Policy(destination, page);
                if (!expected.equals(RoadPageCodec.decode(key, reader.read(key), format, checkpoint)))
                    throw invalid("Destination policy range differs from directed passages");
                policyPages--;
            });
            if (count != marker.policyPages()) throw invalid("Destination policy coverage differs from directed passages");
            if (count > 0) policyDestinations--;
        }
    }

    private void verifyPolicy(DestinationKey destination, long count) throws IOException {
        var expected = destinationHints.policy(destination, checkpoint);
        if (expected.size() != count) throw invalid("Road destination policy coverage differs from directed passages");
        for (int page = 0; page < expected.size(); page++) {
            checkpoint.run();
            var key = new RoadAssetKey.Policy(destination, page);
            if (!expected.get(page).equals(RoadPageCodec.decode(key, reader.read(key), format, checkpoint)))
                throw invalid("Road destination policy differs from directed passages");
            policyPages--;
        }
    }

    private void verifyPage(RoadAssetKey key, byte[] payload, SortedRoadRecords ids, RoadEntryPages entries, RoadEntryOriginPages origins)
            throws IOException {
        if (key instanceof RoadAssetKey.Geometry || key instanceof RoadAssetKey.Dependencies || key instanceof RoadAssetKey.Suffix) {
            payloads = Math.incrementExact(payloads);
            return;
        }
        if (key instanceof RoadAssetKey.Interior) {
            interiorPages = Math.incrementExact(interiorPages);
            return;
        }
        if (key instanceof RoadAssetKey.InteriorOrigin) {
            interiorOriginPages = Math.incrementExact(interiorOriginPages);
            return;
        }
        var decoded = RoadPageCodec.decodeBundle(key, payload, format, checkpoint);
        switch (decoded.page()) {
            case RoadIndex.Point(var point, var gate) -> verifyPoint(point, gate);
            case RoadIndex.Spatial spatial -> verifySpatial((RoadAssetKey.Spatial) key, spatial);
            case RoadIndex.EntryJoin join -> {
                var binding = (RoadAssetKey.EntryJoin) key;
                verifyEntryJoin(binding, join);
                origins.add(join.origin(), binding.binding());
            }
            case RoadIndex.EntryOrigin ignored -> entryOriginPages = Math.incrementExact(entryOriginPages);
            case RoadIndex.Outgoing outgoing -> verifyOutgoing((RoadAssetKey.Outgoing) key, outgoing, ids, entries, decoded.assets());
            case RoadIndex.Destination marker -> {
                var destination = ((RoadAssetKey.Destination) key).destination();
                if (!destinations.containsKey(destination.digest())) throw invalid("Unexpected indexed road destination");
                if (!marker.hints().isEmpty()) hintedDestinations = Math.incrementExact(hintedDestinations);
                if (marker.policyPages() > 0) policyDestinations = Math.incrementExact(policyDestinations);
                destinations.put(destination.digest(), RoadPageCodec.encode(new RoadIndex.Destination(marker.target())));
                index.changed();
                add(unclaimed, destination.digest());
            }
            case RoadIndex.Policy ignored -> policyPages = Math.incrementExact(policyPages);
            case RoadIndex.Approach(var route) -> {
                String destination = route.destination().digest();
                boolean approved = explicit.containsKey(destination);
                var approval = approved ? remove(approvals, approvalKey(route.destination(), route.fromId())) : null;
                var automaticKey = PagedNavigationFile.allAutomaticApproaches(format)
                    ? approvalKey(route.destination(), route.fromId()) : destination;
                if (!destinations.containsKey(destination)
                        || proofSource == null && route.cost() > NavigationValidationInput.MAX_FINAL_APPROACH_COST
                        || approved && approval == null || proofSource != null && !approved
                        || !approved && !add(automatic, automaticKey)
                        || !hasDestinationMarker(route))
                    throw invalid("Unexpected road destination approach");
                remove(unclaimed, destination);
                UUID approvalId = null;
                if (proofSource != null) {
                    var value = ByteBuffer.wrap(approval);
                    approvalId = new UUID(value.getLong(), value.getLong());
                }
                verifyPassage(route, ids, null, 0, 0, decoded.assets(), Direction.FORWARD, approvalId);
                if (destinationHints != null) destinationHints.approach(route);
                if (destinationPolicies != null) destinationPolicies.approach(route);
            }
            default -> throw invalid("Unexpected road index page kind");
        }
    }

    private void verifyEntryJoin(RoadAssetKey.EntryJoin key, RoadIndex.EntryJoin join) throws IOException {
        var outgoing = new RoadAssetKey.Outgoing(join.point(), join.outgoingPage());
        var marker = point(join.point());
        if (proofSource == null || marker == null
                || !(RoadPageCodec.decode(outgoing, reader.read(outgoing), format, checkpoint) instanceof RoadIndex.Outgoing page))
            throw invalid("Entry join is missing its directed road marker");
        var road = page.routes().stream().filter(route -> route.id() == join.passage()).findFirst()
            .orElseThrow(() -> invalid("Entry join names an unknown directed road"));
        var geometry = new RoadAssetKey.Geometry(road.id(), 0);
        if (!(RoadPageCodec.decode(geometry, reader.read(geometry), format, checkpoint) instanceof RoadIndex.Geometry first)
                || first.corridor() == null)
            throw invalid("Entry join lacks its authenticated corridor");
        RoadEntryJoins.validate(proofSource, physical, key, join, road, first.corridor(), marker.binding(), checkpoint);
    }

    private void verifyPoint(CompiledPathNetwork.Point point, RoadIndex.NodeGate gate) throws IOException {
        var source = remove(expectedPoints, NavigationScratchIndex.key(point.id()));
        var node = physical.node(point.binding(), checkpoint).geometry();
        var position = source == null ? null : ByteBuffer.wrap(source);
        if (position == null || !point.position().equals(new Vec3(position.getDouble(), position.getDouble(), position.getDouble()))
                || !node.position().equals(point.position()) || node.kind() != NavigationNodeKind.GROUND)
            throw invalid("Road point differs from source or physical binding");
        if (PagedNavigationFile.nodeGateProofs(format)) {
            var expected = AuthoredCorridorInputs.gate(proofSource, point.id());
            if (expected == null || !new RoadIndex.NodeGate(expected.id(), expected.horizontal(), expected.vertical()).equals(gate))
                throw invalid("Road node gate differs from pinned source");
        }
        pointCount = Math.incrementExact(pointCount);
        if (destinationHints != null) destinationHints.point();
    }

    private void verifySpatial(RoadAssetKey.Spatial key, RoadIndex.Spatial spatial) throws IOException {
        if (!key.coordinate().equals(spatialOwner)) {
            if (spatialMore) throw invalid("Missing road spatial continuation");
            spatialOwner = key.coordinate();
            spatialOrdinal = 0;
        } else if (!spatialMore) throw invalid("Unexpected road spatial continuation");
        if (key.ordinal() != spatialOrdinal++) throw invalid("Out-of-order road spatial continuation");
        for (var point : spatial.points()) {
            if (!point.equals(point(point.id())) || !add(indexedSpatially, NavigationScratchIndex.key(point.id())))
                throw invalid("Incorrect road spatial point");
        }
        spatialMore = spatial.more();
    }

    private void verifyOutgoing(RoadAssetKey.Outgoing key, RoadIndex.Outgoing outgoing, SortedRoadRecords ids,
            RoadEntryPages entries, Map<RoadAssetKey, byte[]> bundled) throws IOException {
        if (!key.point().equals(outgoingOwner)) {
            if (outgoingMore) throw invalid("Missing road adjacency continuation");
            outgoingOwner = key.point();
            outgoingOrdinal = 0;
        } else if (!outgoingMore) throw invalid("Unexpected road adjacency continuation");
        if (key.ordinal() != outgoingOrdinal++) throw invalid("Out-of-order road adjacency continuation");
        for (int offset = 0; offset < outgoing.routes().size(); offset++) {
            var route = outgoing.routes().get(offset);
            var direction = remove(directions, directionKey(route.linkId(), route.fromId(), route.toId()));
            if (direction == null)
                throw invalid("Unexpected directed road connection");
            verifyPassage(route, ids, entries, key.ordinal(), offset, bundled,
                direction[0] == 0 ? Direction.FORWARD : Direction.REVERSE, null);
            if (destinationHints != null) destinationHints.road(route, key.ordinal());
            if (destinationPolicies != null) destinationPolicies.road(route, key.ordinal());
        }
        outgoingMore = outgoing.more();
    }

    private CompiledPathNetwork.Point point(UUID id) throws IOException {
        var key = new RoadAssetKey.Point(id);
        return RoadPageCodec.decode(key, reader.read(key), format, checkpoint) instanceof RoadIndex.Point(var point, var ignored)
            ? point : null;
    }

    private void verifyPassage(RoadIndex.Descriptor route, SortedRoadRecords ids, RoadEntryPages entries,
            long outgoingPage, int outgoingOffset, Map<RoadAssetKey, byte[]> bundled, Direction direction, UUID approval)
            throws IOException {
        ids.add(ByteBuffer.allocate(Long.BYTES).putLong(route.id()).array());
        passageCount = Math.incrementExact(passageCount);
        var start = point(route.fromId());
        var end = route.toId() == null ? null : point(route.toId());
        if (start == null || !start.position().equals(route.from()) || route.destination() == null
                && (end == null || !end.position().equals(route.to())))
            throw invalid("Road passage endpoints disagree with marker bindings");
        var ref = start.binding();
        var proof = proofChecker(route, start, end, direction, approval);
        if (proof != null) proof.start(physical.node(ref, checkpoint).geometry());
        var position = route.from();
        double cost = 0;
        long remaining = route.pieces();
        var suffixes = new SuffixCheck(route);
        try (var portals = new SortedRoadRecords(scratch, portalRecordBytes(suffixes.present),
                RoadArtifactValidation::comparePortalRecords, checkpoint)) {
            for (long ordinal = 0; ordinal < route.chunks(); ordinal++) {
                var key = new RoadAssetKey.Geometry(route.id(), ordinal);
                var payload = required(key, bundled);
                var geometry = proof == null ? null : (RoadIndex.Geometry) RoadPageCodec.decode(key, payload, format, checkpoint);
                if (PagedNavigationFile.corridorEnvelopes(format) && ordinal == 0)
                    proof.verifyEnvelope(geometry.corridor());
                var chunk = geometry == null ? PathAssetCodec.decodeChunk(payload, true, true, checkpoint) : null;
                var pieces = geometry == null ? chunk.pieces() : geometry.pieces();
                if (pieces.size() != Math.min(remaining, RoadIndex.PIECES_PER_PAGE))
                    throw invalid("Wrong road geometry continuation extent");
                for (int i = 0; i < pieces.size(); i++) {
                    var piece = pieces.get(i);
                    var corridorWitness = geometry == null ? null : geometry.corridorWitnesses().get(i);
                    var witness = corridorWitness == null ? chunk.witnesses().get(i) : corridorWitness.physical();
                    if (!ref.equals(witness.from())) throw invalid("Road route leaves witnessed physical chain");
                    var resolved = physical.arc(witness, checkpoint);
                    var arc = resolved.geometry();
                    if (!position.equals(piece.from()) || !resolved.source().position().equals(piece.from())
                            || arc.traversal() != piece.traversal() || arc.cost() != piece.cost()
                            || !arc.passage().equals(piece.passage())
                            || !arc.portals().stream().distinct().sorted().toList().equals(piece.portals()))
                        throw invalid("Road geometry differs from witnessed physical arc");
                    if (proof != null) proof.accept(resolved.source(), arc, corridorWitness.transition());
                    suffixes.accept(piece.cost());
                    long firstPiece = ordinal * RoadIndex.PIECES_PER_PAGE + i;
                    if (entries != null && firstPiece > 0) {
                        entries.add(new RoadIndex.Entry(ref, position, route.fromId(), outgoingPage, outgoingOffset, firstPiece));
                    }
                    for (var portal : piece.portals()) portals.add(portalRecord(portal, firstPiece, suffixes.present));

                    ref = arc.target();
                    position = piece.to();
                    cost += piece.cost();
                }
                remaining -= pieces.size();
            }
            var dependencies = new DependencyCheck(route, bundled, suffixes.present);
            portals.visitUnique(RoadArtifactValidation::comparePortalPositions, dependencies::accept);
            dependencies.finish();
        }
        suffixes.finish();
        if (remaining != 0 || !position.equals(route.to()) || (end != null && !ref.equals(end.binding()))
                || !RoutedCostChecks.matches(cost, route.cost(), route.pieces()))
            throw invalid("Road passage disagrees with descriptor");
        if (route.destination() != null && physical.node(ref, checkpoint).geometry().kind() != NavigationNodeKind.GROUND)
            throw invalid("Road approach ends without a ground witness");
        if (proof != null) proof.finish(ref, physical.node(ref, checkpoint).geometry());
    }

    private final class SuffixCheck {
        private final RoadIndex.Descriptor route;
        private final boolean present;
        private RoadIndex.Suffix page;
        private long ordinal;
        private int offset;
        private double previous;

        SuffixCheck(RoadIndex.Descriptor route) throws IOException {
            this.route = route;
            var key = new RoadAssetKey.Suffix(route.id(), 0);
            byte[] first = pagedPolicies ? reader.read(key) : null;
            present = first != null;
            if (present) {
                suffixedPassages = Math.incrementExact(suffixedPassages);
                expectedPayloads = Math.incrementExact(expectedPayloads);
                load(key, first);
                previous = next();
                if (previous != route.cost()) throw invalid("Road suffix cost disagrees with descriptor");
            }
        }

        void accept(double pieceCost) throws IOException {
            if (!present) return;
            double suffix = next();
            if (previous != pieceCost + suffix) throw invalid("Road suffix cost disagrees with witnessed piece");
            previous = suffix;
        }

        private double next() throws IOException {
            if (offset == page.costs().size()) {
                var key = new RoadAssetKey.Suffix(route.id(), ++ordinal);
                load(key, required(key, Map.of()));
            }
            return page.costs().get(offset++);
        }

        private void load(RoadAssetKey.Suffix key, byte[] payload) throws IOException {
            if (!(RoadPageCodec.decode(key, payload, format, checkpoint) instanceof RoadIndex.Suffix suffix)
                    || suffix.costs().size() != Math.min(RoadIndex.PIECES_PER_PAGE,
                        route.pieces() - key.ordinal() * RoadIndex.PIECES_PER_PAGE + 1))
                throw invalid("Wrong road suffix continuation extent");
            page = suffix;
            offset = 0;
        }

        void finish() throws IOException {
            if (present && previous != 0) throw invalid("Road terminal suffix cost is nonzero");
        }
    }

    private CorridorProofValidation proofChecker(RoadIndex.Descriptor route, CompiledPathNetwork.Point start,
            CompiledPathNetwork.Point end, Direction direction, UUID approval) throws IOException {
        if (proofSource == null) return null;

        var profile = PagedNavigationFile.movement(format);
        if (route.linkId() != null)
            return CorridorProofValidation.connection(proofSource, route.linkId(), direction, start, end, profile);
        var destination = proofSource.destination(route.target().objectId())
            .orElseThrow(() -> invalid("Missing source road destination"));
        return CorridorProofValidation.approach(proofSource, approval, destination, start, profile);
    }

    private final class DependencyCheck {
        private final RoadIndex.Descriptor route;
        private final Map<RoadAssetKey, byte[]> bundled;
        private final boolean occurrences;
        private final java.security.MessageDigest digest = PackageHashes.sha256Digest();
        private RoadIndex.Dependencies page;
        private long count, ordinal;
        private int offset;

        DependencyCheck(RoadIndex.Descriptor route, Map<RoadAssetKey, byte[]> bundled, boolean occurrences) {
            this.route = route;
            this.bundled = bundled;
            this.occurrences = occurrences;
        }

        void accept(byte[] bytes) throws IOException {
            var record = ByteBuffer.wrap(bytes);
            var position = BlockPos.of(record.getLong());
            if (count == route.dependencies()) throw invalid("Road is missing witnessed portal dependencies");
            if (offset == 0) {
                var key = new RoadAssetKey.Dependencies(route.id(), ordinal++);
                page = (RoadIndex.Dependencies) RoadPageCodec.decode(key, required(key, bundled), format, checkpoint);
                long left = route.dependencies() - count;
                if (page.positions().size() != Math.min(left, RoadIndex.PORTALS_PER_PAGE)
                        || page.more() != (left > RoadIndex.PORTALS_PER_PAGE)
                        || page.lastPieces().size() != (occurrences ? page.positions().size() : 0))
                    throw invalid("Wrong road dependency continuation extent");
            }
            if (!position.equals(page.positions().get(offset)) || occurrences && record.getLong() != page.lastPieces().get(offset))
                throw invalid("Road dependency differs from physical witness");
            if (++offset == page.positions().size()) offset = 0;
            count++;
            digest.update(bytes, 0, Long.BYTES);
        }

        void finish() throws IOException {
            if (count != route.dependencies() || !java.util.HexFormat.of().formatHex(digest.digest()).equals(route.portalDigest()))
                throw invalid("Incorrect road dependency count or digest");
        }
    }

    private byte[] required(RoadAssetKey key, Map<RoadAssetKey, byte[]> bundled) throws IOException {
        var bytes = reader.read(key);
        if (bytes == null) throw invalid("Missing road passage payload");
        var copy = bundled.get(key);
        if (copy != null && !Arrays.equals(copy, bytes)) throw invalid("Bundled road asset differs from its indexed payload");
        expectedPayloads = Math.incrementExact(expectedPayloads);
        return bytes;
    }

    static int portalRecordBytes(boolean occurrences) { return occurrences ? 2 * Long.BYTES : Long.BYTES; }

    static byte[] portalRecord(BlockPos portal, long piece, boolean occurrences) {
        var buffer = ByteBuffer.allocate(portalRecordBytes(occurrences)).putLong(portal.asLong());
        if (occurrences) buffer.putLong(piece);
        return buffer.array();
    }

    static int comparePortalRecords(byte[] first, byte[] second) {
        int order = comparePortalPositions(first, second);
        return order == 0 && first.length > Long.BYTES
            ? Long.compare(ByteBuffer.wrap(second).getLong(Long.BYTES), ByteBuffer.wrap(first).getLong(Long.BYTES)) : order;
    }

    static int comparePortalPositions(byte[] first, byte[] second) {
        return BlockPos.of(ByteBuffer.wrap(first).getLong()).compareTo(BlockPos.of(ByteBuffer.wrap(second).getLong()));
    }

    private static InvalidNavigationArtifactException invalid(String message) { return new InvalidNavigationArtifactException(message); }
}
