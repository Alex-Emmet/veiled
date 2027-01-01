package net.methanium.veiled.spatial.observe;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import net.methanium.veiled.client.navigation.ClientNavigationService.Status;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.observe.NavigationScene.MarkerKind;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * The scenario catalogue. Each factory below builds one scene, whose name is also the scenario's.
 * Scene coordinates are local: feet height 0 is the ground floor and floor blocks sit at y = -1.
 */
public final class NavigationObserveScenarios {
    private NavigationObserveScenarios() {}

    public static List<NavigationScenario> all() {
        return List.of(multiLevelClimb(), nearbyOpen(), nearbyWall(), loopShortArm(), passThroughMarkers(), movingPlayer(),
            climbNodeShortLoop("climb-node-short-loop", 14, false), climbNodeShortLoop("climb-node-short-loop-moving", 14, true),
            climbNodeShortLoop("climb-node-short-loop-exact", 9, false),
            similarRoads("similar-roads-normal", PathLink.Preference.NORMAL), similarRoads("similar-roads-strong", PathLink.Preference.STRONG),
            ledge("ledge-down", true), ledge("ledge-up", false), houseShortcut("house-shortcut", false), houseShortcut("house-exit", true),
            blockedPath(), slowDownload(), unreachable(), lineOpen(), lineStairs(), lineLedge(), lineDoorway(), lineInterior(),
            lineUpstairs(), lineLookAway());
    }

