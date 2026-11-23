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

### Waiting configuration

`/veiled config save` confirms when the current waiting settings are durable. While the server is waiting, `/veiled config reload` reads and verifies the saved settings. To adopt an external edit to a versioned `waiting.json`, give it a new commit ID and a higher revision.

If a dedicated save reports an uncertain write, use `/veiled config reconcile`. It checks the original attempt against the file on disk. Setup edits and match start resume once it establishes which document is durable. Legacy migration retains the original bytes next to `waiting.json` under a name that includes their SHA-256 digest.

### Public lobby deployment

Publish a lobby map, close its workspace, then use `/veiled lobby seal <map> <revision> <release>`. Use `/veiled lobby select <release>` in the authoring world to select the release for the next managed restart. Administrator output from `/veiled lobby status` shows the selected, installed, ready, and last stable releases. A ready scene can admit players while the server observes the stability interval. A replacement that fails before a stable receipt commits leaves the previous fallback available for reassessment on restart.

Administrators can open **Lobby releases** from the lobby status screen to browse, verify, select, and retire releases. Verification checks the sealed artifacts and the current host contract. The selection controls apply at the next restart. `/veiled lobby stability <milliseconds>` sets the observation period for that restart. `/veiled lobby disable` retains the remembered release and `/veiled lobby clear-selection` removes it. Decommission an enrolled save offline before using either command. Check which other saves share the selection file before changing it.

Use `/veiled lobby create <map> <radius>` for a new generated Overworld workspace. Use `/veiled lobby fork <source> <target>` to copy a published lobby, including its geometry and spatial metadata. Selection verifies the runtime template and pins the sealed manifest digest for the next restart.

Use `/veiled lobby inventory rebuild` to refresh release references before pruning in an ordinary integrated save. `/veiled lobby inventory inspect <release>` verifies a sealed release and prints its digest. Retirement takes the release ID, digest, and inventory generation printed by `/veiled lobby inventory`. If a storage command prints an unresolved operation UUID, use the corresponding `reconcile-seal`, `reconcile-selection`, or `inventory reconcile` command with that UUID.

For an invalid inventory row, use `/veiled lobby inventory recovery inspect <incident>` to review its exact filename, SHA-256, and inventory generation. Pass that incident, digest, and generation to `inventory recovery quarantine` to archive its original bytes. The server preserves selected and deployment-retained manifests. If quarantine reports an unresolved operation, use `inventory recovery reconcile <operation>`. To restore a quarantined file, stop the servers that share the release directory, verify the archived SHA-256 against its receipt, then restore the exact bytes to the original vacant path. Rebuild the inventory and verify the source artifacts before selecting the release.

Stop Minecraft before enrolling the target save. From a source checkout, run `./gradlew enrollPrimaryLobby --args="/path/to/save"` with Java 25. The command checks the Minecraft session lock and prints where the first installation will retain the original terrain. Back up the full save separately to retain player data and other world metadata.

Use a save whose Overworld can load the release's content and contains its vertical bounds. Superflat and custom generation presets are supported. Minecraft debug worlds substitute debug blocks for saved terrain and cannot host a public lobby. The installer replaces only the Overworld's `region`, `entities`, and `poi` directories. Each managed restart restores those directories from the installed release bundle. Players return to the release's authored spawn.

For a stopped save, use `./gradlew primaryLobbyOffline --args="inspect /path/to/save"` to list deployment records and unclassified paths. The `verify` command checks retained release bundles and original terrain evidence. To decommission a save, first run `decommission-keep-current` with the save path to print its plan digest, then run it again with the digest as the third argument. This leaves the current terrain in place and preserves the global release selection.

If interrupted staging remains after recovery or the deployment index is full, run `./gradlew primaryLobbyOffline --args="inspect-abandoned /path/to/save"`. Review the listed installation and its file digests, then run `quarantine-abandoned` with that plan digest as the third argument. The command archives the reviewed payload and preserves the installation record. For a legacy temporary metadata file, pass its full review digest including the `metadata:` prefix.

The `restore-migration-original` command uses the same review process. It requires a verified first-install descriptor, archives current terrain, and restores the original `region`, `entities`, and `poi` directories. If interrupted, rerun it with the same plan digest. The restore leaves `level.dat`, player data, statistics, and advancements as they were. Use a verified full-save backup to restore those records too.

Upgrade the readers on every intended host before sealing a new release. Sealing now writes release format 3. Format 1 and 2 manifests still load with their original hashes and a legacy content diagnostic. Format 3 lists the terrain and compiled content the host must support. Publish a new release ID for changes to sealed content. Retirement and quarantine reserve the archived IDs.

The selection document still uses schema 1. Template manifests, retirement intents, roster preferences, and known-player names now write version 1 envelopes and accept their previous unwrapped records. Roster recovery can read a legacy prior and an enveloped candidate in the same operation. The primary save keeps the version 1 metadata envelope, with distinct document types for copy plans, metadata quarantine, and bundle repair and collection. Existing deployment readers still recognize the legacy owner, receipt, and journal records. Unrecognized versions require a compatible reader before they can be changed.

Keep a coherent backup of the save and its release and selection storage before upgrading. An older executable must understand every format that a newer executable wrote. For a downgrade across that boundary, stop the server and restore the complete pre-upgrade snapshot.

Public lobby placement and preparation recover independently. If the lobby is preparing, use `/veiled lobby status` to check its state. Once admitted, use `/veiled lobby go <location>` or the map viewer to select guidance.

Use `/veiled lobby tutorial start` from the public lobby, or open the tutorial controls in lobby status or the map viewer. The lesson saves progress before advancing. Use `resume` after reconnecting, `pause` to keep your checkpoint, `skip` to leave the lesson, or `replay` to show the current objective again. In-progress and paused lessons exclude players from the next match until they finish or skip.

### Participation history

`/veiled participants` and `/veiled participants page <page>` list connected players and offline reservations. Use `/veiled participants history [page]` to find remembered accounts outside the current roster. The `include`, `exclude`, and `auto` subcommands accept a name or UUID. They confirm a preference after the save commits.

`/veiled player show Alice` inspects remembered roster or match identities, including offline participants. Server-online state is separate from match-connected state. `resync Alice` requires an online recipient and republishes existing waiting, participant or observer state. `return Alice` requires an online active participant in the match world with an authoritative position assignment. It clears their position transition without advancing the phase or restoring inventory.

`/veiled match time add 60` adds sixty seconds to free day or meeting discussion. It does not change future configured durations or other timers. Overflow is invalid.

`/veiled match pause` requires stable free day, unfrozen night selection or meeting discussion. Pause freezes logical match deadlines and participant movement and blocks player mutations. Chat and voice continue. In-flight photo storage can finish, but film and item commits wait for resume. `/veiled match resume` resumes the same timeline without skipping phases. Authorized role repairs, missing-input interventions, discussion extensions and resynchronization remain available while paused.

Unavailable mutations disappear from the command tree and recheck current state at execution. Inspection stays available. Match status includes fault, resolution, pause and termination state. A faulted engine rejects new interventions, but status, resynchronization, stop and cleanup remain available.

An applied result means authoritative state changed. It does not guarantee that every client received its update. Failed publications retry without repeating the intervention. An unexpected authoritative commit failure faults the match and retains its history; it does not promise rollback.
