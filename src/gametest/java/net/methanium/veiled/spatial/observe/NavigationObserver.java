package net.methanium.veiled.spatial.observe;

import static net.methanium.veiled.spatial.observe.NavigationObserveFixture.CHECKPOINT;
import static net.methanium.veiled.spatial.observe.NavigationObserveFixture.MAP;
import static net.methanium.veiled.spatial.observe.NavigationObserveFixture.ORIGIN;
import static net.methanium.veiled.spatial.observe.NavigationObserveFixture.REVISION;

import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.methanium.veiled.client.screen.VeiledErrorScreen;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceSnapshot;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationAccessPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.observe.NavigationObserveFixture.Mounted;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.Vec3;

/** Builds a scenario's scene, compiles and mounts its navigation, drives guidance, and records what the client did. */
@SuppressWarnings("UnstableApiUsage")
public final class NavigationObserver {
    private static final int SETTLE_TICKS = 40;
    private static final int WALK_LIMIT_TICKS = 2400;
    private static final double WALK_SPEED = .22;

    private record ClientRoute(long generation, String target, List<Vec3> waypoints, List<String> segments,
            Vec3 player, Object physical) {}

    private final ClientGameTestContext test;
    private final NavigationScenario scenario;
    private final Path output;
    private final boolean inputWalking;
    private final double gateRadius = Double.parseDouble(
        System.getenv().getOrDefault("VEILED_NAVIGATION_OBSERVE_GATE_RADIUS", ".375"));
    private final double aboveFeet;
    private final NavigationObservation observation = new NavigationObservation();
    private final Vec3 origin = Vec3.atLowerCornerOf(ORIGIN);
    private long requestedAt;
    private int requestedTick;
    private final NavigationObserveCapture screenshots;
    private final NavigationObserveFixture fixture;
    private MapKind compiledKind = MapKind.LOBBY;
    private long primingRequest = -1;
    private int tick;

