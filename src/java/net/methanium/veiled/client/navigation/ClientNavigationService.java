package net.methanium.veiled.client.navigation;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.boundary.ClientBoundaryState;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.direction.GuidedRoute;
import net.methanium.veiled.infrastructure.navigation.direction.RoutePractice;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationSettings;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFailurePayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceRequestPayload;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.ChunkPos;

/** Guides the player along stored directions. Runs on the client thread, except for reading files. */
public final class ClientNavigationService {
    public enum Status { NONE, LOADING, UNREACHABLE, UNAVAILABLE, ASCEND, DESCEND }

    /** The route to one target, together with the terrain around it. */
    private static final class Guidance {
        final GuidanceTarget target;
        final ClientLevel level;
        final CompiledMovementPlan boundary;
        final long started = System.nanoTime();
        final int map;
        final GuidedRoute route;
        final ClientDisplayRoute display = new ClientDisplayRoute();
        ClientDisplayTerrain terrain;
        long shownRevision, dataRevision;
        boolean accepted;

        Guidance(GuidanceTarget target, ClientLevel level, CompiledMovementPlan boundary, int map) {
            this.target = target;
            this.level = level;
            this.boundary = boundary;
            this.map = map;
            route = map < 0 ? null : new GuidedRoute(downloads.field(), downloads.directions(map), settings().visibilityDistance());
            terrain = new ClientDisplayTerrain(level);
        }
    }

