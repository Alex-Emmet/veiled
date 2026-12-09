package net.methanium.veiled.spatial.observe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCompiler;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;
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
import net.methanium.veiled.server.MapWorldTestFixture;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.PublicLobbyRuntime;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.observe.NavigationScene.MarkerKind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

final class NavigationObserveFixture {
    static final String MAP = "navigation-observe";
    static final BlockPos ORIGIN = new BlockPos(0, 96, 0);
    static final long REVISION = 1;
    static final Runnable CHECKPOINT = () -> {};

    record Prepared(Path root, MapDefinition compiled, MapDefinition lobby, CapturedMapGeometry geometry) {}
    record Mounted(PublicLobbyRuntime runtime, SpatialContextId context, long sequence, Runnable detach) {}

    private final NavigationScenario scenario;
    private final double gateRadius;
    private final double aboveFeet;
    private final Vec3 origin = Vec3.atLowerCornerOf(ORIGIN);

    NavigationObserveFixture(NavigationScenario scenario, double gateRadius, double aboveFeet) {
        this.scenario = scenario;
        this.gateRadius = gateRadius;
        this.aboveFeet = aboveFeet;
    }

    Prepared prepare(MinecraftServer server, ServerLevel level) {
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

    PositionRegion region(NavigationScene.Marker marker) {
        var at = marker.local().add(origin);
        return new PositionRegion(new PositionTarget(new PositionAnchor(at.x, at.y, at.z, 0, 0), marker.radius(), .5));
    }

    /** The destination identity the compiler derives for this marker, which guidance must carry as its object id. */
    UUID destinationId(MapKind kind, NavigationScene.Marker marker) {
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

    PublishedNavigationInput publish(H2SourceDatabase db, Prepared prepared, NavigationArtifactStore store,
            NavigationObservation.Compile compile)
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
                staged.issues().forEach(issue -> compile.issues.add(String.valueOf(issue)));
                staged.installPublication(repository, intent, REVISION);
            } catch (IOException | RuntimeException failure) {
                compile.failure = failure.toString();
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

    Mounted mount(MinecraftServer server, UUID id, Prepared prepared, NavigationTransferData transfer) {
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

    static void unmount(MinecraftServer server, UUID id, Mounted mounted) {
        mounted.detach().run();
        var player = server.getPlayerList().getPlayer(id);
        if (player != null) {
            mounted.runtime().forget(player);
            ServerRuntime.get(server).spatialContexts().clear(player);
        }
        mounted.runtime().prepared().acoustics().release();
    }

    private static UUID id(String key) {
        return UUID.nameUUIDFromBytes(("veiled/navigation-observe/" + key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
