# Navigation observe

Navigation observe runs guidance in built scenes inside the client GameTest harness and records what the client did. Each scenario builds blocks and an authored path network, compiles and publishes navigation through the H2 publication path, and mounts it as a preview context. It then requests guidance to a destination marker, optionally moves the player while the route is planned, and walks the player along the rendered route. The runner writes a JSON report, screenshots, and a frame sequence for each scenario.

The test class is `net.methanium.veiled.spatial.observe.NavigationObserveClientGameTest`. It does nothing unless `VEILED_NAVIGATION_OBSERVE` is set, so the regular client suite is unaffected.

## Running

Run one scenario, several, or all:

```sh
bash scripts/navigation-observe.sh nearby-open.legacy
bash scripts/navigation-observe.sh 'loop-*.strict' multi-level-climb.legacy
bash scripts/navigation-observe.sh            # all scenarios
bash scripts/navigation-observe.sh -l         # list scenario names
bash scripts/navigation-observe.sh -v nearby-wall.legacy   # also encode observation.mp4
```

With neither `DISPLAY` nor `WAYLAND_DISPLAY` set, the script starts headless Weston and selects SDL's Wayland backend. Minecraft needs an sRGB framebuffer, which the Xvfb GLX visuals lack. To run Gradle directly from a session with a display, use:

```sh
VEILED_NAVIGATION_OBSERVE=nearby-open.legacy nix develop -c ./gradlew runClientGameTest \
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
| `VEILED_NAVIGATION_OBSERVE_WARM=1` | Requests guidance once at the start and clears it before timing a second request in the same context. Select a scene with a legal stationary route. |
| `VEILED_NAVIGATION_OBSERVE_WALK` | Set to `input` for Minecraft movement or `positions` for scripted poses. Strict and moving scenes default to input, which captures from the player's camera. |
| `VEILED_NAVIGATION_OBSERVE_GATE_RADIUS` | Overrides the authored gate's 0.375-block horizontal radius. |
| `VEILED_NAVIGATION_OBSERVE_ABOVE_FEET` | Overrides the corridor's upper bound in blocks above the reference feet position. |

Scenarios run one after another, each in a new world. A scenario that throws or fails a required expectation fails the test after every selected scenario has run.

## Output

Each scenario writes to `build/navigation-observe/<scenario>/`:

- `report.json`: the full observation.
- `scene.png`, `first-route.png`, `first-route-first-person.png`, `final.png`: first-person screenshots in input mode. Position mode uses the overview camera except for `first-route-first-person.png`.
- `frames/frame-00000.png` and onward: frames captured every other observation step during planning and walking. Input mode uses the player's camera. In position mode, a scenario can set a fixed camera. Otherwise the camera follows the player from above and to the south.
- `observation.mp4`: written by `scripts/navigation-observe-video.sh <scenario>`, which uses `ffmpeg` from `PATH` or `nix shell nixpkgs#ffmpeg`.

`build/navigation-observe/summary.json` holds one row per scenario from the latest run.

Report positions are scene-local. Add `origin` to get world coordinates. The report contains:

- `compile`: artifact format, size, combined compile and publish time, validation issues, and any compile failure.
- `manifestPolicy`: the routing policy the client derived from the artifact.
- `firstRouteTicks` and `firstRouteMs`: client ticks and wall time from submitting guidance to the first route observed in the renderer. The `NAVIGATION_FIRST_DRAW` stage records the renderer's first draw separately.
- `firstMinimumTicks` and `firstMinimumMs`: time until the request proves a minimum-cost journey within the published routing policy and captured access and geometry. An early checked window can be drawn while candidate comparison continues. Both fields stay empty if proof does not finish during the observation.
- `firstRoute`, `route`, and `routes`: the first route, the route that stayed stable after planning, and the distinct route snapshots. Each route has its waypoints, segment traversals, length, the authored points it passes within 0.75 blocks, its attachment, and samples of solid intersections or door crossings along its waypoints. Attachment is `authored`, `physical`, or `unknown`, followed by `exact` when the route starts at the player, or `offset` with the distance.
- `displayRoutes`: the distinct corner-to-corner display routes, with solid intersections sampled at the body's center and at its corners at head height. Every legacy scenario requires at least one, without intersections.
- `timeline`: a sample when the status, route generation, guidance line, or a probe value changes, or when a screen covers the view. The observer records the screen in `screen` and closes it. For the Veiled error screen, the report includes the selected error's summary. `lineStart`, `lineAim`, and `hiddenRadius` give the start of the moving leg, how far along the display route it ends, and the current hidden radius.
- `traces`: captured `Navigation ...` debug lines, which include planner stages such as `search origin moved` and `try physical route`.
- `diagnostics`: distinct request diagnostics observed on client ticks, including attachment, destination-policy use, restart, tail reuse, route guarantee, and physical fallback.
- `counters` and `stages`: changes in `NAVIGATION_*` performance counters and wall-time stages during the observation. Connector ranking work, reused direct-walk checks, reused destination work, and seed-index lookups have separate counters. The first draw and first minimum have separate timing stages.
- `walk`: whether the walker arrived, how many client ticks elapsed, how often the route changed while walking, and why it stopped.
- `expectations`: each expectation's result. Required expectations fail the run. Advisory ones are recorded only.

## Scenarios

Unless noted otherwise, each scene runs under both routing policies, named `<scene>.legacy` for `LEGACY_PREFERRED` and `<scene>.strict` for `AUTHORED_REQUIRED`.