    private static final WorldIoExecutor worker = new WorldIoExecutor("Veiled-Client-Navigation", 8);
    private static final ClientNavigationSettings settings = new ClientNavigationSettings(worker, ConfigStore::loadNavigationSettings, () -> {
        if (!Minecraft.getInstance().isSameThread()) throw new IllegalStateException("Navigation settings updated outside the client thread");
    }, failure -> ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure));
    private static final ClientNavigationCache cache = new ClientNavigationCache(
        FabricLoader.getInstance().getGameDir().resolve("cache/veiled/navigation-pieces"), ConfigStore::loadNavigationCacheBudget);
    private static ClientNavigationDownloads downloads;
    private static long connectionEpoch;
    private static Guidance guidance;
    private static Status status = Status.NONE;
    private static long generation;
    private static WorldIoExecutor.CancellableSubmission<Void> practice;
    private static CompletableFuture<Void> shutdown;

    private ClientNavigationService() {}

    public static Status status() { return status; }
    static NavigationSettings settings() { return settings.current(); }
    static void reloadSettings() { settings.requestReload(); }

    public static void register() {
        ClientPerformanceCommands.register(worker);
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            settings.requestReload();
            var stopping = new AtomicBoolean();
            practice = worker.submitCancellable(() -> {
                RoutePractice.run(stopping::get);
                return null;
            }, () -> stopping.set(true));
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> shutdown());
        ClientPayloadDispatch.register(NavigationManifestPayload.TYPE, (payload, context) -> receive(payload));
        ClientPayloadDispatch.register(NavigationPieceFragmentPayload.TYPE, (payload, context) -> {
            if (downloads != null) downloads.fragment(payload);
        });
        ClientPayloadDispatch.register(NavigationPieceFailurePayload.TYPE, (payload, context) -> {
            if (downloads != null) downloads.failed(payload);
        });
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> chunkChanged(level, chunk.getPos()));
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> chunkChanged(level, chunk.getPos()));
        ClientTickEvents.END_CLIENT_TICK.register(ClientNavigationService::tick);
    }

    private static void receive(NavigationManifestPayload manifest) {
        var context = ClientSpatialState.context();
        if (shutdown != null || !attached(manifest) || !context.dimension().equals(manifest.dimension())
                || context.navigationRevision() != manifest.revision() || downloads != null && downloads.manifest().equals(manifest)) return;
        clear();
        connectionEpoch = ClientSpatialState.connectionEpoch();
        downloads = new ClientNavigationDownloads(manifest, cache, worker,
            address -> ClientPlayNetworking.send(new NavigationPieceRequestPayload(address)));
    }

    private static boolean attached(NavigationManifestPayload manifest) {
        return ClientSpatialState.matches(new SpatialContextId(manifest.context()), manifest.sequence());
    }

    private static void chunkChanged(ClientLevel level, ChunkPos pos) {
        var current = guidance;
        if (current == null || current.level != level) return;
        if (current.terrain.covers(pos)) current.terrain = new ClientDisplayTerrain(level);
        current.display.chunkChanged(level, pos);
    }

    public static void positionCorrected() { NavigationPathRenderer.snapAnchor(); }

    public static void boundaryChanged() { stopGuidance(); }

    public static void clear() {
        stopGuidance();
        if (downloads != null) downloads.retire();
        downloads = null;
    }

    private static void stopGuidance() {
        status = Status.NONE;
        if (guidance == null) return;
        guidance = null;
        NavigationPathRenderer.clear();
    }

    public static CompletableFuture<Void> shutdown() {
        if (shutdown == null) {
            shutdown = new CompletableFuture<>();
            if (practice != null) practice.cancel();
            settings.stop();
            clear();
            CompletableFuture.allOf(worker.drain(), NavigationSurfaceRenderer.shutdown()).whenComplete((ignored, failure) -> {
                if (failure != null) Veiled.LOGGER.warn("Client navigation shutdown is incomplete", failure);
                shutdown.complete(null);
            });
        }
        return shutdown.copy();
    }

    private static void tick(Minecraft client) {
        if (shutdown != null) return;
        settings.tick();
        var player = client.player;
        if (player == null || client.level == null) {
            stopGuidance();
            return;
        }
        var target = ClientSpatialState.target();
        if (downloads == null || !attached(downloads.manifest()) || connectionEpoch != ClientSpatialState.connectionEpoch()) {
            stopGuidance();
            if (target != null && !target.localOnly() && !target.destination().contains(player.getX(), player.getY(), player.getZ()))
                status = Status.UNAVAILABLE;
            return;
        }
        downloads.tick(player.position());

        var dimension = downloads.manifest().dimension();
        if (target == null || target.localOnly() || !client.level.dimension().identifier().toString().equals(dimension)
                || target.destination().contains(player.getX(), player.getY(), player.getZ())) {
            downloads.release();
            stopGuidance();
            return;
        }
        if (downloads.table() == null) {
            stopGuidance();
            status = downloads.failing() ? Status.UNAVAILABLE : Status.LOADING;
            return;
        }

        var boundary = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), dimension);
        if (guidance == null || !guidance.target.equals(target) || guidance.level != client.level || !Objects.equals(guidance.boundary, boundary)) {
            stopGuidance();
            guidance = new Guidance(target, client.level, boundary,
                downloads.table().find(target.objectId(), DestinationKey.of(new PositionRegion(target.destination()))));
            if (guidance.map < 0) Veiled.LOGGER.warn("The published map has no directions to {}", target.targetId());
        }
        if (guidance.map < 0) {
            status = Status.UNAVAILABLE;
            return;
        }
        downloads.demand(guidance.map, player.position());
        follow(player);
    }

    private static void follow(LocalPlayer player) {
        var route = guidance.route;
        if (guidance.dataRevision != downloads.revision()) {
            guidance.dataRevision = downloads.revision();
            route.dataArrived();
        }
        var feet = player.blockPosition();
        boolean climbing = player.onClimbable()
            || NavigationBlockPolicy.climbable(guidance.level.getBlockState(feet), guidance.level.getBlockState(feet.below()));
        long started = System.nanoTime();
        boolean wading = player.isInWater() && guidance.terrain.wading(player.position());
        route.update(player.position(), !player.onGround() && !climbing && !wading, guidance.terrain.checks(guidance.boundary, downloads.field()),
            guidance.display.shown());
        PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_LOOKUP, System.nanoTime() - started);

        if (guidance.shownRevision != route.revision()) {
            guidance.shownRevision = route.revision();
            show(route);
        }
        if (!route.route().waypoints().isEmpty())
            NavigationPathRenderer.progress(route.progress().segmentIndex(), route.progress().fraction());
        guidance.display.tick();
        status = status(route);
    }

    private static void show(GuidedRoute route) {
        if (route.route().waypoints().isEmpty()) {
            guidance.display.clear();
            NavigationPathRenderer.clear();
            return;
        }
        var manifest = downloads.manifest();
        NavigationPathRenderer.update(new GuidanceRoute(manifest.sequence(), manifest.dimension(), guidance.target, route.route(), ++generation));
        guidance.display.show(new ClientDisplayRoute.Request(guidance.level, guidance.target, route.route(), route.kept(),
            guidance.boundary, downloads.field()));
        if (guidance.accepted) return;
        guidance.accepted = true;
        long acceptedAt = System.nanoTime();
        PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_FIRST_ROUTE, acceptedAt - guidance.started);
        NavigationPathRenderer.trackFirstDraw(ClientSpatialState.sequence(), generation, guidance.started, acceptedAt);
    }

    private static Status status(GuidedRoute route) {
        return switch (route.status()) {
            // Without a spot under the player, such as in the air or in deep water, nothing is known about the route yet.
            case NO_START, UNREACHABLE -> downloads.failing() ? Status.UNAVAILABLE : !downloads.complete() ? Status.LOADING
                : route.status() == GuidedRoute.Status.UNREACHABLE ? Status.UNREACHABLE : Status.NONE;
            case LOADING -> downloads.failing() ? Status.UNAVAILABLE : Status.LOADING;
            case FOLLOWING -> slope(route);
        };
    }

    /** Points out a climb or descent of at least a block within the next few steps. */
    private static Status slope(GuidedRoute guided) {
        var route = guided.route();
        if (route.segments().isEmpty()) return Status.NONE;
        var start = guided.progress().pointOn(route);
        int first = guided.progress().segmentIndex();
        double rise = 0;
        for (int index = first; index < Math.min(first + 5, route.segments().size()); index++) {
            var end = route.waypoints().get(index + 1);
            if (end.subtract(start).horizontalDistanceSqr() > 9) break;
            if (route.segments().get(index) == TraversalType.JUMP) continue;
            rise = end.y - start.y;
            if (route.segments().get(index) == TraversalType.CLIMB && Math.abs(rise) > .1) return rise > 0 ? Status.ASCEND : Status.DESCEND;
        }
        return rise >= 1 ? Status.ASCEND : rise <= -1 ? Status.DESCEND : Status.NONE;
    }
}
