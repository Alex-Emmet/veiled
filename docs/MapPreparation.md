# Map preparation and compiled acoustics

Full editor saves compile and validate acoustics before publishing a revision. Each playable revision has a template world, map definition, and binary acoustic artifact. Draft saves retain their template without requiring acoustic data.

Administrators editing the same map share one workspace, world runtime, document revision, and undo history. Each administrator has a separate attachment token. Stale actions refresh the sender's view and must be retried. Undo reverses the latest shared edit, whose author appears in its tooltip. The template lease belongs to the workspace and survives individual departures.

`save-draft` checkpoints metadata and world contents and keeps the editor open. `save-draft-exit` checkpoints and detaches only the requester. Published `save` and `save-exit` require complete, valid acoustics. `exit` leaves a clean workspace; leaving with uncommitted changes requires confirmation. Only the final departure releases the runtime. Saved draft and published revisions survive leaving.

One save may run per workspace. The server blocks document and block writes and pauses the editor world's simulation throughout capture, compilation, flushing, and copying. Section capture copies Minecraft palettes on the server thread. Classification and room construction use only detached inputs on the acoustic worker. World flushing happens once on the server thread, then template directory copying runs on `Veiled-World-IO`. The source snapshot lease disables saving until copying completes. Editing remains blocked through copying because live region files are not an independent filesystem snapshot. No hard links are used.

The transaction commits metadata only after template and acoustic artifacts are available. Failures use the same recovery rules as startup, scoped to the failed map, and preserve committed revisions. Startup removes abandoned template staging directories. A disconnect does not cancel workspace publication. Shutdown drains publication before unloading the runtime.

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
| `acousticScanCellsPerTick` | 10000 | Section capture cell allowance per job per tick, rounded up to a whole 4096-cell section |
| `acousticScanNanosPerTick` | 10000000 | Section capture time allowance per job per tick |
| `acousticScanMode` | `BUDGETED` | `FAST_BLOCKING` captures without a tick budget for development benchmarks |

Classification and room construction run on the acoustic worker. World reads, cache updates and completion callbacks run on the server thread. Cancellation prevents late worker results from entering the cache. `acousticRoomCellsPerTick` is obsolete. `FAST_BLOCKING` can stall the server and trigger the watchdog, so keep `BUDGETED` in production.

Memory diagnostics include workspace save stage, document revision, world revision and compilation progress. Logs time section capture, classification, room construction, validation, flushing, copying and metadata commitment separately. Compare the same map at the same tick rate when benchmarking. Real microphone playback and multi-client responsiveness still require live integration checks.

Chunk loading and acoustic capture/compilation have separate stage deadlines. Template copying has a ten-minute wall-clock deadline and checks cancellation between files and before final publication. The snapshot lease and write restriction remain held until the copy worker acknowledges success or failure. Closing containers and rejecting item, entity and command interactions protects block-entity state; block-entity dirty notifications also invalidate revisions conservatively.

## Editor tools

- `/veiled map editor fit-vertical-bounds` proposes vertical bounds using geometry in the current bounded area and a ten-block margin. The result includes gameplay markers. It does not apply the proposal automatically or search beyond the current vertical bounds.
- `/veiled map editor show-room` draws nearby boundary faces of the room at your position. Blue means a room boundary, orange a manual room border, green a portal, and purple a vertical map boundary. Rendering stops after 2048 faces and only sends particles to the requesting editor.

Both commands also exist under `/veiled editor`. They reuse the editor acoustic compiler and reject results if the editor session or map changed while compiling.

## Integrity and recovery

Every newly published template revision includes `manifest.json`. It records the template ID, revision, dimension stem, expected relative file names, byte lengths and SHA-256 hashes. Publication verifies the staged manifest before the final rename. Structural recovery checks detect missing, extra and truncated files. Runtime cloning verifies every declared hash on `Veiled-World-IO` before attaching a dimension. `exists()` remains a cheap path check and is not an integrity guarantee.

Revisions created before manifests were introduced need a new editor save before match preparation. Editor and fork operations may clone a legacy revision without a manifest, with a server-log notice, so administrators can publish the upgrade. Matches and previews require validated manifests. A malformed existing manifest is never treated as a legacy revision. Keep an untouched backup of old template directories when upgrading. Byte integrity proves that the artifact still matches the captured snapshot; it does not independently prove that every Minecraft chunk in the source snapshot was valid.

The persistence boundary writes temporary files, forces their contents, renames them, and forces their parent directories. Template publication forces the staged tree before renaming. Unsupported synchronization raises an error. Atomic rename alone is not a claim of power-loss durability, and process interruption tests do not simulate a storage device losing power.

The publication fault-injection checkpoints are `TRANSACTION_PREPARED`, `TEMPLATE_PUBLISHED`, `ACOUSTICS_PUBLISHED`, `MAP_METADATA_COMMITTED` and `TRANSACTION_REMOVED`. Metadata determines which revision committed. Before metadata commits, recovery reclaims the uncommitted artifacts and preserves the previous map. After metadata commits, recovery preserves the new revision and checks its artifacts. Missing committed data blocks recovery and retains the transaction for diagnosis.

`RecoveryReport` distinguishes recovered maps, abandoned artifacts and blocked maps. Administrator memory diagnostics include this report, the backend recovery state and rule-resolution counters. A blocked record names the revision or artifact path. Server exceptions provide the detailed cause in the log.

Runtime recovery deletes stale disposable directories and quarantine data before allowing new clones. Failure leaves the readiness future exceptional and rejects allocation. Cancellation also covers clones waiting for readiness. Shutdown prevents new clones, cancels preparation, pumps Minecraft continuations until snapshots settle, then drains world I/O. Emergency executor termination explicitly settles queued futures. Normal shutdown does not interrupt publication workers.
