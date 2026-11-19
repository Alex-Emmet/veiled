package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.position.PositionLockMode;
import net.methanium.veiled.position.PositionTransition;
import net.minecraft.world.phys.Vec3;

/** Guidance only. This service never changes assignments or moves players. */
public final class NavigationService {
    public record Request(PositionKind kind, PositionRegion destination, MatchPhase phase, long deadlineTick) {}
    private record Cached(Request request, NavigationRoute route, long nextCheck, long retryAt) {}
    private final Map<UUID, Cached> requests = new HashMap<>();
    private final NavigationSettings settings;
    private final AStarPathfinder pathfinder;
    private final BiConsumer<UUID, NavigationRoute> changed;

    public NavigationService(NavigationSettings settings, BiConsumer<UUID, NavigationRoute> changed) {
        this.settings = settings;
        this.pathfinder = new AStarPathfinder(settings);
        this.changed = changed;
    }

    public static Request request(PositionAssignment assignment, PositionTransition transition, MatchPhase phase) {
        if (assignment == null || transition == null || assignment.lockMode() == PositionLockMode.HARD) return null;
        boolean active = NavigationGuidancePolicy.active(assignment.kind(), phase);
        return active ? new Request(assignment.kind(), assignment.target(), phase, transition.deadlineTick()) : null;
    }

    public void update(UUID player, Request request, Vec3 position, WalkabilityEvaluator evaluator, long tick) {
        if (request == null || position == null || tick >= request.deadlineTick()
                || request.destination().target().contains(position.x, position.y, position.z)) {
            cancel(player);
            return;
        }
        Cached previous = requests.get(player);
        boolean destinationChanged = previous == null || !previous.request().equals(request);
        if (!destinationChanged && tick < previous.nextCheck()) return;
        NavigationRoute route = destinationChanged ? NavigationRoute.EMPTY : previous.route();
        boolean empty = route.waypoints().isEmpty();
        boolean invalid = !empty && (route.distanceSquared(position) > 2.25 || !evaluator.valid(route, position));
        if (destinationChanged || invalid || empty && tick >= previous.retryAt()) {
            route = pathfinder.find(evaluator, position, request.destination());
        }
        long retryAt = destinationChanged || invalid || empty && tick >= previous.retryAt()
            ? tick + settings.retryTicks() : previous.retryAt();
        requests.put(player, new Cached(request, route, tick + settings.recheckTicks(), retryAt));
        NavigationRoute oldRoute = previous == null ? NavigationRoute.EMPTY : previous.route();
        if (!route.equals(oldRoute) || destinationChanged && !route.waypoints().isEmpty()) changed.accept(player, route);
    }

    public NavigationRoute route(UUID player) {
        Cached cached = requests.get(player);
        return cached == null ? NavigationRoute.EMPTY : cached.route();
    }

    public void cancel(UUID player) {
        Cached previous = requests.remove(player);
        if (previous != null && !previous.route().waypoints().isEmpty()) changed.accept(player, NavigationRoute.EMPTY);
    }
}
