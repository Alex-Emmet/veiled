# Acoustic rooms and night locking

Build maps in the disposable editor world. `veiled:room_border` is a visible, non-colliding editor marker, available in the operator creative tab. Holding it bypasses definition pointing mode. Normal blocks still require pointing mode to be disabled when building.

Place borders across semantic room exits, including openings without doors. A border must span every traversable cell of an exit. Door and gate voxels belong to the house room. Their exterior face is the night boundary, so standing in a doorway retains the house's room membership. The compiler evaluates horizontal room separations and uses house ownership to choose the interior side. Ambiguous or unresolved owned entrances fail publication. Both door halves must match in block type, facing, hinge, open state and power. Doors and fence gates may connect two player-owned rooms. The doorway voxel belongs to the room with the lower player-slot index. Both rooms remain separate at night, with traversal and speech blocked across the published boundary. Physical door facing does not affect room ownership. Upright open trapdoors occupy one horizontal face of their voxel. A wall assembled from these blocks is acoustically closed only where the occupied faces collectively prevent traversal. Ordinary doors embedded in these walls get their acoustic boundary from neighboring room connectivity, not their initial Minecraft facing. Incorrectly oriented trapdoors can still produce room leaks and must be corrected in the map template. Place upward and downward trapdoor plates with the house on the voxel side of the plate. Walls, ceilings and solid floors must enclose houses, otherwise air can connect around a boundary.

Placing a room border during an editor session also places one above it if that cell is replaceable. Sneak while placing to create a single cell for horizontal or custom-shaped boundaries. Map validation rejects house rooms that reach an unblocked vertical grid limit or circular play-area boundary. Room borders must separate distinct night rooms. A trapdoor may belong entirely to one room when another path connects around its plate.

Full map saves compile acoustic topology over the map's configured horizontal play area and explicit vertical bounds. The server copies detached section palettes within a capture budget. A worker classifies those copies and builds night rooms without reading the live world. A successful full save publishes the map definition, template revision, and compiled acoustic artifact together. Shared workspaces stay protected until the template copy finishes.

Normal match startup does not rescan map blocks. It clones the published template, loads the corresponding acoustic artifact, validates runtime house assignments, and constructs the acoustic runtime. Each house anchor must resolve to a distinct air room. Anchors in water, solid blocks, portals or borders, and houses sharing a room, fail validation.

Acoustic artifact format 8 stores each portal's logical boundary face, medium, door-half and classification metadata. Older artifacts are rejected. Reopen and fully publish each map to rebuild its rooms and navigation graph together. Changing a portal during a match never changes those room identities.

The saved template keeps marker blocks. Match preparation removes them only from the match clone, after recording their positions in the immutable topology.

Day voice uses six face-adjacent neighbours and checks both sides of every crossed face. Each step costs one point. Entering a room border or open ordinary door or gate adds five points. Closed ordinary portals and solids block sound. Trapdoors use their current occupied face and have no additional portal penalty. Waterlogged trapdoors connect only water. Air and water never connect. The maximum weighted path is 30, inclusive. Effective portal geometry changes update voice permissions without rediscovering night rooms.

Both `NIGHT_SELECTION` and `NIGHT_RESOLUTION` block published exterior faces and room borders acoustically. Doorway voxels transmit speech within their house room. Trapdoors use their published occupied face at night. Speakers and listeners must occupy the same non-null compiled night room. If body and eye samples are solid, voice localization can select one compatible voxel intersecting the player's hitbox. It prefers the previous room only while the hitbox still intersects it. The night voice guard rejects ambiguous physical overlap across rooms. Mode changes clear cached fields and first publish a participant snapshot without audible pairs.

At night, players can move anywhere in their assigned room, including doorway and trapdoor volumes. The exterior boundary rejects movement in both directions. Both feet and upper body must occupy compatible room cells. Voxel traversal checks every crossed published face, including diagonal edge and corner crossings. Crossing a blocked face restores the last valid position even if both endpoints belong to one room through another route. Leaving the room also immediately restores that position, with the house anchor as fallback. Return-home arrival still uses the house circle. Meeting locks allow time to return before teleport correction. Navigation only provides guidance during movement periods and never changes confinement.

## Entrance access

During `FREE_DAY`, occupied house rooms belong to the participants assigned to their seats. Dead and disconnected participants keep ownership. Owners may manually operate a connected hand-operable door, trapdoor or fence gate from either side. Visitors may operate the entrance from inside its owned room. Both halves of a door use the same room associations. Portals joining only unowned rooms remain unrestricted.

Guest authorization uses current feet and upper-body samples against published room IDs, including both doorway cells. It never uses the voice locator's neighboring-cell or hitbox fallback. Powered and iron portals do not bypass the interaction check. During free day, protected entrances reject redstone and neighbor-driven writes. Authorized player interactions invoke vanilla operation with permission for only its exact target block states, including both door halves. Unrelated redstone remains usable. Meeting and return-home phases permit ordinary entrance operation so players can travel home.

Every portal associated with an owned room must have an owned room on its voxel side and a distinct room across its published face. That room may also be owned. Missing exteriors, including faces outside the acoustic grid, fail publication and controller construction. Portals joining only unowned rooms remain unrestricted.

