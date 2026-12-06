package net.methanium.veiled.spatial;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.methanium.veiled.client.navigation.GuidanceRoute;
import net.methanium.veiled.client.navigation.NavigationGraphReceiver;
import net.methanium.veiled.client.navigation.NavigationPathRenderer;
import net.methanium.veiled.client.navigation.NavigationSurfaceRenderer;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationAccessPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.server.MapWorldTestFixture;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.PublicLobbyRuntime;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class PagedNavigationClientGameTest implements FabricClientGameTest {
    static final String MAP = "paged-navigation-test";
    private static final String REPLACEMENT_TARGET = "paged-replacement-goal";
    static final long REVISION = 1;
    static final Runnable CHECKPOINT = () -> {};

    record Fixture(Vec3 start, Vec3 crossing, Vec3 goal, Path root) {}
    record Mounted(PublicLobbyRuntime runtime, SpatialContextId context, long sequence, Runnable detach) {}

    @Override public void runTest(ClientGameTestContext test) {
        boolean benchmark = System.getenv("VEILED_BENCHMARK_PHYSICAL_NAVIGATION") != null;
        var budget = FabricLoader.getInstance().getConfigDir().resolve("veiled/navigation-cache.json");
        try {
            Files.createDirectories(budget.getParent());
            Files.writeString(budget, benchmark ? "0" : "67108864", StandardOpenOption.CREATE_NEW);
            try {
                if (benchmark) {
                    PhysicalNavigationBenchmark.run(test);
                } else {
                    verifyGuidance(test, false, true, false);
                    verifyGuidance(test, true, false, false);
                    verifyGuidance(test, true, true, false);
                    verifyGuidance(test, true, true, true);
                }
            } finally {
                Files.delete(budget);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    static UUID readyPlayer(ClientGameTestContext test) {
        test.waitFor(client -> client.player != null && client.gui.screen() == null && ClientRoomState.view() != null);
        return test.computeOnClient(client -> client.player.getUUID());
    }

    static void faceCourse(ClientGameTestContext test) {
        test.runOnClient(client -> {
            client.player.setYRot(-90);
            client.player.setXRot(42);
        });
    }

    private static void verifyGuidance(ClientGameTestContext test, boolean authored, boolean sharded, boolean longRoute) {
        try (var world = test.worldBuilder().createServer(TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            UUID id = readyPlayer(test);
            var baseline = test.computeOnClient(client -> NavigationGraphReceiver.usage());
            long preloaded = test.computeOnClient(client -> preloadCount());
            var fixture = world.computeOnServer(server -> prepareTerrain(server, server.getPlayerList().getPlayer(id)));
            var store = new NavigationArtifactStore(fixture.root());
            var artifactPath = store.path(MAP, REVISION);
            var accounting = new NavigationAccounting();
            var destinations = List.of(region(fixture.start()), region(fixture.goal()));
            var roadBend = fixture.crossing().add(0, 0, 1);
            var longRoad = longRoute ? new PagedNavigationWindowFixture(fixture.start(), roadBend, fixture.goal()) : null;
            var pages = longRoute ? longRoad.pages() : fixturePages(fixture, roadBend);
            String identity = null;
            if (sharded) {
                java.nio.file.Files.createDirectories(artifactPath.getParent());
                identity = ShardedNavigationFile.write(artifactPath, sink -> writeShards(pages, sink), CHECKPOINT);
            } else {
                PagedNavigationFile.write(artifactPath, REVISION, pages, destinations, CHECKPOINT);
            }
            var paths = longRoute ? longRoad.seal(artifactPath, identity, REVISION, destinations, CHECKPOINT)
                : authored ? sealRoad(artifactPath, identity, destinations, fixture, roadBend) : PathNetworkDefinition.EMPTY;
            if (sharded && !authored) PagedNavigationFile.sealShardedPaths(artifactPath, identity, REVISION,
                new NavigationValidationInput(destinations, paths), ignored -> List.of(), CHECKPOINT);
            var expectedRoute = longRoute ? longRoad.firstWindow()
                : List.of(fixture.start(), authored ? roadBend : fixture.crossing(), fixture.goal());

            try (var worker = new WorldIoExecutor("paged-navigation-test", 4);
                 var source = store.loadSource(MAP, REVISION, new NavigationValidationInput(destinations, paths), accounting, CHECKPOINT, null);
                 var artifact = PagedNavigationFile.open(artifactPath, CHECKPOINT)) {
                if (longRoute && source.metadata().encodedBytes() <= NavigationTransferData.PRELOAD_PAGE_BYTES)
                    throw new AssertionError("Long route fixture needs multiple preload pages");
                var mounted = world.computeOnServer(server -> mount(server, id, fixture, paths, new NavigationTransferData(source, worker, accounting)));
                try {
                    test.waitFor(client -> ClientSpatialState.context() != null
                        && ClientSpatialState.context().id().equals(mounted.context())
                        && ClientSpatialState.target() != null && ClientSpatialState.target().targetId().equals("paged-goal"));
                    test.waitFor(client -> {
                        var guidance = renderedGuidance();
                        return guidance != null && guidance.target().contextId().equals(mounted.context())
                            && guidance.route().waypoints().equals(expectedRoute);
                    });
                    test.waitFor(client -> preloadCount() > preloaded);
                    faceCourse(test);
                    test.waitFor(client -> surfacesVisible());
                    if (authored && sharded && !longRoute && System.getenv("VEILED_CAPTURE_NAVIGATION") != null) captureSurfaces(test, roadBend);
                    test.runOnClient(client -> {
                        var usage = NavigationGraphReceiver.usage();
                        if (usage.graphUnits() <= baseline.graphUnits())
                            throw new AssertionError("The paged route arrived without retained decoded pages");
                        if ((usage.pathUnits() > baseline.pathUnits()) != authored)
                            throw new AssertionError("Unexpected authored path asset residency");
                    });

                    if (!authored) {
                        verifyCorrection(test);
                        long cacheHits = PerformanceRegistry.shared.snapshot().counters().get(PerformanceCounter.NAVIGATION_OBSTACLE_CACHE_HITS);
                        test.waitFor(client -> PerformanceRegistry.shared.snapshot().counters().get(PerformanceCounter.NAVIGATION_OBSTACLE_CACHE_HITS) > cacheHits);
                        var offset = fixture.start().add(0, 0, .9);
                        var before = PerformanceRegistry.shared.snapshot();
                        test.runOnClient(client -> client.player.setPos(offset));
                        test.waitFor(client -> PerformanceRegistry.shared.snapshot().wall().get(PerformanceStage.NAVIGATION_REJOIN_DRAW).count()
                            > before.wall().get(PerformanceStage.NAVIGATION_REJOIN_DRAW).count());
                        var after = PerformanceRegistry.shared.snapshot();
                        if (after.counters().get(PerformanceCounter.NAVIGATION_DIRECT_REJOINS)
                                <= before.counters().get(PerformanceCounter.NAVIGATION_DIRECT_REJOINS))
                            throw new AssertionError("Sidestep fell back to a route search");
                        double acceptance = latencySince(before, after, PerformanceStage.NAVIGATION_LOCAL_REJOIN);
                        double drawWait = latencySince(before, after, PerformanceStage.NAVIGATION_ROUTE_DRAW_WAIT);
                        double total = latencySince(before, after, PerformanceStage.NAVIGATION_REJOIN_DRAW);
                        if (drawWait <= 0 || Math.abs(acceptance + drawWait - total) > .000001)
                            throw new AssertionError("Route acceptance and draw timings do not add up to total rejoin latency");
                        Veiled.LOGGER.info("Navigation sidestep: acceptance={} ms, draw wait={} ms, total={} ms",
                            acceptance, drawWait, total);
                    }

                    if (longRoute) {
                        var initial = test.computeOnClient(client -> renderedGuidance());
                        for (var step : longRoad.steps()) {
                            test.runOnClient(client -> client.player.setPos(step));
                            test.waitFor(client -> client.player.position().equals(step) && client.player.onGround());
                            test.waitTicks(20);
                        }
                        test.waitFor(client -> {
                            var guidance = renderedGuidance();
                            return guidance != null && guidance.generation() == initial.generation()
                                && guidance.startSegment() == 252 && hasAcceptedRoadJourney(true) && surfacesVisible();
                        });
                    } else if (authored && sharded) {
                        world.runOnServer(server -> {
                            var player = server.getPlayerList().getPlayer(id);
                            var towardGoal = fixture.goal().subtract(roadBend);
                            float yaw = (float) Math.toDegrees(Math.atan2(-towardGoal.x, towardGoal.z));
                            float pitch = (float) Math.toDegrees(Math.atan2(player.getEyeHeight() - towardGoal.y,
                                towardGoal.horizontalDistance()));
                            MinecraftPlayerAdapter.teleport(player, player.level(),
                                new PositionRegion(roadBend.x, roadBend.y, roadBend.z, yaw, pitch, .2));
                        });
                        test.waitFor(client -> client.player.position().equals(roadBend) && client.player.onGround());
                        world.runOnServer(server -> {
                            var player = server.getPlayerList().getPlayer(id);
                            var contexts = ServerRuntime.get(server).spatialContexts();
                            contexts.guidance(player, "paged-interior-goal", region(fixture.goal()).target());
                            contexts.publish(server);
                        });
                        test.waitFor(client -> {
                            var guidance = renderedGuidance();
                            return guidance != null && guidance.target().targetId().equals("paged-interior-goal")
                                && guidance.route().waypoints().equals(List.of(roadBend, fixture.goal()))
                                && hasAcceptedRoadJourney(false);
                        });
                    }

                    if (authored && sharded && !longRoute) {
                        verifyAccessReplacement(test, permitted -> world.runOnServer(server -> {
                            var player = server.getPlayerList().getPlayer(id);
                            var revision = permitted ? 101 : 100;
                            ServerPlayNetworking.send(player, new NavigationAccessPayload(mounted.context().value(),
                                mounted.sequence(), source.metadata().contentHash(), revision, permitted, Set.of(), 0, 1, Set.of()));
                        }));
                    }

                    var goalPage = NavigationPageId.containing(fixture.goal());
                    PathAssetKey path = sharded ? new RoadAssetKey.Geometry(0, 0) : new PathAssetKey.ConnectionChunk(0, 0);
                    var goalShard = ShardedNavigationPage.Key.nodes(goalPage, 0);
                    var late = authored ? artifact.transferPath(path, CHECKPOINT) : artifact.transfer(goalShard, CHECKPOINT);
                    var lateAddress = authored ? NavigationTransferAddress.authored(path) : new NavigationTransferAddress(goalShard);
                    var replacement = SpatialContextId.create();
                    world.runOnServer(server -> {
                        var player = server.getPlayerList().getPlayer(id);
                        mounted.runtime().forget(player);
                        var contexts = ServerRuntime.get(server).spatialContexts();
                        contexts.attach(player, new SpatialContextView(replacement, SpatialContextKind.PREVIEW,
                            player.level().dimension().identifier().toString(), "paged-replacement", REVISION, REVISION));
                        contexts.publish(server);
                        ServerPlayNetworking.send(player, new NavigationGraphFragmentPayload(mounted.context().value(), mounted.sequence(),
                            source.metadata().contentHash(), lateAddress, late.length, 0, late));
                        contexts.guidance(player, REPLACEMENT_TARGET, region(fixture.goal()).target());
                        contexts.publish(server);
                    });
                    verifyRetirement(test, replacement, baseline);
                } finally {
                    world.runOnServer(server -> unmount(server, id, mounted));
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static void verifyCorrection(ClientGameTestContext test) {
        long generation = test.computeOnClient(client -> {
            long previous = renderedGuidance().generation();
            var pose = PositionMoveRotation.of(client.player);
            client.getConnection().handleMovePlayer(new ClientboundPlayerPositionPacket(-1, pose, Set.of()));
            if (!client.player.position().equals(pose.position()) || renderedGuidance() != null)
                throw new AssertionError("A position correction without displacement must clear guidance immediately");
            return previous;
        });
        test.waitFor(client -> {
            var guidance = renderedGuidance();
            return guidance != null && guidance.generation() > generation;
        });
    }

    private static void verifyAccessReplacement(ClientGameTestContext test, Consumer<Boolean> publishAccess) {
        var before = test.computeOnClient(client -> renderedGuidance());
        publishAccess.accept(false);
        test.waitFor(client -> renderedGuidance() == null && before.target().equals(ClientSpatialState.target()));
        publishAccess.accept(true);
        test.waitFor(client -> {
            var after = renderedGuidance();
            return after != null && after.generation() > before.generation()
                && after.target().equals(before.target()) && after.route().equals(before.route()) && hasAcceptedRoadJourney(false);
        });
    }

    private static void verifyRetirement(ClientGameTestContext test, SpatialContextId replacement, NavigationAccounting.Usage baseline) {
        try {
            test.waitFor(client -> retired(replacement, baseline));
            test.waitTicks(5);
            test.runOnClient(client -> {
                if (!retired(replacement, baseline)) throw new AssertionError("Navigation state returned after retirement");
            });
        } catch (AssertionError failure) {
            var state = test.computeOnClient(client -> "context=" + ClientSpatialState.context() + ", sequence=" + ClientSpatialState.sequence()
                + ", target=" + ClientSpatialState.target() + ", route=" + renderedGuidance() + ", usage=" + NavigationGraphReceiver.usage());
            throw new AssertionError("Expected replacement " + replacement + ", baseline=" + baseline + ", " + state, failure);
        }
    }

    private static boolean retired(SpatialContextId replacement, NavigationAccounting.Usage baseline) {
        var context = ClientSpatialState.context();
        var target = ClientSpatialState.target();
        return context != null && context.id().equals(replacement) && target != null && target.contextId().equals(replacement)
            && target.targetId().equals(REPLACEMENT_TARGET) && renderedGuidance() == null && NavigationGraphReceiver.usage().equals(baseline)
            && NavigationSurfaceRenderer.diagnostics().pendingRetirement() == 0
            && NavigationSurfaceRenderer.diagnostics().destination().equals("visible")
            && NavigationSurfaceRenderer.diagnostics().route().equals("no valid route");
    }

    static boolean surfacesVisible() {
        var diagnostics = NavigationSurfaceRenderer.diagnostics();
        return diagnostics.route().equals("visible") && diagnostics.destination().equals("visible")
            && diagnostics.drawRanges() >= 2;
    }

    private static void captureSurfaces(ClientGameTestContext test, Vec3 bend) {
        boolean original = test.computeOnClient(client -> client.options.improvedTransparency().get());
        var camera = test.computeOnClient(client -> {
            var player = client.player;
            var stand = new ArmorStand(client.level, player.getX(), player.getY(), player.getZ());
            stand.setYHeadRot(player.getYRot());
            stand.setXRot(player.getXRot());
            stand.setOldPosAndRot();
            client.setCameraEntity(stand);
            return stand;
        });
        var offset = test.computeOnClient(client -> camera.position().subtract(bend));
        var platform = BlockPos.containing(bend.add(0, -1, 0));
        try {
            for (boolean improved : List.of(false, true)) {
                test.runOnClient(client -> client.options.improvedTransparency().set(improved));
                test.waitTicks(40);
                var before = test.computeOnClient(client -> NavigationSurfaceRenderer.diagnostics());
                String mode = improved ? "improved" : "classic";
                for (int frame = 0; frame < 18; frame++) {
                    float orbit = (float) Math.toRadians(-17 + 2 * frame);
                    test.runOnClient(client -> {
                        camera.setPos(bend.add(offset.yRot(orbit)));
                        var look = bend.subtract(camera.getEyePosition());
                        camera.setYHeadRot((float) Math.toDegrees(Math.atan2(-look.x, look.z)));
                        camera.setXRot((float) Math.toDegrees(Math.atan2(-look.y, look.horizontalDistance())));
                        camera.setOldPosAndRot();
                    });
                    test.waitTick();
                    if (frame == 0) {
                        test.waitFor(client -> client.levelRenderer.isSectionCompiledAndVisible(platform, 1));
                        try {
                            test.waitFor(client -> surfacesVisible());
                        } catch (AssertionError failure) {
                            var diagnostics = test.computeOnClient(client -> NavigationSurfaceRenderer.diagnostics());
                            throw new AssertionError("Navigation orbit did not show both guidance surfaces in " + mode
                                + ": " + diagnostics, failure);
                        }
                    }
                    test.takeScreenshot("navigation-%s-%02d".formatted(mode, frame));
                }
                var after = test.computeOnClient(client -> NavigationSurfaceRenderer.diagnostics());
                Veiled.LOGGER.info("Navigation capture mode={} before={} after={}", mode, before, after);
                if (before.builds() != after.builds() || before.uploadedBytes() != after.uploadedBytes())
                    throw new AssertionError("Camera movement rebuilt or uploaded navigation geometry in " + mode);
            }
        } finally {
            test.runOnClient(client -> {
                client.options.improvedTransparency().set(original);
                client.setCameraEntity(client.player);
            });
        }
    }

    private static Fixture prepareTerrain(MinecraftServer server, ServerPlayer player) {
        var level = player.level();
        int x = player.blockPosition().getX() & ~15;
        int z = player.blockPosition().getZ() & ~15;
        int platform = Math.min(level.getMaxY() - 5, player.blockPosition().getY() + 12);
        int y = (platform & ~3) + 1;
        for (var pos : BlockPos.betweenClosed(x, y - 1, z, x + 7, y + 3, z + 4)) {
            level.setBlockAndUpdate(pos, pos.getY() == y - 1 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
        }

        var start = new Vec3(x + 2, y, z + 2);
        var crossing = new Vec3(x + 3.5, y, z + 2);
        var goal = new Vec3(x + 4.5, y, z + 2);
        return new Fixture(start, crossing, goal, server.getWorldPath(LevelResource.ROOT).resolve(MAP));
    }

    private static List<NavigationPage> fixturePages(Fixture fixture, Vec3 roadBend) {
        var a = new NavigationNode(0, fixture.start());
        var b = new NavigationNode(1, fixture.crossing());
        var c = new NavigationNode(0, fixture.goal());
        var d = new NavigationNode(2, roadBend);
        var aRef = new NavigationNodeRef(NavigationPageId.containing(a.position()), a.id());
        var bRef = new NavigationNodeRef(aRef.page(), b.id());
        var cRef = new NavigationNodeRef(NavigationPageId.containing(c.position()), c.id());
        var dRef = new NavigationNodeRef(aRef.page(), d.id());
        var fromStart = new NavigationPage.Node(a, List.of(walk(a, b, bRef), walk(a, d, dRef)), List.of(bRef, dRef));
        var fromCrossing = new NavigationPage.Node(b, List.of(walk(b, a, aRef), walk(b, c, cRef)), List.of(aRef, cRef));
        var fromGoal = new NavigationPage.Node(c, List.of(walk(c, b, bRef), walk(c, d, dRef)), List.of(bRef, dRef));
        var fromBend = new NavigationPage.Node(d, List.of(walk(d, a, aRef), walk(d, c, cRef)), List.of(aRef, cRef));
        return List.of(new NavigationPage(aRef.page(), List.of(fromStart, fromCrossing, fromBend)),
            new NavigationPage(cRef.page(), List.of(fromGoal)));
    }

    private static void writeShards(List<NavigationPage> pages, ShardedNavigationFile.PageSink sink) throws IOException {
        for (var page : pages) {
            sink.append(new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(page.id(), 0),
                page.nodes().stream().map(node -> new ShardedNavigationPage.Node(
                    node.geometry(), node.outgoing().size(), node.incoming().size())).toList()));
            for (var node : page.nodes()) {
                var ref = new NavigationNodeRef(page.id(), node.geometry().id());
                sink.append(new ShardedNavigationPage.Outgoing(
                    ShardedNavigationPage.Key.adjacency(ref, ShardedNavigationPage.Kind.OUTGOING, 0), node.outgoing()));
                sink.append(new ShardedNavigationPage.Incoming(
                    ShardedNavigationPage.Key.adjacency(ref, ShardedNavigationPage.Kind.INCOMING, 0), node.incoming()));
            }
        }
    }

    private static PathNetworkDefinition sealRoad(Path file, String physicalIdentity, List<PositionRegion> destinations,
            Fixture fixture, Vec3 bend) throws IOException {
        var start = roadPoint(1, fixture.start(), 0);
        var middle = roadPoint(2, bend, 2);
        var end = roadPoint(3, fixture.goal(), 0);
        var points = List.of(start, middle, end);
        var first = new PathLink(new UUID(0, 4), start.id(), middle.id(), PathLink.Direction.FORWARD);
        var second = new PathLink(new UUID(0, 5), middle.id(), end.id(), PathLink.Direction.FORWARD);
        var paths = new PathNetworkDefinition(points.stream().map(point -> {
            var pos = point.position();
            return new PathPoint(point.id(), pos.x, pos.y, pos.z);
        }).toList(), List.of(first, second));
        var target = region(fixture.goal());
        if (physicalIdentity != null) {
            PagedNavigationFile.sealShardedPaths(file, physicalIdentity, REVISION,
                new NavigationValidationInput(destinations, paths), writer -> {
                    writer.points(points);
                    writer.routedConnection(first.id(), start, middle, sink ->
                        sink.accept(new PhysicalArcRef(start.binding(), 1), roadPiece(start, middle)));
                    writer.routedConnection(second.id(), middle, end, sink ->
                        sink.accept(new PhysicalArcRef(middle.binding(), 1), roadPiece(middle, end)));
                    writer.routedTerminal(end, DestinationKey.of(target), target, ignored -> {});
                    return List.of();
                }, CHECKPOINT);
        } else {
            PagedNavigationFile.sealPaths(file, paths, writer -> {
                writer.points(points);
                writer.connection(new CompiledPathNetwork.Connection(first.id(), start.id(), middle.id(), List.of(roadPiece(start, middle))));
                writer.connection(new CompiledPathNetwork.Connection(second.id(), middle.id(), end.id(), List.of(roadPiece(middle, end))));
                writer.terminal(new CompiledPathNetwork.Terminal(end.id(), DestinationKey.of(target), target, end.position(), List.of()));
                return List.of();
            }, CHECKPOINT);
        }
        return paths;
    }

    private static CompiledPathNetwork.Point roadPoint(int id, Vec3 position, int localId) {
        return new CompiledPathNetwork.Point(new UUID(0, id), position,
            new NavigationNodeRef(NavigationPageId.containing(position), localId));
    }

    private static CompiledPathPiece roadPiece(CompiledPathNetwork.Point from, CompiledPathNetwork.Point to) {
        var start = from.position();
        var end = to.position();
        return new CompiledPathPiece(start, TraversalType.WALK, start.distanceTo(end), List.of(end), List.of());
    }

    private static NavigationPage.Arc walk(NavigationNode from, NavigationNode to, NavigationNodeRef target) {
        return new NavigationPage.Arc(target, TraversalType.WALK, from.position().distanceTo(to.position()), List.of(to.position()), List.of());
    }

    static Mounted mount(MinecraftServer server, UUID id, Fixture fixture,
            PathNetworkDefinition paths, NavigationTransferData transfer) {
        var manager = ServerRuntime.get(server);
        var player = server.getPlayerList().getPlayer(id);
        var level = player.level();
        var spawn = region(fixture.start());
        var goal = region(fixture.goal());
        var spatial = new SpatialMetadata(List.of(new NamedLocation("paged-goal", "veiled.tutorial.status.active", goal)), List.of());
        var definition = definition(fixture, paths);
        var metadata = transfer.metadata();
        var release = new LobbyRelease(MAP, LobbyRelease.LEGACY_FORMAT, metadata.movementProfile(), definition,
            List.of(new LobbyRelease.Artifact("navigation.bin", metadata.encodedBytes(), metadata.contentHash())));
        int x = (int) spawn.x(), y = (int) spawn.y(), z = (int) spawn.z();
        var grid = new AcousticGrid(x - 1, x + 4, y, y + 2, z - 1, z + 1);
        var topology = new AcousticTopology(grid, NightRoomIndexBuilder.buildAll(grid), List.of(), List.of());
        var acoustics = new AcousticRuntime(level, topology);
        var world = new RuntimeMap(definition, MAP, level, WorldPurpose.PREVIEW);
        var prepared = new PreparedSpatialRuntime(world, acoustics, transfer, spatial);
        var runtime = new PublicLobbyRuntime(prepared, release, SpatialContextKind.PREVIEW);
        Runnable detach = () -> {};
        try {
            MinecraftPlayerAdapter.teleport(player, level, spawn);
            runtime.admit(player);
            detach = MapWorldTestFixture.retainPreview(player, runtime);
            runtime.tick();
            runtime.selectLocation(player, "paged-goal");
            var contexts = manager.spatialContexts();
            contexts.publish(server);
            return new Mounted(runtime, acoustics.contextId(), contexts.current(player).contextSequence(), detach);
        } catch (RuntimeException | Error failure) {
            detach.run();
            runtime.forget(player);
            acoustics.release();
            throw failure;
        }
    }

    static MapDefinition definition(Fixture fixture, PathNetworkDefinition paths) {
        var spawn = region(fixture.start());
        var spatial = new SpatialMetadata(List.of(new NamedLocation("paged-goal", "veiled.tutorial.status.active", region(fixture.goal()))), List.of());
        double length = fixture.start().distanceTo(fixture.goal());
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, MAP, "Paged navigation", MAP,
            length > 10
                ? new CircularPlayArea((fixture.start().x + fixture.goal().x) / 2, fixture.start().z, Math.max(32, length / 2 + 6))
                : new CircularPlayArea(fixture.start().x, fixture.start().z, 6),
            new VerticalPlayBounds((int) fixture.start().y - 1, (int) fixture.start().y + 3),
            spawn, List.of(), List.of(), GameConfigs.standard(), REVISION, null, null, REVISION, MapKind.LOBBY, spatial, null, paths);
    }

    static void unmount(MinecraftServer server, UUID id, Mounted mounted) {
        var manager = ServerRuntime.get(server);
        mounted.detach().run();
        var player = server.getPlayerList().getPlayer(id);
        if (player != null) {
            mounted.runtime().forget(player);
            manager.spatialContexts().clear(player);
        }
        mounted.runtime().prepared().acoustics().release();
    }

    static PositionRegion region(Vec3 point) {
        return new PositionRegion(new PositionTarget(new PositionAnchor(point.x, point.y, point.z, 0, 0), .2, .2));
    }

    static GuidanceRoute renderedGuidance() {
        try {
            var field = NavigationPathRenderer.class.getDeclaredField("spatialGuidance");
            field.setAccessible(true);
            return (GuidanceRoute) field.get(null);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static boolean hasAcceptedRoadJourney(boolean continuation) {
        try {
            var owner = ClientNavigationService.class.getDeclaredField("paged");
            owner.setAccessible(true);
            var paged = owner.get(null);
            if (paged == null) return false;
            if (continuation) {
                var acceptedField = paged.getClass().getDeclaredField("accepted");
                acceptedField.setAccessible(true);
                var accepted = acceptedField.get(paged);
                if (accepted == null) return false;
                var producerField = accepted.getClass().getDeclaredField("producer");
                producerField.setAccessible(true);
                var producer = producerField.get(accepted);
                if (producer == null) return false;
                var physical = producer.getClass().getDeclaredMethod("physical");
                physical.setAccessible(true);
                return !(boolean) physical.invoke(producer);
            }

            var presentationField = paged.getClass().getDeclaredField("presentation");
            presentationField.setAccessible(true);
            var presentation = presentationField.get(paged);
            var playbackField = presentation.getClass().getDeclaredField("playback");
            playbackField.setAccessible(true);
            var playback = playbackField.get(presentation);
            var current = playback.getClass().getDeclaredField("current");
            current.setAccessible(true);
            return current.get(playback) != null;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    static double latencySince(net.methanium.veiled.debug.performance.PerformanceSnapshot before,
            net.methanium.veiled.debug.performance.PerformanceSnapshot after, PerformanceStage stage) {
        return (after.wall().get(stage).totalNanos() - before.wall().get(stage).totalNanos()) / 1_000_000.0;
    }

    private static long preloadCount() {
        return PerformanceRegistry.shared.snapshot().wall().get(PerformanceStage.NAVIGATION_MAP_PRELOAD).count();
    }
}
