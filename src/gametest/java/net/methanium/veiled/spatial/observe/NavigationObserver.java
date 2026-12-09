package net.methanium.veiled.spatial.observe;

import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.methanium.veiled.client.screen.VeiledErrorScreen;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceSnapshot;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCompiler;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.AuthoredNavigation;
import net.methanium.veiled.map.persistence.ImmutableMapPublication;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationAccessPayload;
import net.methanium.veiled.server.MapWorldTestFixture;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.PublicLobbyRuntime;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.observe.NavigationScene.MarkerKind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

/** Builds a scenario's scene, compiles and mounts its navigation, drives guidance, and records what the client did. */
@SuppressWarnings("UnstableApiUsage")
public final class NavigationObserver {
    static final String MAP = "navigation-observe";
    static final BlockPos ORIGIN = new BlockPos(0, 96, 0);
    private static final long REVISION = 1;
    private static final Runnable CHECKPOINT = () -> {};
    private static final int SETTLE_TICKS = 40;
    private static final int WALK_LIMIT_TICKS = 2400;
    private static final double WALK_SPEED = .22;
    private static final int FRAME_LIMIT = 900;

    private record Prepared(Path root, MapDefinition compiled, MapDefinition lobby, CapturedMapGeometry geometry) {}
    private record Mounted(PublicLobbyRuntime runtime, SpatialContextId context, long sequence, Runnable detach) {}
    private record ClientRoute(long generation, String target, List<Vec3> waypoints, List<String> segments,
            Vec3 player, Object connector, Object physical) {}

    private final ClientGameTestContext test;
    private final NavigationScenario scenario;
    private final Path output;
    private final boolean capture;
    private final boolean inputWalking;
    private final double gateRadius = Double.parseDouble(
        System.getenv().getOrDefault("VEILED_NAVIGATION_OBSERVE_GATE_RADIUS", ".375"));
    private final double aboveFeet;
    private final NavigationObservation observation = new NavigationObservation();
    private final Vec3 origin = Vec3.atLowerCornerOf(ORIGIN);
    private ArmorStand camera;
    private Vec3[] overview;
    private boolean hudWasHidden;
    private MapKind compiledKind = MapKind.LOBBY;
    private long primingRequest = -1;
    private int tick;

    private NavigationObserver(ClientGameTestContext test, NavigationScenario scenario, Path output, boolean capture) {
        this.test = test;
        this.scenario = scenario;
        this.output = output;
        this.capture = capture;
        var walkingMode = System.getenv("VEILED_NAVIGATION_OBSERVE_WALK");
        inputWalking = walkingMode == null ? !scenario.policy().permitsPhysicalFallback() || scenario.movementTicks() > 0
            : "input".equals(walkingMode);
        aboveFeet = Double.parseDouble(System.getenv().getOrDefault("VEILED_NAVIGATION_OBSERVE_ABOVE_FEET",
            Double.toString(scenario.corridorAboveFeet())));
    }

    /** Runs one scenario in a fresh world and writes {@code report.json}, screenshots, and frames into {@code output}. */
    public static NavigationObservation run(ClientGameTestContext test, NavigationScenario scenario, Path output, boolean capture) {
        return new NavigationObserver(test, scenario, output, capture).observe();
    }

    private NavigationObservation observe() {
        describe();
        try {
            reset(output);
            try (var world = test.worldBuilder().createServer(TestServerProperties.ephemeralPort()); var connection = world.connect()) {
                test.waitFor(client -> client.player != null && client.gui.screen() == null && ClientRoomState.view() != null);
                var player = test.computeOnClient(client -> client.player.getUUID());
                var prepared = world.computeOnServer(server -> prepare(server, server.getPlayerList().getPlayer(player).level()));
                compiledKind = prepared.compiled().kind();
                var store = new NavigationArtifactStore(prepared.root());
                try (var db = H2SourceDatabase.create(Files.createDirectories(prepared.root().resolve("source")), 2);
                     var worker = new WorldIoExecutor("navigation-observe", 4)) {
                    long started = System.nanoTime();
                    PublishedNavigationInput expected;
                    try {
                        expected = publish(db, prepared, store);
                    } finally {
                        observation.compile.compileMs = (System.nanoTime() - started) / 1e6;
                    }
                    try (var source = store.loadPublishedSource(MAP, REVISION, expected, CHECKPOINT, null)) {
                        observation.compile.format = Integer.toString(source.metadata().formatVersion());
                        observation.compile.encodedBytes = source.metadata().encodedBytes();
                        var data = new NavigationTransferData(source, worker, new NavigationAccounting());
                        var mounted = world.computeOnServer(server -> mount(server, player, prepared, data));
                        try (var traces = new NavigationTraceCapture()) {
                            try {
                                drive(world, player, mounted, data, traces);
                            } finally {
                                observation.traces.addAll(traces.drain());
                                NavigationTraceCapture.resolveBackends(observation.routes, observation.traces);
                            }
                        } finally {
                            restoreCamera();
                            world.runOnServer(server -> unmount(server, player, mounted));
                        }
                        world.runOnServer(server -> markGeometry(server.getPlayerList().getPlayer(player).level()));
                    }
                }
            }
        } catch (Throwable failure) {
            observation.failures.add(failure.toString());
            Veiled.LOGGER.error("Navigation observation {} failed", scenario.name(), failure);
        }
        evaluate();
        write();
        return observation;
    }

