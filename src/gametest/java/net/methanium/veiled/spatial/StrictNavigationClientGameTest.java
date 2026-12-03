package net.methanium.veiled.spatial;

import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.CHECKPOINT;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.MAP;
import static net.methanium.veiled.spatial.PagedNavigationClientGameTest.REVISION;

import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.methanium.veiled.client.navigation.NavigationPathRenderer;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;
import net.methanium.veiled.map.persistence.ImmutableMapPublication;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository.*;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationAccessPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class StrictNavigationClientGameTest implements FabricClientGameTest {
    private static final Vec3 START = new Vec3(13.5, 97, 5.5);
    private static final Vec3 WAYPOINT = new Vec3(15.5, 97, 5.5);
    private static final Vec3 GATE = new Vec3(16.5, 97, 5.5);
    private static final Vec3 GOAL = new Vec3(17.5, 97, 5.5);
    private static final int TIMEOUT = 600;

    @Override public void runTest(ClientGameTestContext test) {
        try (var world = test.worldBuilder().createServer(TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            var player = PagedNavigationClientGameTest.readyPlayer(test);
            var fixture = world.computeOnServer(server -> {
                var level = server.getPlayerList().getPlayer(player).level();
                for (var block : BlockPos.betweenClosed(8, 96, 0, 21, 100, 11)) {
                    level.setBlockAndUpdate(block, (block.getY() == 96 ? Blocks.STONE_BRICKS : Blocks.AIR).defaultBlockState());
                }
                return new PagedNavigationClientGameTest.Fixture(START, GATE, GOAL, server.getWorldPath(LevelResource.ROOT).resolve(MAP));
            });
            var definition = PagedNavigationClientGameTest.definition(fixture, PathNetworkDefinition.EMPTY);
            var store = new NavigationArtifactStore(fixture.root());
            try (var db = H2SourceDatabase.create(Files.createDirectories(fixture.root().resolve("strict-source")), 2);
                 var worker = new WorldIoExecutor("strict-navigation-client-test", 4)) {
                var expected = publishNavigation(db, definition, store);
                try (var source = store.loadPublishedSource(MAP, REVISION, expected, CHECKPOINT, null)) {
                    var data = new NavigationTransferData(source, worker, new NavigationAccounting());
                    var mounted = world.computeOnServer(server -> PagedNavigationClientGameTest.mount(server, player, fixture, definition.paths(), data));
                    try {
                        verifyGuidance(test, allowed -> world.runOnServer(server ->
                            ServerPlayNetworking.send(server.getPlayerList().getPlayer(player), new NavigationAccessPayload(
                                mounted.context().value(), mounted.sequence(), data.hash(), allowed ? 101 : 100,
                                allowed, Set.of(), 0, 1, Set.of()))));
                    } catch (AssertionError failure) {
                        var state = test.computeOnClient(client -> "position=" + client.player.position()
                            + ", grounded=" + client.player.onGround() + ", target=" + ClientSpatialState.target()
                            + ", status=" + ClientNavigationService.status() + ", cursor=" + cursor());
                        throw new AssertionError("Strict client guidance failed at " + state, failure);
                    } finally {
                        world.runOnServer(server -> PagedNavigationClientGameTest.unmount(server, player, mounted));
                    }
                }
            }
        } catch (IOException | SQLException failure) {
            throw new AssertionError("Could not publish or open strict navigation fixture", failure);
        }
    }

    private static PublishedNavigationInput publishNavigation(H2SourceDatabase db, MapDefinition map, NavigationArtifactStore store)
            throws IOException, SQLException {
        var revision = seedSource(db.repository(), map);
        var repository = db.publications();
        var snapshot = PublicationReceiptBinding.digest("strict-navigation-client-fixture");
        try (var view = db.repository().pin(revision)) {
            var identity = PinnedNavigationIdentity.capture(view, map, CHECKPOINT);
            var publication = ImmutableMapPublication.begin(repository, revision, map, UUID.randomUUID(), id(12), snapshot,
                new Compatibility(1, "fixture", snapshot, "fixture"), identity);
            var format = publication.intent().compatibility(ArtifactKind.NAVIGATION);
            repository.cancel(publication.intent());
            if (format.formatVersion() != PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT)
                throw new AssertionError("Editor intent chose the wrong navigation format: " + format);

            var intent = new Intent(UUID.randomUUID(), id(12), revision, snapshot, repository.headId(revision.mapId()),
                Policy.CURRENT_DRAFT, Map.of(ArtifactKind.NAVIGATION, format));
            repository.begin(intent);
            var compileSource = new NavigationCompileSource(revision, () -> db.repository().pin(revision), false, true);
            try (var staged = store.prepare(geometry(map), compileSource, CHECKPOINT)) {
                staged.installPublication(repository, intent, REVISION);
            }
            var result = repository.publish(intent);
            if (!(result instanceof Confirmed committed) || committed.outcome().state() != State.COMMITTED)
                throw new AssertionError("Strict navigation publication did not commit: " + result);
            try (var published = repository.leasePublication(intent.id()); var bytes = published.open(ArtifactKind.NAVIGATION)) {
                var receipt = published.checked().manifest().artifacts().get(ArtifactKind.NAVIGATION);
                var path = store.path(MAP, REVISION);
                Files.createDirectories(path.getParent());
                Files.copy(bytes, path);
                return PublishedNavigationInput.capture(map, revision, receipt, db.repository()::pin, CHECKPOINT);
            }
        }
    }

    private static CapturedMapGeometry geometry(MapDefinition map) {
        var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) palette.set(x, 0, z, Blocks.STONE_BRICKS.defaultBlockState());
        var flat = new AcousticSectionSnapshot(palette);
        var sections = new HashMap<Long, AcousticSectionSnapshot>();
        for (int x = 0; x <= 1; x++) for (int z = -1; z <= 0; z++) sections.put(SectionPos.asLong(x, 6, z), flat);
        return new CapturedMapGeometry(map, sections);
    }

    private static PathSourceRepository.Revision seedSource(PathSourceRepository repository, MapDefinition map) {
        var actor = id(12);
        var base = repository.createAuthoredMap(id(13), id(14), actor);
        var changes = new ArrayList<PathSourceRepository.Value>(LegacySourceReader.destinations(map));
        var goal = LegacySourceReader.destinationId(map.id(), "location/paged-goal", PagedNavigationClientGameTest.region(GOAL));
        var envelope = new Envelope(.6, 0, 2);
        var walking = Set.of(Traversal.WALK);
        changes.addAll(List.of(
            new PathSourceRepository.Point(new PathPoint(id(1), START.x, START.y, START.z)),
            new PathSourceRepository.Point(new PathPoint(id(2), GATE.x, GATE.y, GATE.z)),
            new PathSourceRepository.Link(new PathLink(id(3), id(1), id(2), PathLink.Direction.FORWARD)),
            new PathSourceRepository.Policy(goal, PathSourceRepository.Configuration.EXPLICIT),
            new PathSourceRepository.Approach(id(5), goal, id(2)),
            new Gate(id(6), id(1), 0, 0), new Gate(id(7), id(2), 0, 0),
            new Corridor(id(8), new Owner(OwnerKind.LINK, id(3)), envelope, walking),
            new Control(id(9), id(8), 0, new Position(WAYPOINT.x, WAYPOINT.y, WAYPOINT.z), ControlRole.WAYPOINT),
            new Corridor(id(10), new Owner(OwnerKind.APPROACH, id(5)), envelope, walking),
            new Control(id(11), id(10), 0, new Position(GOAL.x + .0625, GOAL.y, GOAL.z), ControlRole.TERMINAL_ANCHOR)));
        var edit = new PathSourceRepository.Edit(base, UUID.randomUUID(), actor,
            changes.stream().<PathSourceRepository.Change>map(PathSourceRepository.Put::new).toList());
        if (!(repository.edit(edit, 64) instanceof PathSourceRepository.Confirmed confirmed))
            throw new AssertionError("Strict navigation source edit was uncertain");
        return confirmed.outcome().committed().orElseThrow();
    }

    private static void verifyGuidance(ClientGameTestContext test, Consumer<Boolean> publishAccess) {
        test.waitFor(client -> client.player.onGround() && START.equals(client.player.position()) && cursor() != null, TIMEOUT);
        var rendered = test.computeOnClient(client -> PagedNavigationClientGameTest.renderedGuidance());
        var cursor = test.computeOnClient(client -> cursor());
        var points = rendered.route().waypoints();
        var terminal = points.getLast();
        if (!points.getFirst().equals(START) || !points.contains(GATE) || terminal.equals(GATE)
                || cursor.nextGateOrdinal() != 0 || !cursor.tracedFeet().equals(START)) {
            throw new AssertionError("Expected exact grounded attachment, a gate, and nonzero terminal geometry: " + points);
        }
        PagedNavigationClientGameTest.faceCourse(test);
        test.waitFor(client -> PagedNavigationClientGameTest.surfacesVisible(), TIMEOUT);
        if (System.getenv("VEILED_CAPTURE_NAVIGATION") != null) {
            test.waitTicks(220);
            test.runOnClient(client -> client.gui.toastManager().clear());
        }
        capture(test, "attachment", 12);
        verifyLocalConnector(test, cursor, rendered.generation());
        for (var point : points.subList(1, points.size() - 1)) {
            test.runOnClient(client -> client.player.setPos(point));
            test.waitFor(client -> cursor() == cursor && cursor.tracedFeet().equals(point), TIMEOUT);
            capture(test, point.equals(GATE) ? "gate" : "progress", 8);
            if (point.equals(GATE)) {
                if (cursor.nextGateOrdinal() != 1)
                    throw new AssertionError("The retained route did not advance through its expected gate");
                verifyAccessResume(test, cursor, rendered.generation(), publishAccess);
            }
        }
        test.runOnClient(client -> client.player.setPos(terminal));
        test.waitFor(client -> cursor() == null && Boolean.TRUE.equals(field(cursor, "complete")), TIMEOUT);
        if (!cursor.tracedFeet().equals(terminal) || cursor.nextGateOrdinal() != 1)
            throw new AssertionError("Strict terminal completion did not retain the exact grounded arrival");
        capture(test, "arrival", 12);
        System.out.println("Strict guided navigation traversed " + points + " and completed after crossing its node gate");
    }

    private static void verifyLocalConnector(ClientGameTestContext test, AuthoredJourneyCursor cursor, long generation) {
        var anchor = START.add(.0625, 0, 0);
        var feet = anchor.add(0, 0, .125);
        test.runOnClient(client -> client.player.setPos(feet));
        test.waitFor(client -> {
            var connector = field(NavigationPathRenderer.class, "connector");
            var route = PagedNavigationClientGameTest.renderedGuidance();
            return cursor() == cursor && cursor.tracedFeet().equals(feet) && cursor.nextGateOrdinal() == 0
                && cursor.sourceSegment() == 0 && route != null && route.generation() == generation
                && connector != null && field(connector, "from").equals(feet)
                && ((List<?>) field(connector, "passage")).getLast().equals(anchor);
        }, TIMEOUT);
        capture(test, "local-connector", 12);
    }

    private static void verifyAccessResume(ClientGameTestContext test, AuthoredJourneyCursor cursor, long generation,
            Consumer<Boolean> publishAccess) {
        publishAccess.accept(false);
        test.waitFor(client -> cursor() == cursor && PagedNavigationClientGameTest.renderedGuidance() == null, TIMEOUT);
        capture(test, "access-suspended", 12);
        publishAccess.accept(true);
        test.waitFor(client -> {
            var route = PagedNavigationClientGameTest.renderedGuidance();
            return cursor() == cursor && cursor.nextGateOrdinal() == 1 && route != null
                && route.generation() == generation && PagedNavigationClientGameTest.surfacesVisible();
        }, TIMEOUT);
        capture(test, "access-restored", 12);
        System.out.println("Strict guided navigation resumed the same cursor and gate after access was restored");
    }

    private static void capture(ClientGameTestContext test, String step, int frames) {
        if (System.getenv("VEILED_CAPTURE_NAVIGATION") == null) return;
        test.takeScreenshot("strict-navigation-" + step);
        for (int i = 0; i < frames; i++) {
            test.waitTick();
            test.takeScreenshot("strict-navigation-frame-" + step + "-%02d".formatted(i));
        }
    }

    private static AuthoredJourneyCursor cursor() {
        var paged = field(ClientNavigationService.class, "paged");
        return paged == null ? null : (AuthoredJourneyCursor) field(field(field(paged, "presentation"), "guided"), "cursor");
    }

    private static Object field(Object owner, String name) {
        try {
            var field = (owner instanceof Class<?> type ? type : owner.getClass()).getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner instanceof Class<?> ? null : owner);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Could not read live navigation state " + name, failure);
        }
    }

    private static UUID id(long number) { return new UUID(0, number); }
}
