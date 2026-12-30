package net.methanium.veiled.spatial.observe;

import static net.methanium.veiled.spatial.observe.NavigationScenario.suffix;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;
import net.methanium.veiled.client.navigation.NavigationRequestDiagnostics.Backend;
import net.methanium.veiled.client.navigation.NavigationRequestDiagnostics.RestartReason;
import net.methanium.veiled.infrastructure.navigation.path.RoadTail;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.observe.NavigationScene.MarkerKind;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * The scenario catalogue. Each factory below builds one scene and returns a scenario for a routing policy; {@link #all()}
 * runs every factory under both policies and names the results {@code <scene>.legacy} and {@code <scene>.strict}.
 * Scene coordinates are local: feet height 0 is the ground floor and floor blocks sit at y = -1.
 */
public final class NavigationObserveScenarios {
    private static final List<Function<NavigationRoutingPolicy, NavigationScenario>> FACTORIES = List.of(
        NavigationObserveScenarios::multiLevelClimb,
        NavigationObserveScenarios::nearbyOpen,
        NavigationObserveScenarios::nearbyWall,
        NavigationObserveScenarios::compiledEntry,
        NavigationObserveScenarios::loopShortArm,
        NavigationObserveScenarios::loopLockedShortArm,
        NavigationObserveScenarios::passThroughMarkers,
        NavigationObserveScenarios::movingPlayer,
        policy -> climbNodeShortLoop(policy, false, false),
        policy -> climbNodeShortLoop(policy, true, false),
        policy -> climbNodeShortLoop(policy, false, true),
        NavigationObserveScenarios::lineOpen,
        NavigationObserveScenarios::lineStairs,
        NavigationObserveScenarios::lineDoorway,
        NavigationObserveScenarios::lineInterior);

    private NavigationObserveScenarios() {}

    public static List<NavigationScenario> all() {
        var scenarios = new ArrayList<NavigationScenario>();
        for (var factory : FACTORIES) for (var policy : NavigationRoutingPolicy.values()) scenarios.add(factory.apply(policy));
        scenarios.add(lineLedge(NavigationRoutingPolicy.LEGACY_PREFERRED));
        return scenarios;
    }

    /** Selects scenarios by comma-separated names or globs, for example {@code loop-*.legacy,multi-level-climb.*}; {@code all} selects all. */
    public static List<NavigationScenario> select(String selection) {
        if (selection == null || selection.isBlank()) return List.of();
        var patterns = new ArrayList<Pattern>();
        for (var token : selection.split(",")) {
            var value = token.trim();
            if (value.isEmpty()) continue;
            if (value.equals("all")) value = "*";
            patterns.add(Pattern.compile(Pattern.quote(value).replace("*", "\\E.*\\Q")));
        }
        var selected = all().stream().filter(scenario -> patterns.stream().anyMatch(pattern -> pattern.matcher(scenario.name()).matches())).toList();
        if (selected.isEmpty()) throw new IllegalArgumentException("No navigation observe scenario matches " + selection
            + "; known: " + all().stream().map(NavigationScenario::name).toList());
        return selected;
    }

    /** Ground, a four-step stair to a mezzanine, then a ladder to a lookout two floors up. */
    static NavigationScenario multiLevelClimb(NavigationRoutingPolicy policy) {
        var scene = NavigationScene.builder("multi-level-climb")
            .floor(0, 0, 20, 12, 0)
            .stairs(4, 0, 2, Direction.EAST, 4, 2)
            .floor(8, 0, 20, 6, 4)
            .floor(12, 0, 20, 5, 8)
            .ladder(18, 5, 4, 8, Direction.NORTH)
            .point("ground", 1.5, 0, 9.5)
            .point("stair-foot", 2.5, 0, 3)
            .point("stair-top", 9.5, 4, 3)
            .point("ladder-foot", 18.5, 4, 4.5)
            .point("ladder-top", 18.5, 8, 3.5)
            .point("lookout", 13.5, 8, 1.5)
            .link("ground", "stair-foot")
            .link("stair-foot", "stair-top", new Vec3(4.5, 1, 3), new Vec3(7.5, 4, 3))
            .link("stair-top", "ladder-foot", new Vec3(10.5, 4, 3.5),
                new Vec3(15.5, 4, 4), new Vec3(15.5, 4, 4.5))
            .link("ladder-foot", "ladder-top", new Vec3(18.5, 4, 5.3), new Vec3(18.5, 7.9, 5.3))
            .link("ladder-top", "lookout")
            .marker("lookout", MarkerKind.LOCATION, 13.5, 8, 1.5, .6, "lookout")
            .build();
        return NavigationScenario.builder("multi-level-climb." + suffix(policy), scene, policy)
            .describe("Start on an authored node on the ground; the goal is two floors up via stairs and then a ladder.")
            .start(1.5, 0, 9.5, -90).to("lookout").walkRoute()
            .expect("route found", NavigationObservation::routeFound)
            .expect("route ends at the lookout", NavigationObservation::endsAtDestination)
            .expect("route climbs the stairs", value -> value.uses("stair-top"))
            .expect("route climbs the ladder", value -> value.uses("ladder-top") && value.route.segments.contains(TraversalType.CLIMB.name()))
            .expect("route never passes through solid blocks", NavigationObservation::clearOfSolids)
            .expect("walker arrives", NavigationObservation::arrived)
            .advise("first route within 10 seconds", value -> value.firstRouteTicksOr(Integer.MAX_VALUE) <= 200)
            .build();
    }

    private static NavigationScene.Builder corridorNetwork(String name) {
        return NavigationScene.builder(name)
            .floor(0, 0, 24, 12, 0)
            .point("near", 10.5, 0, 6.5)
            .point("middle", 16.5, 0, 6.5)
            .point("far", 22.5, 0, 6.5)
            .chain("near", "middle", "far")
            .marker("far-end", MarkerKind.LOCATION, 22.5, 0, 6.5, .6, "far");
    }

    /** The player stands five blocks from the nearest authored node on open ground. */
    static NavigationScenario nearbyOpen(NavigationRoutingPolicy policy) {
        var builder = NavigationScenario.builder("nearby-open." + suffix(policy), corridorNetwork("nearby-open").build(), policy)
            .describe("Start five blocks from the nearest node on open ground; guidance should attach locally and follow the network.")
            .start(5.5, 0, 6.5, -90).to("far-end").walkRoute();
        if (!policy.permitsPhysicalFallback()) return expectNoJoin(builder);
        return builder
            .expect("route found", NavigationObservation::routeFound)
            .expect("route ends at the destination", NavigationObservation::endsAtDestination)
            .expect("route has no detour", value -> value.length() <= 20)
            .expect("route reaches the nearby node", value -> value.uses("near"))
            .expect("route never passes through solid blocks", NavigationObservation::clearOfSolids)
            .expect("walker arrives", NavigationObservation::arrived)
            .expect("local attachment within 2 seconds", value -> value.firstRouteTicksOr(Integer.MAX_VALUE) <= 40)
            .advise("no physical fallback", value -> value.counter("NAVIGATION_PHYSICAL_FALLBACKS") == 0)
            .build();
    }

    /** As {@link #nearbyOpen}, but a wall separates the player from the node; the route must go around through the gap. */
    static NavigationScenario nearbyWall(NavigationRoutingPolicy policy) {
        var scene = corridorNetwork("nearby-wall").wall(8, 0, 8, 10, 0, 3).build();
        var builder = NavigationScenario.builder("nearby-wall." + suffix(policy), scene, policy)
            .describe("Start five blocks from the nearest node with a wall in between; guidance must walk around through the gap.")
            .start(5.5, 0, 6.5, -90).to("far-end").walkRoute();
        if (!policy.permitsPhysicalFallback()) return expectNoJoin(builder);
        return builder
            .expect("route found", NavigationObservation::routeFound)
            .expect("route ends at the destination", NavigationObservation::endsAtDestination)
            .expect("route never passes through solid blocks", NavigationObservation::clearOfSolids)
            .expect("route goes through the gap", value -> value.passesNear(8.5, 0, 11.5, 1.5))
            .expect("route is longer than the blocked straight line", value -> value.length() >= 20)
            .expect("walker arrives", NavigationObservation::arrived)
            .build();
    }

    static NavigationScenario compiledEntry(NavigationRoutingPolicy policy) {
        var scene = NavigationScene.builder("compiled-entry")
            .floor(0, 0, 24, 12, 0)
            .point("join", 10.5, 0, 6.5)
            .point("middle", 16.5, 0, 6.5)
            .point("far", 22.5, 0, 6.5)
            .oneWay("join", "middle")
            .oneWay("middle", "far")
            .marker("goal", MarkerKind.LOCATION, 22.5, 0, 6.5, .6, "far")
            .build();
        var builder = NavigationScenario.builder("compiled-entry." + suffix(policy), scene, policy)
            .describe("Start half a block before a node in a region with an entry binding to the outgoing road.")
            .start(10, 0, 6.5, -90).to("goal").entry("join", "middle").walkRoute()
            .expect("route starts at the entry and reaches the goal", value -> value.uses("join") && value.endsAtDestination())
            .expect("walker arrives", NavigationObservation::arrived);
        if (!policy.permitsPhysicalFallback()) builder.expect("compiled entry retains destination-policy routing",
            value -> value.diagnostics.stream().anyMatch(diagnostic -> "ENTRY_JOIN".equals(diagnostic.attachment())
                && diagnostic.destinationPolicy() && "accepted".equals(diagnostic.outcome())));
        return builder.build();
    }

    private static NavigationScene loop(String name) {
        return NavigationScene.builder(name)
            .floor(0, 0, 20, 12, 0)
            .wall(5, 5, 15, 7, 0, 3)
            .wall(10, 8, 10, 12, 0, 3)
            .door("short-arm", 10, 0, 10, Direction.EAST, false)
            .point("start", 2.5, 0, 10.5)
            .point("short", 12.5, 0, 10.5)
            .point("goal", 18.5, 0, 10.5)
            .point("long-a", 2.5, 0, 1.5)
            .point("long-b", 18.5, 0, 1.5)
            .chain("start", "short", "goal")
            .chain("start", "long-a", "long-b", "goal")
            .marker("goal", MarkerKind.LOCATION, 18.5, 0, 10.5, .6, "goal")
            .build();
    }

    /** A loop whose arms to the goal measure 16 and 34 blocks; the short arm has a closed but unlocked door. */
    static NavigationScenario loopShortArm(NavigationRoutingPolicy policy) {
        return NavigationScenario.builder("loop-short-arm." + suffix(policy), loop("loop-short-arm"), policy)
            .describe("Start on a loop node; the goal is reachable by a 16-block arm through a closed door or a 34-block arm.")
            .start(2.5, 0, 10.5, -90).to("goal").walkRoute()
            .expect("route found", NavigationObservation::routeFound)
            .expect("route ends at the goal", NavigationObservation::endsAtDestination)
            .expect("route takes the short arm", value -> value.uses("short") && !value.uses("long-a") && !value.uses("long-b"))
            .expect("route crosses the door", value -> value.crosses("short-arm"))
            .expect("route is short", value -> value.length() <= 19)
            .expect("route never passes through solid blocks", NavigationObservation::clearOfSolids)
            .expect("walker arrives", NavigationObservation::arrived)
            .build();
    }

    /** The same loop with the short arm's door locked through the access overlay. */
    static NavigationScenario loopLockedShortArm(NavigationRoutingPolicy policy) {
        return NavigationScenario.builder("loop-locked-short-arm." + suffix(policy), loop("loop-locked-short-arm"), policy)
            .describe("The short arm's door is locked, so guidance must take the 34-block arm.")
            .start(2.5, 0, 10.5, -90).to("goal").lock("short-arm").walkRoute()
            .expect("route found", NavigationObservation::routeFound)
            .expect("route ends at the goal", NavigationObservation::endsAtDestination)
            .expect("routes avoid the locked door", value -> value.routeFound()
                && value.routes.stream().noneMatch(route -> route.doorsCrossed.contains("short-arm")))
            .expect("route takes the long arm", value -> value.uses("long-a") && value.uses("long-b"))
            .expect("route never passes through solid blocks", NavigationObservation::clearOfSolids)
            .expect("walker arrives", NavigationObservation::arrived)
            .build();
    }

    /** The hallway reaches a named destination after passing through a house, execution slot, and meeting area. */
    static NavigationScenario passThroughMarkers(NavigationRoutingPolicy policy) {
        var scene = NavigationScene.builder("pass-through-markers")
            .floor(0, 0, 39, 6, 0)
            .wall(5, 0, 36, 2, 0, 3)
            .wall(5, 4, 36, 6, 0, 3)
            .point("lobby", 2.5, 0, 3.5)
            .point("house", 10.5, 0, 3.5)
            .point("execution", 18.5, 0, 3.5)
            .point("meeting", 29.5, 0, 3.5)
            .point("goal", 36.5, 0, 3.5)
            .chain("lobby", "house", "execution", "meeting", "goal")
            .marker("house", MarkerKind.HOUSE, 10.5, 0, 3.5, .6, "house")
            .marker("execution", MarkerKind.EXECUTION_SLOT, 18.5, 0, 3.5, .6, "execution")
            .marker("meeting", MarkerKind.MEETING_AREA, 29.5, 0, 3.5, 1.5, "meeting")
            .marker("goal", MarkerKind.LOCATION, 36.5, 0, 3.5, .6, "goal")
            .build();
        return NavigationScenario.builder("pass-through-markers." + suffix(policy), scene, policy)
            .describe("A one-wide hallway passes through a house, an execution slot, and a meeting area.")
            .start(2.5, 0, 3.5, -90).to("goal").walkRoute()
            .expect("route found", NavigationObservation::routeFound)
            .expect("route ends at the goal", NavigationObservation::endsAtDestination)
            .expect("route passes through the house marker", value -> value.uses("house"))
            .expect("route passes through the execution slot", value -> value.uses("execution"))
            .expect("route passes through the meeting area", value -> value.uses("meeting"))
            .expect("walker arrives", NavigationObservation::arrived)
            .build();
    }

    /** The player walks five blocks while the first route is still being planned. */
    static NavigationScenario movingPlayer(NavigationRoutingPolicy policy) {
        var scene = NavigationScene.builder("moving-player")
            .floor(0, 0, 60, 11, 0)
            .point("p0", 2.5, 0, 4.5)
            .point("p1", 16.5, 0, 4.5)
            .point("p2", 30.5, 0, 4.5)
            .point("p3", 44.5, 0, 4.5)
            .point("p4", 58.5, 0, 4.5)
            .chain("p0", "p1", "p2", "p3", "p4")
            .marker("goal", MarkerKind.LOCATION, 58.5, 0, 4.5, .6, "p4")
            .build();
        var builder = NavigationScenario.builder("moving-player." + suffix(policy), scene, policy)
            .describe("Start on a node and move five blocks directly away from the only nearby node as guidance plans.")
            .start(2.5, 0, 4.5, -90).to("goal").moveWhilePlanning(24, new Vec3(2.5, 0, 9.5)).walkRoute();
        if (!policy.permitsPhysicalFallback()) return builder
            .expect("motion cannot fall back to physical", NavigationObservation::noPhysicalFallback)
            .expect("arrives or stops at an unproven origin", value -> value.arrived() || value.endedWithoutLegalJoin())
            .build();
        return builder
            .expect("route found", NavigationObservation::routeFound)
            .expect("route ends at the goal", NavigationObservation::endsAtDestination)
            .expect("walker arrives", NavigationObservation::arrived)
            .expect("no physical fallback", NavigationObservation::noPhysicalFallback)
            .expect("same continuation reuses the offered tail", NavigationObserveScenarios::reusesOfferedTail)
            .expect("settled route is authored", value -> value.diagnostics.stream()
                .anyMatch(diagnostic -> diagnostic.backend() == Backend.AUTHORED && "accepted".equals(diagnostic.outcome())))
            .build();
    }

    /**
     * The combined case: start off the network on the ground, find a nearby node, climb a stair to a mezzanine, and take the
     * short arm of a loop up a slab onto a dais. The long arm is about twice as long.
     */
    static NavigationScenario climbNodeShortLoop(NavigationRoutingPolicy policy, boolean moving, boolean exact) {
        String name = exact ? "climb-node-short-loop-exact" : moving ? "climb-node-short-loop-moving" : "climb-node-short-loop";
        var scene = NavigationScene.builder(name)
            .floor(0, 0, 24, 16, 0)
            .stairs(4, 0, 8, Direction.EAST, 4, 2)
            .floor(8, 0, 24, 16, 4)
            .wall(11, 3, 20, 6, 4, 3)
            .fill(21, 4, 0, 21, 4, 10, Blocks.SMOOTH_STONE_SLAB)
            .fill(22, 4, 0, 24, 4, 10, Blocks.SMOOTH_STONE)
            .point("node", 2.5, 0, 9)
            .point("junction", 9.5, 4, 9)
            .point("short", 16.5, 4, 9)
            .point("dais", 22.5, 5, 9)
            .point("long-a", 9.5, 4, 1.5)
            .point("long-b", 22.5, 5, 1.5)
            .link("node", "junction", new Vec3(4.5, 1, 9), new Vec3(7.5, 4, 9))
            .link("junction", "short")
            .link("short", "dais", new Vec3(21.5, 4.5, 9))
            .link("junction", "long-a")
            .link("long-a", "long-b", new Vec3(21.5, 4.5, 1.5))
            .link("long-b", "dais")
            .marker("dais", MarkerKind.LOCATION, 22.5, 5, 9, .6, "dais")
            .build();
        var builder = NavigationScenario.builder(name + "." + suffix(policy), scene, policy)
            .describe((exact ? "Start on a node" : "Start five blocks from a node")
                + ", climb stairs, then take the short arm of a loop up a slab to the goal"
                + (moving ? ", walking toward the node while guidance plans." : "."))
            .start(2.5, 0, exact ? 9 : 14, 180).to("dais").corridorAboveFeet(2.5).walkRoute();
        if (moving) builder.moveWhilePlanning(24, new Vec3(2.5, 0, 11.5));
        if (!exact && !policy.permitsPhysicalFallback()) return expectNoJoin(builder);
        builder
            .expect("route found", NavigationObservation::routeFound)
            .expect("route ends on the dais", NavigationObservation::endsAtDestination)
            .expect("route climbs to the junction", value -> value.uses("junction"))
            .expect("route takes the short arm", value -> value.uses("short") && !value.uses("long-a") && !value.uses("long-b"))
            .expect("route never passes through solid blocks", NavigationObservation::clearOfSolids)
            .expect("walker arrives", NavigationObservation::arrived)
            .expect("first route within 3 seconds", value -> value.firstRouteTicksOr(Integer.MAX_VALUE) <= 60);
        if (moving) builder.expect("no physical fallback", NavigationObservation::noPhysicalFallback)
            .expect("same continuation reuses the offered tail", NavigationObserveScenarios::reusesOfferedTail);
        return builder.build();
    }

    /** Open ground with a pillar in the way, so the line has one corner to pass. */
    static NavigationScenario lineOpen(NavigationRoutingPolicy policy) {
        return lineScene(policy, NavigationScene.builder("line-open")
            .floor(0, 0, 40, 24, 0, Blocks.GRASS_BLOCK)
            .wall(18, 0, 21, 10, 0, 4)
            .point("start", 2.5, 0, 6.5).point("bend", 20, 0, 14.5).point("goal", 38.5, 0, 6.5)
            .point("near", 11, 0, 10.5).point("far", 29, 0, 10.5)
            .chain("start", "near", "bend", "far", "goal"));
    }

    static NavigationScenario lineStairs(NavigationRoutingPolicy policy) {
        return lineScene(policy, NavigationScene.builder("line-stairs")
            .floor(0, 0, 30, 8, 0)
            .fill(14, 0, 0, 30, 3, 8, Blocks.STONE_BRICKS)
            .stairs(10, 0, 3, Direction.EAST, 4, 3)
            .point("start", 2.5, 0, 4.5).point("foot", 8.5, 0, 4.5).point("top", 15.5, 4, 4.5).point("goal", 28.5, 4, 4.5)
            .link("start", "foot").link("foot", "top", new Vec3(10.5, 1, 4.5), new Vec3(13.5, 4, 4.5)).link("top", "goal"));
    }

    /** Legacy only, since a strict corridor cannot include a free drop. */
    static NavigationScenario lineLedge(NavigationRoutingPolicy policy) {
        return lineScene(policy, NavigationScene.builder("line-ledge")
            .floor(0, 0, 32, 12, 0)
            .fill(0, 0, 0, 14, 2, 12, Blocks.STONE_BRICKS)
            .stairs(17, 0, 10, Direction.WEST, 3, 2)
            .point("start", 2.5, 3, 4.5).point("edge", 13.5, 3, 4.5).point("landing", 17.5, 0, 4.5).point("goal", 30.5, 0, 4.5)
            .point("foot", 19.5, 0, 10).point("top", 13.5, 3, 10)
            .link("start", "edge").oneWay("edge", "landing").link("landing", "goal")
            // Every destination needs a way back up.
            .link("landing", "foot").link("foot", "top", new Vec3(17.5, 1, 10), new Vec3(15.5, 3, 10)).link("top", "edge"));
    }

    static NavigationScenario lineDoorway(NavigationRoutingPolicy policy) {
        return lineScene(policy, NavigationScene.builder("line-doorway")
            .floor(0, 0, 28, 10, 0)
            .wall(12, 0, 12, 10, 0, 4)
            .door("door", 12, 0, 6, Direction.EAST, false)
            .point("start", 2.5, 0, 3.5).point("outside", 9.5, 0, 6.5).point("inside", 15.5, 0, 6.5).point("goal", 26.5, 0, 6.5)
            .chain("start", "outside", "inside", "goal"));
    }

    /** One-block corridors that turn every few blocks under a two-block ceiling. */
    static NavigationScenario lineInterior(NavigationRoutingPolicy policy) {
        return lineScene(policy, NavigationScene.builder("line-interior")
            .floor(0, 0, 16, 12, 0)
            .fill(0, 0, 0, 16, 2, 12, Blocks.STONE_BRICKS)
            .clear(1, 0, 1, 4, 1, 1).clear(4, 0, 1, 4, 1, 4).clear(4, 0, 4, 7, 1, 4).clear(7, 0, 4, 7, 1, 7)
            .clear(7, 0, 7, 10, 1, 7).clear(10, 0, 7, 10, 1, 10).clear(10, 0, 10, 15, 1, 10)
            .fill(3, 2, 1, 3, 2, 1, Blocks.SEA_LANTERN).fill(4, 2, 4, 4, 2, 4, Blocks.SEA_LANTERN)
            .fill(7, 2, 6, 7, 2, 6, Blocks.SEA_LANTERN).fill(10, 2, 9, 10, 2, 9, Blocks.SEA_LANTERN)
            .point("start", 1.5, 0, 1.5).point("a", 4.5, 0, 1.5).point("b", 4.5, 0, 4.5).point("c", 7.5, 0, 4.5)
            .point("d", 7.5, 0, 7.5).point("e", 10.5, 0, 7.5).point("f", 10.5, 0, 10.5).point("goal", 14.5, 0, 10.5)
            .chain("start", "a", "b", "c", "d", "e", "f", "goal"));
    }

    private static NavigationScenario lineScene(NavigationRoutingPolicy policy, NavigationScene.Builder builder) {
        var start = builder.position("start");
        var goal = builder.position("goal");
        var scene = builder.marker("goal", MarkerKind.LOCATION, goal.x, goal.y, goal.z, .6, "goal").build();
        return NavigationScenario.builder(scene.name() + "." + suffix(policy), scene, policy)
            .describe("First-person captures of the guidance line.")
            .start(start.x, start.y, start.z, -90).to("goal").inputWalk().walkRoute()
            .expect("route found", NavigationObservation::routeFound)
            .expect("walker arrives", NavigationObservation::arrived)
            .build();
    }

    private static NavigationScenario expectNoJoin(NavigationScenario.Builder builder) {
        return builder.expect("strict rejects an origin without an entry proof", NavigationObservation::noLegalJoin)
            .expect("no physical fallback", NavigationObservation::noPhysicalFallback)
            .build();
    }

    private static boolean reusesOfferedTail(NavigationObservation observation) {
        var restarts = observation.diagnostics.stream()
            .filter(diagnostic -> diagnostic.restart() == RestartReason.ORIGIN_MOVED_ATTACHMENT_ONLY)
            .toList();
        return restarts.isEmpty() || restarts.stream().anyMatch(diagnostic -> diagnostic.tail() == RoadTail.Use.REUSED);
    }
}