    private void describe() {
        observation.scenario = scenario.name();
        observation.description = scenario.description();
        observation.policy = scenario.policy().name();
        observation.walkingMode = inputWalking ? "input" : "positions";
        observation.gateRadius = gateRadius;
        observation.corridorAboveFeet = aboveFeet;
        observation.warmAssets = "1".equals(System.getenv("VEILED_NAVIGATION_OBSERVE_WARM"));
        observation.origin = new int[] {ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ()};
        observation.start = array(scenario.start());
        var marker = scenario.scene().markers().get(scenario.destination());
        observation.destination = marker.name();
        observation.destinationKind = marker.kind().name();
        observation.destinationPosition = array(marker.local());
        scenario.scene().points().values().forEach(point -> observation.authoredPoints.put(point.name(), array(point.local())));
    }

    private Prepared prepare(MinecraftServer server, ServerLevel level) {
        var scene = scenario.scene();
        scene.build(level, ORIGIN);
        var compiled = definition(scene.markers().values().stream().anyMatch(marker -> marker.kind() != MarkerKind.LOCATION)
            ? MapKind.MATCH : MapKind.LOBBY);
        var bounds = scene.localBounds().move(origin);
        var sections = new HashMap<Long, AcousticSectionSnapshot>();
        for (int x = SectionPos.blockToSectionCoord(bounds.minX - 2); x <= SectionPos.blockToSectionCoord(bounds.maxX + 2); x++) {
            for (int z = SectionPos.blockToSectionCoord(bounds.minZ - 2); z <= SectionPos.blockToSectionCoord(bounds.maxZ + 2); z++) {
                var chunk = level.getChunk(x, z);
                for (int y = SectionPos.blockToSectionCoord(bounds.minY - 3); y <= SectionPos.blockToSectionCoord(bounds.maxY + 5); y++)
                    sections.put(SectionPos.asLong(x, y, z), new AcousticSectionSnapshot(chunk.getSection(level.getSectionIndex(y << 4)).getStates()));
            }
        }
        var root = server.getWorldPath(LevelResource.ROOT).resolve(MAP);
        return new Prepared(root, compiled, definition(MapKind.LOBBY), new CapturedMapGeometry(compiled, sections));
    }