    /** Selects scenarios by comma-separated names or globs, for example {@code loop-*,multi-level-climb}; {@code all} selects all. */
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
    static NavigationScenario multiLevelClimb() {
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
            .link("stair-foot", "stair-top")
            .link("stair-top", "ladder-foot")
            .link("ladder-foot", "ladder-top")
            .link("ladder-top", "lookout")
            .marker("lookout", MarkerKind.LOCATION, 13.5, 8, 1.5, .6, "lookout")
            .build();
        return NavigationScenario.builder(scene)
            .describe("Start on an authored node on the ground; the goal is two floors up via stairs and then a ladder.")
            .start(1.5, 0, 9.5, -90).to("lookout").expectArrival()
            .expect("route ends at the lookout", NavigationObservation::endsAtDestination)
            .expect("route climbs the stairs", value -> value.uses("stair-top"))
            .expect("route climbs the ladder", value -> value.uses("ladder-top") && value.route.segments.contains(TraversalType.CLIMB.name()))
            .expect("route never passes through solid blocks", NavigationObservation::clearOfSolids)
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
    static NavigationScenario nearbyOpen() {
        return NavigationScenario.builder(corridorNetwork("nearby-open").build())
            .describe("Start five blocks from the nearest node on open ground; guidance should attach locally and follow the network.")
            .start(5.5, 0, 6.5, -90).to("far-end").expectArrival()
            .expect("route ends at the destination", NavigationObservation::endsAtDestination)
            .expect("route has no detour", value -> value.length() <= 20)
            .expect("route reaches the nearby node", value -> value.uses("near"))
            .expect("route never passes through solid blocks", NavigationObservation::clearOfSolids)
            .expect("local attachment within 2 seconds", value -> value.firstRouteTicksOr(Integer.MAX_VALUE) <= 40)
            .build();
    }

    /** As {@link #nearbyOpen}, but a wall separates the player from the node; the route must go around through the gap. */
    static NavigationScenario nearbyWall() {
        var scene = corridorNetwork("nearby-wall").wall(8, 0, 8, 10, 0, 3).build();
        return NavigationScenario.builder(scene)
            .describe("Start five blocks from the nearest node with a wall in between; guidance must walk around through the gap.")
            .start(5.5, 0, 6.5, -90).to("far-end").expectArrival()
            .expect("route ends at the destination", NavigationObservation::endsAtDestination)
            .expect("route never passes through solid blocks", NavigationObservation::clearOfSolids)
            .expect("route goes through the gap", value -> value.passesNear(8.5, 0, 11.5, 1.5))
            .expect("route is longer than the blocked straight line", value -> value.length() >= 20)
            .build();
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
    static NavigationScenario loopShortArm() {
        return NavigationScenario.builder(loop("loop-short-arm"))
            .describe("Start on a loop node; the goal is reachable by a 16-block arm through a closed door or a 34-block arm.")
            .start(2.5, 0, 10.5, -90).to("goal").expectArrival()
            .expect("route ends at the goal", NavigationObservation::endsAtDestination)
            .expect("route takes the short arm", value -> value.uses("short") && !value.uses("long-a") && !value.uses("long-b"))
            .expect("route crosses the door", value -> value.crosses("short-arm"))
            .expect("route is short", value -> value.length() <= 19)
            .expect("route never passes through solid blocks", NavigationObservation::clearOfSolids)
            .build();
    }

    /** The hallway reaches a named destination after passing through a house, execution slot, and meeting area. */
    static NavigationScenario passThroughMarkers() {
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
        return NavigationScenario.builder(scene)
            .describe("A one-wide hallway passes through a house, an execution slot, and a meeting area.")
            .start(2.5, 0, 3.5, -90).to("goal").expectArrival()
            .expect("route passes through the house marker", value -> value.everUsed("house"))
            .expect("route passes through the execution slot", value -> value.everUsed("execution"))
            .expect("route passes through the meeting area", value -> value.everUsed("meeting"))
            .build();
    }

    /** The player walks five blocks right after guidance starts. */
    static NavigationScenario movingPlayer() {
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
        return NavigationScenario.builder(scene)
            .describe("Start on a node and move five blocks away from it while the first route is looked up.")
            .start(2.5, 0, 4.5, -90).to("goal").moveWhilePlanning(24, new Vec3(2.5, 0, 9.5)).expectArrival()
            .build();
    }

    /**
     * The combined case: start off the network on the ground, find a nearby node, climb a stair to a mezzanine, and take the
     * short arm of a loop up a slab onto a dais. The long arm is about twice as long.
     */
    static NavigationScenario climbNodeShortLoop(String name, double startZ, boolean moving) {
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
            .link("node", "junction")
            .link("junction", "short")
            .link("short", "dais")
            .link("junction", "long-a")
            .link("long-a", "long-b")
            .link("long-b", "dais")
            .marker("dais", MarkerKind.LOCATION, 22.5, 5, 9, .6, "dais")
            .build();
        var builder = NavigationScenario.builder(scene)
            .describe("Climb stairs, then take the short arm of a loop up a slab to the goal.")
            .start(2.5, 0, startZ, 180).to("dais").expectArrival()
            .expect("route climbs to the junction", value -> value.uses("junction"))
            .expect("route takes the short arm", value -> value.uses("short") && !value.uses("long-a") && !value.uses("long-b"))
            .expect("route never passes through solid blocks", NavigationObservation::clearOfSolids)
            .expect("first route within a second", value -> value.firstRouteTicksOr(Integer.MAX_VALUE) <= 20);
        if (moving) builder.moveWhilePlanning(24, new Vec3(2.5, 0, 11.5));
        return builder.build();
    }

    /** Two roads around a building, of which the southern one is a little longer. */
    static NavigationScenario similarRoads(String name, PathLink.Preference south) {
        boolean preferred = south != PathLink.Preference.NORMAL;
        var scene = NavigationScene.builder(name)
            .floor(0, 0, 40, 25, 0)
            .wall(11, 9, 29, 15, 0, 4)
            .point("start", 2.5, 0, 12.5).point("goal", 38.5, 0, 12.5)
            .point("north-a", 8.5, 0, 5.5).point("north-b", 32.5, 0, 5.5)
            .point("south-a", 8.5, 0, 20.5).point("south-b", 32.5, 0, 20.5)
            .chain("start", "north-a", "north-b", "goal")
            .link("start", "south-a").link("south-b", "goal")
            .link("south-a", "south-b", PathLink.Direction.BOTH, south)
            .marker("goal", MarkerKind.LOCATION, 38.5, 0, 12.5, .6, "goal")
            .build();
        return NavigationScenario.builder(scene)
            .describe(preferred ? "The longer road is strongly preferred." : "Both roads have the normal preference, so the shorter one wins.")
            .start(2.5, 0, 12.5, -90).to("goal").expectArrival()
            .expect("route takes the expected road", value -> value.everUsed(preferred ? "south-a" : "north-a")
                && !value.everUsed(preferred ? "north-a" : "south-a"))
            .build();
    }

    /** A plateau five blocks above the ground, with stairs to one side. */
    static NavigationScenario ledge(String name, boolean down) {
        var scene = NavigationScene.builder(name)
            .floor(0, 0, 28, 14, 0)
            .fill(0, 0, 0, 10, 4, 14, Blocks.STONE_BRICKS)
            .stairs(15, 0, 12, Direction.WEST, 5, 2)
            .marker("top", MarkerKind.LOCATION, 4.5, 5, 3.5, .6)
            .marker("ground", MarkerKind.LOCATION, 24.5, 0, 3.5, .6)
            .build();
        var builder = NavigationScenario.builder(scene).inputWalk();
        if (down) return builder.describe("From the top, the route drops off the ledge.")
            .start(4.5, 5, 3.5, -90).to("ground").expectArrival()
            .expect("route avoids the stairs", value -> value.routes.stream().noneMatch(route ->
                NavigationObservation.passesNear(route, 13.5, 3, 12, 2)))
            .build();
        return builder.describe("From the ground, the route takes the stairs around the ledge.")
            .start(24.5, 0, 3.5, 90).to("top").expectArrival()
            .expect("route takes the stairs", value -> value.passesNear(13.5, 3, 12, 2))
            .build();
    }

    /** A house between two halves of a street, whose doors make it a shortcut. */
    static NavigationScenario houseShortcut(String name, boolean inside) {
        var scene = NavigationScene.builder(name)
            .floor(0, 0, 24, 16, 0)
            .wall(12, 0, 12, 13, 0, 4)
            .wall(9, 2, 15, 8, 0, 4)
            .clear(10, 0, 3, 14, 2, 7)
            .door("west", 9, 0, 5, Direction.EAST, false)
            .door("east", 15, 0, 5, Direction.EAST, false)
            .marker("house", MarkerKind.HOUSE, 12.5, 0, 5.5, .6)
            .marker("meeting", MarkerKind.MEETING_AREA, 22.5, 0, 5.5, .6)
            .build();
        var builder = NavigationScenario.builder(scene);
        if (inside) return builder.describe("Start inside someone else's house; the route leaves through the nearest door.")
            .start(12.5, 0, 5.5, -90).to("meeting").expectArrival()
            .expect("route leaves through the east door", value -> value.crosses("east") && !value.crosses("west"))
            .build();
        return builder.describe("A house between the player and the goal is a shortcut that guidance must not take.")
            .start(2.5, 0, 5.5, -90).to("meeting").expectArrival()
            .expect("route avoids the house", value -> value.routes.stream().allMatch(route -> route.doorsCrossed.isEmpty()))
            .build();
    }

    /** A wall is built across the road during the match. */
    static NavigationScenario blockedPath() {
        return NavigationScenario.builder(corridorNetwork("blocked-path").build())
            .describe("Stone is placed across the shown route, so guidance takes a small detour.")
            .start(5.5, 0, 6.5, -90).to("far-end").obstruct(14, 0, 4, 14, 2, 9).expectArrival()
            .expect("the route changes", value -> value.rerouted != null && value.rerouted.generation != value.route.generation)
            .expect("the new route is clear", value -> value.rerouted != null && value.rerouted.solidHits.isEmpty()
                && value.rerouted.endsAtDestination)
            .build();
    }

    /** Guidance starts before the map's pieces have arrived. */
    static NavigationScenario slowDownload() {
        return NavigationScenario.builder(corridorNetwork("slow-download").build())
            .describe("The server answers three seconds after guidance starts.")
            .start(5.5, 0, 6.5, -90).to("far-end").delayDownload(60).expectArrival()
            .expect("the client says it is downloading", value -> value.showed(Status.LOADING))
            .expect("route appears once the pieces arrive", value -> value.firstRouteTicksOr(0) >= 60)
            .build();
    }

    static NavigationScenario unreachable() {
        var scene = NavigationScene.builder("unreachable")
            .floor(0, 0, 10, 8, 0)
            .floor(22, 0, 30, 8, 0)
            .marker("island", MarkerKind.LOCATION, 26.5, 0, 4.5, .6)
            .build();
        return NavigationScenario.builder(scene)
            .describe("The goal is on an island without a way to it.")
            .start(4.5, 0, 4.5, -90).to("island")
            .expect("publishing warns about it", value -> value.compile.issues.stream().anyMatch(issue -> issue.contains("destination_unreachable")))
            .expect("the client says there is no way", value -> !value.routeFound() && value.endedAs(Status.UNREACHABLE))
            .build();
    }

    /** Open ground with a pillar in the way, so the line has one corner to pass. */
    static NavigationScenario lineOpen() {
        return lineScene(NavigationScene.builder("line-open")
            .floor(0, 0, 40, 24, 0, Blocks.GRASS_BLOCK)
            .wall(18, 0, 21, 10, 0, 4)
            .point("start", 2.5, 0, 6.5).point("bend", 20, 0, 14.5).point("goal", 38.5, 0, 6.5)
            .point("near", 11, 0, 10.5).point("far", 29, 0, 10.5)
            .chain("start", "near", "bend", "far", "goal"));
    }

    static NavigationScenario lineStairs() {
        return lineScene(NavigationScene.builder("line-stairs")
            .floor(0, 0, 30, 8, 0)
            .fill(14, 0, 0, 30, 3, 8, Blocks.STONE_BRICKS)
            .stairs(10, 0, 3, Direction.EAST, 4, 3)
            .point("start", 2.5, 0, 4.5).point("foot", 8.5, 0, 4.5).point("top", 15.5, 4, 4.5).point("goal", 28.5, 4, 4.5)
            .link("start", "foot").link("foot", "top").link("top", "goal"));
    }

    static NavigationScenario lineLedge() {
        return lineScene(NavigationScene.builder("line-ledge")
            .floor(0, 0, 32, 12, 0)
            .fill(0, 0, 0, 14, 2, 12, Blocks.STONE_BRICKS)
            .stairs(17, 0, 10, Direction.WEST, 3, 2)
            .point("start", 2.5, 3, 4.5).point("edge", 13.5, 3, 4.5).point("landing", 17.5, 0, 4.5).point("goal", 30.5, 0, 4.5)
            .point("foot", 19.5, 0, 10).point("top", 13.5, 3, 10)
            .link("start", "edge").link("edge", "landing", PathLink.Direction.FORWARD, PathLink.Preference.NORMAL).link("landing", "goal")
            // Every destination needs a way back up.
            .link("landing", "foot").link("foot", "top").link("top", "edge"));
    }

    static NavigationScenario lineDoorway() {
        return lineScene(NavigationScene.builder("line-doorway")
            .floor(0, 0, 28, 10, 0)
            .wall(12, 0, 12, 10, 0, 4)
            .door("door", 12, 0, 6, Direction.EAST, false)
            .point("start", 2.5, 0, 3.5).point("outside", 9.5, 0, 6.5).point("inside", 15.5, 0, 6.5).point("goal", 26.5, 0, 6.5)
            .chain("start", "outside", "inside", "goal"));
    }

    /** One-block corridors that turn every few blocks under a two-block ceiling. */
    static NavigationScenario lineInterior() {
        return lineScene(NavigationScene.builder("line-interior")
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

    /** The goal is right above the start, so the ring is near long before the player can see it. */
    static NavigationScenario lineUpstairs() {
        return lineScene(NavigationScene.builder("line-upstairs")
            .floor(0, 0, 24, 16, 0)
            .stairs(12, 0, 11, Direction.EAST, 4, 3)
            .floor(0, 0, 15, 5, 4).floor(16, 0, 24, 16, 4)
            .point("start", 4.5, 0, 3.5).point("foot", 10.5, 0, 12.5).point("top", 17.5, 4, 12.5)
            .point("turn", 17.5, 4, 3.5).point("goal", 4.5, 4, 3.5)
            .chain("start", "foot", "top", "turn", "goal"));
    }

    /** The player turns their back to the line until the arrow shows, then slowly turns around. */
    static NavigationScenario lineLookAway() {
        var scene = NavigationScene.builder("line-look-away")
            .floor(0, 0, 40, 24, 0, Blocks.GRASS_BLOCK)
            .point("start", 14.5, 0, 6.5).point("bend", 26.5, 0, 6.5).point("goal", 26.5, 0, 20.5)
            .chain("start", "bend", "goal")
            .marker("goal", MarkerKind.LOCATION, 26.5, 0, 20.5, .6, "goal").build();
        return NavigationScenario.builder(scene)
            .describe("The off-screen arrow while the player looks away from the line.")
            .start(14.5, 0, 6.5, -90).to("goal").inputWalk().lookAway(100).expectArrival()
            .build();
    }

    private static NavigationScenario lineScene(NavigationScene.Builder builder) {
        var start = builder.position("start");
        var goal = builder.position("goal");
        var scene = builder.marker("goal", MarkerKind.LOCATION, goal.x, goal.y, goal.z, .6, "goal").build();
        return NavigationScenario.builder(scene)
            .describe("First-person captures of the guidance line.")
            .start(start.x, start.y, start.z, -90).to("goal").inputWalk().expectArrival()
            .build();
    }
}
