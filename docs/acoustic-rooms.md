# Acoustic rooms and night locking

Build maps in the disposable editor world. `veiled:room_border` is a visible, non-colliding editor marker, available in the operator creative tab. Holding it bypasses definition pointing mode. Normal blocks still require pointing mode to be disabled when building.

Place borders across semantic room exits, including openings without doors. A border must span every traversable cell of an exit. A boundary door's published room membership follows the free side of its closed physical panel. Its logical exterior is resolved from surrounding rooms and ownership, independently of Minecraft `FACING`. The panel may occupy either edge of its block. Both door halves must match in block type, facing, hinge, open state and power, and must publish the same closed-panel face. Opening rotates the physical panel but never changes published room identities or ownership. Doors and fence gates may connect two player-owned rooms. Both rooms remain separate at night, with traversal and speech blocked across the published boundary. Upright open trapdoors occupy one horizontal face of their voxel. A wall assembled from these blocks is acoustically closed only where the occupied faces collectively prevent traversal. Ordinary doors embedded in these walls get their acoustic boundary from neighboring room connectivity, not their initial Minecraft facing. Incorrectly oriented trapdoors can still produce room leaks and must be corrected in the map template. Place upward and downward trapdoor plates with the house on the voxel side of the plate. Walls, ceilings and solid floors must enclose houses, otherwise air can connect around a boundary.

Placing a room border during an editor session also places one above it if that cell is replaceable. Sneak while placing to create a single cell for horizontal or custom-shaped boundaries. Map validation rejects house rooms that reach an unblocked vertical grid limit or circular play-area boundary. Room borders must separate distinct night rooms. A trapdoor may belong entirely to one room when another path connects around its plate.

Full map saves compile acoustic topology over the map's configured horizontal play area and explicit vertical bounds. The server copies detached section palettes within a capture budget. A worker classifies those copies and builds night rooms without reading the live world. A successful full save publishes the map definition, template revision, and compiled acoustic artifact together. Shared workspaces stay protected until the template copy finishes.

Normal match startup does not rescan map blocks. It clones the published template, loads the corresponding acoustic artifact, validates runtime house assignments, and constructs the acoustic runtime. Each house anchor must resolve to a distinct air room. Anchors in water, solid blocks, portals or borders, and houses sharing a room, fail validation.

Acoustic artifacts store each portal's logical boundary face, physical closed-panel face, medium, door-half and classification metadata. Day and observer routing use the published geometry with a per-world portal overlay. Participant night routing uses the authored room boundaries. Changing a portal during a match leaves room identities intact.

The saved template keeps marker blocks. Match preparation removes them only from the match clone, after recording their positions in the immutable topology.

Day voice uses six face-adjacent neighbours and checks both sides of every crossed face. Each step costs one point. Entering a room border or open ordinary door or gate adds five points. Closed ordinary portals and solids block sound. Trapdoors use their current occupied face and have no additional portal penalty. Waterlogged trapdoors connect only water. Air and water never connect. The maximum weighted path is 30, inclusive. Effective portal geometry changes update voice permissions without rediscovering night rooms.

Both `NIGHT_SELECTION` and `NIGHT_RESOLUTION` block published exterior faces and room borders acoustically. Doorway voxels transmit speech within their house room. Trapdoors use their published occupied face at night. Speakers and listeners must occupy the same non-null compiled night room. If body and eye samples are solid, voice localization can select one compatible voxel intersecting the player's hitbox. It prefers the previous room only while the hitbox still intersects it. The night voice guard rejects ambiguous physical overlap across rooms. Mode changes clear cached fields and first publish a participant snapshot without audible pairs.

At night, players can move anywhere in their assigned room, including doorway and trapdoor volumes. The exterior boundary rejects movement in both directions. Both feet and upper body must occupy compatible room cells. Voxel traversal checks every crossed published face, including diagonal edge and corner crossings. Crossing a blocked face restores the last valid position even if both endpoints belong to one room through another route. Leaving the room also immediately restores that position, with the house anchor as fallback. Return-home arrival still uses the house circle. Meeting locks allow time to return before teleport correction. Navigation only provides guidance during movement periods and never changes confinement.

