# Map preparation and compiled acoustics

Geometry-changing editor saves compile and validate acoustics and navigation before publishing a revision. New geometry revisions have editor and marker-free match templates, a map definition, and binary acoustic and navigation artifacts. Draft saves retain their editor template without requiring compiled geometry. Existing published revisions keep their acoustic gameplay semantics and gain client guidance when republished.

Republish maps with navigation format 6 in the current editor to regenerate their navigation. Formats 8 through 13 index intermediate positions of each directed road. At a matching physical position, guidance can start partway along a road in its permitted direction. Off-road starts use nearby marker batches. Republish older artifacts with seat terminals to compile approaches to the meeting area and keep seat guidance local. Formats 9 through 13 preserve separate approach policies for map objects that share a region. Formats 10 through 13 can store shortest remaining road costs and preferred passages for destinations on bounded road networks. Formats 11 through 13 store a directed physical routing estimate in a 4 KiB summary.

Native H2 publication writes navigation format 13 with movement profile `standing-player-0.6x1.8-v6`. The compiler can now discover directed jump landings across gaps beyond ordinary walking reach. It checks collision and landing support before recording a passage. Historical format 8 through 12 artifacts keep their v5 movement profile and remain readable. Preserve the earlier publication and receipt for rollback to a build that predates format 13. A legacy binding that matches several objects needs an explicit destination assignment before publication.

Update server and clients together. Navigation request and fragment messages use protocol v8 to identify the current transfer attempt and report page-read failures. A late reply from an older attempt is ignored.

Metadata-only saves require evidence that the exported world contents and gameplay geometry are unchanged. The editor currently takes a fresh snapshot because it cannot track all persistent entity data and scheduled world state. Acoustic section capture can still reuse unchanged geometry.

New maps, block changes, play-area or vertical-bound changes, and gameplay-position changes still use full publication. A draft with unpublished geometry also needs compilation before publication. Schema 8 stores the artifact reference separately; older maps default it to their existing revision. Recovery never deletes shared artifacts when a metadata save fails, and history pruning retains referenced artifact revisions.

New match drafts use boundary compiler V2 and require a client that supports its boundary protocol. Existing drafts keep their saved contract. Owners of persisted V1 match drafts with a native source can run `/veiled map editor migrate-boundary-v2` to validate and change the draft. The next publication rebuilds the affected artifacts.

Administrators editing the same map share one workspace, world runtime, document revision, and undo history. Each administrator has a separate attachment token. Stale actions refresh the sender's view and must be retried. Undo reverses the latest shared edit, whose author appears in its tooltip. The template lease belongs to the workspace and survives individual departures.

`save-draft` checkpoints metadata and world contents and keeps the editor open. `save-draft-exit` checkpoints and detaches only the requester. Published `save` and `save-exit` require complete, valid acoustics. `exit` leaves a clean workspace. Leaving with uncommitted changes requires confirmation. If the last editor disconnects, the server checkpoints the draft when the workspace is dirty or exported content is unverified. A failed checkpoint retains the workspace and runtime for recovery.

When a save completes, its captured draft becomes the editor's clean baseline. Edits made during the save remain unsaved. Undo and redo remain available while the workspace is open, including across the saved baseline.

Publication validates the map wall, meeting envelope and active seat or execution boundary together under the map's declared compiler contract. A seat too small for the player body still uses center containment.

The lobby publication content scan uses the deployment's package file and byte limits. Admission errors include scanned file and record counts and the stored and decoded byte totals.

One save may run per workspace. The server blocks document and block writes and pauses the editor world's simulation throughout validation, capture, compilation, flushing, and copying. Publication terrain checks use the shared world work budget on the server thread. Sparse section capture copies prepared Minecraft palettes on the server thread using non-loading lookups. Classification, room construction, and navigation compilation consume detached inputs. Unchanged palettes may be reused, but connected components are rebuilt in full. World flushing runs on the server thread, then template directory copying runs on `Veiled-World-IO`. A disposable clone supplies the marker-free match variant. Source snapshot leases disable saving until copying completes. Editing remains blocked through copying because live region files are not an independent filesystem snapshot. No hard links are used.

The transaction commits metadata only after both templates and both compiled artifacts are available. Artifact encoding uses a separate owned I/O worker. Failures use the same recovery rules as startup, scoped to the failed map, and preserve committed revisions. Startup removes abandoned template staging directories. A disconnect does not cancel workspace publication. Shutdown drains publication before unloading the runtime.

