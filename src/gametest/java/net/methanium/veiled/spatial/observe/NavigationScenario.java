package net.methanium.veiled.spatial.observe;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * One observable navigation run: a scene, a start pose, a destination marker, optional scripted movement while the first
 * route is found, and expectations evaluated against the recorded observation.
 */
public record NavigationScenario(String name, String description, NavigationScene scene, Vec3 start, float startYaw, String destination,
        List<Vec3> movementWhilePlanning, int movementTicks, boolean walkRoute, boolean inputWalk, int firstRouteTimeoutTicks,
        int downloadDelayTicks, int lookAwayTicks, Obstacle obstacle, Camera camera, List<Expectation> expectations) {
    /** Required expectations fail the run; advisory ones are only recorded. */
    public record Expectation(String name, boolean required, Predicate<NavigationObservation> check) {}
    /** An overview camera in scene-local coordinates. */
    public record Camera(Vec3 position, Vec3 lookAt) {}
    /** Stone placed between two scene-local corners once the first route has settled. */
    public record Obstacle(BlockPos from, BlockPos to) {}

    public NavigationScenario {
        if (!name.matches("[a-z0-9][a-z0-9._-]*")) throw new IllegalArgumentException("Scenario names are directory names: " + name);
        if (!scene.markers().containsKey(destination)) throw new IllegalArgumentException("Unknown destination " + destination);
    }

    /** A scenario with the name of its scene. */
    public static Builder builder(NavigationScene scene) { return new Builder(scene); }

    public static final class Builder {
        private final NavigationScene scene;
        private String description = "";
        private Vec3 start;
        private float yaw;
        private String destination;
        private final List<Vec3> movement = new ArrayList<>();
        private int movementTicks;
        private boolean walk, inputWalk;
        private int timeout = 600;
        private int downloadDelay, lookAway;
        private Obstacle obstacle;
        private Camera camera;
        private final List<Expectation> expectations = new ArrayList<>();

        private Builder(NavigationScene scene) { this.scene = scene; }

        public Builder describe(String value) { description = value; return this; }
        public Builder start(double x, double y, double z, float yaw) { start = new Vec3(x, y, z); this.yaw = yaw; return this; }
        public Builder to(String marker) { destination = marker; return this; }
        /** Moves the player through these scene-local feet positions, spread over {@code ticks}, right after guidance is requested. */
        public Builder moveWhilePlanning(int ticks, Vec3... path) { movement.addAll(List.of(path)); movementTicks = ticks; return this; }
        public Builder walkRoute() { walk = true; return this; }
        /** Walks with Minecraft movement, which captures from the player's camera. */
        public Builder inputWalk() { inputWalk = true; return this; }
        public Builder firstRouteTimeout(int ticks) { timeout = ticks; return this; }
        /** Holds the server's answers back for this long after guidance is requested. */
        public Builder delayDownload(int ticks) { downloadDelay = ticks; return this; }
        /** Turns the player's back to the route for this long once it has settled, then slowly turns them around again with the HUD shown. */
        public Builder lookAway(int ticks) { lookAway = ticks; return this; }
        public Builder obstruct(int x1, int y1, int z1, int x2, int y2, int z2) {
            obstacle = new Obstacle(new BlockPos(x1, y1, z1), new BlockPos(x2, y2, z2));
            return this;
        }
        public Builder camera(Vec3 position, Vec3 lookAt) { camera = new Camera(position, lookAt); return this; }
        public Builder expect(String label, Predicate<NavigationObservation> check) { expectations.add(new Expectation(label, true, check)); return this; }
        public Builder advise(String label, Predicate<NavigationObservation> check) { expectations.add(new Expectation(label, false, check)); return this; }

        /** Expects a route to the destination that the walker can follow. */
        public Builder expectArrival() {
            walkRoute();
            return expect("route found", NavigationObservation::routeFound)
                .expect("display route never passes through solid blocks", NavigationObservation::displayClearOfSolids)
                .expect("walker arrives", NavigationObservation::arrived);
        }

        public NavigationScenario build() {
            return new NavigationScenario(scene.name(), description, scene, Objects.requireNonNull(start, "start"), yaw,
                Objects.requireNonNull(destination, "destination"), List.copyOf(movement), movementTicks, walk, inputWalk, timeout,
                downloadDelay, lookAway, obstacle, camera, List.copyOf(expectations));
        }
    }
}
