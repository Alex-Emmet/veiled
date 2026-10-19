# Veiled

## Overview

Veiled is a Fabric social-deduction game inspired by Werewolf. Each server runs one authoritative match with hidden roles, abilities, meetings, ordered votes, executions and information effects.

## Requirements

Veiled currently targets Minecraft 26.3, Fabric Loader 0.19.5 or newer, Fabric API 0.161.0+26.3, Java 25 and Player Animation Library 1.2.7+mc.26.3. The server is intended to be dedicated to Veiled rather than shared with normal survival gameplay.

Simple Voice Chat Fabric 2.6.24+26.3 is required for proximity voice. Install Sound Physics Remastered Fabric 1.5.1+26.3 on clients for acoustic rendering. Disable voice groups with `enable_groups=false` in `config/voicechat/voicechat-server.properties`.

## Development

On NixOS, enter the repository development shell with `nix develop`. Build with `./gradlew build`, run tests with `./gradlew test`, or launch the development client and server with `./gradlew runClient` and `./gradlew runServer`.

## Building

Run `./gradlew build`. The distributable mod is written under `build/libs/`.

## Running

Install Veiled and its required Fabric dependencies on a dedicated Fabric server. Start the server normally, then use the administrator commands below to choose a map and preset, validate the roster and start a match.

## Server model

One authoritative Veiled match can run on a server. The top-level server state is waiting or playing. A match progresses through morning, free day, meeting, return-home, night selection, night resolution and game end. Participants enter Adventure mode during a match. Dead players remain participants and keep their roles, though each ability controls whether its owner can act after death.

## Match lifecycle

Players join the waiting room, administrators select the preset and map, and `/veiled check` validates setup before `/veiled start`. Veiled assigns unique roles and advances the match phases until a win condition ends it. `/veiled stop` aborts a match.

## Configuration

Waiting-room match settings live in `config/veiled/waiting.json`. They control phase durations, voting, execution capacity, dead-player YES limits, position correction and splash duration. Role-specific values live with core role content, not in `waiting.json`. `/veiled config reload` reloads the file. The permanent lobby is configured in `config/veiled/world.properties`.

## Role configuration

Each player receives one unique role. The selected archetype preset determines public role-category counts for the current player count. Players know the preset and every role that could appear, but not which eligible roles were selected. Some possible Good roles intentionally remain absent so Evil players can make plausible role claims. The Instigator receives randomly selected unassigned Good-role claims through its starting information ability. Some roles can change the actual archetype composition without changing the public preset.

## Death resolution

For each lethal attempt, protection is checked before role or status immunity, then death redirection runs. A redirected victim goes through protection, immunity and redirection again. A protected or immune player does not redirect the attack. Deaths that survive this process are finalized together, so simultaneous deaths remain simultaneous.

## Night resolution rules

Night actions resolve in ordered steps. Within one step, every action calculates its result against the state that existed before that step's effects are applied. The effects are then applied as a batch. Intent ordering makes evaluation deterministic, but does not normally make same-step state changes visible to later actions. Effects within a batch are applied by effect category, not as complete action-by-action transactions.

For role authors, effect categories apply in this order: status removals, status applications, causal facts and suppressions and notices, nomination placement, committed effects, role transformations, revivals, role memory, match memory, knowledge, executions, lethal attempts, observations, then `AbilityResolved` events. This category order is separate from the ordering of resolution steps and intents.

Lethal deaths and their automatic event reactions settle before later resolution steps. Automatic reactions, including cascades caused by those reactions, finish before prompted reactions are opened. The resolver checks for a win before the final information step. If a win is established, resolution stops and that step does not run.

Registration is observed at the time each mechanic queries or records it. Some abilities query it immediately before an event, while others use historical snapshots such as nomination-time or locked-vote Registration. A recorded snapshot does not change afterward. Executions are sequential, with a win check after each one; a win cancels the remaining executions.

Win rules compare higher `WinPriority` values first. Suppressions are applied before that comparison, so `HIGHEST_PRECEDENCE` does not mean immune to suppression. Death interceptor and lethal replacement `order` values sort lower numbers first.

## Maps

A map defines its runtime world template, play area, day position, meeting centre and radius, player slots and execution positions. Each player slot has a house and meeting seat. The meeting area must contain every meeting seat and execution position. Slot order defines clockwise meeting and voting order. Supported player count is limited by the map's slots. Executions per meeting are limited by both match configuration and map execution positions.