Match startup clones the match variant, loads every required chunk through a prioritized bounded queue, and loads immutable artifacts on an I/O worker. Old revisions use bounded border cleanup as a compatibility path. The server groups immutable artifacts by source namespace, template ID, and artifact revision. Participant initialization is tick-budgeted. Connected clients acknowledge their expected dimension and destination chunk before activation starts the initial-night clock. `/veiled match check` rejects revisions without compiled acoustics. Open and fully save older maps to generate navigation and match variants.

Artifacts live at `veiled-worlds/acoustics/<base64url-template-id>/revisions/<revision>.bin` and the corresponding `navigation/` path. Match variants live under `veiled-worlds/match-templates/`. Save transactions cover all required artifacts before committing the map definition. Recovery removes orphan artifacts and rejects committed transactions whose required artifacts are missing.

## Progress and cancellation

`/veiled match status` and memory diagnostics report the current preparation stage and chunk counts. Asynchronous failures send safe diagnostics to the player who started the match. Timeouts identify the preparation stage. Unexpected failures retain their stack traces in the server log. Console starts report errors in the server log.

Rejected actions and preparation failures stay in the client's error inbox until Dismiss acknowledges that individual notice. Escape closes the inbox without acknowledging anything. Open the inbox with J by default, or use View errors in an open screen. The inbox does not pause the server, and incoming errors do not replace an active voting or night-decision screen. Informational popups and phase splashes still expire according to their presentation settings.

Failed compilation also adds structured issues to the editor's Validation tab. Each issue can include block coordinates. Fix issue selects the Play Area tab and marks the affected block in the world without teleporting the player. Compilation issues belong to the captured document and world revisions and appear for every administrator sharing that workspace. Changing either revision excludes the old issues; successful compilation clears them. Dismissing a personal notice does not change the shared validation report or the published map.

Cancellation releases pending chunk tickets and cancels acoustic work. Cancelling world creation stops copying between files and prevents attaching the cancelled runtime.

Background match markers come from the captured map metadata and are deduplicated on the geometry worker. Sorted runs contain up to 1,024 coordinates and merge two inputs at a time. The resulting disk index excludes marker coordinates from the geometry pass. Cancellation retains the spool until its worker and reader settle.

The following `config/veiled/world.properties` settings are positive values. These defaults are starting allowances. Profile actual maps before tuning a production server.

| Property | Default | Meaning |
| --- | ---: | --- |
| `preparationCreateWorldMillis` | 120000 | Match startup runtime creation stall allowance |
| `preparationChunkLoadMillis` | 120000 | Required-chunk loading stall allowance |
| `preparationAcousticMillis` | 600000 | Editor section capture stall allowance |
| `preparationSessionMillis` | 60000 | Match startup stall allowance for participant initialization, client readiness, border cleanup, portal validation, and voice handoff |
| `acousticScanCellsPerTick` | 10000 | Shared capture allowance per tick, rounded up to whole 4096-cell sections |
| `acousticScanNanosPerTick` | 10000000 | Shared capture execution-time allowance per tick |
| `acousticScanMode` | `BUDGETED` | `FAST_BLOCKING` captures without a tick budget for development benchmarks |

Classification and room construction run on a bounded compilation worker. World reads, cache updates and completion callbacks run on the server thread. Worker completion polling does not consume the capture allowance, and the first capture rotates each tick. Progress counts actual sections. Cancellation prevents late worker results from entering the cache. Legacy timeout properties ending in `Ticks` convert to milliseconds at 50 ms per configured tick. `acousticRoomCellsPerTick` is obsolete. `FAST_BLOCKING` can stall the server and trigger the watchdog, so keep `BUDGETED` in production. See [Performance diagnostics](Performance.md) for queue capacities, startup budgets, reports, and profiling.

Memory diagnostics include workspace save stage, document revision, world revision and compilation progress. Logs time section capture, classification, room construction, validation, flushing, copying and metadata commitment separately. Compare the same map at the same tick rate when benchmarking. Real microphone playback and multi-client responsiveness still require live integration checks.

Chunk loading and editor section capture measure stalls from the last completed work. Editor capture pauses its stall clock while waiting for resource admission. Accepted compilation and template copying have no total content deadline. The snapshot lease and write restriction remain held until the copy worker finishes. Closing containers and rejecting item, entity and command interactions protects block-entity state. Block-entity dirty notifications also invalidate revisions conservatively.

## Editor tools

- `/veiled map editor fit-vertical-bounds` proposes vertical bounds using geometry in the current bounded area and a ten-block margin. The result includes gameplay markers. It does not apply the proposal automatically or search beyond the current vertical bounds.
- `/veiled map editor show-room` draws nearby boundary faces of the room at your position. Blue means a room boundary, orange a manual room border, green a portal, and purple a vertical map boundary. Rendering stops after 2048 faces and only sends particles to the requesting editor.