## Entrance access

During `FREE_DAY`, occupied house rooms belong to the participants assigned to their seats. Dead and disconnected participants keep ownership. Owners may manually operate a connected hand-operable door, trapdoor or fence gate from either side. Visitors may operate the entrance from inside its owned room. Door visitors must be unambiguously on one side of the published closed-panel threshold; overlapping the threshold does not grant access. Protected-door clicks wait for the server rather than predicting a local opening. Both halves of a door use the same room associations. Portals joining only unowned rooms remain unrestricted.

Guest authorization uses current feet and upper-body samples against published room IDs, including both doorway cells. It never uses the voice locator's neighboring-cell or hitbox fallback. Powered and iron portals do not bypass the interaction check. During free day, protected entrances reject redstone and neighbor-driven writes. Authorized player interactions invoke vanilla operation with permission for only its exact target block states, including both door halves. Unrelated redstone remains usable. Meeting and return-home phases permit ordinary entrance operation so players can travel home.

Every portal associated with an owned room must have an owned room on its voxel side and a distinct room across its published face. That room may also be owned. Missing exteriors, including faces outside the acoustic grid, fail publication and controller construction. Portals joining only unowned rooms remain unrestricted.

During acoustic compilation, protected ordinary doors are validated against their published exterior boundaries. The compiler determines each entrance's logical exterior independently of the physical door facing. A door is valid when its closed collision plate lies on the same axis as the published boundary. Either direction along that axis is accepted, preserving the orientation selected by the map builder. Physical orientation affects publication validity for protected entrances, but does not determine which side owns the doorway. Decorative doors and entrances connecting only unowned rooms have no collision-axis restriction.

Doors with incompatible collision axes fail map publication. The editor reports the affected block position so the door can be corrected before the map is published.

Match-world preparation verifies the published door assembly and collision axis without changing its facing, hinge, opening state, or other block properties. The disposable runtime world retains the template's physical door orientation.

At night, the portal controller closes protected doors and clears their powered state while retaining their physical orientation. Morning removes the night locks without rotating or restoring the door's facing. The runtime world is discarded after the match.

The controller continues to close protected fence gates and set protected trapdoors to their published plate geometry. Horizontal and vertical trapdoor boundaries retain their existing behavior. Locks remain active throughout night selection and resolution, and unauthorized world updates cannot bypass them.

Adventure-mode participants can attack a published house door to knock during free day, meeting, return home or either night phase. The server validates the target, world, participant and reach before applying an eight-tick cooldown. The knocker receives one confirmation sound. Other recipients must occupy the associated owned room within 16 blocks. Doorway occupants qualify. Exterior listeners receive no private knock. Invalid attacks pass through and do not consume the cooldown. Clients receive the published target set only to forward valid Adventure-mode attacks through Fabric's pre-attack callback and the knock request packet. The pre-attack callback runs before vanilla Adventure-mode block-breaking restrictions. The server authorizes each request and sends the registered `veiled:door_knock` sound.

## Republishing existing maps

After deploying this change, recompile each existing map:

1. Open the map with `/veiled map edit <id>`.
2. Inspect doors belonging to protected house entrances.
3. Run a full publish with `/veiled editor save` or `/veiled editor save-exit`.
4. Correct any `door_collision_axis` errors in the Validation tab and publish again.
5. Start a test match and verify the doors in the disposable runtime world.

Publication rebuilds the acoustic topology and navigation artifacts alongside the new template revision. Correct doors in the editor template, since changes to disposable match worlds do not update it. Current publication writes paged acoustic format 12. Dense format 11 remains readable. Both treat portable lanterns as air. Republish maps and lobby releases compiled with earlier formats before using them.

