# Veiled

# Veiled

## Overview

Veiled is a Fabric social-deduction game inspired by Werewolf. Each server runs one authoritative match with hidden roles, abilities, meetings, ordered votes, executions and information effects.

## Requirements

Veiled currently targets Minecraft 26.3, Fabric Loader 0.19.5 or newer, Fabric API 0.161.0+26.3, Java 25 and Player Animation Library 1.2.7+mc.26.3. The server is intended to be dedicated to Veiled rather than shared with normal survival gameplay.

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

## Maps

A map defines its runtime world template, play area, day position, player slots and execution positions. Each player slot has a house and meeting seat. Slot order defines clockwise meeting and voting order. Supported player count is limited by the map's slots. Executions per meeting are limited by both match configuration and map execution positions.

## Map editing

Create a fresh editing world with `/veiled map edit create <id> <radius>`. Veiled generates terrain using the configured `newMapStemId` in `config/veiled/world.properties`. Use `/veiled map edit clone-level <id> <dimension> <radius>` to copy a currently loaded server dimension. Use `/veiled map edit import <id> <world-directory> <radius>` to import the Overworld data from a stopped Minecraft save inside the server directory. Imported single-player worlds must not be open in another Minecraft instance while importing. The original world is not edited. Set the map's display name with `/veiled map edit set name <name>`. Set the play area with `/veiled map edit area center` and `/veiled map edit area radius <radius>`. Set the day position with `/veiled map edit set day <radius>`. Add one slot per supported player with `/veiled map edit slot add`, then set each house and seat using `/veiled map edit slot house <index> <radius>` and `/veiled map edit slot seat <index> <radius>`. Slot index is zero-based and defines clockwise order. Add execution positions with `/veiled map edit execution add <radius>`. Inspect with `/veiled map edit status` or `/veiled map edit validate`, undo or redo changes, then save with `/veiled map edit save` or discard with `/veiled map edit cancel`. Open an existing map with `/veiled map edit open <id>`.

## Starting a match

Select a preset and map, run `/veiled check`, then `/veiled start`. Players use the Veiled screen for information and actions.

### Participation

Players default to `UNDECIDED`. An undecided player joins the next match if online when `/veiled start` is accepted.

`/veiled join` opts in to the next match, including while offline. `/veiled leave` opts out even while online. `/veiled auto` returns to participation based on online state. Preferences and last-known names persist across server restarts.

The match roster is frozen when `/veiled start` succeeds. Disconnecting while the map loads does not remove a player from that match.

## Administrator commands

All `/veiled` commands require moderator-level permissions.

| Command | Purpose |
| --- | --- |
| `/veiled status`, `/veiled players`, `/veiled player <player>` | Inspect server, lobby and player state |
| `/veiled players add <name-or-uuid>`, `/veiled players remove <name-or-uuid>`, `/veiled players auto <name-or-uuid>` | Set a player's next-match participation, including offline players |
| `/veiled check`, `/veiled start`, `/veiled stop` | Validate, start or abort a match |
| `/veiled night force` | Force unresolved night decisions to resolve |
| `/veiled preset list/show/select <id>` | Inspect and select archetype presets |
| `/veiled role list/enable/disable <id>` | Inspect and configure available roles |
| `/veiled map list/show/select/goto/reload/validate` | Inspect and administer maps |
| `/veiled map edit create <id> <radius>`, `/veiled map edit clone-level <id> <dimension> <radius>`, `/veiled map edit import <id> <world-directory> <radius>` | Generate, clone a loaded dimension, or import a stopped world |
| `/veiled config show/reload/save` | Inspect or manage match settings |
| `/veiled audit tail [count]`, `/veiled audit save` | Inspect or save the match audit |

Map draft commands are listed in the map editing section.

## Player controls

The inventory key opens the Veiled information screen. It contains the hotbar, role information, public role guide, acquired information, abilities, triggered choices and nomination controls where applicable. `V` opens the screen directly. `H` raises or lowers the player's visible hand. A raised hand is public. During ordered voting, the server records hand state when that player's turn ends. Later changes do not alter the recorded vote.

Players explicitly press Ready during night selection. Ready rejects missing required choices and locks the player's selections. Unused optional actions are treated as passed. Night closes after the minimum night duration once every participant is Ready. There is no normal maximum night duration.

## Meeting rules

By default, each player can make three accepted nominations per meeting, and each living player can receive three. The previous accepted nominee cannot be nominated immediately again. Each nominator can nominate a given player only once per meeting, including themselves. Rejected attempts consume no nominations. Ghosts retain nomination rights. An accepted nomination starts a 20-second defence, followed by ordered voting with a random 2-to-4-second window per voter in quarter-second increments.

During discussion, a living, connected player can use End meeting to call a five-second show of hands, once per meeting. Discussion time keeps running. If every living, connected player has their hand raised, the meeting enters its normal execution sequence. Already-raised hands count, and ghost hands do not. A valid nomination cancels the show of hands and starts defence. Invalid nominations do not cancel it. If the show of hands expires, discussion continues without extra time.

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