    private NavigationObserver(ClientGameTestContext test, NavigationScenario scenario, Path output, boolean capture) {
        this.test = test;
        this.scenario = scenario;
        this.output = output;
        var walkingMode = System.getenv("VEILED_NAVIGATION_OBSERVE_WALK");
        inputWalking = walkingMode == null ? !scenario.policy().permitsPhysicalFallback() || scenario.movementTicks() > 0 || scenario.inputWalk()
            : "input".equals(walkingMode);
        aboveFeet = Double.parseDouble(System.getenv().getOrDefault("VEILED_NAVIGATION_OBSERVE_ABOVE_FEET",
            Double.toString(scenario.corridorAboveFeet())));
        fixture = new NavigationObserveFixture(scenario, gateRadius, aboveFeet);
        screenshots = new NavigationObserveCapture(test, scenario.scene(), scenario.camera(), output, capture, inputWalking, observation);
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
                var transparency = System.getenv("VEILED_NAVIGATION_OBSERVE_TRANSPARENCY");
                if (transparency != null) test.runOnClient(client ->
                    client.options.improvedTransparency().set(transparency.equals("improved")));
                var player = test.computeOnClient(client -> client.player.getUUID());
                var prepared = world.computeOnServer(server -> fixture.prepare(server, server.getPlayerList().getPlayer(player).level()));
                compiledKind = prepared.compiled().kind();
                var store = new NavigationArtifactStore(prepared.root());
                try (var db = H2SourceDatabase.create(Files.createDirectories(prepared.root().resolve("source")), 2);
                     var worker = new WorldIoExecutor("navigation-observe", 4)) {
                    long started = System.nanoTime();
                    PublishedNavigationInput expected;
                    try {
                        expected = fixture.publish(db, prepared, store, observation.compile);
                    } finally {
                        observation.compile.compileMs = (System.nanoTime() - started) / 1e6;
                    }
                    try (var source = store.loadPublishedSource(MAP, REVISION, expected, CHECKPOINT, null)) {
                        observation.compile.format = Integer.toString(source.metadata().formatVersion());
                        observation.compile.encodedBytes = source.metadata().encodedBytes();
                        var data = new NavigationTransferData(source, worker, new NavigationAccounting());
                        var mounted = world.computeOnServer(server -> fixture.mount(server, player, prepared, data));
                        try (var traces = new NavigationTraceCapture()) {
                            try {
                                drive(world, player, mounted, data, traces);
                            } finally {
                                observation.traces.addAll(traces.drain());
                                NavigationTraceCapture.resolveBackends(observation.routes, observation.traces);
                            }
                        } finally {
                            screenshots.restoreCamera();
                            world.runOnServer(server -> NavigationObserveFixture.unmount(server, player, mounted));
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
        screenshots.startCamera();
        screenshots.screenshot("scene");
        var marker = scenario.scene().markers().get(scenario.destination());
        var objectId = fixture.destinationId(compiledKind, marker);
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
            requestedAt = System.nanoTime();
            requestedTick = test.computeOnClient(client -> client.gui.hud.getGuiTicks());
            var target = requestGuidance(server, player, marker, objectId);
            plan(start, target);
            if (scenario.walkRoute() && observation.routeFound()) walk(target);
            screenshots.screenshot("final");
        } finally {
            if (inputWalking) stopInput();
            counters(before, PerformanceRegistry.shared.snapshot());
        }
    }

    private GuidanceTarget requestGuidance(TestServerContext server, UUID player, NavigationScene.Marker marker, UUID objectId) {
        return server.computeOnServer(value -> {
            var contexts = ServerRuntime.get(value).spatialContexts();
            var guidance = contexts.guidance(value.getPlayerList().getPlayer(player), marker.name(), fixture.region(marker).target(), false, objectId);
            contexts.publish(value);
            return guidance;
        });
    }

    /** Samples every tick until the first route has settled, applying scripted movement on the way. */
    private void plan(Vec3 start, GuidanceTarget target) {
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
                observation.firstRouteMs = (System.nanoTime() - requestedAt) / 1e6;
                observation.firstRoute = current;
                screenshots.screenshot("first-route");
                screenshots.firstPerson("first-route-first-person");
            }
            screenshots.frame(tick);
            if (current == null && tick >= scenario.movementTicks() && "NO_LEGAL_JOIN".equals(observation.timeline.getLast().status)) {
                if (noJoinAt < 0) noJoinAt = tick;
                else if (tick - noJoinAt >= SETTLE_TICKS) break;
            } else noJoinAt = -1;
            if (route == null || tick < scenario.movementTicks()) settledAt = -1;
            else if (settledAt < 0 || current != previous) settledAt = tick;
            else if (tick - settledAt >= SETTLE_TICKS) {
                observation.route = current;
                if (selectionSettled()) break;
            }
            previous = current;
            test.waitTick();
        }
    }