Validation checks collision-axis compatibility and the exact closed-panel face, not the geometry of the whole doorway. Adjacent gaps still require acoustic leak validation and movement checks. Runtime validation compares the assembly and physical panel face with publication metadata. The cloning backend must copy template block states without transformation.

## Diagnostics

Use the editor's "Inspect acoustic room" action, or `/veiled editor inspect-acoustic`, to report the current cell, night room, nearest portal, published face and medium, connected rooms and acoustic validation errors. Room visualization marks blocked trapdoor faces even when both sides belong to one room. Editor acoustic inspection uses the same cached incremental compiler as map saving. If neither the editor draft nor physical world revision changed, the compiled topology may be reused.

An incompatible protected door can prevent acoustic inspection from producing a topology until the door is corrected, because inspection uses the same compiler as publication.

Administrators can run `/veiled debug acoustic <player-a> <player-b>` during a match to inspect the acoustic mode, real compiled room IDs, cached weighted cost, hearability, portal revision, shortest-path cell count, and counts of room borders and portals on that path. The debug trace uses the same traversal costs and maximum range as normal pathfinding. A finite daytime cost can indicate a legitimate route around an apparent wall. A blocked cost with `audible: no` means the acoustic runtime denies that pair.

The same command reports the portal nearest the first player, its published and current geometry, connected rooms, assigned owners, the player's strict occupied room, and whether manual interaction is permitted.

`/veiled debug voice` reports plugin registration, participants, audible directed pairs, proximity events by packet type, allowed and cancelled proximity packets, cancelled bypass packets, and cancelled unknown sources touching match-associated players. Normal speech involving match participants should increment `entity proximity events`. If that counter stays unchanged while speaking, investigate the SVC plugin entrypoint or version compatibility. For a blocked pair, speech should increase `proximity cancelled`. If packets are cancelled but audio still arrives, inspect bypass and unknown-source cancellation counters. Counters reset when routing is cleared, while plugin registration remains recorded. Audible directed pairs exclude sender-to-self connections. Ordinary players cannot run these commands.

Ordinary observers can transmit proximity voice to ordinary and administrative observers, but not to participants. Administrative observers can speak to participants. Observer listening uses a 50-point acoustic cost limit; participant and administrative listening use the participant profile. Closed portals muffle observer audio, and observer transmission does not open doors, merge rooms or change participant access. Proximity packets involving match participants or observers must pass acoustic routing. Group, spectator, plugin, unknown, and null sources are cancelled if either endpoint is match-associated. Missing endpoint attribution also causes cancellation when the known endpoint is match-associated. Audio entirely outside the match remains unchanged.

## Voice installation

Install Simple Voice Chat Fabric `2.6.24+26.3` on the server and clients. Veiled requires `voicechat_api` version 2.6.24 or newer. Simple Voice Chat handles voice capture, transport, decoding, player volume and playback. Veiled independently renders authorized entity voice on the client using collision geometry, speaker direction and listener attention. Server room filtering remains unchanged. Client settings never grant hearing permissions or reconstruct blocked streams.

Use SVC's `NORMAL` audio mode for virtual-source localization. Other modes retain ordinary SVC playback and administrative gain without custom spatial processing. Sound Physics Remastered is optional and no longer a development dependency. If installed for Minecraft sound effects, disable its `simple_voice_chat_integration`. Other sound-physics mods must likewise leave these voice streams unprocessed. Do not combine physical-source filtering from another mod with Veiled's doorway positioning.

Normal Simple Voice Chat proximity speech is filtered per sender/receiver through `EntitySoundPacketEvent`. Locational proximity packets are filtered through the same policy. Veiled cancels group and spectator packet paths involving match participants so they cannot bypass room acoustics. Unrelated players' proximity chat remains untouched. Plugin-produced audio remains untouched, with unknown sources recorded when they involve a match participant.

