# Navigation observe

Navigation observe runs guidance in built scenes inside the client GameTest harness and records what the client did. Each scenario builds blocks and an authored path network, compiles and publishes navigation through the H2 publication path, and mounts it as a preview context. It then requests guidance to a destination marker, optionally moves the player while the route is planned, and walks the player along the rendered route. The runner writes a JSON report, screenshots, and a frame sequence for each scenario.

The test class is `net.methanium.veiled.spatial.observe.NavigationObserveClientGameTest`. It does nothing unless `VEILED_NAVIGATION_OBSERVE` is set, so the regular client suite is unaffected.

## Running

Run one scenario, several, or all:

```sh
bash scripts/navigation-observe.sh nearby-open
bash scripts/navigation-observe.sh 'ledge-*' multi-level-climb
bash scripts/navigation-observe.sh            # all scenarios
bash scripts/navigation-observe.sh -l         # list scenario names
bash scripts/navigation-observe.sh -v nearby-wall   # also encode observation.mp4
```

With neither `DISPLAY` nor `WAYLAND_DISPLAY` set, the script starts headless Weston and selects SDL's Wayland backend. Minecraft needs an sRGB framebuffer, which the Xvfb GLX visuals lack. To run Gradle directly from a session with a display, use:

```sh
VEILED_NAVIGATION_OBSERVE=nearby-open nix develop -c bash ./gradlew runClientGameTest \
  -PclientGameTestClasses=net.methanium.veiled.spatial.observe.NavigationObserveClientGameTest
```

`-PclientGameTestClasses` limits the client run to this class. `fabric-api.gametest.filter` only filters client tests by mod ID, so it cannot select one class.

| Variable | Effect |
| --- | --- |
| `VEILED_NAVIGATION_OBSERVE` | Comma-separated scenario names or `*` globs, or `all`. Required. |
| `VEILED_NAVIGATION_OBSERVE_CAPTURE=0` | Skips screenshots and frames. |
| `VEILED_NAVIGATION_OBSERVE_ASSERT=0` | Records failed expectations without failing the GameTest. |
| `VEILED_NAVIGATION_OBSERVE_DIR` | Writes output here instead of `build/navigation-observe`. |
| `VEILED_NAVIGATION_OBSERVE_TRANSPARENCY` | Set to `improved` or `classic` to choose the transparency mode. |
| `VEILED_NAVIGATION_OBSERVE_WALK` | Set to `input` for Minecraft movement or `positions` for scripted poses. Moving, ledge and `line-*` scenes default to input, which captures from the player's camera. |

Scenarios run one after another, each in a new world and with an empty piece cache. A scenario that throws or fails a required expectation fails the test after every selected scenario has run.

## Output

Each scenario writes to `build/navigation-observe/<scenario>/`:

- `report.json`: the full observation.
- `scene.png`, `first-route.png`, `first-route-first-person.png`, `final.png`: first-person screenshots in input mode. Position mode uses the overview camera except for `first-route-first-person.png`.
- `downloading.png`, `obstructed.png`, and `looking-away.png`: written by scenes that delay the download, block the path, or turn the player away from the line.
- `frames/frame-00000.png` and onward: frames captured every other observation step during planning and walking. Input mode uses the player's camera. In position mode, a scenario can set a fixed camera. Otherwise the camera follows the player from above and to the south.
- `observation.mp4`: written by `scripts/navigation-observe-video.sh <scenario>`, which uses `ffmpeg` from `PATH` or `nix shell nixpkgs#ffmpeg`.

`build/navigation-observe/summary.json` holds one row per scenario from the latest run.

Report positions are scene-local. Add `origin` to get world coordinates. The report contains:

- `compile`: artifact format, size, combined compile and publish time, validation issues, and any compile failure.
- `firstRouteTicks` and `firstRouteMs`: client ticks and wall time from submitting guidance to the first route observed in the renderer. The `NAVIGATION_FIRST_DRAW` stage records the renderer's first draw separately.
- `firstRoute`, `route`, `rerouted`, and `routes`: the first route, the route that stayed stable after planning, the first one after an obstacle was placed, and the distinct route snapshots. Each has its waypoints, segment traversals, length, the authored points it passes within 0.75 blocks, `startOffset` from the player, and samples of solid intersections or door crossings along its waypoints. A route covers the traced stretch, so it may end before the destination.
- `displayRoutes`: the distinct corner-to-corner display routes, with solid intersections sampled at the body's center and at its corners at head height. Scenarios that find a route require at least one, without intersections.
- `timeline`: a sample when the status, route generation, guidance line, or a probe value changes, or when a screen covers the view. The observer records the screen in `screen` and closes it. For the Veiled error screen, the report includes the selected error's summary. `lineStart`, `lineAim`, and `hiddenRadius` give the start of the moving leg, how far along the display route it ends, and the current hidden radius.
- `counters` and `stages`: changes in `NAVIGATION_*` performance counters and wall-time stages during the observation.
- `walk`: whether the walker arrived, how many client ticks elapsed, how often the route changed while walking, and why it stopped.
- `expectations`: each expectation's result. Required expectations fail the run. Advisory ones are recorded only.

## Scenarios

