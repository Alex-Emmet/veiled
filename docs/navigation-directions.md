# Direction maps

Guidance follows directions that were computed when the map was published. For each destination, the published map stores the next step from every walkable spot. The client looks up the spot under the player, follows the stored steps as far as the line is drawn, and straightens the result. Rerouting is another lookup. [Navigation surfaces](navigation-surfaces.md) covers how the route is drawn.

Update servers and clients together, and republish every map and lobby release. Navigation files from earlier builds are not read.

## Publishing

Navigation samples the captured blocks while the acoustic rooms compile. `DirectionCompiler` uses those rooms when it weighs the routes.

1. Find every spot where a standing player fits, on a half-block grid. Each spot keeps its exact height.
2. Connect spots with the steps, jumps, climbs and drops that the player can make. Every connection has a direction.
3. Lay the path links onto the spots and make them cheaper to walk.
4. Search backwards once from each destination: every house, the meeting area, execution slots, named locations and the lobby spawn. The search follows connections against their direction, so it never sends anyone up a ledge they can only drop from. Several destinations are searched at the same time. On the way to an execution slot, the search never leaves the meeting area, because a player who has arrived there cannot either.
5. Split the result into pieces and write the navigation file.

Publishing the same map twice gives the same pieces.

### Costs

One block of open ground costs 1.

| Constant | Value | Meaning |
| --- | ---: | --- |
| `RoadNetwork.NORMAL_COST` | 0.6 | One block along a Normal link |
| `RoadNetwork.PREFERRED_COST` | 0.4 | One block along a Preferred link |
| `RoadNetwork.STRONG_COST` | 0.25 | One block along a Strongly preferred link |
| `RoadNetwork.AGAINST_COST` | 1.5 | One block against a one-way link |
| `DirectionSearch.HOUSE_ENTRY_BLOCKS` | 200 | Entering a house room that is not the destination |

Roads are a preference. A route can join or leave a link anywhere along it, and it leaves the road when open ground is cheaper. A one-way link makes the other direction expensive but does not forbid it. No link makes a drop climbable.

Set a link's preference in the path editor. Links drawn with one, two or three rails are Normal, Preferred and Strongly preferred. The level applies in every direction the link allows. It is stored with the map source and included in source exports.

### Drops

`NavigationMovementProfile.MAXIMUM_DROP` sets the longest drop, currently 8 blocks. It applies to stepping off a ledge and to jumping down. The compiler checks that the fall is clear and that the player can stand on the landing. Changing the constant changes the reach of the landing search, including the neighboring sections it loads. Change the movement profile ID in `MapCompatibility` with it, so maps published with the old limit are rejected, then republish.

### Water

Players can wade through water one block deep: water with no water above or below it. Deeper water, bubble columns and lava are walls. A player in the water can climb out onto a ledge one block up, but cannot leap. Wading costs `NavigationMovementProfile.WADING_COST` (2) per block, so a route goes around a pond unless the way around is about twice as long. Markers still need dry ground.

### Houses

The acoustic rooms tell which spots belong to a house. The entry cost applies once, to the connection that crosses into the room. Leaving is free, so a player inside someone else's house is guided out normally. Routes go through a house only when the other way is more than 200 blocks longer or does not exist.

Doors count as open, including iron doors.

### Validation

| Issue | Severity | Meaning |
| --- | --- | --- |
| `map.navigation.origin_invalid` | Error | A player cannot stand at the destination |
| `map.navigation.destination_unreachable` | Warning | A destination cannot be reached from the rest of the map |
| `map.navigation.dead_end` | Warning | Players can drop into a place and cannot leave it towards every destination |

The editor shows the warnings when publishing and still publishes the map. The compiler reports up to 256 issues and summarizes the rest.

One warning groups dead ends within 16 blocks horizontally and 8 vertically of the busiest drop. Busy areas come first. The score for a drop is the number of routes through the busiest nearby 8-block cube. Only routes that move from an origin toward a destination count. In the Validation tab, **Teleport to target** takes the author to the drop and marks it in the world.

## File and pieces

The navigation file uses format 19 and movement profile `standing-player-0.6x1.8-v8`. It holds a table followed by compressed pieces. Each piece covers one region of 64 by 64 blocks:

- The core pieces hold the walkable spots, their connections and which of them are in a house. They do not say whose house it is.
- Each destination has its own direction pieces with one byte per spot.

The table lists the SHA-256 of every piece. Spots are numbered within their region. A piece keeps its hash if its contents stay the same. An edit can change directions in distant regions if their shortest routes cross the edited area.

## Downloads

When a match starts, the server sends a manifest with the table's hash. The client reads the table and downloads the pieces it lacks in the background, two at a time: the core first, then directions to the meeting area, to the player's own house and to the execution slots in use. The manifest names no other player's house. The client never asks for another player's assigned house.

When guidance starts before its data is ready, the pieces it needs move to the front of the queue. The destination ring is visible meanwhile, and the line appears as soon as the pieces around the player and along the route arrive.

A failed or damaged piece is requested again. After three failed attempts the client reports that guidance is unavailable and keeps retrying every 30 seconds.

Pieces are cached in `cache/veiled/navigation-pieces` under their hash, so rejoining can reuse any pieces still in the cache. Loading a cached piece checks its hash again. When the cache exceeds its limit, the client deletes the oldest pieces first. Set the limit in bytes in `config/veiled/navigation-cache.json`. The default is 256 MiB, and 0 turns the cache off. The previous cache directory, `cache/veiled/navigation`, is unused and can be deleted.

## In game

`GuidedRoute` traces the stretch that will be drawn plus 24 blocks and extends it as the player moves. While the player is in the air, it waits for the landing before looking up a new route. A player standing where no walkable spot can be reached, such as on a fence or in deep water, keeps the line they had. If they had none, no hint appears until they reach a spot.

A map keeps its blocks during a match, so the client does not look for new obstacles. Blocks placed in a player's way after publishing do not change the route.

When the game starts, `RoutePractice` follows a made-up route on the navigation worker. Otherwise the first lookup would take several milliseconds while Java loads and compiles its code.

`ClientNavigationService.status()` drives the hint on the HUD:

| Status | Hint |
| --- | --- |
| `LOADING` | Path is still downloading |
| `UNREACHABLE` | No route available |
| `UNAVAILABLE` | Route guidance is unavailable |
| `ASCEND`, `DESCEND` | Follow the route up or down |