Vertical bounds use inclusive block Y coordinates. New maps start with a 10-block margin around the editor floor. Placing gameplay markers expands the range without shrinking it. Set "Minimum Y" and "Maximum Y" in the editor to override it; the HUD shows the current range. During free day, crossing either the horizontal or vertical boundary returns the player to day spawn. Schema-4 maps derive their initial vertical bounds from saved markers when loaded.

## Map editing

Create a fresh editing world with `/veiled map create blank <id> <radius>`. Veiled generates terrain using the configured `newMapStemId` in `config/veiled/world.properties`. Use `/veiled map create dimension <id> <dimension> <radius>` to copy a loaded server dimension, or `/veiled map create save <id> <world-directory> <radius>` to import the Overworld from a stopped save inside the server directory. The source world is not edited. Copy a saved Veiled map with `/veiled map copy <source-map> <new-map>`. Open an existing map with `/veiled map edit <id>`.

Set the display name with `/veiled map edit set name <name>`. Set the play area with `/veiled map edit area center` and `/veiled map edit area radius <radius>`. Set the day position with `/veiled map edit set day <radius>` and meeting boundary with `/veiled map edit set meeting <radius>`. Add one slot per supported player with `/veiled map edit slot add`, then place each house and seat using `/veiled map edit slot house <index> <radius>` and `/veiled map edit slot seat <index> <radius>`. Indices are zero-based. List order defines meeting and voting order, even when seats are arranged irregularly. `/veiled map edit slot swap <a> <b>` swaps two slots; `/veiled map edit slot insert <index>` inserts an empty slot without losing existing markers. Add execution markers with `/veiled map edit execution add <radius>`.

While editing, the inventory key opens server-controlled marker tools. Select a marker with the previous/next buttons, change its radius, rotate it to your current facing, teleport to it, or undo/redo. Right-click places the selected marker at your feet without changing its radius. `G` teleports to the selected marker. Deselect the tool to resume normal block interactions. Commands remain available for precise edits:

| Command | Purpose |
| --- | --- |
| `/veiled map edit goto day/meeting`, `/veiled map edit goto house/seat/execution <index>` | Teleport to an existing marker |
| `/veiled map edit move day/meeting`, `/veiled map edit move house/seat/execution <index>` | Move a marker to your feet without changing its facing or radius |
| `/veiled map edit resize day/meeting <radius>`, `/veiled map edit resize house/seat/execution <index> <radius>` | Change radius without changing position or facing |
| `/veiled map edit rotate day/meeting <yaw> <pitch>`, `/veiled map edit rotate house/seat/execution <index> <yaw> <pitch>` | Change facing without moving a marker |
| `/veiled map edit select day/meeting`, `/veiled map edit select house/seat/execution <index>`, `/veiled map edit select none` | Select or deselect the placement tool |
| `/veiled map edit nearest` | Inspect the nearest marker and its validation findings |
| `/veiled map edit overlay <overlay> <true/false>` | Toggle houses, seats, execution, day, meeting, play-area, issues, order or pairing |
| `/veiled map edit status/validate/undo/redo/save/cancel` | Inspect, validate, undo, redo, save or discard the draft |

The editor draws stable world-space rings, centre indices such as `H0`, `S0` and `E0`, and facing arrows. Houses and seats share the same slot index. The meeting boundary is purple; warnings and errors use dashed orange and red rings. Focused or selected markers have thicker rings. Order and house-seat pairing lines are optional. The editor HUD shows revision, unsaved changes, counts, undo/redo availability and findings for the marker you look at or approach. Findings identify definition, geometry and loaded-world checks. World checks cover collision, headroom, supporting terrain, fluid hazards and build height, and refresh after block edits.

The play area is a horizontal gameplay boundary during free day. Players who leave it return to the day spawn. The meeting area is also horizontal, so jumping does not consume its radius. House, seat and execution targets use a horizontal radius plus an independent vertical tolerance, two blocks by default. Existing map files remain readable.

Use `/veiled map preview <id>` to open a disposable Creative preview and `/veiled map preview exit` to return to the lobby and release it. Loading and active previews both block match start. `/veiled map delete <id> confirm` deletes metadata and template revisions after editors, previews and cleanup have closed. Select another map before deleting the selected map.

### Acoustic rooms

