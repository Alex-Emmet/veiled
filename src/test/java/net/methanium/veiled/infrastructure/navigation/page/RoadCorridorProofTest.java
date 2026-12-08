package net.methanium.veiled.infrastructure.navigation.page;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntFunction;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.navigation.compilation.CorridorProofValidation;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler.ProvenRouteSteps;
import net.methanium.veiled.spatial.navigation.page.LinearMotion;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.CorridorCrossing;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.CorridorTransition;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Control;
import net.methanium.veiled.map.persistence.AuthoredNavigation.ControlRole;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Corridor;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Envelope;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Gate;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Owner;
import net.methanium.veiled.map.persistence.AuthoredNavigation.OwnerKind;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Position;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Traversal;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RoadCorridorProofTest {
    private static final Runnable CHECKPOINT = () -> {};
    private static final int GATE_NODE = RoadIndex.PIECES_PER_PAGE;
    private static final int END_NODE = GATE_NODE + 1;
    private static final NavigationPageId PAGE = NavigationPageId.at(0, 0, 0);
    private static final UUID CORRIDOR = new UUID(0, 4);
    private static final UUID WAYPOINT = new UUID(0, 5);
    private static final UUID DESTINATION = new UUID(0, 8);
    private static final UUID APPROVAL = new UUID(0, 9);
    private static final PositionRegion TARGET = new PositionRegion(
        new PositionRegion(1.0625, 1, 2, 0, 0, .125).target(), DESTINATION);
    private static final Point START = new Point(new UUID(0, 1), position(0), ref(0));
    private static final Point END = new Point(new UUID(0, 2), position(END_NODE), ref(END_NODE));
    private static final PathLink LINK = new PathLink(new UUID(0, 3), START.id(), END.id(), PathLink.Direction.FORWARD);

    @TempDir Path scratch;

    @Test void authenticatesWitnessesAndCarriesTheirStateAcrossPageBoundaries() throws Exception {
        try (var db = database(); var view = source(db); var artifact = seal("good", view, true, i -> transition(i, 0))) {
            assertEquals(PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT, artifact.identity().formatVersion());
            assertEquals(NavigationMovementProfile.V6.id(), artifact.identity().movementProfile());
            assertEquals(NavigationMetadata.CORRIDOR_ENVELOPE_SEMANTICS,
                NavigationMetadata.compilationSemantics(artifact.identity().formatVersion()));

            var pointKey = new RoadAssetKey.Point(END.id());
            var pointTransfer = artifact.transferPath(pointKey, CHECKPOINT);
            var point = assertInstanceOf(RoadIndex.Point.class,
                PagedNavigationFile.receiveRoad(artifact.header(), pointKey, pointTransfer, CHECKPOINT));
            assertEquals(END, point.point());
            assertEquals(new RoadIndex.NodeGate(new UUID(0, 7), .125, .25), point.gate());
            pointTransfer[pointTransfer.length - 1] ^= 1;
            assertThrows(InvalidNavigationArtifactException.class,
                () -> PagedNavigationFile.receiveRoad(artifact.header(), pointKey, pointTransfer, CHECKPOINT));

            var firstKey = new RoadAssetKey.Geometry(0, 0);
            var first = assertInstanceOf(RoadIndex.Geometry.class, artifact.road(firstKey, CHECKPOINT));
            var envelope = new RoadIndex.DirectedCorridor(CORRIDOR, Direction.FORWARD, new Envelope(.5, 0, 2),
                Set.of(Traversal.WALK), START.position(), List.of(new RoadIndex.CorridorWaypoint(WAYPOINT, position(GATE_NODE))), END.position());
            assertEquals(envelope, first.corridor());
            var proof = first.corridorWitnesses().getLast();
            assertEquals(new PhysicalArcRef(ref(GATE_NODE - 1), 0), proof.physical());
            assertEquals(transition(GATE_NODE - 1, 0), proof.transition());

            var nextKey = new RoadAssetKey.Geometry(0, 1);
            byte[] transfer = artifact.transferPath(nextKey, CHECKPOINT);
            var next = assertInstanceOf(RoadIndex.Geometry.class,
                PagedNavigationFile.receiveRoad(artifact.header(), nextKey, transfer, CHECKPOINT));
            assertNull(next.corridor());
            assertEquals(transition(GATE_NODE, 0), next.corridorWitnesses().getFirst().transition());

            var terminalKey = new RoadAssetKey.Approach(START.id(), DestinationKey.authored(TARGET));
            var terminal = assertInstanceOf(RoadIndex.Approach.class, artifact.road(terminalKey, CHECKPOINT));
            assertEquals(0, terminal.route().pieces());

            var outgoing = new RoadAssetKey.Outgoing(START.id(), 0);
            var bundle = PagedNavigationFile.receiveRoadTransfer(artifact.header(), outgoing,
                artifact.transferPath(outgoing, CHECKPOINT), CHECKPOINT);
            assertEquals(first, bundle.bundled().get(firstKey));
            transfer[transfer.length - 1] ^= 1;
            assertThrows(InvalidNavigationArtifactException.class,
                () -> PagedNavigationFile.receiveRoad(artifact.header(), nextKey, transfer, CHECKPOINT));

            var header = java.util.HexFormat.of().formatHex(artifact.header());
            var manifest = new NavigationManifestPayload(UUID.randomUUID(), 0,
                "minecraft:overworld", definition().artifactRevision(), artifact.identity().rootHash(), 1, 0, header);
            assertEquals(NavigationRoutingPolicy.AUTHORED_REQUIRED, manifest.routingPolicy());
        }
    }

    @Test void earlierStrictFormatsRemainReadableWithoutEnvelopeGeometry() throws Exception {
        try (var db = database(); var view = source(db)) {
            for (int format : List.of(PagedNavigationFile.CORRIDOR_PROOF_FORMAT, PagedNavigationFile.NODE_GATE_PROOF_FORMAT)) {
                try (var artifact = seal("earlier-" + format, view, true, i -> transition(i, 0), format)) {
                    var point = assertInstanceOf(RoadIndex.Point.class, artifact.road(new RoadAssetKey.Point(END.id()), CHECKPOINT));
                    var gate = PagedNavigationFile.nodeGateProofs(format) ? new RoadIndex.NodeGate(new UUID(0, 7), .125, .25) : null;
                    assertEquals(new RoadIndex.Point(END, gate), point);
                    var road = assertInstanceOf(RoadIndex.Geometry.class, artifact.road(new RoadAssetKey.Geometry(0, 0), CHECKPOINT));
                    assertEquals(transition(GATE_NODE - 1, 0), road.corridorWitnesses().getLast().transition());
                    assertNull(road.corridor());
                }
            }
        }
    }

    @Test void pinnedValidationRejectsADifferentEnvelopeWithTheSameCorridorIdentity() throws Exception {
        try (var db = database(); var view = source(db)) {
            var proof = CorridorProofValidation.connection(view, LINK.id(), Direction.FORWARD, START, END, NavigationMovementProfile.V6);
            var expected = proof.envelope();
            var altered = new RoadIndex.DirectedCorridor(expected.id(), expected.direction(), new Envelope(.75, 0, 2),
                expected.traversals(), expected.from(), expected.waypoints(), expected.to());
            proof.verifyEnvelope(expected);
            assertThrows(InvalidNavigationArtifactException.class, () -> proof.verifyEnvelope(altered));

            var geometry = PathAssetCodec.encodeChunk(List.of(piece(0)), List.of(new PhysicalArcRef(ref(0), 0)), true, CHECKPOINT);
            var encoded = RoadCorridorProofCodec.encode(geometry, List.of(transition(0, 0)), true, expected);
            assertEquals(expected, RoadCorridorProofCodec.decode(encoded, true, CHECKPOINT).corridor());
            encoded[Integer.BYTES + geometry.length + 18] = 2;
            assertThrows(InvalidNavigationArtifactException.class, () -> RoadCorridorProofCodec.decode(encoded, true, CHECKPOINT));
        }
    }

    @Test void sealRejectsUnsupportedProofEvidenceDespiteAuthenticPages() throws Exception {
        try (var db = database(); var view = source(db)) {
            var rejected = assertThrows(InvalidNavigationArtifactException.class,
                () -> seal("bad", view, true, i -> transition(i, 1)));
            assertTrue(rejected.getMessage().contains("certified physical movement"));
            var absent = assertThrows(InvalidNavigationArtifactException.class,
                () -> seal("uncertified", view, false, i -> transition(i, 0)));
            assertTrue(absent.getMessage().contains("certified physical movement"));
            var mismatched = assertThrows(InvalidNavigationArtifactException.class, () -> seal("wrong", view, true, i -> {
                var expected = transition(i, 0);
                return new CorridorTransition(new UUID(0, 100), expected.direction(), expected.semantic(),
                    expected.fromSection(), expected.toSection(), expected.crossings());
            }));
            assertTrue(mismatched.getMessage().contains("envelope disagrees with its proof context"));
            try (var staging = Files.newInputStream(scratch.resolve("bad.bin"))) {
                assertEquals(0, PagedNavigationFile.detectFormat(staging));
            }
        }
    }

    @Test void separatesLegacyPayloadsAndRejectsBrokenProofEncoding() throws Exception {
        var key = new RoadAssetKey.Geometry(0, 0);
        var witness = new PhysicalArcRef(ref(0), 0);
        var geometry = PathAssetCodec.encodeChunk(List.of(piece(0)), List.of(witness), true, CHECKPOINT);
        var legacy = assertInstanceOf(RoadIndex.Geometry.class, RoadPageCodec.decode(key, geometry,
            PagedNavigationFile.FORMAT_VERSION, CHECKPOINT));
        assertTrue(legacy.corridorWitnesses().isEmpty());

        var proven = RoadCorridorProofCodec.encode(geometry, List.of(transition(0, 0)), false, null);
        assertThrows(InvalidNavigationArtifactException.class, () -> RoadPageCodec.decode(key, geometry,
            PagedNavigationFile.CORRIDOR_PROOF_FORMAT, CHECKPOINT));
        assertThrows(InvalidNavigationArtifactException.class, () -> RoadPageCodec.decode(key, proven,
            PagedNavigationFile.FORMAT_VERSION, CHECKPOINT));
        assertThrows(InvalidNavigationArtifactException.class, () ->
            RoadCorridorProofCodec.decode(Arrays.copyOf(proven, proven.length - 1), false, CHECKPOINT));
        assertThrows(InvalidNavigationArtifactException.class, () ->
            RoadCorridorProofCodec.decode(Arrays.copyOf(proven, proven.length + 1), false, CHECKPOINT));
        var semantic = Integer.BYTES + geometry.length + 16 + 1;
        proven[semantic]++;
        assertThrows(InvalidNavigationArtifactException.class, () -> RoadCorridorProofCodec.decode(proven, false, CHECKPOINT));
    }

    private H2SourceDatabase database() throws Exception {
        return H2SourceDatabase.create(Files.createDirectory(scratch.resolve("source")), 1);
    }

    private PathSourceRepository.View source(H2SourceDatabase db) {
        var repository = db.repository();
        var actor = UUID.randomUUID();
        var base = repository.createAuthoredMap(UUID.randomUUID(), UUID.randomUUID(), actor);
        var gate = position(GATE_NODE);
        var changes = List.<PathSourceRepository.Change>of(
            new PathSourceRepository.Put(sourcePoint(START)), new PathSourceRepository.Put(sourcePoint(END)),
            new PathSourceRepository.Put(new PathSourceRepository.Link(LINK)),
            new PathSourceRepository.Put(new Gate(new UUID(0, 6), START.id(), 0, 0)),
            new PathSourceRepository.Put(new Gate(new UUID(0, 7), END.id(), .125, .25)),
            new PathSourceRepository.Put(new Corridor(CORRIDOR, new Owner(OwnerKind.LINK, LINK.id()),
                new Envelope(.5, 0, 2), Set.of(Traversal.WALK))),
            new PathSourceRepository.Put(new Control(WAYPOINT, CORRIDOR, 0,
                new Position(gate.x, gate.y, gate.z), ControlRole.WAYPOINT)),
            new PathSourceRepository.Put(new PathSourceRepository.Destination(DESTINATION,
                PathSourceRepository.DestinationKind.SPAWN, TARGET)),
            new PathSourceRepository.Put(new PathSourceRepository.Policy(DESTINATION, PathSourceRepository.Configuration.EXPLICIT)),
            new PathSourceRepository.Put(new PathSourceRepository.Approach(APPROVAL, DESTINATION, START.id())),
            new PathSourceRepository.Put(new Corridor(new UUID(0, 10), new Owner(OwnerKind.APPROACH, APPROVAL),
                new Envelope(.5, 0, 2), Set.of(Traversal.WALK))),
            new PathSourceRepository.Put(new Control(new UUID(0, 11), new UUID(0, 10), 0,
                new Position(1.0625, 1, 2), ControlRole.TERMINAL_ANCHOR)));
        var edit = new PathSourceRepository.Edit(base, UUID.randomUUID(), actor, changes);
        var result = assertInstanceOf(PathSourceRepository.Confirmed.class, repository.edit(edit, 32));
        assertEquals(PathSourceRepository.OutcomeKind.APPLIED, result.outcome().kind());
        return repository.pin(result.outcome().committed().orElseThrow());
    }

    private PagedNavigationFile seal(String name, PathSourceRepository.View view, boolean certify,
            IntFunction<CorridorTransition> proofs)
            throws IOException {
        return seal(name, view, certify, proofs, PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT);
    }

    private PagedNavigationFile seal(String name, PathSourceRepository.View view, boolean certify,
            IntFunction<CorridorTransition> proofs, int format) throws IOException {
        var path = scratch.resolve(name + ".bin");
        var identity = ShardedNavigationFile.write(path, sink -> writePhysical(sink, certify), CHECKPOINT);
        RoadArtifactWriter.sealCorridorProofs(path, identity, definition(), view, format, output -> {
            output.points(List.of(START, END));
            output.routedConnection(LINK.id(), START, END, (ProvenRouteSteps) sink -> {
                for (int i = 0; i < END_NODE; i++) {
                    sink.accept(new PhysicalArcRef(ref(i), 0), piece(i), proofs.apply(i));
                }
            });
            output.routedTerminal(START, DestinationKey.authored(TARGET), TARGET, (ProvenRouteSteps) sink -> {});
            return List.of();
        }, CHECKPOINT);
        return PagedNavigationFile.open(path, CHECKPOINT);
    }

    private static void writePhysical(ShardedNavigationFile.PageSink sink, boolean certify) throws IOException {
        var nodes = new ArrayList<ShardedNavigationPage.Node>();
        for (int i = 0; i <= END_NODE; i++) {
            nodes.add(new ShardedNavigationPage.Node(new NavigationNode(i, position(i)), i < END_NODE ? 1 : 0, i == 0 ? 0 : 1));
        }
        sink.append(new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(PAGE, 0), nodes));
        for (int i = 0; i <= END_NODE; i++) {
            if (i < END_NODE) {
                var key = ShardedNavigationPage.Key.adjacency(ref(i), ShardedNavigationPage.Kind.OUTGOING, 0);
                var piece = piece(i);
                var motion = certify ? new LinearMotion(NavigationMovementProfile.V6, piece.passage()) : null;
                sink.append(new ShardedNavigationPage.Outgoing(key, List.of(new NavigationPage.Arc(ref(i + 1),
                    piece.traversal(), piece.cost(), piece.passage(), piece.portals(), motion))));
            }
            if (i > 0) {
                var key = ShardedNavigationPage.Key.adjacency(ref(i), ShardedNavigationPage.Kind.INCOMING, 0);
                sink.append(new ShardedNavigationPage.Incoming(key, List.of(ref(i - 1))));
            }
        }
    }

    private static MapDefinition definition() {
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "proof", "Proof", "proof", new CircularPlayArea(2, 2, 5),
            new VerticalPlayBounds(0, 12), null, List.of(), List.of(), GameConfigs.standard(), 1, null, null, 1,
            MapKind.MATCH, SpatialMetadata.EMPTY, null, PathNetworkDefinition.EMPTY);
    }

    private static CorridorTransition transition(int index, int segment) {
        return new CorridorTransition(CORRIDOR, Direction.FORWARD, RoadIndex.CORRIDOR_TRACE_SEMANTICS,
            index >= GATE_NODE ? 1 : 0, index + 1 >= GATE_NODE ? 1 : 0,
            index == GATE_NODE - 1 ? List.of(new CorridorCrossing(WAYPOINT, segment)) : List.of());
    }

    private static CompiledPathPiece piece(int i) {
        var from = position(i);
        var passage = List.of(position(i + 1));
        return new CompiledPathPiece(from, TraversalType.WALK, TraversalType.WALK.passageCost(from, passage), passage, List.of());
    }

    private static PathSourceRepository.Point sourcePoint(Point point) {
        var p = point.position();
        return new PathSourceRepository.Point(new PathPoint(point.id(), p.x, p.y, p.z));
    }

    private static Vec3 position(int i) { return new Vec3(1 + i * .03125, 1, 2); }
    private static NavigationNodeRef ref(int i) { return new NavigationNodeRef(PAGE, 0, i); }
}
