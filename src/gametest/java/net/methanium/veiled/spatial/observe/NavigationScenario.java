package net.methanium.veiled.spatial.observe;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.minecraft.world.phys.Vec3;

/**
 * One observable navigation run: a scene, a routing policy, a start pose, a destination marker, optional scripted
 * movement while the first route is planned, and expectations evaluated against the recorded observation.
 */
public record NavigationScenario(String name, String description, NavigationScene scene, NavigationRoutingPolicy policy,
        Vec3 start, float startYaw, String destination, List<Vec3> movementWhilePlanning, int movementTicks, boolean walkRoute,
        Set<String> lockedDoors, int firstRouteTimeoutTicks, Camera camera, NavigationScene.Link entry, double corridorAboveFeet, boolean inputWalk,
        List<Expectation> expectations) {
    /** Required expectations fail the run; advisory ones are only recorded, for behaviour that is still being built. */
    public record Expectation(String name, boolean required, Predicate<NavigationObservation> check) {}
    /** An overview camera in scene-local coordinates. */
    public record Camera(Vec3 position, Vec3 lookAt) {}

    public NavigationScenario {
        if (!name.matches("[a-z0-9][a-z0-9._-]*")) throw new IllegalArgumentException("Scenario names are directory names: " + name);
        if (!scene.markers().containsKey(destination)) throw new IllegalArgumentException("Unknown destination " + destination);
        for (var door : lockedDoors) if (!scene.doors().containsKey(door)) throw new IllegalArgumentException("Unknown door " + door);
    }

    public static Builder builder(String name, NavigationScene scene, NavigationRoutingPolicy policy) {
        return new Builder(name, scene, policy);
    }

    public static String suffix(NavigationRoutingPolicy policy) {
        return policy == NavigationRoutingPolicy.AUTHORED_REQUIRED ? "strict" : "legacy";
    }

    public static final class Builder {
        private final String name;
        private final NavigationScene scene;
        private final NavigationRoutingPolicy policy;
        private String description = "";
        private Vec3 start;
        private float yaw;
        private String destination;
        private final List<Vec3> movement = new ArrayList<>();
        private int movementTicks;
        private boolean walk;
        private final List<String> locked = new ArrayList<>();
        private int timeout = 600;
        private Camera camera;
        private NavigationScene.Link entry;
        private double corridorAboveFeet = 2;
        private boolean inputWalk;
        private final List<Expectation> expectations = new ArrayList<>();

        private Builder(String name, NavigationScene scene, NavigationRoutingPolicy policy) {
            this.name = name;
            this.scene = scene;
            this.policy = policy;
        }

        public Builder describe(String value) { description = value; return this; }
        public Builder start(double x, double y, double z, float yaw) { start = new Vec3(x, y, z); this.yaw = yaw; return this; }
        public Builder to(String marker) { destination = marker; return this; }
        /** Moves the player through these scene-local feet positions, spread over {@code ticks}, right after guidance is requested. */
        public Builder moveWhilePlanning(int ticks, Vec3... path) { movement.addAll(List.of(path)); movementTicks = ticks; return this; }
        public Builder walkRoute() { walk = true; return this; }
        public Builder lock(String door) { locked.add(door); return this; }
        public Builder firstRouteTimeout(int ticks) { timeout = ticks; return this; }
        public Builder camera(Vec3 position, Vec3 lookAt) { camera = new Camera(position, lookAt); return this; }
        public Builder entry(String from, String to) {
            entry = scene.links().stream().filter(link -> !link.twoWay() && link.waypoints().isEmpty()
                && link.from().equals(from) && link.to().equals(to)).findFirst().orElseThrow();
            return this;
        }
        /** Walks with Minecraft movement, which captures from the player's camera. */
        public Builder inputWalk() { inputWalk = true; return this; }
        public Builder corridorAboveFeet(double value) { corridorAboveFeet = value; return this; }
        public Builder expect(String label, Predicate<NavigationObservation> check) { expectations.add(new Expectation(label, true, check)); return this; }
        public Builder advise(String label, Predicate<NavigationObservation> check) { expectations.add(new Expectation(label, false, check)); return this; }

        public NavigationScenario build() {
            if (policy.permitsPhysicalFallback())
                expect("display route never passes through solid blocks", NavigationObservation::displayClearOfSolids);
            return new NavigationScenario(name, description, scene, policy, Objects.requireNonNull(start, "start"), yaw,
                Objects.requireNonNull(destination, "destination"), List.copyOf(movement), movementTicks, walk, Set.copyOf(locked),
                timeout, camera, entry, corridorAboveFeet, inputWalk, List.copyOf(expectations));
        }
    }
}