Place visible `veiled:room_border` blocks across room exits. Doors, gates and trapdoors also separate night rooms. Match preparation derives room geometry from the cloned world and removes border markers from that clone. Every house must resolve to a distinct air room. At night, players can move within their room, with immediate correction if they cross its boundary.

Voice follows traversable block paths with a maximum weighted cost of 30. Ordinary steps cost one point; room borders and open portals add five points. Closed portals and solids block voice. Air and water do not connect. Use the editor's "Inspect acoustic room" action or `/veiled debug acoustic <player-a> <player-b>` for administrator diagnostics. See [acoustic room authoring and voice setup](docs/acoustic-rooms.md) for details.

Editor compilation captures section palettes covering the configured map cylinder on the server thread, then classifies cells and builds rooms on an acoustic worker. `acousticScanCellsPerTick` defaults to 10000 and `acousticScanNanosPerTick` to 10000000 in `config/veiled/world.properties`. The default `acousticScanMode=BUDGETED` limits capture work; development-only `FAST_BLOCKING` removes that limit and can stall the server. `acousticRoomCellsPerTick` is obsolete. Normal matches load saved topology rather than scanning again. Inspection caches results by shared document and runtime world revisions. Successful `Level.setBlock` writes invalidate the runtime revision, including vanilla command edits.

Administrators can join the same map editor and share markers, configuration, block changes and undo history. Views keep each administrator's own selection and session token. `save-draft` checkpoints an incomplete unpublished map; `save-draft-exit` saves and leaves. `save-exit` publishes and detaches only the requester. The last departure releases the editor world. Saves belong to the workspace, survive individual disconnects, and block writes until the world has been flushed and copied on the I/O worker. See [map preparation](docs/MapPreparation.md) for transaction and snapshot details.

Night voice blocks all portals and room borders during both night phases, even when a physical door remains open. Both participants must occupy the same registered night room. Day restores weighted sound propagation without changing the topology or physical doors.

Private messages are server-restricted at vanilla dispatch. Ordinary players may message administrators, and administrators may reply. Ordinary players cannot message each other through `/msg`, `/tell`, `/w`, or team messages. The rule applies outside matches too. Public chat remains unchanged.

## Starting a match

Select a preset and map, run `/veiled check`, then `/veiled start`. Players use the Veiled screen for information and actions.

### Participation

Players default to `UNDECIDED`. An undecided player joins the next match if online when `/veiled start` is accepted.

`/veiled join` opts in to the next match, including while offline. `/veiled leave` opts out even while online. `/veiled auto` returns to participation based on online state. Preferences and last-known names persist across server restarts.

The match roster is frozen when `/veiled start` succeeds. Disconnecting while the map loads does not remove a player from that match.

## Administrator commands

Administrative commands require moderator-level permissions. Participation commands are available to players. `/veiled help` lists commands available in the current context; `/veiled help map edit` expands a branch. Mutating and debugging commands disappear when their capability is unavailable.

| Command | Purpose |
| --- | --- |
| `/veiled status`, `/veiled participants`, `/veiled player <player>` | Inspect server, next-match participation and player state |
| `/veiled participants include <name-or-uuid>`, `/veiled participants exclude <name-or-uuid>`, `/veiled participants auto <name-or-uuid>` | Set a player's next-match participation, including offline players |
| `/veiled check`, `/veiled start`, `/veiled stop` | Validate, start or abort a match |
| `/veiled night force` | Force unresolved night decisions to resolve |
| `/veiled preset list/show/apply <id>` | Inspect preset data and configure the next match |
| `/veiled role list/enable/disable <id>` | Inspect and configure available roles |
| `/veiled map list/show/select/reload/validate` | Inspect and administer maps |
| `/veiled map create blank/dimension/save ...`, `/veiled map copy <source-map> <new-map>` | Generate, copy a dimension, import a stopped save, or copy a map |
| `/veiled map preview <id>`, `/veiled map preview exit` | Open or release a disposable preview |
| `/veiled map delete <id> confirm` | Delete map metadata and its template |
| `/veiled config show/reload/save` | Inspect or manage match settings |
| `/veiled audit tail [count]`, `/veiled audit save` | Inspect or save the match audit |

Map draft commands are listed in the map editing section.

## Player controls