`VoiceDistanceEvent` limits initial proximity candidates to Veiled's maximum acoustic range. The immutable `AcousticVoiceSnapshot` then provides the authoritative per-listener allow/deny decision. The client renderer only receives permitted packets. Match startup claims the participant roster with no audible pairs before starting the session, so voice stays blocked until the first acoustic tick.

Deploy `config/voicechat/voicechat-server.properties` with `enable_groups=false`. Preserve other server-specific voice settings. Keep groups disabled even though Veiled also rejects group packets involving match participants in code. Gradle development runs enforce this setting in their own run directories. Development dependencies include Simple Voice Chat and its Fabric API stub.

### Client acoustic presentation

The client creates `config/veiled/voice-spatial.json` on first startup. Restart the client after changing it. `enabled` disables custom spatial processing without disabling administrative gains. The default directional gains are speaker rear `0.55`, speaker front `1`, listener rear `0.8`, and listener front `1`. These are listening-test starting values, not measured speech coefficients.

Collision shapes are captured on the client thread in batches capped by `captureCellsPerTick`, then detached snapshots go to one acoustic worker. `capturePadding` and `maximumSpan` bound each scene. Six-neighbor A* searches free-space samples, including partial-block openings, up to `maximumExpandedNodes`. String pulling preserves open-door crossings. Open doors localize on the listener side of the opening. Doorless openings and corridors use the last visible bend. Closed solids never become free-space edges. There is no material filtering or reverberation.

`movementThreshold` controls route refresh distance. Rotation updates directional gains every tick without capturing geometry or searching. Movement within a captured scene reuses its geometry. Block changes, chunk availability, world changes, voice reconnection and audio-device closure invalidate affected state. `channelIdleSeconds` expires channel identities independently of OpenAL source handles.

Unknown geometry, paths extending beyond the bounded scene, and exhausted search budgets retain ordinary positional playback. A verified enclosed scene with no route uses the physical speaker position and `obstructedGain`, default `0.3`. Until the first result arrives, playback is ordinary SVC. During a route refresh the last accepted route remains in use until a replacement is accepted. Results from old world generations or geometry revisions are rejected.

OpenAL panning uses the apparent source, but attenuation uses the full geometric route and SVC's current source reference and maximum distances. `attenuationFloor`, default `0`, optionally prevents distance attenuation alone from silencing an authorized stream. Administrative zero always stays silent. `maximumGain`, default `4`, caps the composed source gain. This avoids PCM integer saturation but cannot guarantee an unclipped output mix with several boosted speakers.

`smoothingSeconds` controls perceptual gain and same-route position smoothing. `routeSwitchSeconds` controls fading down, switching position, and fading back up when the dominant route changes. `routeHysteresis` retains a still-valid route unless a competitor is shorter by that many blocks. Mutes do not wait for smoothing.

Set `debug` to `true` and restart for a client-only acoustic HUD and path particles. The HUD reports speaker and channel UUIDs, route status, path length, apparent position, revision, expanded nodes, solve and capture times, cache counts, alignments, playback gain, and OpenAL error status. End-rod particles trace accepted paths and a flame marks the apparent source. This view is independent of `/veiled debug voice` and does not read server room assignments.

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

For authorized pairs, also compare facing toward and away from each other, speaking toward an offset doorway, looking toward the apparent doorway rather than the physical speaker, corridor bends, multiple openings, and vertical passages. Check that doorway localization does not increase volume just because the virtual source is closer. Move and turn while opening or closing doors, switch worlds, reconnect SVC, reload the output device, and try unsupported audio modes. Test administrative boosts with high-level speech and multiple simultaneous speakers on real output hardware. Unit tests use a null OpenAL device to check numeric source state, not perceived direction, intelligibility, or clipping.

Run verification inside the Nix development shell with `nix develop -c bash ./gradlew verifyVeiled`. This includes compilation, unit tests, server GameTests and client GameTests.
