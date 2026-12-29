# Navigation surfaces

The client draws accepted routes as world-fixed strips and destinations as horizontal rings. The client uses the target's radius and vertical tolerance to detect arrival. A valid target can show its ring while routing is pending or unavailable. Editor path and marker tools use their existing renderers. Update the client and server together for current guidance payloads. Republish from H2 to regenerate navigation with stable destination identities. [Artifact compatibility](h2-source-repository.md#compatibility-ledger)

The strip and ring use the movement boundary texture and its tint, opacity, contrast, scale, animation, and reduced-motion settings. Photographs and panoramas omit both guidance surfaces. The ring's outer edge follows the target radius. Its band extends up to 0.16 blocks inward and is clamped to half the radius for small targets. The texture repeats in world units around the ring, with a seam at its positive X radius when the circumference contains a partial texture period.

The client samples collision top faces for up to 128 new walking spans when it accepts a route window. It keeps the samples in the mesh snapshot. Supported walking spans use a horizontal width, including the first walking span after a ladder. Unsampled walking spans use a world-up approximation. Steep and unsupported spans transport the preceding strip orientation. The surface sits 0.025 blocks above the route and ring anchors to clear coplanar terrain.

Planar turns use shared edges or bevels. When a change in plane cannot share a suitable seam, the mesh builder trims both neighboring strips and folds them through the waypoint. It narrows intersecting joins and can taper them to a point while preserving the surrounding route intervals. If repair cannot produce disjoint geometry, the builder rejects the mesh and records the intersecting source segments. On a retrace, the renderer displays the earliest unconsumed part of any coincident interval.

## Display route

`DisplayRouteBuilder` turns any path into straight legs between its corners. The client builds one for each accepted legacy route, and `NavigationPathRenderer.display()` returns it with the player's distance and the blocked distance along it. The strip still draws the original waypoints. Strict routes have no display route.

A shortcut walks a standing player's body along the leg in its travel direction. It is rejected if the body hits something, leaves the floor or the movement boundary, changes height differently from the path, or enters an avoided area or a door the path does not use. Stairs, slopes, ledges, doors, authored road bends, and every jump point stay corners. Straight ladder runs become one leg. Waypoints in unloaded chunks stay as they are until the chunk loads.

A replacement path to the same target keeps the shown corners if it starts within 2 blocks of the line and leads to the same upcoming corners. The client budgets 128 terrain samples or shortcut steps per tick. The previous display route stays available until the next one is ready. Changes to a sampled block or chunk trigger a rebuild.

`DisplayTerrain.avoided` takes areas that no shortcut may enter. The client does not know where other players' houses are, so it currently passes none.

## Client configuration

Edit `config/veiled/navigation.json` to configure the client's route search and guidance rendering.

| Setting | Default | Accepted values |
| --- | --- | --- |
| `maxVisitedNodes` | `12000` | Integers from 1 to 100000 |
| `visibilityDistance` | `12.0` | Finite distances in blocks greater than 0 and at most 128 |

Missing settings use their defaults. Veiled ignores the retired settings `searchRadius`, `verticalRange`, `recheckTicks`, and `retryTicks` and logs the names it finds. It preserves existing files and creates new files with the two current settings.

## Verification and captures

### Geometry and cache tests

```sh
nix develop -c ./gradlew --offline :test \
  --tests net.methanium.veiled.client.navigation.RouteSurfaceTest \
  --tests net.methanium.veiled.client.navigation.NavigationSurfaceCacheTest
```

### Client capture fixture

```sh
VEILED_CAPTURE_NAVIGATION=1 nix develop -c ./gradlew --offline runClientGameTest \
  -PclientGameTestClasses=net.methanium.veiled.spatial.PagedNavigationClientGameTest
```

The fixture places the player on a stone platform facing an authored bend and a destination. With the capture variable set, it moves a separate camera around the bend in both transparency modes and checks that the build count and uploaded bytes stay constant. For frame-by-frame comparison between modes, set `reducedMotion` to `true` in the test client's `config/veiled/boundary.json` before launch. The fixture also checks that changing spatial context removes the old strip while the newly authorized target retains its ring. The log includes build keys, join diagnostics, mesh upload sizes, and capture counters.