During match-world preparation, protected ordinary doors are aligned so their closed collision plates match the published acoustic exterior faces. This modifies only the disposable runtime world and preserves the existing open state, hinge and other block properties. At night, the portal controller closes and locks these doors without changing their orientation. Morning releases the locks without restoring the template facing. The runtime world is discarded when the match ends. The controller also closes protected gates and sets each trapdoor to its published plate geometry. Upward and downward plates are horizontal, while horizontal boundary faces require an upright open trapdoor. Locks persist through night resolution. All player use and external block-state writes, including redstone updates, must preserve the locked state.

Adventure-mode participants can attack a published house door to knock during free day, meeting, return home or either night phase. The server validates the target, world, participant and reach before applying an eight-tick cooldown. The knocker receives one confirmation sound. Other recipients must occupy the associated owned room within 16 blocks. Doorway occupants qualify. Exterior listeners receive no private knock. Invalid attacks pass through and do not consume the cooldown. Clients receive the published target set only to forward valid Adventure-mode attacks through Fabric's pre-attack callback and the knock request packet. The pre-attack callback runs before vanilla Adventure-mode block-breaking restrictions. The server authorizes each request and sends the registered `veiled:door_knock` sound.

## Diagnostics

Use the editor's "Inspect acoustic room" action, or `/veiled editor inspect-acoustic`, to report the current cell, night room, nearest portal, published face and medium, connected rooms and acoustic validation errors. Room visualization marks blocked trapdoor faces even when both sides belong to one room. Editor acoustic inspection uses the same cached incremental compiler as map saving. If neither the editor draft nor physical world revision changed, the compiled topology may be reused.

Administrators can run `/veiled debug acoustic <player-a> <player-b>` during a match to inspect the acoustic mode, real compiled room IDs, cached weighted cost, hearability, portal revision, shortest-path cell count, and counts of room borders and portals on that path. The debug trace uses the same traversal costs and maximum range as normal pathfinding. A finite daytime cost can indicate a legitimate route around an apparent wall. A blocked cost with `audible: no` means the acoustic runtime denies that pair.

The same command reports the portal nearest the first player, its published and current geometry, connected rooms, assigned owners, the player's strict occupied room, and whether manual interaction is permitted.

`/veiled debug voice` reports plugin registration, participants, audible directed pairs, proximity events by packet type, allowed and cancelled proximity packets, cancelled bypass packets, and unhandled sources touching match participants. Normal speech involving match participants should increment `entity proximity events`. If that counter stays unchanged while speaking, investigate the SVC plugin entrypoint or version compatibility. For a blocked pair, speech should increase `proximity cancelled`. If packets are cancelled but audio still arrives, inspect bypass and unhandled-source counters. Counters reset when routing is cleared, while plugin registration remains recorded. Audible directed pairs exclude sender-to-self connections. Ordinary players cannot run these commands.

## Voice installation

Install Simple Voice Chat Fabric `2.6.24+26.3` on the server and clients. Veiled requires `voicechat_api` version 2.6.24 or newer. Install Sound Physics Remastered Fabric `1.5.1+26.3` on clients for acoustic rendering. Veiled only decides who receives proximity packets.

Normal Simple Voice Chat proximity speech is filtered per sender/receiver through `EntitySoundPacketEvent`. Locational proximity packets are filtered through the same policy. Veiled cancels group and spectator packet paths involving match participants so they cannot bypass room acoustics. Unrelated players' proximity chat remains untouched. Plugin-produced audio remains untouched, with unknown sources recorded when they involve a match participant.

`VoiceDistanceEvent` limits initial proximity candidates to Veiled's maximum acoustic range. The immutable `AcousticVoiceSnapshot` then provides the authoritative per-listener allow/deny decision. Sound Physics Remastered only renders packets Veiled permits. Match startup claims the participant roster with no audible pairs before starting the session, so voice stays blocked until the first acoustic tick.

Deploy `config/voicechat/voicechat-server.properties` with `enable_groups=false`. Preserve other server-specific voice settings. Keep groups disabled even though Veiled also rejects group packets involving match participants in code. Gradle development runs enforce this setting in their own run directories. Development dependencies include Simple Voice Chat, its Fabric API stub and client-side Sound Physics Remastered.

## Live voice verification

Use two voice-enabled clients in a match to check these cases:

| Route | Day voice | Night voice | Night movement across boundary |
| --- | --- | --- | --- |
| Same open room, within range | Allowed | Allowed within the same registered air room | Allowed within assigned room |
| Solid wall, no alternate route | Blocked | Blocked | Blocked |
| Closed door, no alternate route | Blocked | Blocked | Blocked |
| Open door, weighted path within range | Allowed | Blocked | Blocked |
| Open door, weighted path beyond range | Blocked | Blocked | Blocked |
| Manual room border | Allowed only within weighted range, with border penalty | Blocked | Blocked |

During wall and closed-door checks, run both debug commands. Expect `cost: blocked`, `audible: no`, increasing `entity proximity events`, and increasing `proximity cancelled`. Automated client GameTests disable voice and do not replace this live audio check.

Run verification inside the Nix development shell with `nix develop -c bash ./gradlew verifyVeiled`. This includes compilation, unit tests, server GameTests and client GameTests.
