# Navigation surfaces

The client draws accepted routes as a raised guidance line and destinations as horizontal rings. The client uses the target's radius and vertical tolerance to detect arrival. A target keeps its ring while its data is downloading or unavailable. Editor path and marker tools use their existing renderers. Update the client and server together for current guidance payloads. How the route itself is found: [Direction maps](navigation-directions.md).

The line and ring share the movement boundary's tint, opacity, contrast, animation, and reduced-motion settings. The line uses `textures/misc/movement_path.png`. Photographs and panoramas omit both guidance surfaces. The ring's outer edge follows the target radius. Its band extends up to 0.16 blocks inward and is clamped to half the radius for small targets. The texture repeats in world units around the ring, with a seam at its positive X radius when the circumference contains a partial texture period.

## Guidance line

The line runs 1.2 blocks above the ground (`GuidanceLine.HEIGHT`) along the display route. It drops lower where a ceiling or doorway leaves less room, but stays at least 0.4 blocks up. At a ledge it runs just past the edge, goes straight down, and continues to the landing.

Only the part from the anchor to the next corner moves. Every later leg keeps its place in the world. The last line stays visible while the client straightens a replacement to the same destination. It ends at a blocked step.

### Anchor

`GuidanceAnchor` holds the invisible start of the line. It updates once per rendered frame from the interpolated player position and behaves the same at any frame rate.

- It stays put while the player is within 2 blocks. Beyond that it is dragged just far enough to stay 2 blocks away.
- It follows the last grounded height with 0.6 blocks of slack, so jumping does not move the line.
- It snaps to the player after a teleport, respawn, dimension change, or new destination.
- It moves to the landing after a drop. If the route only continues above a ledge the player cannot climb, the moving part is hidden until a new route arrives.
- It eases toward the player while blocks cut it off from the next corner.

The line moves on to the following corner once the player can see it and walk straight to it. It never skips the foot or top of stairs, so it stays along the steps. The join slides along the route instead of jumping. The line returns to an earlier corner only after the player loses sight of the current one for half a second and walks 2 blocks away from it.

### Hidden area

Nothing renders within 3 blocks of the player's body, and the line fades in up to 4 blocks. When no part of the route beyond that is in sight, as in narrow corridors, the radius shrinks until some of it is, down to 0.75 blocks. The far end fades out over the last quarter of `visibilityDistance`.

### Rendering

Each leg is one quad that the vertex shader turns toward the camera. Neighboring legs split their corner along the line where both look equally close, so they neither overlap nor leave a gap. When a leg points away from the camera and its pattern would squash into noise, it becomes a plain band. The classic, temporal, and order-independent transparency pipelines share the shader.

## Display route

`DisplayRouteBuilder` turns any path into straight legs between its corners. The client builds one for each accepted route, and the guidance line follows it. `NavigationPathRenderer.display()` returns it with the player's distance and the blocked distance along it.

A shortcut walks a standing player's body along the leg in its travel direction. It is rejected if the body hits something, leaves the floor or the movement boundary, changes height differently from the path, or crosses a house or a door the path does not use. Stairs, slopes, ledges, doors, authored road bends, and every jump point stay corners. A gently curving road keeps a bend wherever the straight line would leave it by more than half a block. Straight ladder runs become one leg. Waypoints in unloaded chunks stay as they are until the chunk loads.

A replacement path to the same target keeps the shown corners if it starts within 2 blocks of the line and leads to the same upcoming corners. `CornerAlignment` pairs both sets of corners. Corners in between may differ, for example when the player can already see past a bend, as long as both routes stay within 2 blocks of each other, take the same steps up and down, and the new one is not clearly shorter. Required road bends, doors, ledges, and the destination on the new route must match exactly. The client spends up to 2 ms per tick on building display corners, and up to 4 ms while no line is visible yet. It then samples clearance for the raised line. The previous display route stays available until the next one is ready. Changes to a sampled block or chunk trigger a rebuild.

`DisplayTerrain.house` tells whether a position lies in a house room. A leg may leave or enter a house once, which is what the path itself does at its ends. The client reads this from the downloaded map data, which marks house rooms without saying whose they are.

## Client configuration

Edit `config/veiled/navigation.json` to configure guidance rendering.

| Setting | Default | Accepted values |
| --- | --- | --- |
| `visibilityDistance` | `40.0` | Finite distances in blocks greater than 0 and at most 128 |

Missing settings use their defaults. Veiled ignores the retired settings `searchRadius`, `verticalRange`, `recheckTicks`, `retryTicks`, and `maxVisitedNodes` and logs the names it finds. It preserves existing files.

## Verification and captures

### Unit tests

```sh
nix develop -c ./gradlew --offline :test \
  --tests net.methanium.veiled.client.navigation.GuidanceAnchorTest \
  --tests net.methanium.veiled.infrastructure.navigation.display.GuidanceLineTest \
  --tests net.methanium.veiled.infrastructure.navigation.display.DisplayRouteBuilderTest
```

### First-person captures

```sh
bash scripts/navigation-observe.sh -v 'line-*'
VEILED_NAVIGATION_OBSERVE_TRANSPARENCY=improved bash scripts/navigation-observe.sh 'line-*'
```

The `line-*` scenes walk open ground, stairs, a ledge, a doorway, and a tight interior from the player's camera. [Navigation observe](navigation-observe.md)