    private boolean selectionSettled() {
        if (scenario.policy() == NavigationRoutingPolicy.AUTHORED_REQUIRED) return true;
        var last = observation.diagnostics.isEmpty() ? null : observation.diagnostics.getLast().selection();
        return last == null || last.optimality() != net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner.Optimality.UNPROVEN;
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
                screenshots.frame(tick);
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
                if (!screenshots.frame(tick)) test.waitTick();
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
            screenshots.frame(tick);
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

    private record ObservedRoute(NavigationObservation.Sample sample, ClientRoute route, NavigationRoute display) {}

    /** Records the client's state for this tick and returns its route for the requested destination, if any. */
    private ClientRoute sample(GuidanceTarget target) {
        var state = test.computeOnClient(client -> {
            var guidance = NavigationObserveProbes.guidance();
            var route = guidance == null || !target.equals(guidance.target()) || !target.equals(ClientSpatialState.target())
                || guidance.route().waypoints().isEmpty() ? null : new ClientRoute(guidance.generation(),
                guidance.target().targetId(), guidance.route().waypoints(),
                guidance.route().segments().stream().map(Enum::name).toList(), client.player.position(),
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
            if (diagnostics != null && diagnostics.request() != primingRequest) {
                observation.diagnostics.add(diagnostics);
                if (diagnostics.selection() != null && diagnostics.selection().minimumNanos() != null && observation.firstMinimumMs == null) {
                    observation.firstMinimumTicks = client.gui.hud.getGuiTicks() - requestedTick;
                    observation.firstMinimumMs = (System.nanoTime() - requestedAt) / 1e6;
                }
            }
            var line = NavigationObserveProbes.line();
            if (line != null) {
                sample.lineStart = line.start() == null ? null : array(line.start().subtract(origin));
                sample.lineAim = line.aim();
                sample.hiddenRadius = line.hidden();
            }
            return new ObservedRoute(sample, route, route == null ? null : NavigationObserveProbes.displayRoute());
        });
        if (state.display() != null) recordDisplay(state.display());
        var sample = state.sample();
        var timeline = observation.timeline;
        if (timeline.isEmpty() || timeline.getLast().generation != sample.generation
                || !java.util.Arrays.equals(timeline.getLast().lineStart, sample.lineStart)
                || !Objects.equals(timeline.getLast().lineAim, sample.lineAim)
                || !Objects.equals(timeline.getLast().hiddenRadius, sample.hiddenRadius)
                || sample.screen != null || !Objects.equals(timeline.getLast().status, sample.status) || !timeline.getLast().probes.equals(sample.probes))
            timeline.add(sample);
        var route = state.route();
        if (route == null) return null;
        var last = observation.routes.isEmpty() ? null : observation.routes.getLast();
        var waypoints = route.waypoints().stream().map(point -> array(point.subtract(origin))).toList();
        if (last == null || last.generation != route.generation() || !last.segments.equals(route.segments())
                || !sameWaypoints(last.waypoints, waypoints))
            observation.routes.add(describe(route, waypoints, target));
        return route;
    }

    private void recordDisplay(NavigationRoute display) {
        var waypoints = display.waypoints().stream().map(point -> array(point.subtract(origin))).toList();
        if (!observation.displayRoutes.isEmpty() && sameWaypoints(observation.displayRoutes.getLast().waypoints, waypoints)) return;
        var value = new NavigationObservation.Route();
        value.tick = tick;
        value.waypoints = new ArrayList<>(waypoints);
        value.segments = display.segments().stream().map(Enum::name).toList();
        value.length = polylineLength(display.waypoints());
        value.end = waypoints.getLast();
        observation.displayRoutes.add(value);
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
        if (first.distanceTo(route.player()) < .05) value.attachment = backend + "/exact";
        else value.attachment = backend + "/offset %.2f".formatted(first.distanceTo(route.player()));
        var end = route.waypoints().getLast();
        value.end = array(end.subtract(origin));
        value.endsAtDestination = target.destination().contains(end.x, end.y, end.z);
        return value;
    }

    /** Marks solid intersections and door crossings on every recorded route, using the server's blocks. */
    private void markGeometry(ServerLevel level) {
        markGeometry(level, observation.routes, List.of(new Vec3(0, .9, 0), new Vec3(0, 1.6, 0)));
        // Display legs also probe the body's corners at head height, above any stair they climb.
        markGeometry(level, observation.displayRoutes, List.of(new Vec3(0, .9, 0), new Vec3(0, 1.6, 0),
            new Vec3(.29, 1.6, .29), new Vec3(.29, 1.6, -.29), new Vec3(-.29, 1.6, .29), new Vec3(-.29, 1.6, -.29)));
    }

    private void markGeometry(ServerLevel level, List<NavigationObservation.Route> routes, List<Vec3> probes) {
        var doors = scenario.scene().doors();
        for (var route : routes) {
            var points = route.waypoints.stream().map(point -> new Vec3(point[0], point[1], point[2]).add(origin)).toList();
            double length = polylineLength(points);
            int steps = Math.max(1, (int) Math.ceil(length / .2));
            var hits = new LinkedHashMap<BlockPos, Vec3>();
            for (int step = 0; step <= steps; step++) {
                var feet = along(points, length * step / steps);
                for (var offset : probes) {
                    var probe = feet.add(offset);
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

}