The inventory key opens the Veiled information screen. It contains the hotbar, role information, public role guide, acquired information, abilities, triggered choices and nomination controls where applicable. `H` raises or lowers the player's visible hand. A raised hand is public. During ordered voting, the server records hand state when that player's turn ends. Later changes do not alter the recorded vote.

Players explicitly press Ready during night selection. Ready rejects missing required choices and locks the player's selections. Unused optional actions are treated as passed. Night closes after the minimum night duration once every participant is Ready. There is no normal maximum night duration.

## Meeting rules

Set the required meeting centre and radius with `/veiled map edit set meeting <radius>` while standing at the centre. Existing maps remain editable, but need this setting before saving or starting a match.

During discussion, players, including ghosts, may move freely within the meeting area unless they are on the execution board. After voting, players placed on the execution board move to their execution blocks while everyone else may already move freely. Veiled pulls them towards their blocks after the movement period and moves them there when the pull period expires. They remain confined to their blocks and Veiled forces each player onto their block immediately before execution. By default, each player can make three accepted nominations per meeting, and each living player can receive three. The previous accepted nominee cannot be nominated immediately again. Each nominator can nominate a given player only once per meeting, including themselves. Rejected attempts consume no nominations. Ghosts retain nomination rights.

An accepted nomination gives players outside the execution board 20 seconds to return to their own meeting seat. Players on the board stay on their assigned execution blocks through later nominations, defence and voting. They can leave when another player replaces them on the board. Defence starts early if every connected player reaches their assigned seat or execution block. At the deadline, Veiled moves any remaining players into position. Defence then gets its full configured duration, 20 seconds by default, with no unused movement time added. Ordered voting gives each voter a random 2-to-4-second window in quarter-second increments. Free movement resumes after the vote for players outside the execution board.

During discussion, a living, connected player can use End meeting to call a five-second show of hands, once per meeting. Discussion time keeps running. The caller automatically counts as approving the request. At the end of the show, the meeting enters its normal execution sequence if at least two thirds of the living, connected players approve, rounded up. Living players already on the execution board remain part of the electorate and may approve normally. Already-raised hands count. Ghosts may raise their hands visibly but are excluded from both the required total and the approval count, and doing so does not consume a ghost vote. Disconnected players are excluded from the electorate. A valid nomination cancels the show of hands and starts the return-to-seat phase. Invalid nominations do not cancel it. If the show of hands expires without enough approvals, discussion continues without extra time.

These limits and durations are configurable. Existing maps retain their saved defence and voting timings. Update their `gameDefaults` through map game settings to use `nominationDelayTicks = 400`, `voterTurnMinTicks = 40`, `voterTurnMaxTicks = 80`, and `voterTurnStepTicks = 5`. Maps missing the new settings inherit three nominations made, three received, one early-end call, and `earlyEndVoteTicks = 100`.

## Triggered choices

Some roles receive choices after events such as death. A required choice cannot be skipped manually. Required prompts may wait indefinitely while their owner is connected. When a disconnected owner's prompt reaches its timeout, the ability's configured disconnect-recovery policy runs. Ravenkeeper and Moonchild currently choose a random valid player, or skip if no valid player exists.

## Debugging and audit logs

Audit entries record authoritative match events and may contain hidden information. Do not expose active-match logs to ordinary players. Inspect entries with `/veiled audit tail` or `/veiled audit tail <count>`. Save logs with `/veiled audit save`; files are written under `logs/veiled/`.

## Testing

Run the complete verification suite with `./gradlew verifyVeiled`.

- `./gradlew test` runs JUnit tests.
- `./gradlew build` runs the normal build and configured server-side verification.
- `./gradlew runClientGameTest` runs client/server integration GameTests, including player login, persistence, and runtime-world tests.

Veiled map templates contain dimension-local region, entity, and POI data. They are not full Minecraft save copies. Player data and root save metadata are intentionally excluded.

## Project architecture

The game rules run on the server. `GameSession` holds match state, `MatchLifecycleController` advances phases, `ActionEngine` and `NightResolver` process abilities, and `RuleResolutionCoordinator` handles event and prompt cascades. `MeetingController` handles nominations, ordered voting and executions. `DeathService`, `InformationService`, `RoleService` and `PositionController` own their respective rules. `MapRepository` and map editor services handle map metadata; world services manage editable templates and disposable match worlds. Screens, entities, packets and world objects are integration and presentation layers, not role rule implementations.
