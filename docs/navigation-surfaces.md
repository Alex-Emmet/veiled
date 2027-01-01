# Navigation surfaces

The client draws accepted routes as a raised guidance line with small particles flying around it, and destinations as low ring-shaped walls. The client uses the target's radius and vertical tolerance to detect arrival. A target keeps its ring while its data is downloading or unavailable. Editor path and marker tools use their existing renderers. Update the client and server together for current guidance payloads. How the route itself is found: [Direction maps](navigation-directions.md).

All guidance uses the movement boundary's tint and reduced-motion setting. The ring also uses its texture, opacity, contrast, and animation. The line is a solid, opaque band 0.11 blocks wide. Photographs and panoramas omit the line, particles, ring, and off-screen arrow. The ring follows the target radius and is as tall as the target's vertical tolerance allows.

## Guidance line

The line runs one block above the player's head (`GuidanceLine.HEIGHT`) along the display route. Where a ceiling or doorway leaves too little room over the head, it slopes down to 1.2 blocks above the ground, or lower if needed, but stays at least 0.4 blocks up. At a drop of more than 2.5 blocks, it runs just past the edge, goes straight down, and continues to the landing.

Smaller steps and drops become slopes. Steps with at most 6 blocks of level ground between them share one straight slope, as long as it stays within a block of the usual height and clear of blocks. A lone step is spread over 1.5 blocks of level ground on both sides.

While following a route, only the part from the anchor to the next corner moves. The last line stays visible while the client straightens a replacement to the same destination. The line then eases toward the replacement over 0.8 seconds, keeping shared stretches in place. New destinations and teleports skip the transition.

### Anchor

`GuidanceAnchor` holds the invisible start of the line. It updates once per rendered frame from the interpolated player position and behaves the same at any frame rate.

- It stays put while the player is within 2 blocks. Beyond that it is dragged just far enough to stay 2 blocks away.
- It follows the last grounded height with 0.6 blocks of slack, so jumping does not move the line.
- It snaps to the player after a teleport, respawn, dimension change, or new destination.
- It moves to the landing after a drop. If the route only continues above a ledge the player cannot climb, the moving part is hidden until a new route arrives.
- It eases toward the player while blocks cut it off from the next corner.

The line moves on to the following corner once the player can see it and walk straight to it. It never skips the foot or top of stairs, so it stays along the steps. The join slides along the route instead of jumping. The line returns to an earlier corner only after the player loses sight of the current one for half a second and walks 2 blocks away from it.

### Hidden area

Nothing renders within 3 blocks of the player's body, and the line fades in up to 4 blocks. When no part of the route beyond that is in sight, as in narrow corridors or on the last stretch before the ring takes over, the radius shrinks until some of it is, down to 0.75 blocks. The far end fades out over the last quarter of `visibilityDistance`.

### Rendering

Each leg is one quad that the vertex shader turns toward the camera. Its round caps grow with its slant, so corners look round from every side. Neighboring legs split their corner along the line where both look equally close, so a fading line does not get brighter there. The classic, temporal, and order-independent transparency pipelines share the shader.

## Trail

`GuidanceTrail` draws up to 64 small glowing particles in a deeper shade of the guidance tint. They appear at random places around the line within 16 blocks of the player, fly along it toward the destination with a slight sway, and fade out after a few seconds. They turn corners with the line, move with it when it changes, and stay outside the hidden area. With Minecraft's particles set to Decreased, half of them remain. Minimal removes them. With reduced motion they only fade in and out.

## Arrival

`DestinationHandover` fades the line out while the ring fades in. It starts when a route reaches the destination, less than 12 blocks remain, and the ring is visible from the camera. A ring hidden behind a wall or floor does not replace the line. If the ring becomes obscured, the line comes back.

## Boundary on terrain

The movement boundary and the destination ring fold onto the blocks they touch. Each wall curves into the surface, and its pattern fades out along the curve, 0.4 blocks from the wall. The curve gets tighter where a block ends sooner. Only the side facing the camera folds, so no second fold shows through the wall. `BoundaryFold` builds this from block shapes near the player, so all transparency pipelines and Iris draw the same geometry. It follows slabs, stairs, walls and ceilings, ignores blocks without collision, and is rebuilt when the player enters another block, the camera passes to a wall's other side, or a nearby block changes.

Where the guidance line passes through a boundary, `BoundaryCrossings` shows the part around that point, even from beyond the boundary's own range and through the clear center of the screen. Seat and meeting borders keep their usual fade above the player's legs, with a smaller separate patch where the line crosses them. Above any other low ring, it shows the closest part of the ring. A crossing is as visible as the line is there. The ring keeps its crossing while the line hands over to it.

## Off-screen arrow

`GuidanceArrow` points from the edge of the screen to the next corner after all visible guidance has been out of view for 3 seconds. It leaves once guidance is clearly inside the view, not when it touches the edge, so it does not flicker there. After the handover it points to the ring. It pulses slowly unless reduced motion is on. The arrow clears when guidance ends, the target changes, or the player changes world.

## Display route

`DisplayRouteBuilder` turns any path into straight legs between its corners. The client builds one for each accepted route, and the guidance line follows it. `NavigationPathRenderer.display()` returns it with the player's distance along it.

A shortcut walks a standing player's body along the leg in its travel direction. It is rejected if the body hits something, leaves the floor or the movement boundary, changes height differently from the path, or crosses a house, water or a door the path does not use. Stairs, slopes, ledges, doors, authored road bends, and every jump point stay corners. A gently curving road keeps a bend wherever the straight line would leave it by more than half a block. Straight ladder runs become one leg. Waypoints in unloaded chunks stay as they are until the chunk loads.

A replacement path to the same target keeps the shown corners if it starts within 2 blocks of the line and leads to the same upcoming corners. `CornerAlignment` pairs both sets of corners. Corners in between may differ, for example when the player can already see past a bend, as long as both routes stay within 2 blocks of each other, take the same steps up and down, and the new one is not clearly shorter. Required road bends, doors, ledges, and the destination on the new route must match exactly. The client spends up to 2 ms per tick on building display corners, and up to 4 ms while no line is visible yet. It then samples clearance for the raised line. The previous display route stays available until the next one is ready. Loading or unloading a sampled chunk triggers a rebuild.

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
