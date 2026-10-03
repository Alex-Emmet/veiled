# Acoustic rooms and night locking

Build maps in the disposable editor world. `veiled:room_border` is a visible, non-colliding editor marker, available in the operator creative tab. Holding it bypasses definition pointing mode. Normal blocks still require pointing mode to be disabled when building.

Place borders across semantic room exits, including openings without doors. A border must span every traversable cell of an exit. Doors, gates and trapdoors automatically form night boundaries. Walls, ceilings and solid floors must enclose houses, otherwise air can connect around a boundary.

Match preparation scans the configured play area over the world's complete build height. It resolves each house anchor to a distinct air room before constructing a session. Preparation rejects anchors in water, solid blocks, portals or borders, and houses sharing a room. Markers outside the play area in the scanned map chunks also cause validation errors.

The saved template keeps marker blocks. Match preparation removes them only from the match clone, after recording their positions in the immutable topology.

Voice uses six face-adjacent neighbours. Each step costs one point. Entering a room border or open portal adds five points. Closed portals and solids block sound. Air and water never connect. The maximum weighted path is 30, inclusive. Portal changes update voice permissions without rediscovering night rooms.

At night, every portal and room border is a movement boundary, even when the portal is open. Players can move anywhere in their assigned room. Leaving the room immediately restores their last valid position, with the house anchor as fallback. Return-home arrival still uses the house circle. Meeting locks retain their grace, pull and teleport correction.

## Diagnostics

Use the editor's "Inspect acoustic room" action, or `/veiled editor inspect-acoustic`, to report the current cell, night room, nearest portal and acoustic validation errors. This recompiles the editor world on demand.

Administrators can run `/veiled debug acoustic <player-a> <player-b>` during a match to inspect the cached weighted cost, hearability and portal revision. Ordinary players cannot run these commands.

## Voice installation

Install Simple Voice Chat Fabric `2.6.24+26.3` on the server and clients. Veiled requires `voicechat_api` version 2.6.24 or newer. Install Sound Physics Remastered Fabric `1.5.1+26.3` on clients for acoustic rendering. Veiled only decides who receives proximity packets.

Deploy `config/voicechat/voicechat-server.properties` with `enable_groups=false`. Preserve other server-specific voice settings. Groups bypass proximity permissions and must remain disabled. Gradle development runs enforce this setting in their own run directories. Development dependencies include Simple Voice Chat, its Fabric API stub and client-side Sound Physics Remastered.

Run verification inside the Nix development shell with `nix develop -c bash ./gradlew verifyVeiled`. This includes compilation, unit tests, server GameTests and client GameTests.
