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

New seals require a committed publication in the selected H2 source store. A format 7 release records the publication UUID and the hashes of its templates and compiled artifacts. It references the original indexed cartography archive by format, byte length, and SHA-256. For native navigation it also records the hashes of the portable pinned source and receipt. Keep the selected source store and its publication blobs with the release manifest when moving a deployment that still needs to install the release. The verified retained bundle carries the archive, navigation source, and receipt for restart, runtime, and rollback.

Format 6 releases keep their original inline cartography and manifest digest. To move a format 6 release to indexed cartography, seal its still-current H2 publication under a new release ID and select that ID for restart. Republish the map first if the old revision is no longer the selected H2 publication.

Release formats 1 through 5 keep their original metadata and use the historical readers for supported artifact combinations. If verification reports an unsupported combination or a missing native source, republish the map in H2, seal it with a new release ID, and select that ID for the next restart. Migrate a filesystem-backed editor map to a verified H2 generation before republishing it. Keep the previous release and its retained bundle until the replacement is stable. [Migrate legacy maps to H2](#migrate-legacy-maps-to-h2)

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

The selection document still uses schema 1. Template manifests, retirement intents, and roster preferences write version 1 envelopes and accept their previous unwrapped records. The known-player H2 importer accepts both forms of its legacy JSON. Roster recovery can read a legacy prior and an enveloped candidate in the same operation. The primary save keeps the version 1 metadata envelope, with distinct document types for copy plans, metadata quarantine, and bundle repair and collection. Existing deployment readers still recognize the legacy owner, receipt, and journal records. Unrecognized versions require a compatible reader before they can be changed.

Keep a coherent backup of the save and its release and selection storage before upgrading. An older executable must understand every format that a newer executable wrote. For a downgrade across that boundary, stop the server and restore the complete pre-upgrade snapshot.

Public lobby placement and preparation recover independently. If the lobby is preparing, use `/veiled lobby status` to check its state. Once admitted, use `/veiled lobby go <location>` or the map viewer to select guidance.

Use `/veiled lobby tutorial start` from the public lobby, or open the tutorial controls in lobby status or the map viewer. The lesson saves progress before advancing. Use `resume` after reconnecting, `pause` to keep your checkpoint, `skip` to leave the lesson, or `replay` to show the current objective again. In-progress and paused lessons exclude players from the next match until they finish or skip.

### Retire an H2 map

While the server is waiting and map editors and previews are closed, run `/veiled map delete <id> confirm`. A map in the active H2 store can be retired while it is selected for the next match. Once retirement commits, the waiting room shows no map selected. Pick a map before starting another match.

Retirement reserves the map ID and keeps its draft, publication receipts, and immutable files. Historical manifests remain readable by publication UUID. Sealed lobby releases, installed packages, and match archives keep their own references. A restart reads the retirement record even if the server stopped before updating its in-memory catalogue.

### Migrate legacy maps to H2

Stop the server that owns the legacy map directory. Wait for map saves, imports, and deletions to settle. Keep authoring and any other processes that write the legacy maps, world artifacts, or host database stopped through activation.

```sh
mkdir -p /srv/veiled/path-source/generations
nix develop -c ./gradlew stagePathSource --args='/srv/veiled/maps /srv/veiled/path-source/generations/initial'
```

Use the server's actual paths. The defaults are `config/veiled/maps`, `config/veiled/path-source`, `veiled-worlds`, and `config/veiled/map-transactions`. With `veiled.storageRoot`, use `maps`, `path-source`, `worlds`, and `map-transactions` under that root. Use a new or resumable generation beneath the source root's `generations` directory.

`inputs.json` records each `map.json` and `draft.json` with its original schema, metadata revision, artifact revision, byte length, and SHA-256. Each file becomes a separate staged snapshot. This preserves the two captured heads even when the draft and published file disagree. Destinations keep existing marker IDs where present. Markers without IDs use deterministic IDs based on the map and the object name or slot. A legacy seat key can resolve to the shared meeting area if it contains the seat anchor. Seat bindings with identical approved points merge. Competing bindings remain unresolved.

`verification.json` records the staged revisions and the H2 engine and schema identities after reopening the database and comparing the paged navigation source to the legacy reader. Review `unresolvedBindings` for unmatched destinations, ambiguous geometry, and missing point IDs. Use the legacy editor to select the intended destination and confirmed point relationships or explicitly change the binding policy. Stage a fresh generation after making those repairs. Activation rejects unresolved bindings, even when the remaining source rows match.

If import stops after the database opens, rerun the same command with the same inputs and staging directory. The import checks its manifest and replays the same batch IDs. If H2 bootstrap failed before it completed, or the legacy input changed, use a new staging directory. The prior report describes only its recorded manifest. Keep the original JSON and artifacts in their existing locations.

Run the H2 recovery suite and verify backup restore on the target filesystem using disposable data. Then activate the candidate while the server is stopped.

```sh
nix develop -c ./gradlew activatePathSource --args='/srv/veiled/maps /srv/veiled/path-source initial /srv/veiled/worlds /srv/veiled/map-transactions'
```

Activation rereads the legacy input bytes and staged source. It validates both saved world trees, the acoustic file, and navigation where present or required. It installs checked release receipts in H2 and imports any newer draft under the same writable map identity. Draft-only maps require a verified editor template. Older releases whose artifact headers or templates fail validation need to be republished with compatible formats before staging again.

With no selector installed, activation refuses a default `path-source/database` that has rows in `map_catalog` or `publication_blob`. A host can reach this state through a new map's first H2 checkpoint or publication, or through photograph storage. Keep the default database and its blob directory in place. The server can continue using the default H2 store for new maps and the legacy files for existing maps while the migration is pending.

If activation is interrupted, keep the server stopped and rerun the same command against the same inputs and generation. The command rechecks and resumes its recorded work. Startup requires the selector and the installed activation records to agree. A missing selector after the activation record is written blocks startup. Keep those records, the selected database, and its blob files together when restoring a backup. For an earlier hand-written selector, preserve its database and recover any H2-only edits through the matching build before migration. After H2-only edits, returning to the legacy files requires a verified reverse export or a restore that explicitly accounts for those edits.

#### Recover source from a populated default H2 store

Stop the server and export each required revision with the build that last wrote the database. `MAP_UUID` is the H2 source identity for the map name. In a read-only inspection with the matching H2 engine, join `map_storage.named_map.map_id` to `map_catalog.map_id` and read `named_map.name`, `named_map.map_id`, and `map_catalog.draft_ordinal`. Pass that ordinal to export the draft, another retained ordinal to export that revision, or `published` to export an active publication head and include its operation UUID. For a retired map, look up the retained publication UUID in `map_storage.retired_map` and read its `source_ordinal` in `publication_intent` to export that revision by ordinal.

```sh
nix develop -c ./gradlew sourcePackage --args='export /srv/veiled/path-source/database MAP_UUID REVISION /srv/recovery/map-source.ndjson'
nix develop -c ./gradlew sourcePackage --args='import /srv/recovery/map-source.ndjson /srv/recovery/map-source-generation'
```

Use a separate output file and a new import directory for each revision. The import directory's parent must exist. The importer reopens the staged database, compares the current and pinned reads, and writes `source-package-verification.json` with the package hash, map UUID and revision. [Portable navigation source](h2-source-repository.md#portable-navigation-source)

The imported database holds one navigation snapshot. Preserve map definitions, world files, compiled artifacts, operation receipts, earlier history and private photographs with the original store or a verified host backup. The shipped commands have no reverse writer for legacy `map.json` or `draft.json`, and no command merges these snapshot directories into the legacy activation candidate. A full cutover on a mixed host still requires a verified merge that accounts for those records or a verified matched restore with an explicit decision about writes after that restore point.

### Import legacy match photographs

Stop the server before importing JPEGs left by a previous version. Use the match UUID from the legacy directory and the H2 database directory that contains `map-source.mv.db` for this server. If the profile selects a staged source generation, use that generation's `database` directory.

```sh
nix develop -c ./gradlew importLegacyPhotographs --args='/srv/veiled/path-source/database MATCH_UUID /srv/world/veiled/runtime/MATCH_UUID/photographs'
```

The importer validates each UUID-named JPEG and keeps its original bytes and hash. It leaves the legacy files in place. The legacy directory carries no photographer identity, so imported rows record the match and photo UUIDs with the photographer unset. The import does not restore an active match or its item custody.

If the import stops, rerun it with the same directory and match UUID. Already imported files must match their recorded hashes. On reopen, H2 completes a pending photograph when the installed blob passes verification and clears the pending reference when installation never finished.

### Participation history

`/veiled participants` and `/veiled participants page <page>` list connected players and offline reservations. Use `/veiled participants history [page]` to find remembered accounts outside the current roster. The `include`, `exclude`, and `auto` subcommands accept a name or UUID. They confirm a preference after the save commits.

`/veiled player show Alice` inspects remembered roster or match identities, including offline participants. Server-online state is separate from match-connected state. `resync Alice` requires an online recipient and republishes existing waiting, participant or observer state. `return Alice` requires an online active participant in the match world with an authoritative position assignment. It clears their position transition without advancing the phase or restoring inventory.

`/veiled match time add 60` adds sixty seconds to free day or meeting discussion. It does not change future configured durations or other timers. Overflow is invalid.

`/veiled match pause` requires stable free day, unfrozen night selection or meeting discussion. Pause freezes logical match deadlines and participant movement and blocks player mutations. Chat and voice continue. In-flight photo storage can finish, but film and item commits wait for resume. `/veiled match resume` resumes the same timeline without skipping phases. Authorized role repairs, missing-input interventions, discussion extensions and resynchronization remain available while paused.

Unavailable mutations disappear from the command tree and recheck current state at execution. Inspection stays available. Match status includes fault, resolution, pause and termination state. A faulted engine rejects new interventions, but status, resynchronization, stop and cleanup remain available.

An applied result means authoritative state changed. It does not guarantee that every client received its update. Failed publications retry without repeating the intervention. An unexpected authoritative commit failure faults the match and retains its history; it does not promise rollback.
