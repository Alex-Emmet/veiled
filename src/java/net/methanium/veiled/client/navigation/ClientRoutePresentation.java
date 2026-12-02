package net.methanium.veiled.client.navigation;

import net.methanium.veiled.client.navigation.ClientNavigationPages.Dependencies;
import net.methanium.veiled.client.navigation.ClientNavigationPages.Ready;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Binding;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.RouteAttempt;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRouteProgress;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.minecraft.world.phys.Vec3;

final class ClientRoutePresentation {
    static final class AcceptedRoute {
        final Binding binding;
        ClientNavigationPlan producer;
        Dependencies dependencies = Ready.INSTANCE;
        boolean reversePrepared;

        AcceptedRoute(Binding binding) { this.binding = binding; }
    }

    final ClientRoutePlayback playback = new ClientRoutePlayback();

    private final NavigationManifestPayload manifest;
    private final NavigationAccounting accounting;
    private NavigationAccounting.Charge resident;
    private long generation;

    ClientRoutePresentation(NavigationManifestPayload manifest, NavigationAccounting accounting) {
        this.manifest = manifest;
        this.accounting = accounting;
    }

    long generation() { return generation; }

    void adopt(NavigationRoute route, NavigationRouteProgress projection, RouteAttempt attempt) {
        generation = ClientNavigationService.nextRouteGeneration();
        playback.progress = projection;
        playback.route = route;
        charge();

        if (attempt != null) {
            long acceptedAt = System.nanoTime();
            PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_FIRST_ROUTE, acceptedAt - attempt.started());
            NavigationPathRenderer.trackFirstDraw(manifest.contextSequence(), generation, attempt.started(),
                acceptedAt, PerformanceStage.NAVIGATION_FIRST_DRAW);
        }
    }

    void advance(Vec3 position, boolean airborne, GuidanceTarget target) {
        if (!playback.advance(position, airborne)) return;
        charge();
        render(target);
    }

    void repair(ClientRouteRepair.Rejoined result, GuidanceTarget target, ClientRouteRepair repair) {
        playback.repair(result.route(), result.progress(), result.connection());
        generation = ClientNavigationService.nextRouteGeneration();
        charge();
        repair.trackDisplay(manifest.contextSequence(), generation, result.connection().direct());
        render(target);
    }

    void render(GuidanceTarget target) {
        var window = playback.repaired() ? null : playback.current;
        NavigationPathRenderer.update(new GuidanceRoute(manifest.contextSequence(), manifest.dimension(), target, playback.route,
            generation, window == null ? 0 : window.startSegment(), window == null ? 0 : window.startDistance()));
        NavigationPathRenderer.progress(playback.progress.segmentIndex(), playback.progress.fraction());
    }

    void charge() {
        long units = playback.retainedUnits();
        if (resident == null) resident = accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, units);
        else resident.resize(units);
    }

    void clear(boolean retainPrefix) {
        playback.clear();
        if (resident != null) resident.close();
        resident = null;
        if (!retainPrefix) NavigationPathRenderer.clear();
    }
}
