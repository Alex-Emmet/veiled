# H2 source repository

Veiled bundles H2 from upstream commit `1a1ca49da6ee10ed0502da0eeba0a18649f0e13e`. This commit contains both fixes for loss of acknowledged writes after repeated unclean reopen. Gradle verifies the upstream source archive against its checked-in SHA-256, runs H2's jar build and embeds the commit in the H2 version. The H2 source repository requires that version on startup. New maps enter H2 at the first checkpoint or publication. Existing map stores can be imported into a verified generation. [Pinned source](https://github.com/h2database/h2database/tree/1a1ca49da6ee10ed0502da0eeba0a18649f0e13e) · [Recovery report](https://github.com/h2database/h2database/issues/4446) · [Fix](https://github.com/h2database/h2database/pull/4448) · [Follow-up](https://github.com/h2database/h2database/pull/4459)

Run the repository integration tests and build the mod in the Nix shell. The tests include repeated unclean exits followed by checks for acknowledged edits.

```sh
nix develop -c ./gradlew :test --tests '*H2PathSourceRepositoryTest'
nix develop -c ./gradlew :jar
```

Create a repository in an empty directory with `H2SourceDatabase.create`. Reopen it with `H2SourceDatabase.open`. The owner marker, JDBC metadata and completed schema must match. If bootstrap is interrupted before the owner marker is complete, start in another empty directory. Repository calls block and belong on workers. Keep a pinned view open through the worker's final historical read. Close the database after settling its jobs.

Named map and photograph schemas are checked against the pinned driver's structural script. The comparison ignores column selectivity statistics and the in-memory reference's table storage kind. Source and profile database markers still use their released digest formats.

A source page can contain no values while its cursor still advances. Follow `scannedThrough` until `exhausted`. Current views check their expected revision on both sides of the page read. Historical views use the pinned revision and its identity bound. Possession of a revision or identity supplies no client authorization.

Edits send the same operation ID, authenticated actor, expected revision and canonical changes on retry. An uncertain commit is settled by looking up its receipt or retrying that same operation. A point deletion atomically tombstones incident ordinary roads within the edit allowance. Restore those roads explicitly when undo requires them. Approaches and explicit destination policies survive deletion of their road points. Large edits that exceed admission require a staged edit or an explicit batch workflow.

## Compatibility ledger

| Boundary | Current contract | Migration |
| --- | --- | --- |
| Source database | H2 engine pin, schema version 1, verified schema and migration digests | Reopen with the matching build. Use staged import for legacy maps or export earlier H2 snapshots with the build that last wrote them. |
| Map metadata | Schema 11, or schema 12 with an external cartography archive | Keep the referenced archive with the metadata. An H2 publication with cartography carries both in its map definition envelope. |
| Navigation | Format 13, movement profile v6, and validator 6 for native H2 publication | Retain historical formats and their receipts. Republish to compile sparse jump candidates and obtain a new receipt. |
| Acoustics | Paged format 12 | Dense format 11 remains readable. Republish for a paged artifact. |
| Editor transport | `path_edit_v1` for durable source edits and `map_editor_action_v4` for legacy path gestures | Update the editor client and server together before selecting a generation. |
| Playable package | Streamed v3 with the pinned readiness profile for native navigation | Preserve the pinned source and exact receipt with the package. Historical profiles retain their original source projection. |
| Primary lobby release | Format 7 with the exact H2 publication UUID and an optional indexed cartography archive reference | Format 6 retains inline cartography. Seal the selected H2 publication with a new release ID to use the archive. Keep verified retained bundles available for restart and rollback. |
| Recap | Archive manifest format 3 and viewer schema 4 | Keep verified older archives with their existing metadata. Update the viewer and server together for the current detail and reference requests. |