| Scene | What it checks |
| --- | --- |
| `multi-level-climb` | From a ground node, the route climbs four stairs to a mezzanine and a ladder to a lookout two floors up. |
| `nearby-open` | The player starts five blocks from the nearest node on open ground. Legacy attaches locally. Strict requires an entry proof and reports `NO_LEGAL_JOIN`. |
| `nearby-wall` | A wall separates the player from the nearest node. Legacy must go around through the gap. Strict requires an entry proof. |
| `compiled-entry` | The player starts on the compiled origin of an authored entry connector. Strict must keep the join and follow the destination policy. |
| `loop-short-arm` | From a loop node, the goal is 16 blocks away through a closed door or 34 blocks away around the loop. The route must take the short arm. |
| `loop-locked-short-arm` | The same loop with the door locked through the access overlay. The route must take the long arm. |
| `pass-through-markers` | A one-block hallway passes through a house, an execution slot, and a meeting area before reaching a named destination. |
| `moving-player` | The player moves toward a point five blocks from the start during planning. Legacy requires an accepted authored route and checks typed diagnostics for tail reuse after an attachment-only restart. Both policies require zero physical fallbacks. |
| `climb-node-short-loop` | The player starts five blocks from a ground node, climbs stairs, and takes the short arm of a loop up a slab to a dais. |
| `climb-node-short-loop-moving` | As `climb-node-short-loop`, walking toward the node while the route is planned. |
| `climb-node-short-loop-exact` | The combined scene starting on the ground node, for comparison with the nearby start. |
| `line-open` | First-person guidance line on open ground with one corner to pass. |
| `line-stairs` | The line up a flight of stairs. |
| `line-ledge` | The line over a three-block drop and on from the landing. Legacy only. |
| `line-doorway` | The line through a closed door. |
| `line-interior` | One-block corridors under a two-block ceiling, where the hidden radius shrinks. |

## Adding a scenario

Add a factory method to `NavigationObserveScenarios` and list it in `FACTORIES`. A factory takes a `NavigationRoutingPolicy` and returns a `NavigationScenario`:

```java
static NavigationScenario balcony(NavigationRoutingPolicy policy) {
    var scene = NavigationScene.builder("balcony")
        .floor(0, 0, 16, 8, 0)                           // walkable floor at feet height 0
        .stairs(6, 0, 2, Direction.EAST, 3, 1)           // three steps rising east
        .floor(9, 0, 16, 4, 3)                           // balcony at feet height 3
        .point("a", 1.5, 0, 2.5).point("b", 12.5, 3, 2.5)
        .link("a", "b", new Vec3(6.5, 1, 2.5), new Vec3(8.5, 3, 2.5))
        .marker("balcony", MarkerKind.LOCATION, 12.5, 3, 2.5, .6, "b")
        .build();
    return NavigationScenario.builder("balcony." + suffix(policy), scene, policy)
        .start(1.5, 0, 2.5, -90).to("balcony").walkRoute()
        .expect("route found", NavigationObservation::routeFound)
        .expect("uses the balcony node", value -> value.uses("b"))
        .advise("first route within a second", value -> value.firstRouteTicksOr(Integer.MAX_VALUE) <= 20)
        .build();
}
```

Scene builder:

- Blocks: `floor`, `wall`, `stairs`, `slab`, `ladder`, `door`, `fill`, and `clear`. Later placements replace earlier ones. Blocks are placed without neighbor updates, so ladders and doors stay where they are placed.
- Network: `point`, `link` for two-way links, `oneWay`, and `chain`. Link waypoints become corridor controls for strict maps and are ignored for legacy maps. Strict maps also get a gate for each point and a terminal anchor for each approach.
- Markers: `marker(name, kind, x, y, z, radius, approachPoints...)`. Listing approach points makes the binding explicit. Without them, the compiler binds nearby points automatically. Any `HOUSE`, `MEETING_AREA`, or `EXECUTION_SLOT` marker makes the compiled map a match map, so those markers become match destinations. A map has at most one meeting area. The preview mount always uses a lobby copy of the map.

Scenario builder:

- `start(x, y, z, yaw)` and `to(marker)` are required.
- `moveWhilePlanning(ticks, points...)` gives the player a path to follow over `ticks` right after the guidance request. Input mode steers toward the scheduled positions using Minecraft movement.
- `walkRoute()` follows the route and responds to rerouting. Position mode uses 0.22-block increments, and input mode uses Minecraft movement and collision. Arrival requires reaching the guidance target's position region. Strict scenarios also require the authored cursor to report completion.
- `inputWalk()` makes a scenario default to input mode.
- `lock(door)` blocks a named door through the navigation access overlay.
- `entry(from, to)` authors a strict entry binding from the start pose to the first point of the named straight, one-way link.
- `corridorAboveFeet(blocks)` sets the authored corridor's upper bound. The combined climb scene uses 2.5 blocks so the body fits during the full step-up motion at the slab.
- `camera(position, lookAt)` sets a fixed overview camera in position mode. By default, overview screenshots look down at the scene from the south and frames follow the player.
- `expect` and `advise` add required and advisory checks on `NavigationObservation`. Helpers include `routeFound`, `endsAtDestination`, `uses`, `everUsed`, `passesNear`, `crosses`, `clearOfSolids`, `length`, `arrived`, `attachment`, `counter`, `traced`, and `firstRouteTicksOr`.

## Diagnostics hook

`NavigationObserveProbes.register(probe)` adds a probe that samples the client every observed tick. Probe values appear in the report timeline whenever they change. The built-in probes are:

- `client`: navigation status, routing policy, backend preference, terminal outcome, pending and accepted plans, and whether each is physical.
- `diagnostics`: the result of every zero-argument method whose name contains `diagnostic` on `ClientNavigationService`, the paged navigation instance, the current plan, and `NavigationSurfaceRenderer`. Per-request planner diagnostics added under such a name appear without harness changes.

Probes read internals by reflection and report `null` for missing members, so planner refactors do not break the harness.