    private MapDefinition definition(MapKind kind) {
        var scene = scenario.scene();
        var bounds = scene.localBounds().move(origin);
        var start = scenario.start().add(origin);
        var spawn = new PositionRegion(new PositionTarget(new PositionAnchor(start.x, start.y, start.z, scenario.startYaw(), 0), .2, .2));
        var locations = new ArrayList<NamedLocation>();
        var slots = new ArrayList<PlayerSlot>();
        var executions = new ArrayList<PositionRegion>();
        PositionRegion meeting = null;
        for (var marker : scene.markers().values()) {
            var region = region(marker);
            switch (kind == MapKind.LOBBY ? MarkerKind.LOCATION : marker.kind()) {
                case LOCATION -> locations.add(new NamedLocation(marker.name(), "veiled.tutorial.status.active", region));
                case HOUSE -> slots.add(new PlayerSlot(region, region));
                case EXECUTION_SLOT -> executions.add(region);
                case MEETING_AREA -> {
                    if (meeting != null) throw new IllegalArgumentException("A map has one meeting area");
                    meeting = region;
                }
            }
        }
        double radius = Math.max(16, Math.hypot(bounds.getXsize(), bounds.getZsize()) / 2 + 8);
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, MAP, "Navigation observe " + scenario.name(), MAP,
            new CircularPlayArea(bounds.getCenter().x, bounds.getCenter().z, radius),
            new VerticalPlayBounds((int) Math.floor(bounds.minY) - 2, (int) Math.ceil(bounds.maxY) + 4),
            spawn, slots, executions, GameConfigs.standard(), REVISION, meeting, null, REVISION, kind,
            new SpatialMetadata(locations, List.of()), null, PathNetworkDefinition.EMPTY);
    }

    private PositionRegion region(NavigationScene.Marker marker) {
        var at = marker.local().add(origin);
        return new PositionRegion(new PositionTarget(new PositionAnchor(at.x, at.y, at.z, 0, 0), marker.radius(), .5));
    }

    /** The destination identity the compiler derives for this marker, which guidance must carry as its object id. */
    private UUID destinationId(MapKind kind, NavigationScene.Marker marker) {
        var region = region(marker);
        if (kind == MapKind.LOBBY || marker.kind() == MarkerKind.LOCATION)
            return LegacySourceReader.destinationId(MAP, "location/" + marker.name(), region);
        var markers = scenario.scene().markers().values().stream().filter(value -> value.kind() == marker.kind()).toList();
        return LegacySourceReader.destinationId(MAP, switch (marker.kind()) {
            case HOUSE -> "home/" + markers.indexOf(marker);
            case EXECUTION_SLOT -> "execution/" + markers.indexOf(marker);
            default -> "meeting-area";
        }, region);
    }

    private PublishedNavigationInput publish(H2SourceDatabase db, Prepared prepared, NavigationArtifactStore store)
            throws IOException, SQLException {
        var map = prepared.compiled();
        var revision = seed(db.repository(), map);
        var repository = db.publications();
        var snapshot = PublicationReceiptBinding.digest("navigation-observe-" + scenario.name());
        try (var view = db.repository().pin(revision)) {
            var identity = PinnedNavigationIdentity.capture(view, map, CHECKPOINT);
            var publication = ImmutableMapPublication.begin(repository, revision, map, UUID.randomUUID(), id("actor"), snapshot,
                new PublicationRepository.Compatibility(1, "fixture", snapshot, "fixture"), identity);
            var format = publication.intent().compatibility(PublicationRepository.ArtifactKind.NAVIGATION);
            repository.cancel(publication.intent());
            var intent = new PublicationRepository.Intent(UUID.randomUUID(), id("actor"), revision, snapshot, repository.headId(revision.mapId()),
                PublicationRepository.Policy.CURRENT_DRAFT, Map.of(PublicationRepository.ArtifactKind.NAVIGATION, format));
            repository.begin(intent);
            boolean strict = scenario.policy() == NavigationRoutingPolicy.AUTHORED_REQUIRED;
            var compileSource = new NavigationCompileSource(revision, () -> db.repository().pin(revision), false, strict);
            try (var staged = store.prepare(prepared.geometry(), compileSource, CHECKPOINT)) {
                staged.issues().forEach(issue -> observation.compile.issues.add(String.valueOf(issue)));
                staged.installPublication(repository, intent, REVISION);
            } catch (IOException | RuntimeException failure) {
                observation.compile.failure = failure.toString();
                throw failure;
            }
            var result = repository.publish(intent);
            if (!(result instanceof PublicationRepository.Confirmed committed)
                    || committed.outcome().state() != PublicationRepository.State.COMMITTED)
                throw new AssertionError("Navigation publication did not commit: " + result);
            try (var published = repository.leasePublication(intent.id());
                 var bytes = published.open(PublicationRepository.ArtifactKind.NAVIGATION)) {
                var receipt = published.checked().manifest().artifacts().get(PublicationRepository.ArtifactKind.NAVIGATION);
                var path = store.path(MAP, REVISION);
                Files.createDirectories(path.getParent());
                Files.copy(bytes, path);
                return PublishedNavigationInput.capture(map, revision, receipt, db.repository()::pin, CHECKPOINT);
            }
        }
    }

    /** Writes the scene's authored network; strict maps also get gates, corridors, and terminal anchors. */
    private PathSourceRepository.Revision seed(PathSourceRepository repository, MapDefinition map) {
        var scene = scenario.scene();
        boolean strict = scenario.policy() == NavigationRoutingPolicy.AUTHORED_REQUIRED;
        var base = strict ? repository.createAuthoredMap(id("map"), id("create"), id("actor")) : repository.createMap(id("map"));
        var values = new ArrayList<PathSourceRepository.Value>(LegacySourceReader.destinations(map));
        var envelope = new AuthoredNavigation.Envelope(.75, 1, aboveFeet);
        var traversals = Set.of(AuthoredNavigation.Traversal.WALK, AuthoredNavigation.Traversal.JUMP, AuthoredNavigation.Traversal.CLIMB);
        for (var point : scene.points().values()) {
            var at = point.local().add(origin);
            values.add(new PathSourceRepository.Point(new PathPoint(id("point/" + point.name()), at.x, at.y, at.z)));
            if (strict) values.add(new AuthoredNavigation.Gate(id("gate/" + point.name()), id("point/" + point.name()), gateRadius, 0));
        }
        for (var link : scene.links()) {
            var linkId = id("link/" + link.from() + "/" + link.to());
            var stored = new PathLink(linkId, id("point/" + link.from()), id("point/" + link.to()),
                link.twoWay() ? PathLink.Direction.BOTH : PathLink.Direction.FORWARD);
            values.add(new PathSourceRepository.Link(stored));
            if (!strict) continue;
            var corridor = id("corridor/" + linkId);
            values.add(new AuthoredNavigation.Corridor(corridor, new AuthoredNavigation.Owner(AuthoredNavigation.OwnerKind.LINK, linkId),
                envelope, traversals));
            if (link.equals(scenario.entry())) {
                var start = scenario.start().add(origin);
                var join = scene.points().get(link.from()).local().add(origin);
                var region = id("entry-region");
                values.add(new AuthoredNavigation.EntryRegion(region,
                    new AuthoredNavigation.Position(Math.min(start.x, join.x) - .4, Math.min(start.y, join.y), Math.min(start.z, join.z) - .4),
                    new AuthoredNavigation.Position(Math.max(start.x, join.x) + .4, Math.max(start.y, join.y) + 2, Math.max(start.z, join.z) + .4)));
                var first = new AuthoredNavigation.ShapeLocation(stored.fromId(), stored.toId(), 0);
                var last = new AuthoredNavigation.ShapeLocation(stored.fromId(), stored.toId(), .25);
                values.add(new AuthoredNavigation.EntryBinding(id("entry-binding"), region, corridor,
                    AuthoredNavigation.Direction.FORWARD, first, last));
            }
            // Two-way links store their endpoints in identity order, so controls must follow the stored direction.
            var waypoints = new ArrayList<>(link.waypoints());
            if (!stored.fromId().equals(id("point/" + link.from()))) java.util.Collections.reverse(waypoints);
            for (int index = 0; index < waypoints.size(); index++) {
                var at = waypoints.get(index).add(origin);
                values.add(new AuthoredNavigation.Control(id("control/" + corridor + "/" + index), corridor, index,
                    new AuthoredNavigation.Position(at.x, at.y, at.z), AuthoredNavigation.ControlRole.WAYPOINT));
            }
        }
        for (var marker : scene.markers().values()) {
            if (marker.approaches().isEmpty()) continue;
            var destination = destinationId(map.kind(), marker);
            values.add(new PathSourceRepository.Policy(destination, PathSourceRepository.Configuration.EXPLICIT));
            for (var point : marker.approaches()) {
                var approach = id("approach/" + marker.name() + "/" + point);
                values.add(new PathSourceRepository.Approach(approach, destination, id("point/" + point)));
                if (!strict) continue;
                var corridor = id("corridor/" + approach);
                var at = marker.local().add(origin);
                values.add(new AuthoredNavigation.Corridor(corridor,
                    new AuthoredNavigation.Owner(AuthoredNavigation.OwnerKind.APPROACH, approach), envelope, traversals));
                values.add(new AuthoredNavigation.Control(id("control/" + corridor), corridor, 0,
                    new AuthoredNavigation.Position(at.x + .0625, at.y, at.z), AuthoredNavigation.ControlRole.TERMINAL_ANCHOR));
            }
        }
        var edit = new PathSourceRepository.Edit(base, UUID.randomUUID(), id("actor"),
            values.stream().<PathSourceRepository.Change>map(PathSourceRepository.Put::new).toList());
        if (!(repository.edit(edit, values.size() + 8) instanceof PathSourceRepository.Confirmed confirmed))
            throw new AssertionError("Navigation observe source edit was uncertain");
        return confirmed.outcome().committed().orElseThrow(() -> new AssertionError("Source edit rejected: " + confirmed.outcome()));
    }

    private Mounted mount(MinecraftServer server, UUID id, Prepared prepared, NavigationTransferData transfer) {
        var player = server.getPlayerList().getPlayer(id);
        var level = player.level();
        var definition = prepared.lobby();
        var metadata = transfer.metadata();
        var release = new LobbyRelease(MAP, LobbyRelease.LEGACY_FORMAT, metadata.movementProfile(), definition,
            List.of(new LobbyRelease.Artifact("navigation.bin", metadata.encodedBytes(), metadata.contentHash())));
        var bounds = scenario.scene().localBounds().move(origin);
        var grid = new AcousticGrid((int) Math.floor(bounds.minX) - 1, (int) Math.ceil(bounds.maxX) + 1,
            (int) Math.floor(bounds.minY), (int) Math.ceil(bounds.maxY) + 2, (int) Math.floor(bounds.minZ) - 1, (int) Math.ceil(bounds.maxZ) + 1);
        var acoustics = new AcousticRuntime(level, acoustics(definition, level, grid));
        var runtime = new PublicLobbyRuntime(new PreparedSpatialRuntime(new RuntimeMap(definition, MAP, level, WorldPurpose.PREVIEW),
            acoustics, transfer, definition.spatial()), release, SpatialContextKind.PREVIEW);
        Runnable detach = () -> {};
        try {
            MinecraftPlayerAdapter.teleport(player, level, definition.daySpawn());
            runtime.admit(player);
            detach = MapWorldTestFixture.retainPreview(player, runtime);
            runtime.tick();
            var contexts = ServerRuntime.get(server).spatialContexts();
            contexts.publish(server);
            return new Mounted(runtime, acoustics.contextId(), contexts.current(player).contextSequence(), detach);
        } catch (RuntimeException | Error failure) {
            detach.run();
            runtime.forget(player);
            acoustics.release();
            throw failure;
        }
    }

    private AcousticTopology acoustics(MapDefinition definition, ServerLevel level, AcousticGrid grid) {
        if (scenario.scene().doors().isEmpty())
            return new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid), List.of(), List.of());

        var cells = new BlockState[grid.cellCount()];
        for (int index = 0; index < cells.length; index++)
            cells[index] = level.getBlockState(new BlockPos(grid.xAt(index), grid.yAt(index), grid.zAt(index)));
        return AcousticTopologyCompiler.compile(definition, grid, Map.of(), cells);
    }

    private static void unmount(MinecraftServer server, UUID id, Mounted mounted) {
        mounted.detach().run();
        var player = server.getPlayerList().getPlayer(id);
        if (player != null) {
            mounted.runtime().forget(player);
            ServerRuntime.get(server).spatialContexts().clear(player);
        }
        mounted.runtime().prepared().acoustics().release();
    }

    private void drive(TestServerContext server, UUID player, Mounted mounted, NavigationTransferData data, NavigationTraceCapture traces) {
        var start = scenario.start().add(origin);
        test.waitFor(client -> ClientSpatialState.context() != null && ClientSpatialState.context().id().equals(mounted.context())
            && client.player.position().distanceTo(start) < .3 && client.player.onGround()
            && NavigationObserveProbes.paged() != null, scenario.firstRouteTimeoutTicks());
        observation.manifestPolicy = NavigationObserveProbes.text(test.computeOnClient(client ->
            NavigationObserveProbes.field(NavigationObserveProbes.paged(), "routingPolicy")));
        if (!scenario.policy().name().equals(observation.manifestPolicy))
            throw new AssertionError("Expected navigation policy " + scenario.policy() + ", got " + observation.manifestPolicy);
        if (!scenario.lockedDoors().isEmpty()) {
            var blocked = new HashSet<BlockPos>();
            for (var door : scenario.lockedDoors()) scenario.scene().doors().get(door).forEach(pos -> blocked.add(ORIGIN.offset(pos)));
            server.runOnServer(value -> ServerPlayNetworking.send(value.getPlayerList().getPlayer(player), new NavigationAccessPayload(
                mounted.context().value(), mounted.sequence(), data.hash(), 1000, true, Set.of(), 0, 1, Set.copyOf(blocked))));
        }
        test.runOnClient(client -> {
            client.player.setYRot(scenario.startYaw());
            client.player.setXRot(20);
        });
        test.waitTicks(10);
        startCamera();
        screenshot("scene");
        var marker = scenario.scene().markers().get(scenario.destination());
        var objectId = destinationId(compiledKind, marker);
        if (observation.warmAssets) {
            var priming = requestGuidance(server, player, marker, objectId);
            test.waitFor(client -> {
                var guidance = NavigationObserveProbes.guidance();
                return priming.equals(ClientSpatialState.target()) && guidance != null && priming.equals(guidance.target())
                    && !guidance.route().waypoints().isEmpty();
            }, scenario.firstRouteTimeoutTicks());
            primingRequest = test.computeOnClient(client -> {
                var diagnostics = ClientNavigationService.lastRequestDiagnostics();
                return diagnostics == null ? -1 : diagnostics.request();
            });
            server.runOnServer(value -> {
                var contexts = ServerRuntime.get(value).spatialContexts();
                contexts.clearGuidance(value.getPlayerList().getPlayer(player), priming);
                contexts.publish(value);
            });
            test.waitFor(client -> ClientSpatialState.target() == null && NavigationObserveProbes.guidance() == null);
        }
        traces.drain();

        var before = PerformanceRegistry.shared.snapshot();
        try {
            long requested = System.nanoTime();
            int requestedTick = test.computeOnClient(client -> client.gui.hud.getGuiTicks());
            var target = requestGuidance(server, player, marker, objectId);
            plan(requested, requestedTick, start, target);
            if (scenario.walkRoute() && observation.routeFound()) walk(target);
            screenshot("final");
        } finally {
            if (inputWalking) stopInput();
            counters(before, PerformanceRegistry.shared.snapshot());
        }
    }

    private GuidanceTarget requestGuidance(TestServerContext server, UUID player, NavigationScene.Marker marker, UUID objectId) {
        return server.computeOnServer(value -> {
            var contexts = ServerRuntime.get(value).spatialContexts();
            var guidance = contexts.guidance(value.getPlayerList().getPlayer(player), marker.name(), region(marker).target(), false, objectId);
            contexts.publish(value);
            return guidance;
        });
    }

    /** Samples every tick until the first route has settled, applying scripted movement on the way. */
    private void plan(long requested, int requestedTick, Vec3 start, GuidanceTarget target) {
        var script = new ArrayList<Vec3>();
        script.add(start);
        scenario.movementWhilePlanning().forEach(point -> script.add(point.add(origin)));
        double movementLength = polylineLength(script);
        NavigationObservation.Route previous = null;
        int settledAt = -1;
        int noJoinAt = -1;
        for (tick = 0; tick < scenario.firstRouteTimeoutTicks(); tick++) {
            if (script.size() > 1 && tick <= scenario.movementTicks()) {
                var next = along(script, movementLength * tick / Math.max(1, scenario.movementTicks()));
                if (inputWalking) steer(next);
                else test.runOnClient(client -> {
                    client.player.setPos(next);
                    client.player.setDeltaMovement(Vec3.ZERO);
                });
            } else if (inputWalking && tick == scenario.movementTicks() + 1) stopInput();
            var route = sample(target);
            var current = route == null ? null : observation.routes.getLast();
            if (route != null && observation.firstRoute == null) {
                observation.firstRouteTicks = test.computeOnClient(client -> client.gui.hud.getGuiTicks()) - requestedTick;
                observation.firstRouteMs = (System.nanoTime() - requested) / 1e6;
                observation.firstRoute = current;
                screenshot("first-route");
                firstPerson("first-route-first-person");
            }
            frame();
            if (current == null && tick >= scenario.movementTicks() && "NO_LEGAL_JOIN".equals(observation.timeline.getLast().status)) {
                if (noJoinAt < 0) noJoinAt = tick;
                else if (tick - noJoinAt >= SETTLE_TICKS) break;
            } else noJoinAt = -1;
            if (route == null || tick < scenario.movementTicks()) settledAt = -1;
            else if (settledAt < 0 || current != previous) settledAt = tick;
            else if (tick - settledAt >= SETTLE_TICKS) {
                observation.route = current;
                break;
            }
            previous = current;
            test.waitTick();
        }
    }

    private void walk(GuidanceTarget target) {
        var walk = observation.walk;
        walk.attempted = true;
        long generation = -1;
        List<Vec3> path = List.of();
        double travelled = 0;
        int idle = 0;
        Vec3 lastPosition = null;
        boolean strict = scenario.policy() == NavigationRoutingPolicy.AUTHORED_REQUIRED;
        int startTick = test.computeOnClient(client -> client.gui.hud.getGuiTicks());
        for (int step = 0; step < WALK_LIMIT_TICKS; step++, tick++) {
            var current = test.computeOnClient(client -> client.player.position());
            if (target.destination().contains(current.x, current.y, current.z) && (!strict || test.computeOnClient(client -> {
                var diagnostics = ClientNavigationService.lastRequestDiagnostics();
                return diagnostics != null && diagnostics.request() != primingRequest && diagnostics.outcome().equals("arrived");
            }))) {
                if (strict) sample(target);
                walk.arrived = true;
                walk.stopReason = "arrived";
                break;
            }
            var route = sample(target);
            if (route == null) {
                if (inputWalking) stopInput();
                if (++idle > 200) { walk.stopReason = "route lost"; break; }
                frame();
                test.waitTick();
                continue;
            }
            if (route.generation() != generation || !route.waypoints().equals(path)) {
                if (generation != -1) walk.reroutes++;
                generation = route.generation();
                path = route.waypoints();
                travelled = project(path, current);
            }
            if (inputWalking) {
                if (lastPosition != null && current.distanceToSqr(lastPosition) < 1e-6) idle++;
                else idle = 0;
                if (idle > 100) { walk.stopReason = "input stalled"; break; }
                lastPosition = current;
                double progress = project(path, current);
                var next = along(path, progress + .38);
                if (next.y - current.y > .15 && next.subtract(current).horizontalDistanceSqr() < .0144)
                    next = along(path, progress + .75);
                steer(next);
                if (!frame()) test.waitTick();
                continue;
            }
            travelled += WALK_SPEED;
            if (travelled > polylineLength(path)) {
                travelled = polylineLength(path);
                if (++idle > 200) { walk.stopReason = "route ended outside destination"; break; }
            } else idle = 0;
            var next = along(path, travelled);
            test.runOnClient(client -> {
                client.player.setPos(next);
                client.player.setDeltaMovement(Vec3.ZERO);
                client.player.resetFallDistance();
            });
            frame();
            test.waitTick();
        }
        if (walk.stopReason == null) walk.stopReason = "walk limit";
        if (inputWalking) stopInput();
        walk.ticks = test.computeOnClient(client -> client.gui.hud.getGuiTicks()) - startTick;
        walk.end = array(test.computeOnClient(client -> client.player.position()).subtract(origin));
    }

    private void steer(Vec3 next) {
        boolean closedDoor = test.computeOnClient(client -> {
            var delta = next.subtract(client.player.position());
            if (delta.horizontalDistanceSqr() > 1e-6)
                client.player.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
            client.player.setXRot(10);
            client.options.keyUp.setDown(delta.horizontalDistanceSqr() > .001);
            client.options.keyJump.setDown(delta.y > .25 && (client.player.onClimbable() || client.player.horizontalCollision));
            if (!(client.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit)
                    || client.player.getEyePosition().distanceToSqr(hit.getLocation()) >= 4) return false;
            var state = client.level.getBlockState(hit.getBlockPos());
            return state.getBlock() instanceof DoorBlock && !state.getValue(DoorBlock.OPEN);
        });
        if (closedDoor) test.getInput().holdKey(options -> options.keyUse);
        else test.getInput().releaseKey(options -> options.keyUse);
    }

    private void stopInput() {
        test.runOnClient(client -> {
            client.options.keyUp.setDown(false);
            client.options.keyJump.setDown(false);
        });
        test.getInput().releaseKey(options -> options.keyUse);
    }

    /** Records the client's state for this tick and returns its route for the requested destination, if any. */
    private ClientRoute sample(GuidanceTarget target) {
        var state = test.computeOnClient(client -> {
            var guidance = NavigationObserveProbes.guidance();
            var route = guidance == null || !target.equals(guidance.target()) || !target.equals(ClientSpatialState.target())
                || guidance.route().waypoints().isEmpty() ? null : new ClientRoute(guidance.generation(),
                guidance.target().targetId(), guidance.route().waypoints(),
                guidance.route().segments().stream().map(Enum::name).toList(), client.player.position(),
                NavigationObserveProbes.connector(),
                guidance.authoredProgress() ? Boolean.FALSE : NavigationObserveProbes.call(NavigationObserveProbes.field(NavigationObserveProbes.field(
                    NavigationObserveProbes.paged(), "accepted"), "producer"), "physical"));
            var sample = new NavigationObservation.Sample();
            sample.tick = tick;
            sample.position = array(client.player.position().subtract(origin));
            sample.grounded = client.player.onGround();
            var screen = client.gui.screen();
            if (screen != null) {
                var message = screen.getNarrationMessage();
                if (screen instanceof VeiledErrorScreen errors) {
                    message = ClientUiState.errors().stream()
                        .filter(notice -> notice.id() == errors.selectedNoticeId())
                        .findFirst().map(ClientUiState.ErrorNotice::summary).orElse(message);
                }
                sample.screen = screen.getClass().getSimpleName() + ": " + message.getString();
                client.gui.setScreen(null);
            }
            sample.generation = guidance == null ? -1 : guidance.generation();
            sample.probes = NavigationObserveProbes.sample(client);
            var presentation = NavigationObserveProbes.field(NavigationObserveProbes.paged(), "presentation");
            var guided = NavigationObserveProbes.field(presentation, "guided");
            if (NavigationObserveProbes.field(guided, "cursor") instanceof AuthoredJourneyCursor cursor) {
                sample.probes.put("strictProgress", Map.of(
                    "nextGate", cursor.nextGateOrdinal(),
                    "segment", cursor.sourceSegment(),
                    "tracedFeet", cursor.tracedFeet().subtract(origin).toString()));
            }
            sample.status = sample.probes.get("client") instanceof Map<?, ?> values ? String.valueOf(values.get("status")) : null;
            var diagnostics = ClientNavigationService.lastRequestDiagnostics();
            if (diagnostics != null && diagnostics.request() != primingRequest) observation.diagnostics.add(diagnostics);
            return Map.entry(sample, java.util.Optional.ofNullable(route));
        });
        var sample = state.getKey();
        var timeline = observation.timeline;
        if (timeline.isEmpty() || timeline.getLast().generation != sample.generation
                || sample.screen != null || !Objects.equals(timeline.getLast().status, sample.status) || !timeline.getLast().probes.equals(sample.probes))
            timeline.add(sample);
        var route = state.getValue().orElse(null);
        if (route == null) return null;
        var last = observation.routes.isEmpty() ? null : observation.routes.getLast();
        var waypoints = route.waypoints().stream().map(point -> array(point.subtract(origin))).toList();
        if (last == null || last.generation != route.generation() || !last.segments.equals(route.segments())
                || !sameWaypoints(last.waypoints, waypoints))
            observation.routes.add(describe(route, waypoints, target));
        return route;
    }

    private NavigationObservation.Route describe(ClientRoute route, List<double[]> local, GuidanceTarget target) {
        var value = new NavigationObservation.Route();
        value.tick = tick;
        value.generation = route.generation();
        value.target = route.target();
        value.waypoints = new ArrayList<>(local);
        value.segments = route.segments();
        value.length = polylineLength(route.waypoints());
        for (var point : scenario.scene().points().values())
            if (distanceToPolyline(route.waypoints(), point.local().add(origin)) < .75) value.points.add(point.name());
        var first = route.waypoints().getFirst();
        String backend = Boolean.TRUE.equals(route.physical()) ? "physical" : route.physical() == null ? "unknown" : "authored";
        if (route.connector() != null) {
            value.attachment = backend + "/connector";
            var connector = new LinkedHashMap<String, Object>();
            var from = (Vec3) NavigationObserveProbes.field(route.connector(), "from");
            var passage = NavigationObserveProbes.field(route.connector(), "passage");
            connector.put("from", from == null ? null : array(from.subtract(origin)));
            if (passage instanceof List<?> points) connector.put("passage", points.stream()
                .map(point -> array(((Vec3) point).subtract(origin))).toList());
            value.connector = connector;
        } else if (first.distanceTo(route.player()) < .05) value.attachment = backend + "/exact";
        else value.attachment = backend + "/offset %.2f".formatted(first.distanceTo(route.player()));
        var end = route.waypoints().getLast();
        value.end = array(end.subtract(origin));
        value.endsAtDestination = target.destination().contains(end.x, end.y, end.z);
        return value;
    }

    /** Marks solid intersections and door crossings on every recorded route, using the server's blocks. */
    private void markGeometry(ServerLevel level) {
        var doors = scenario.scene().doors();
        for (var route : observation.routes) {
            var points = route.waypoints.stream().map(point -> new Vec3(point[0], point[1], point[2]).add(origin)).toList();
            double length = polylineLength(points);
            int steps = Math.max(1, (int) Math.ceil(length / .2));
            var hits = new LinkedHashMap<BlockPos, Vec3>();
            for (int step = 0; step <= steps; step++) {
                var feet = along(points, length * step / steps);
                for (double lift : new double[] {.9, 1.6}) {
                    var probe = feet.add(0, lift, 0);
                    var block = BlockPos.containing(probe);
                    for (var door : doors.entrySet())
                        if (door.getValue().contains(block.subtract(ORIGIN))) route.doorsCrossed.add(door.getKey());
                    var state = level.getBlockState(block);
                    if (state.getBlock() instanceof DoorBlock || state.is(BlockTags.CLIMBABLE)) continue;
                    var shape = state.getCollisionShape(level, block);
                    if (!shape.isEmpty() && shape.toAabbs().stream().anyMatch(box -> box.move(block).contains(probe)))
                        hits.putIfAbsent(block, probe);
                }
            }
            hits.values().forEach(hit -> route.solidHits.add(array(hit.subtract(origin))));
        }
    }

    private void counters(PerformanceSnapshot before, PerformanceSnapshot after) {
        for (var counter : PerformanceCounter.values()) {
            if (!counter.name().startsWith("NAVIGATION")) continue;
            long delta = after.counters().getOrDefault(counter, 0L) - before.counters().getOrDefault(counter, 0L);
            if (delta != 0) observation.counters.put(counter.name(), delta);
        }
        for (var stage : PerformanceStage.values()) {
            if (!stage.name().startsWith("NAVIGATION")) continue;
            var end = after.wall().get(stage);
            var begin = before.wall().get(stage);
            if (end == null) continue;
            long count = end.count() - (begin == null ? 0 : begin.count());
            if (count != 0) observation.stages.put(stage.name(),
                new double[] {count, (end.totalNanos() - (begin == null ? 0 : begin.totalNanos())) / 1e6});
        }
    }

    private void evaluate() {
        for (var expectation : scenario.expectations()) {
            boolean passed;
            String failure = null;
            try {
                passed = observation.failures.isEmpty() && expectation.check().test(observation);
                if (!observation.failures.isEmpty()) failure = "Observation failed";
            } catch (RuntimeException error) {
                passed = false;
                failure = error.toString();
            }
            observation.expectations.add(new NavigationObservation.Outcome(expectation.name(), expectation.required(), passed, failure));
        }
    }

    private void write() {
        try {
            Files.createDirectories(output);
            var gson = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().serializeNulls().create();
            Files.writeString(output.resolve("report.json"), gson.toJson(observation) + "\n");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private void startCamera() {
        if (!capture || inputWalking) return;
        var scene = scenario.scene();
        var bounds = scene.localBounds();
        var view = scenario.camera();
        double span = Math.max(bounds.getXsize(), bounds.getZsize());
        var look = (view == null ? bounds.getCenter() : view.lookAt()).add(origin);
        var position = (view == null ? new Vec3(bounds.getCenter().x, bounds.maxY + span * .4 + 3, bounds.maxZ + span * .4)
            : view.position()).add(origin);
        overview = new Vec3[] {position, look};
        test.runOnClient(client -> {
            var stand = new ArmorStand(client.level, position.x, position.y, position.z);
            aim(stand, position, look);
            stand.setInvisible(true);
            hudWasHidden = client.gui.hud.isHidden();
            camera = stand;
            client.setCameraEntity(stand);
            // Captures show the world only: no chat, toasts, crosshair, or held item.
            if (!hudWasHidden) client.gui.hud.toggle();
            client.gui.toastManager().clear();
        });
        test.waitTicks(20);
    }

    private void restoreCamera() {
        if (camera == null) return;
        test.runOnClient(client -> {
            if (client.gui.hud.isHidden() != hudWasHidden) client.gui.hud.toggle();
            client.setCameraEntity(client.player);
        });
        camera = null;
    }

    private void firstPerson(String name) {
        if (!capture) return;
        var stand = camera;
        test.runOnClient(client -> client.setCameraEntity(client.player));
        test.waitTick();
        screenshot(name);
        if (stand != null) test.runOnClient(client -> client.setCameraEntity(stand));
    }

    private static void aim(ArmorStand stand, Vec3 position, Vec3 look) {
        var delta = look.subtract(position);
        stand.setPos(position);
        stand.setYHeadRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        stand.setYRot(stand.getYHeadRot());
        stand.setXRot((float) Math.toDegrees(Math.atan2(-delta.y, delta.horizontalDistance())));
        stand.setOldPosAndRot();
    }

    private void screenshot(String name) {
        if (!capture) return;
        var stand = camera;
        if (stand != null) test.runOnClient(client -> aim(stand, overview[0], overview[1]));
        var path = test.takeScreenshot(TestScreenshotOptions.of(name).disableCounterPrefix().withDestinationDir(output));
        observation.screenshots.add(output.relativize(path).toString());
    }

    private boolean frame() {
        if (!capture || observation.frames >= FRAME_LIMIT || tick % 2 != 0) return false;
        var stand = camera;
        // Keep the frame looking north as the player moves through the scene.
        if (stand != null && scenario.camera() == null) test.runOnClient(client -> {
            var feet = client.player.position();
            aim(stand, feet.add(0, 6, 6), feet.add(0, 0, -2));
        });
        int frameTick = test.computeOnClient(client -> client.gui.hud.getGuiTicks());
        test.takeScreenshot(TestScreenshotOptions.of("frame-%05d".formatted(observation.frames)).disableCounterPrefix()
            .withDestinationDir(output.resolve("frames")));
        observation.frames++;
        // Fabric can tick the client while it waits for the screenshot.
        return test.computeOnClient(client -> client.gui.hud.getGuiTicks()) != frameTick;
    }

    private static void reset(Path directory) throws IOException {
        Files.createDirectories(directory);
        for (var name : List.of("report.json", "scene.png", "first-route.png", "first-route-first-person.png",
                "final.png", "observation.mp4")) {
            Files.deleteIfExists(directory.resolve(name));
        }
        var frames = directory.resolve("frames");
        if (Files.isDirectory(frames)) {
            try (var paths = Files.newDirectoryStream(frames, "frame-[0-9][0-9][0-9][0-9][0-9].png")) {
                for (var path : paths) Files.delete(path);
            }
        }
    }

    private static boolean sameWaypoints(List<double[]> left, List<double[]> right) {
        if (left.size() != right.size()) return false;
        for (int index = 0; index < left.size(); index++) if (!java.util.Arrays.equals(left.get(index), right.get(index))) return false;
        return true;
    }

    static double polylineLength(List<Vec3> points) {
        double total = 0;
        for (int index = 1; index < points.size(); index++) total += points.get(index - 1).distanceTo(points.get(index));
        return total;
    }

    static Vec3 along(List<Vec3> points, double distance) {
        if (points.size() == 1) return points.getFirst();
        for (int index = 1; index < points.size(); index++) {
            var from = points.get(index - 1);
            double length = from.distanceTo(points.get(index));
            if (distance <= length) return length == 0 ? from : from.lerp(points.get(index), distance / length);
            distance -= length;
        }
        return points.getLast();
    }

    private static double project(List<Vec3> points, Vec3 position) {
        double best = Double.POSITIVE_INFINITY, at = 0, travelled = 0;
        for (int index = 1; index < points.size(); index++) {
            var from = points.get(index - 1);
            var edge = points.get(index).subtract(from);
            double length = edge.length();
            double t = length == 0 ? 0 : Math.clamp(position.subtract(from).dot(edge) / (length * length), 0, 1);
            double distance = position.distanceTo(from.add(edge.scale(t)));
            if (distance < best) {
                best = distance;
                at = travelled + t * length;
            }
            travelled += length;
        }
        return at;
    }

    static double distanceToPolyline(List<Vec3> points, Vec3 position) {
        if (points.size() == 1) return points.getFirst().distanceTo(position);
        double best = Double.POSITIVE_INFINITY;
        for (int index = 1; index < points.size(); index++) {
            var from = points.get(index - 1);
            var edge = points.get(index).subtract(from);
            double t = edge.lengthSqr() == 0 ? 0 : Math.clamp(position.subtract(from).dot(edge) / edge.lengthSqr(), 0, 1);
            best = Math.min(best, position.distanceTo(from.add(edge.scale(t))));
        }
        return best;
    }

    private static double[] array(Vec3 value) {
        return new double[] {round(value.x), round(value.y), round(value.z)};
    }

    private static double round(double value) { return Math.round(value * 1000) / 1000.0; }

    private static UUID id(String key) {
        return UUID.nameUUIDFromBytes(("veiled/navigation-observe/" + key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