See the [legacy activation and mixed-store recovery procedure](administrative-commands.md#migrate-legacy-maps-to-h2) before switching an existing host.

## Live path editing on selected maps

For an existing legacy map, stage the import and select its verified generation before switching authoring to H2. Older editor clients send path gestures on `map_editor_action_v4`. Update the server and the editor client together for selected maps. The selected-map client sends `path_edit_v1` with the source ordinal shown in its current editor view and an operation UUID. Keep that UUID and the original command when retrying. After the editor reopens, receipt lookup uses the new session with the original command, source ordinal and UUID. Legacy maps continue to use their existing editor action payload. [Administrative commands](administrative-commands.md)

Use stable destination object IDs to approve, remove, replace or reset approaches. Before choosing a generation, repair any unresolved geometry-key bindings reported by the importer. Removing the last approval leaves an explicit empty policy. Deleting its point leaves a broken reference and removes incident ordinary roads. Use the separate automatic action to reset the policy. If a move, deletion, replacement or reset exceeds the per-edit allowance, the server rejects the whole edit. Remove approvals in smaller edits before resetting a large set.

Routes may pass through a destination marker on the way to another destination. In the path editor, select a point and then a destination to approve a terminal approach. Select a destination and then a point to create a road link from its marker. The editor places one path point at the marker anchor, or reuses the point already there. One-way mode links away from the marker. Connect ordinary roads into and out of the marker point to route through it. An explicit destination also approves the marker point, so routes to that destination can end there. The marker anchor must be standing ground. Strict maps need the usual corridor for the new link and a terminal anchor for the new approach.

Each applied path acknowledgement reports the saved H2 source revision. Draft checkpoints save changed destination geometry together with its map metadata. Publishing changed destination geometry first checkpoints the draft and its world, then prepares artifacts from that source revision. The editor then reloads its source window at a fixed revision. Compilation and publication have their own progress and outcomes. A portable source snapshot transfers path rows and policy, while reconnect recovery needs the operation receipt in the owning database.

## Named draft cartography

A named draft checkpoint commits a format-2 cartography root with the draft revision. The root binds each logical map page to a stored index. The index addresses separate BLOBs for the page header, raster stripes of up to 16 tiles in one row, and blocks of up to 32 labels, hotspots, or world regions. The writer reuses unchanged blocks from the previously adopted draft. A local edit rewrites the changed blocks. H2 backup and restore include the block indexes and content.

Earlier inline cartography, single-archive BLOBs, and format-1 logical page archives remain readable. A checkpoint at a higher draft revision converts the cartography to the block layout. Reopening reads and verifies every referenced BLOB into an encoded spool before the draft opens. Raster and overlay blocks decode on demand through a bounded cache, and the first navigation query builds the document-wide index.

The pinned driver verifies named schemas before opening their data. The archive-to-block migration accepts the historical map schema and checks that no draft already refers to blocks. It records migration intent in the schema before creating the block tables. Reopening resumes only from a recognized migration stage. A database with a completed layout marker must have the full block schema.

Undo leases keep the encoded data available after decoded blocks are evicted or a later checkpoint removes obsolete database rows. The editor releases these leases when history entries are evicted or the last participant leaves an idle workspace.

## Manual trial with a legacy map

1. Capture the map's chosen legacy draft or published revision with authoring paused for that capture. Keep the original map files and artifacts in their existing store. Record the map identity, revision and file digests.
2. In a new disposable directory create the H2 source database and a source map. Record the UUID assigned to the legacy map ID. Inventory the map's path points and links, keeping their UUIDs, coordinates, endpoint order and direction. Inventory the supported destination objects, keeping their target geometry, facing, tolerances and named-location label keys. Record one stable UUID per destination object.
3. Resolve each legacy destination binding's geometry key against the captured destination objects. Use the meeting area for the meeting destination. Record a single resolved destination object and its approved point relationships, with stable UUIDs for the relationships. Preserve explicit policies and originally missing point identities. If an old point's identity or an ambiguous destination cannot be reconstructed from the source records, stop that trial and record the unresolved input. The current repository has no unresolved-legacy-binding import path.
4. Use the typed repository API to write the supported data to the trial database. Load destinations and points before their relationships if the trial needs more than one bounded edit. An existing point identity can be tombstoned after its approach is recorded when recreating a known deleted point from historical values. Keep the source record inventory and operation receipts so the generated trial can be checked or recreated.
5. Reopen the trial, pin its final revision and compare paged values, target geometry, point identities, link directions, policies and broken approaches with the inventory. A trial produced with this procedure holds navigation source records. Move the complete map settings, templates and checked artifacts through the host migration procedure.

Use the offline staging and activation commands for a host migration. They recheck the legacy inputs, register the checked releases, and write a durable selector after the staged database reopens successfully. [Legacy migration and recovery](administrative-commands.md#migrate-legacy-maps-to-h2)

## Portable navigation source

Stop the server that owns the source database before running the offline tool. Pass the H2 database directory and source map UUID. Use `published` to export the revision named by the committed publication and record the publication operation UUID. Use a retained revision ordinal to export another snapshot.

```sh
nix develop -c ./gradlew sourcePackage --args='export SOURCE_DATABASE MAP_UUID published roads.ndjson'
nix develop -c ./gradlew sourcePackage --args='import roads.ndjson NEW_GENERATION_DIRECTORY'
```

`veiled-path-source-v1` is a UTF-8 JSON lines format. The header identifies the source map, revision and optional publication operation. Rows follow in this order: tombstones, points, links, destinations, policies and approaches. Each section follows repository paging order. Policies on deleted destinations precede policies on live destinations. The final record gives the row count and the SHA-256 of the header and rows, including their line endings.

Import writes bounded batches into a new generation directory. It preserves the source map UUID, revision ordinal, destination IDs, policies, approach IDs and deleted identities. It compares current and pinned reads after reopening H2 before publishing the directory. `source-package-verification.json` records the package manifest and the local engine and schema. This generation contains the selected snapshot. Keep the original store for earlier revisions, operation receipts and private host data.

The source package covers navigation authoring records. Published releases use the map package archive for playable definitions, compiled assets and world files. The legacy `stagePathSource` workflow still handles map files and reports unresolved geometry-key bindings for manual repair. The source package import does not update the live storage selector.

## Source link coverage

The editor reads source crossings by cell before compilation. H2 stores each link in at most eight tiles at one scale. The tile size grows with the extent of the link. Reads use bounded identity pages at each scale, resolve endpoints at the requested revision and check that the segment intersects the cell. Moving an endpoint replaces current coverage in the edit transaction. Pinned reads use append-only membership and resolve the link and both endpoints at the pinned revision.

In a dense source window, hold Control and scroll up in the path editor to load the next page of points and links. Hold Control and scroll down to return to the first page. After an edit in the same session, the editor reads that page again at the new source revision.

To check crossings in an authored draft, stand near the middle of a long link with both endpoints outside the editor's view. The visible segment should appear in Link mode. If the draft has enough links in that cell to fill a page, use Control+scroll to reach a later page. Delete a crossing there and check that the editor stays on that page and the crossing disappears. The focused client GameTest is `net.methanium.veiled.client.editor.PathCrossingClientGameTest`.

The coverage tables and tile sizes are part of the checked H2 schema. An earlier database fails the schema check. For a legacy-backed map with no newer H2 edits, stage the legacy input again with the updated build. For H2-authored data, stop the writer, use its matching earlier build to export each required draft or published revision with `sourcePackage`, and import each required snapshot into a fresh directory with the updated build. Compare the imported snapshots before any cutover. Import rebuilds coverage and preserves stable IDs for the exported snapshot. Earlier revisions, receipts, publication and world assets, private host data and the live selector need their own preservation or migration. Keep the old generation available to its original build until that work is complete. Update the game server and editor client together for the new source-window protocol.

## Recreate a trial database from H2 2.5.252

1. Pause writes to the trial. Use the earlier Veiled build with H2 2.5.252 to pin the trial revision and export its source records. Record the maps and revisions covered by the export. Collect the identities, geometry and relationships listed above, including the historical values of deleted points that still have approaches. Keep the old trial available for comparison.
2. Create a source database in a new empty directory with the current build. Recreate the source maps and replay the exported data through the typed repository API as above. The new database assigns revision ordinals and operation receipts during replay. Keep any old history and receipts you need with the original trial.
3. Close and reopen the new database, pin each recreated draft and compare it to the export before using it. Use the original trial directory only with its original engine.

## Trial publication, collection and restore

`H2SourceDatabase.publications()` exposes the H2 publication repository. Editor publication for a selected map checks that the map metadata and pinned H2 source agree on destination identities, geometry and presentation. The pin supplies roads, points and approach policies. The navigation worker opens the captured H2 revision and reads bounded pages through physical sampling, road compilation and validation. It releases the pin after its last source read. The editor adopts the validated definition, world snapshot and artifacts after the head commits. Startup validates the selected map catalogue against its activation record and reads the checked publication head. Backup and restore are available through the repository API.

The offline `prepareNativeMigration` task can inspect a stopped source root through its strict opener. Its `prepare` command records the exact predecessor database and selector digests, engine identity and imported maps. The intent blocks startup and legacy activation. Use `activate <root> <operation-uuid>` to copy and verify the registered same-driver source-v1 database in a new generation. The new generation adds versioned migration metadata and keeps the predecessor intact. Retrying the same UUID resumes the activation. Use `cancel <root> <operation-uuid>` before the target is sealed while the source and selector still match. Driver upgrades and separate profile or recap migrations require their own adapters.

1. Capture the source revision and world identity. Begin the publication with an authenticated actor, stable operation ID, expected published head and the required artifact contracts. Select historical policy explicitly when publishing an older revision.
2. Pass each compiled output through its validator. The repository copies it to an owned file, forces it and verifies the bytes against the validator result. It records the pending reference before installing the content-addressed object. Installation uses a same-filesystem hard link and forces the object directory. The filesystem must support hard links, atomic rename and directory fsync.
3. Publish using the original intent. A pending result keeps the earlier head and source pin. Complete the missing outputs or cancel after the compiler and file workers have finished. Cancellation and conflicts release the pending references. If the final commit acknowledgement is lost, look up the outcome using the same operation ID and intent after the original worker settles. Restart recovery can repeat that publication call against the original intent. The committed manifest persists if its original owner has closed.
4. Read a checked manifest before adopting a release and keep each runtime blob stream open for its full reader lifetime. A failed byte check leaves the head and manifest in place with availability evidence. Recover the exact bytes from a verified backup before adopting that release.

The editor, clone, preview and match start use the selected native publication UUID. The repository admits a lease under the publication monitor before it hashes artifacts. Materialization retains that lease, and each open artifact stream retains its blob for the life of the stream. Installed packages use the installed-package registry's lease.

Publication retirement is disabled. A retirement claim must share the publication admission monitor and preserve the source root while any publication lease is active. Artifact registration acquires the blob-reference monitor before locking the source map row. Keep that order and hash or copy artifact files outside both monitors and the map-row transaction.

Native navigation uses format 13 and validator 6. Formats 9 through 13 hash the object UUID and captured containment geometry for each destination. Formats 10 through 13 can store reverse road routing hints. Formats 11 through 13 store a bounded directed physical routing summary. Validation recomputes the summary from authenticated physical pages and checks its bytes. Format 13 identifies the v6 movement profile. Earlier sharded artifacts keep their v5 profile. Formats 10 through 12 retain validator 6. Format 9 retains validator 5. Format 8 keeps its geometry-only destination contract and validator 4. Selected editor publications record a digest over pinned rows. Their compilation fingerprint includes the H2 map and revision. Match startup validates the committed source revision and the exact bytes in the receipt. Private-host exports carry the canonical source and receipt in the pinned readiness profile. Existing playable archives keep their original profile and artifact bytes.

A native publication fork copies live canonical rows from the selected revision in durable batches. The target preserves row IDs and publishes its source and draft metadata after its terrain is durable. A metadata-only publication can reuse verified terrain and compiled bytes when its source, world and artifact dependencies match. It writes a fresh definition and new publication-bound receipts.

`/veiled debug performance source-retention` reads one observation page at a time. A sweep visits publication records, source revisions, historical values and blob references. Reports include reasons such as active readers, retained heads and recovery ownership.

Source retention runs in observation-only mode while the repository is open and stops admitting observations at shutdown. The age and revision-count thresholds identify observations for inspection. Collection requires a retention policy and verified ownership for every use of historical data.

| Source or publication owner | Ownership and remaining verification |
| --- | --- |
| Draft head | `retire` locks the map and checks its current head before updating the revision. Current editor window reads check the expected head before and after each query. |
| Source views | Current and historical views pin their revision under the same repository monitor as `retire`. Storage shutdown drains writes and waits for admitted pins to close before closing the database. |
| Pending and committed publications | A pending intent records `PUBLICATION_INTENT` with its publication ID. The commit transaction replaces that root with `PUBLICATION`, publishes the manifest and moves the head. Cancelling an intent releases its source root and artifact references. These transactions write the durable roots directly. The generic `PUBLISHED` source-root kind has no production callers. Committed roots also protect older publications. Retirement would have to honor active publication leases, rollback, and other consumers of older publications. |
| Native draft recovery | The checkpoint seals its staging evidence and persists a `RECOVERY` root before advancing the journal. Ordinary cleanup releases the root. When settlement is uncertain, startup recovery resolves the receipt and releases the root. An older journal from before this ordering may need reconciliation. |
| Fork recovery | A fork stores its request on disk and leases the selected publication and source during the copy. A reopened fork relies on the committed publication root and its artifacts. Any future publication retirement policy must account for durable fork requests. |
| Undo and export | Editor document history retains its in-memory state and cartography backing. Native export leases the publication and pins the historical source while reading canonical rows. The `UNDO` and `EXPORT` source-root kinds have no production callers. Confirm all retained editor and export paths before enabling collection. |
| Shared publication blobs | Every pending or committed artifact reference, explicit blob root, photograph row and active stream protects its blob. Cancelling one intent removes only that intent's artifact references. The blob claim checks all remaining references. |

| Storage | What retains it |
| --- | --- |
| Source database, named drafts and editable terrain | Draft heads, published revisions, pinned source readers and pending publication intents |
| Publication objects and photograph objects | Database references, active readers and backup work |
| Installed packages and panorama media | Saved room selections, authored map references, undo history and open leases |
| Catalogue generations and their package, preview and media objects | The active generation, the generation currently served by the relay and offline recovery |
| Profile state, audit logs and journals | The room or match that owns the record and its recovery policy |
| Runtime dimensions, compiler staging and cartography spools | Live workers, attached editors, matches and any unsettled cleanup or publication |

Use the source-retention report to inspect candidate revisions and objects before changing retention policy. A candidate may still be needed for recovery. Retire catalogue generations only through the offline procedure in the private hosting guide.

The publication-blob collector works in digest order with a bounded page allowance. Restart its scan at the beginning on the next sweep. Database references and open readers prevent a claim. A claimed object is ineligible for new references and readers until interrupted collection finishes or a caller reinstalls it after collection. Keep loose files for a quiescent audit with the repository and its workers stopped. The collector operates on registered objects and stops at its configured allowance.

Run backup and restore on workers. Backup uses H2 `BACKUP TO` and records the reachable blob metadata while reference changes and collection are paused. It pins that set while copying and hashing the files. An incomplete snapshot can have files in its destination. Restore requires an empty isolated directory, matches the archived reachability manifest against the restored database and verifies every copied blob before publishing the owner marker. Use a separately verified deployment procedure to switch the active owner.

For a trial database created before the publication tables were added, use the earlier matching build to inventory the draft and retained source and replay them into a new directory with the current build. Revalidate and install existing artifacts from their original files using the intended source and world identity, then publish through the H2 repository. The earlier store remains available for data that has yet to be converted. The H2 owner check rejects a schema with an earlier migration digest.
