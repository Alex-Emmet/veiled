# Administrative commands

Live interventions require administrator permission. Next-match reservations use setup authority instead. In a private hosted room, only the room owner can manage them, even while a match runs. Feedback and hidden input details stay private.

## Next-match roles

Use `/veiled role next set Alice monk`, `clear Alice`, `list`, or `validate`. Names and UUIDs can identify remembered offline players. Reservations last for the current server session, not across restarts.

Reservations select the exact role variant for that player. Duplicate role families are invalid. A reserved role must be enabled, and its owner must be included in the next participant roster. Validation never changes participation. A failed or cancelled start retains reservations. Successful activation consumes only its captured entries. Startup locks edits but leaves inspection available.

## Current roles

`/veiled role set Alice monk` uses the destination role's default team. Add `keep-team` to preserve Alice's effective team before the change. Repeating the current role does nothing, including leaving memory, uses and team overrides untouched.

Live changes require free day or meeting discussion with stable resolution. Night changes, voting and execution are unavailable. Acquisitions use detached preparation before replacing identity. Role suggestions list implemented acquisition planners. Start-information roles prepare their own information and memory without replaying game start for other players. Missing prerequisites reject before changing the current role. Mummer requires a supported functional acquisition. Drunk requires an absent apparent identity whose acquisition is supported. Lunatic requires an existing supported Instigator observer and installs inert apparent abilities. Hydra rejects an existing active holder. Prosecutor and Hitman retain existing shared commitments.

## Missing decisions

`/veiled match decision pending [Alice]` lists missing decisions with opaque tokens and their target kinds. Use `/veiled match decision choose Alice <token> <target>` or `recover Alice <token>`. Tokens belong to one participant and opportunity in one match. Inspect again after a stale-token rejection.

Target syntax depends on the listed kind:

| Kind | Syntax |
| - | - |
| None | `none` |
| Player | Name or UUID |
| Player list | `Alice,Bob`, or `none` for an empty list |
| Role | Role ID |
| Player and role | `Alice=monk` |
| Guess list | `Alice=monk,Bob=soldier` |
| Player and direction | `Alice=clockwise` or `Alice=counterclockwise` |
| Text | Remaining text verbatim |

The normal rules validate eligibility and target counts. Recovery passes optional night choices, uses a prompt's existing recovery policy, or uses a deferred choice's contingency and fallback. Required night choices without an automatic policy need an explicit target. Recovery does not choose an arbitrary random player.

Submitted choices are preserved. Passes, Po charges, answered prompts and deferred answers waiting for a checkpoint count as submitted. Client-local drafts do not. If input is already answered, the command returns unchanged without parsing a replacement. Players can still edit an administrative night selection until its normal editing window closes.

`/veiled match night player Alice` remains an emergency skip of missing night input, including required choices. It does not replace targeting or recover new obligations recursively. With no missing input, it reports unchanged. Whole-night force and phase skip retain their broader scope.

## Operational recovery

### Public lobby deployment

Publish a lobby map, close its workspace, then use `/veiled lobby seal <map> <revision> <release>`. Use `/veiled lobby select <release>` to select the release for the next restart. Administrator output from `/veiled lobby status` shows the selected, installed, and ready releases.

Stop Minecraft before enrolling the target save. From a source checkout, run `./gradlew enrollPrimaryLobby --args="/path/to/save"` with Java 25. The command checks the Minecraft session lock and prints where the first installation will retain the original terrain. Back up the full save separately to retain player data and other world metadata.

Use a save with the standard Overworld generation preset. The installer rejects custom generation definitions and replaces only the Overworld's `region`, `entities`, and `poi` directories. Each managed restart restores those directories from the installed release bundle. Players return to the release's authored spawn.

Public lobby placement and preparation recover independently. If the lobby is preparing, use `/veiled lobby status` to check its state. Once admitted, use `/veiled lobby go <location>` or the map viewer to select guidance.

Use `/veiled lobby tutorial start` from the public lobby, or open the tutorial controls in the map viewer. The lesson saves progress before advancing. Use `resume` after reconnecting, `pause` to keep your checkpoint, `skip` to leave the lesson, or `replay` to show the current objective again. In-progress and paused lessons exclude players from the next match until they finish or skip.

### Participation history

`/veiled participants` and `/veiled participants page <page>` list connected players and offline reservations. Use `/veiled participants history [page]` to find remembered accounts outside the current roster. The `include`, `exclude`, and `auto` subcommands accept a name or UUID. They confirm a preference after the save commits.

`/veiled player show Alice` inspects remembered roster or match identities, including offline participants. Server-online state is separate from match-connected state. `resync Alice` requires an online recipient and republishes existing waiting, participant or observer state. `return Alice` requires an online active participant in the match world with an authoritative position assignment. It clears their position transition without advancing the phase or restoring inventory.

`/veiled match time add 60` adds sixty seconds to free day or meeting discussion. It does not change future configured durations or other timers. Overflow is invalid.

`/veiled match pause` requires stable free day, unfrozen night selection or meeting discussion. Pause freezes logical match deadlines and participant movement and blocks player mutations. Chat and voice continue. In-flight photo storage can finish, but film and item commits wait for resume. `/veiled match resume` resumes the same timeline without skipping phases. Authorized role repairs, missing-input interventions, discussion extensions and resynchronization remain available while paused.

Unavailable mutations disappear from the command tree and recheck current state at execution. Inspection stays available. Match status includes fault, resolution, pause and termination state. A faulted engine rejects new interventions, but status, resynchronization, stop and cleanup remain available.

An applied result means authoritative state changed. It does not guarantee that every client received its update. Failed publications retry without repeating the intervention. An unexpected authoritative commit failure faults the match and retains its history; it does not promise rollback.
