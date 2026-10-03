# Map preparation and compiled acoustics

Full editor saves compile and validate acoustics before publishing a revision. Each playable revision has a template world, map definition, and binary acoustic artifact. Draft saves retain their template without requiring acoustic data.

Match startup clones the template, waits for every required chunk, and loads the acoustic artifact. The server caches topology by template ID and revision between matches. `/veiled match check` rejects revisions without compiled acoustics. Open and fully save older maps to generate their artifacts.

Artifacts live at `veiled-worlds/acoustics/<base64url-template-id>/revisions/<revision>.bin`. Save transactions cover template and acoustic publication before committing the map definition. Recovery removes orphan artifacts and rejects committed published transactions whose artifacts are missing.

## Progress and cancellation

`/veiled match status` and memory diagnostics report the current preparation stage and chunk counts. Asynchronous failures and timeouts report the stage and error to the player who started the match. Console starts report errors in the server log.

Cancellation releases pending chunk tickets and cancels acoustic work. Cancelling world creation stops copying between files and prevents attaching the cancelled runtime.

The following `config/veiled/world.properties` settings are positive values. These defaults are starting allowances. Profile actual maps before tuning a production server.

| Property | Default | Meaning |
| --- | ---: | --- |
| `preparationCreateWorldTicks` | 2400 | Runtime creation deadline |
| `preparationChunkLoadTicks` | 2400 | Required-chunk deadline |
| `preparationAcousticTicks` | 12000 | Acoustic stage deadline and editor save compilation deadline |
| `preparationSessionTicks` | 1200 | Session preparation deadline |
| `acousticScanCellsPerTick` | 4096 | Maximum scanned cells per compiler job per tick |
| `acousticScanNanosPerTick` | 2000000 | World scanning time allowance per compiler job per tick |

Room construction runs on the acoustic worker. World reads and completion callbacks run on the server thread. `acousticRoomCellsPerTick` is obsolete.

## Editor tools

- `/veiled map editor fit-vertical-bounds` proposes vertical bounds using geometry in the current bounded area and a ten-block margin. The result includes gameplay markers. It does not apply the proposal automatically or search beyond the current vertical bounds.
- `/veiled map editor show-room` draws nearby boundary faces of the room at your position. Blue means a room boundary, orange a manual room border, green a portal, and purple a vertical map boundary. Rendering stops after 2048 faces and only sends particles to the requesting editor.

Both commands also exist under `/veiled editor`. They reuse the editor acoustic compiler and reject results if the editor session or map changed while compiling.