| Scene | What it checks |
| --- | --- |
| `multi-level-climb` | The route climbs four stairs to a mezzanine and a ladder to a lookout two floors up. |
| `nearby-open` | The player starts five blocks from the road on open ground and joins it. |
| `nearby-wall` | A wall separates the player from the road. The route goes around through the gap. |
| `loop-short-arm` | The goal is 16 blocks away through a closed door or 34 blocks away around a loop. The route takes the short arm. |
| `pass-through-markers` | A one-block hallway passes through a house, an execution slot, and a meeting area before reaching a named destination. |
| `moving-player` | The player moves five blocks while guidance starts. |
| `climb-node-short-loop` | From five blocks off the road, the route climbs stairs and takes the short arm of a loop up a slab to a dais. |
| `climb-node-short-loop-moving` | The same scene, walking toward the road while guidance starts. |
| `climb-node-short-loop-exact` | The same scene, starting on the road. |
| `similar-roads-normal`, `similar-roads-strong` | Two similar roads lead to the goal. Raising one to Strongly preferred makes the route choose it. |
| `ledge-down`, `ledge-up` | From the top the route drops five blocks. From the bottom it takes the stairs. |
| `house-shortcut` | A house would be the shorter way. The route goes around it. |
| `house-exit` | The player starts inside someone else's house and is guided out. |
| `blocked-path` | A wall is placed across the visible line. The route changes and stays clear of it. |
| `slow-download` | Pieces are held back. The client reports the download and shows the route once they arrive. |
| `unreachable` | The destination cannot be reached. Publishing warns and the client reports that no route is available. |
| `line-open` | First-person guidance line on open ground with one corner to pass. |
| `line-stairs` | The line up a flight of stairs. |
| `line-ledge` | The line over a three-block drop and on from the landing. |
| `line-doorway` | The line through a closed door. |
| `line-interior` | One-block corridors under a two-block ceiling, where the hidden radius shrinks. |
| `line-upstairs` | A destination on the floor above the start, where the line must stay until the ring is in sight. |
| `line-look-away` | The off-screen arrow while the player's back is to the line, and how it leaves as they turn around. |

## Adding a scenario

Add a factory method to `NavigationObserveScenarios` and list it in `FACTORIES`. A factory returns a `NavigationScenario`, which takes its name from the scene:

```java
static NavigationScenario balcony() {
    var scene = NavigationScene.builder("balcony")
        .floor(0, 0, 16, 8, 0)                           // walkable floor at feet height 0
        .stairs(6, 0, 2, Direction.EAST, 3, 1)           // three steps rising east
        .floor(9, 0, 16, 4, 3)                           // balcony at feet height 3
        .point("a", 1.5, 0, 2.5).point("b", 12.5, 3, 2.5)
        .link("a", "b")
        .marker("balcony", MarkerKind.LOCATION, 12.5, 3, 2.5, .6, "b")
        .build();
    return NavigationScenario.builder(scene)
        .start(1.5, 0, 2.5, -90).to("balcony").expectArrival()
        .expect("route found", NavigationObservation::routeFound)
        .expect("uses the balcony node", value -> value.uses("b"))
        .advise("first route within a second", value -> value.firstRouteTicksOr(Integer.MAX_VALUE) <= 20)
        .build();
}
```

Scene builder:

- Blocks: `floor`, `wall`, `stairs`, `slab`, `ladder`, `door`, `fill`, and `clear`. Later placements replace earlier ones. Blocks are placed without neighbor updates, so ladders and doors stay where they are placed.
- Network: `point`, `link`, and `chain`. `link(from, to)` makes a two-way Normal link. Pass a direction and a preference to change that.
- Markers: `marker(name, kind, x, y, z, radius, approachPoints...)`. Listing approach points makes the binding explicit. Without them, approaching the marker uses the same road preferences as the rest of the map. Any `HOUSE`, `MEETING_AREA`, or `EXECUTION_SLOT` marker makes the compiled map a match map, so those markers become match destinations. A map has at most one meeting area. The preview mount always uses a lobby copy of the map.

Scenario builder:

- `start(x, y, z, yaw)` and `to(marker)` are required.
- `moveWhilePlanning(ticks, points...)` gives the player a path to follow over `ticks` right after the guidance request. Input mode steers toward the scheduled positions using Minecraft movement.
- `walkRoute()` follows the route and responds to rerouting. Position mode uses 0.22-block increments, and input mode uses Minecraft movement and collision. Arrival requires reaching the guidance target's position region. `expectArrival()` does the same and requires the player to arrive.
- `inputWalk()` makes a scenario default to input mode.
- `obstruct(x1, y1, z1, x2, y2, z2)` places blocks once the route is stable.
- `delayDownload(ticks)` holds back navigation pieces after the guidance request.
- `lookAway(ticks)` turns the player's back to the route for `ticks` once the route is stable, then slowly turns them around. The HUD stays visible, so the captures show the off-screen arrow.
- `camera(position, lookAt)` sets a fixed overview camera in position mode. By default, overview screenshots look down at the scene from the south and frames follow the player.
- `expect` and `advise` add required and advisory checks on `NavigationObservation`. Helpers include `routeFound`, `endsAtDestination`, `uses`, `everUsed`, `passesNear`, `crosses`, `clearOfSolids`, `length`, `arrived`, `showed`, `endedAs`, `counter`, and `firstRouteTicksOr`.

## Diagnostics hook

`NavigationObserveProbes.register(probe)` adds a probe that samples the client every observed tick. Probe values appear in the report timeline whenever they change. The built-in probes are:

- `client`: guidance status, route status and revision, and download progress.
- `surface`: state of the guidance line renderer.

Probes read internals by reflection and report `null` for missing members, so refactors do not break the harness.