Both commands also exist under `/veiled editor`. They reuse the editor acoustic compiler and reject results if the editor session or map changed while compiling.

## Integrity and recovery

Every newly published template revision includes `manifest.json`. It records the template ID, revision, dimension stem, expected relative file names, byte lengths and SHA-256 hashes. Publication verifies the staged manifest before the final rename. Structural recovery checks detect missing, extra and truncated files. Runtime cloning verifies every declared hash on `Veiled-World-IO` before attaching a dimension. `exists()` remains a cheap path check and is not an integrity guarantee.

Revisions created before manifests were introduced need a new editor save before match preparation. Editor and fork operations may clone a legacy revision without a manifest, with a server-log notice, so administrators can publish the upgrade. Matches and previews require validated manifests. A malformed existing manifest is never treated as a legacy revision. Keep an untouched backup of old template directories when upgrading. Byte integrity proves that the artifact still matches the captured snapshot; it does not independently prove that every Minecraft chunk in the source snapshot was valid.

The persistence boundary writes temporary files, forces their contents, renames them, and forces their parent directories. Template publication forces the staged tree before renaming. Unsupported synchronization raises an error. Atomic rename alone is not a claim of power-loss durability, and process interruption tests do not simulate a storage device losing power.

The publication fault-injection checkpoints are `TRANSACTION_PREPARED`, `TEMPLATE_PUBLISHED`, `ACOUSTICS_PUBLISHED`, `NAVIGATION_PUBLISHED`, `MAP_METADATA_COMMITTED` and `TRANSACTION_REMOVED`. Metadata determines which revision committed. Before metadata commits, recovery reclaims uncommitted templates and compiled artifacts and preserves the previous map. After metadata commits, recovery preserves the new revision and checks its required artifacts. Missing committed data blocks recovery and retains the transaction for diagnosis. `scripts/verify-recovery-restarts.sh` exercises the asynchronous transaction with real worker I/O across process termination.

`RecoveryReport` distinguishes recovered maps, abandoned artifacts and blocked maps. Administrator memory diagnostics include this report, the backend recovery state and rule-resolution counters. A blocked record names the revision or artifact path. Server exceptions provide the detailed cause in the log.

Runtime retirement drains chunk tickets in bounded turns before unregistering and closing the level on the server thread. A separate I/O worker releases the storage lock, writes a recovery receipt, quarantines the disposable directory and deletes it. A failed deletion retains the quarantined directory and its receipt for retry. Startup resumes these receipts before clearing stale disposable storage and allowing new clones. An uncertain lock close blocks reuse of that save until the owning operation has settled.

Cancelled starts and publication previews queue retirement for server ticks. Publication waits for its temporary runtime to retire before removing staging. Shutdown prevents new clones and continues advancing release while preparation, snapshots and workers settle. Primary lobby retirement releases its Veiled bindings and keeps the server's Overworld mounted.

Newly sealed lobby releases use format 8. Their manifests carry a bounded inventory root, and each inventory page authenticates the next. Sealing, verification and retained copying stream those pages. Older releases keep their original manifest bytes and identities, and existing lists remain readable. Inventory pages are retained with their release and bundle metadata.

Match startup captures protected portal state in bounded steps. The pending match owns the physical pre-write guard and publishes a restrictive projection for the required room boundaries. The client acknowledges the spawn chunk, boundary revision and installed portal pages for its current loading request. Startup then checks the projection against the session's committed phase before admitting gameplay.

During active matches, format 2 portal projections advertise bounded windows derived from interaction reach. The server builds each window from indexed entrance geometry. Clients request authenticated geometry, policy, and overlay pages inside the window and deny interaction where decoded coverage is missing. A compatible replacement keeps the previous window's decoded pages pinned until the new window is usable. After a match-controlled placement, the server holds the affected participant's portal interactions until their client acknowledges the new coverage. Before the next night begins, bounded physical repair verifies pending restrictions and the clients acknowledge decoded policy for their current window. Ordinary portal ticks keep those restrictions in force while the next phase waits.

`artifactRetentionBytes` in the world configuration bounds optional artifact retention. Its default is zero, so operators can measure their maps before enabling retention. Active preparations, runtimes, and queued navigation transfers hold independent leases. Eviction and invalidation do not release another consumer's lease. This is a retention budget, not a hard limit on resident memory or decoding allocations.

Artifact diagnostics separate exact encoded bytes from estimated decoded bytes. The estimate charges grid and room-index primitive payloads, then estimates navigation nodes, edges, portals, and object overhead. A bundle charges its shared navigation graph once. Compilation caches, pending decoded loads, runtime geometry copies, and pathfinding scratch allocations remain outside this optional-retention budget. The diagnostics report compilation-cache entries and pending artifact reads separately.
