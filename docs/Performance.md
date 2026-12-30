# Performance diagnostics

Veiled records bounded, process-owned timing histograms. Failed startup and match shutdown do not erase them. Durations use a monotonic clock and exports contain nanoseconds. Histogram percentiles report bucket upper bounds, not exact samples.

Administrator commands:

```text
/veiled debug performance summary
/veiled debug performance startup
/veiled debug performance acoustics
/veiled debug performance navigation
/veiled debug performance tracing true
/veiled debug performance export
/veiled debug performance reset
```

Exports run on `Veiled-Artifact-IO` and appear in `debug/veiled/performance/`. They contain separate execution, queue-wait, and wall-clock histograms, bounded startup traces, per-revision publication reports, counters, and current gauges. Aggregate totals from overlapping operations must not be added together as an overall elapsed duration. A zero count means that timing domain has no observations.

On a separate Minecraft client, use `/veiled-client-performance reset` before a routing workload and `/veiled-client-performance export` afterward. Client reports go to `debug/veiled/performance-client/` on the artifact worker and use the same benchmark format. Dedicated-server exports cannot contain the clients' local route-search timings. Integrated servers share the process registry with their client.

For paged guidance, `NAVIGATION_FIRST_ROUTE` measures the time from the first plan to route handoff to the renderer. `NAVIGATION_FIRST_DRAW` ends at the first submitted route-surface draw. Both include time spent switching to a physical fallback. Road and physical search slices record queue wait, worker execution, and time until the result reaches the client. Road attachment, query, passage validation, and window construction have separate worker timings. Road and physical page timings start when the client requests a page and end when it installs the decoded result. Requests can overlap. Page counts, transfer retries, and physical fallbacks appear in the counters.

`NAVIGATION_SEARCH_RESUBMIT_WAIT` measures the gap between applying an unfinished initial-route search slice and submitting its next slice when the required pages are already ready. If the search is blocked on pages, `NAVIGATION_DEPENDENCY_WAIT` measures that interval through the resubmission tick. `NAVIGATION_REJOIN_RESUBMIT_WAIT` measures the same scheduling gap for local A* repairs. These metrics exclude background reverse preparation and the intentional delay before fetching a later route window.

`NAVIGATION_ROAD_DEPENDENCY_WAIT` and `NAVIGATION_PHYSICAL_DEPENDENCY_WAIT` break down the initial-route dependency waits by asset type. `NAVIGATION_SEARCH_RESULT_WAIT` covers the interval between a worker finishing a slice and the client applying its result. Client navigation debug traces include cumulative counts and nanoseconds for each request's completed slices, queueing, search work, result delivery, and resubmissions. The trace also records the planner stage, attachment, outcome, and route validation guarantee.

`NAVIGATION_ROUTE_DRAW_WAIT` measures the interval from accepting a route or repair to its first submitted draw. It includes render preparation and the wait for a frame. `NAVIGATION_FIRST_DRAW` and `NAVIGATION_REJOIN_DRAW` still measure end-to-end latency for their respective route attempts. A route retired before its first draw contributes no draw sample.

`SERVER_TICK` measures the interval between Veiled's Fabric start-tick and end-tick callbacks, including Minecraft simulation and Veiled's tick work. It excludes inter-tick sleep and callbacks outside that interval. Use spark/JFR for complete server MSPT attribution. `SERVER_VEILED_TICK` measures Veiled's end-tick callback only. `SERVER_QUEUED_TASKS` measures Veiled's start-tick task queue. `NETWORK_PAYLOAD_SEND` measures packet enqueue calls, not delivery latency.

`NETWORK_PAYLOAD_ENCODE` measures public/private view serialization. The corresponding byte counters measure the codec's uncompressed payload bytes, excluding packet framing and transport compression.

Detailed tracing defaults to false. Cheap aggregate recording remains enabled. At most 32 completed startup traces are retained, with at most 256 spans each, and at most 32 compilation reports. Reports exclude participant identities and roles. Publication reports include administrator-facing optional compiler diagnostics. Match IDs identify traces without identifying participants.

## Configuration

The following settings live in `config/veiled/world.properties`:

| Property | Default | Meaning |
| --- | --- | --- |
| `performanceDetailedTracing` | `false` | Retain individual startup spans |
| `navigationGraphSharing` | `true` | Transfer the published physical navigation graph to match participants |
| `navigationPublicationMode` | `REQUIRED` | `REQUIRED` blocks publication on graph failures. `OPTIONAL` reports classified graph failures and publishes valid acoustics without guidance. `DISABLED` skips graph compilation. Cancellation and infrastructure failures always fail publication. |
| `geometryCacheSections` | `1024` | Maximum detached palettes retained per editor, including maps larger than the limit. This bounds entries, not heap bytes. |
| `acousticSearchMode` | `ASYNCHRONOUS_INDEXED` | Run field searches on bounded workers. Set `SYNCHRONOUS_INDEXED` to search on the server thread. |
| `preparationOutstandingChunks` | `8` | Maximum outstanding requests per preparation lease |
| `preparationParticipantsPerTick` | `2` | Maximum participant initialization or release operations started per tick |
| `preparationParticipantNanosPerTick` | `2000000` | Stop starting further participants after this execution budget |
| `preparationBorderBlocksPerTick` | `128` | Maximum room-border positions examined per cleanup tick |
| `preparationBorderNanosPerTick` | `2000000` | Room-border cleanup execution budget |
| `preparationPortalUnitsPerTick` | `32` | Maximum entrance captures, portal repairs or wedge inspections per tick |
| `preparationPortalNanosPerTick` | `2000000` | Stop starting further portal work after this execution budget |
| `geometryWorkers` | `auto` | Uses half the processors visible to the JVM at server startup, rounded down with a minimum of one worker |
| `geometryQueueCapacity` | `auto` | Uses twice the worker count, with a minimum of 16 and maximum of 4,096 queued tasks |
| `preparationCreateWorldMillis` | `120000` | Match startup runtime creation stall allowance |
| `preparationChunkLoadMillis` | `120000` | Required-chunk loading stall allowance |
| `preparationAcousticMillis` | `600000` | Editor section capture stall allowance |
| `preparationSessionMillis` | `60000` | Match startup stall allowance for participant initialization, client readiness, border cleanup, portal validation, and voice handoff |

Legacy `preparation*Ticks` properties are read as milliseconds at 50 ms per configured tick if the corresponding `Millis` property is absent. Preparation stalls use monotonic elapsed time. Gameplay phase deadlines remain tick-based.

Existing numeric geometry settings remain explicit overrides. Set both properties to `auto` or remove both to use automatic sizing. Compilation uses up to one worker per section, subject to the worker and queue limits. The shared artifact I/O queue grows with the partition limit to accommodate the workers' write continuations.

The acoustic capture allowance is shared across all publications owned by the world host. `acousticScanCellsPerTick` rounds up to whole 4096-cell sections. The first job rotates each tick, and worker completion polling runs independently of the capture allowance. Recent server tick headroom caps the time allowance. The artifact I/O worker encodes detached capture batches. Shared batch credits apply backpressure before the next palette copy. `FAST_BLOCKING` is an explicit development benchmark mode.

An editor's prior palette capture retains a deterministic subset up to `geometryCacheSections`, favoring retained sections and recording explicit reuse accesses. A large capture no longer discards the entire cache. Block and block-entity writes invalidate neighboring sections; unlocated writes invalidate the full capture. Bounds changes prevent reuse. Datapack reload invalidates editor compilation caches. A complete physical capture remains reusable even if compilation fails. Partial/cancelled captures never replace it. Editor release clears retained palettes. Capture progress includes both copied and reused sections. Classification and room construction still run in full on detached input. Disk-backed geometry caching remains a measured follow-up, not a publication dependency.

Published topology retention follows the world host's artifact budget. Active acoustic fields remain available to routing independently of the 32 MiB estimated budget for optional fields. Registered door changes revoke affected permissions before mutation. A bounded reconciliation scan recovers missed changes and checks chunk availability.

`PORTAL_REPAIR_UNITS_EXAMINED` counts entrance and wedge repair inspections. `PORTAL_REPAIR_UNITS_CHANGED` counts inspections that changed at least one block.

Retired runtime artifacts leave cache lookup immediately. Their retained bytes stay charged until the last lease closes and disposal succeeds. The world host submits disposal in batches of up to 16 to the dedicated worker, which has 64 queue slots. Admission rejections and failed closes retain their obligations for retry. Shutdown drains the disposal worker after artifact result delivery and borrower release.

`RUNTIME_SNAPSHOT_FLUSH` measures owner-thread preparation slices, `RUNTIME_SNAPSHOT_SAVE` measures the native snapshot save, and `TEMPLATE_FLUSH` records total elapsed time. `RUNTIME_EXPLICIT_SAVE` measures direct saves, and `RUNTIME_LEVEL_CLOSE` measures the native level close. The save and close calls can exceed a slice's time allowance. Artifact stages record queue wait, execution, and elapsed time through worker exit. Compare reads during an editor publication with reads against the same revision and cache state before choosing whether to split their shared worker.

Acoustic membership preparation probes up to 32 required coordinates and reconciles up to 32 pending chunk keys per advance. Once the scene is active, each runtime advance can use up to 32 of its 64 membership checks for background discovery. Traversal denies access through chunks whose membership has yet to be confirmed.

## Startup policy

The initial-position barrier allows runtime component preparation and participant initialization. Activation waits for phase destinations, owned entrance chunks derived from the artifact, and connected-client acknowledgements. Background play-area chunks may still be loading. A runtime-owned registry takes over their preparation at activation and releases tickets on completion or shutdown. Cancellation stops new queue requests before releasing tickets; late callbacks cannot acquire more. Background failures after activation are logged and counted without rolling back the active match. Legacy templates may still need bounded whole-area marker cleanup before initialization.

Rules and seat assignments prepare once, in deterministic order. Minecraft participant initialization runs in batches. Each connected participant must acknowledge its expected runtime dimension and house chunk using the current server-issued token. Duplicate and stale acknowledgements do not advance readiness. Disconnected roster members keep their assigned roles and can rejoin; they do not prevent activation while offline. Reconnection invalidates their previous acknowledgement and reinitializes their Minecraft state.

The pending session is not exposed as the active match. Its simulation and ordinary match voice routing remain closed. The initial-night clock starts during activation, after readiness. Timeout and cancellation use the existing failed-start cleanup path.

## Rule resolution

The Minecraft rule resolver stops starting budgeted work when it has spent 5 ms of owner time in a tick. Set the JVM property `veiled.resolution.nanosPerTick` to change the allowance or to zero to disable elapsed-time checks. A callback can run past the allowance. `RULE_PUMP_OVERRUN` counts those crossings, and `RULE_RESOLUTION` records slice duration.

Player-list domains retain the ordered eligible players and reconstruct combinations by ordinal. Their page cache holds at most four pages of 128 values. Selection reserves a random draw until the resolver has read the value and checked the current domain and recipient. Counts through `Integer.MAX_VALUE` use Java's existing bounded draw, including singleton domains. Larger counts use version 1 byte rejection sampling.

Minecraft spills enumerated candidate sets above 128 values to private temporary files under `java.io.tmpdir`. Each page is capped at 4 MiB of encoded data. The rule resolver polls page work and adopts results on the owner thread. Borrowed information can project values as they are read. Copied information keeps the first occurrence of each value in the original order.

No data migration is required. Make sure the JVM temporary directory is writable and has space for active candidate files. If a process exits abruptly, remove abandoned `veiled-information-*` directories after verifying that no running Veiled process owns them. Large archive facts still use the existing archive writer.

Content providers with growing candidate searches can stream ordered values through `DomainInputs.beginVisit`. Keep the visitor's continuation pending until it completes. For rule callbacks that scan players or history, use `AbilityEffect.Resumable` and keep random decisions at the existing commitment point. Final role replacement and death publication still commit together.

## Reproducible measurements

For each workload, reset counters immediately before running it. Export after completion. Repeat with the same map revision, population, simulation distance, view distance, JVM arguments, and configuration. Keep cold and warm cache runs separate. Do not infer performance from an empty server.

The physical navigation benchmark runs in the Minecraft client against an integrated server. It compiles 16 blocks of flat stone, a 36-block course with gaps, 50 blocks of alternating heights, and 80 blocks of slabs from pinned map source. It measures first route acceptance and draw with whole-map preload disabled. Run it from the Java 25 dev shell with an active graphical session.

```bash
VEILED_BENCHMARK_PHYSICAL_NAVIGATION=1 ./gradlew --dependency-verification=strict runClientGameTest \
  -PclientGameTestClasses=net.methanium.veiled.spatial.PagedNavigationClientGameTest
```

The `Physical navigation` log lines report each artifact's content hash, time to compile and open the artifact, page requests, client search and draw timings, and how many course sections are compiled and visible when the first route draw is observed. Each course runs with classic transparency at four chunks and improved transparency at ten chunks. The test verifies that the route reaches the selected location and that the destination marker draws when the player approaches it.

The comparison utility stores environment metadata beside an exported report:

```bash
python scripts/performance-benchmark.py record \
  --report debug/veiled/performance/performance-example.json \
  --output /tmp/opencode/pueblo-cold-01.json \
  --workload match-startup --map Pueblo --revision 7 --participants 16 \
  --cache cold --simulation-distance 10 --view-distance 10 \
  --minecraft 26.3 --veiled 1.0.0

python scripts/performance-benchmark.py compare /tmp/opencode/pueblo-cold-*.json
```

Record publication, small-edit publication, cold and warm startup, populated free day, return home, voting, and shutdown separately. The utility labels repeated run totals separately from pooled operation histograms. It reports per-operation percentile upper bounds for execution, queue wait, and wall latency, plus publication sizes, capture reuse, counters and gauges. Startup traces retain the runtime creation, initial readiness, artifact readiness, participant teleport, client acknowledgement and activation stages. `CHUNK_BACKGROUND_PREPARE` is separate from the client-readiness barrier. `MAP_PUBLICATION` measures the full editor save request; direct committer calls report only their transaction duration. JFR is still needed to attribute CPU and allocations to call stacks. The peak-heap gauge sums the JVM heap pools' peak usage and is a process-lifetime estimate, not a per-workload allocation measurement.

```text
/spark profiler start --thread *
/spark profiler stop --save-to-file
/spark profiler start --alloc --thread *
/spark profiler stop --save-to-file
```

```bash
jcmd <server-pid> JFR.start name=veiled settings=profile duration=120s filename=veiled.jfr
```

Look for `veiled.PerformanceStage` events alongside thread samples and GC pauses. Worker execution, queue waiting, and server-thread continuation delay are different causes of a slow startup.

World simulation settings are deployment choices. Test simulation distance and view distance separately. Do not disable redstone, entities, scheduled updates, or random ticks without checking the map's requirements.

### Navigation guidance baseline

Recorded on 30 December 2026 at commit `945da04d`, before the change that removes page downloads and the client search. The scripts measure guidance with a dedicated server and real clients on one machine: Ryzen 7 5700X, RX 9070 XT, Mesa 26.3.2, 31 GiB RAM, Nix JDK 25. Clients render at 1280 × 720 in headless Weston, with shaders off and both distances at 10. One-player runs are capped at 120 fps and six-player runs at 60 fps.

The map is Pueblo metadata revision 69 (artifact revision 65), cloned to `pueblo-baseline` and published twice with the current compiler. Matches use revision 2 of the clone. `scripts/navigation-baseline/plans.json` pins each player's start and house. The meeting area is centred on (-1.67, 74, -2.00) with radius 15. Players start inside their assigned house, and `RETURN_HOME` leads from the centre of the meeting area back to it.

| `--starts` | House | Position | Straight-line distance |
| ---: | ---: | --- | ---: |
| 0 | 9 | 11.98, 65, -131.06 | 130 blocks |
| 1 | 15 | 27.96, 64, 83.51 | 91 blocks |
| 2 | 3 | 40.16, 91, 48.41 | 68 blocks |
| 3 | 17 | -31.85, 83, 48.13 | 59 blocks |
| 4 | 14 | 8.64, 82, -62.72 | 62 blocks |
| 5 | 0 | 28.42, 81, -10.19 | 32 blocks |

Copy `config/veiled/maps/<map>` and the map's `veiled-worlds` entries into `build/navigation-baseline/run/server`, then run from the dev shell. `weston` must be on the path. Pass `--java` a JDK built against the host's glibc if the pinned one cannot load the graphics driver.

```bash
for task in runServer runClient; do
  bash ./gradlew --init-script scripts/navigation-baseline/launch.gradle $task
done
node scripts/navigation-baseline.mjs publish --map pueblo
node scripts/navigation-baseline.mjs run --map pueblo-baseline --starts 5,4,2,1 --fps 120
node scripts/navigation-baseline.mjs run --map pueblo-baseline --players 6 --wait 180 --fps 60
```

Cold means the first guidance in a new match. Warm repeats the same trip in the next round of that match. "Pages" is `NAVIGATION_DEPENDENCY_WAIT` with its count, "search" is worker time in search slices, and "pickup" is `NAVIGATION_SEARCH_RESULT_WAIT`, the time finished slices wait for the client. `NAVIGATION_SEARCH_RESUBMIT_WAIT` stayed below 30 ms in every run. Times are in seconds, from one match per row.

| One player, cold | First route | First draw | Pages | Search | Pickup | Draw wait | Download | Warm first draw |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `MEETING`, house 0 | 1.73 | 1.79 | 1.11 (27) | 0.17 | 0.36 | 0.05 | 1.1 MiB | 0.17 |
| `MEETING`, house 14 | 6.04 | 6.06 | 4.34 (109) | 0.41 | 1.24 | 0.02 | 4.6 MiB | 3.24 |
| `MEETING`, house 3 | 9.54 | 9.56 | 6.79 (179) | 0.64 | 2.02 | 0.02 | 7.8 MiB | 1.40 |
| `MEETING`, house 15 | 11.24 | 11.25 | 8.08 (214) | 0.71 | 2.43 | 0.01 | 9.2 MiB | 9.25 |
| `MEETING`, house 9 | none in 120 | none | 59.36 (1,500) | 31.79 | 38.12 | | 47.5 MiB | not run |
| `RETURN_HOME`, house 0 | 4.68 | 4.72 | 3.20 (82) | 0.43 | 0.95 | 0.04 | 4.1 MiB | 0.67 |
| `RETURN_HOME`, house 14 | 14.74 | 14.76 | 10.67 (272) | 1.05 | 2.87 | 0.03 | 13.2 MiB | 1.95 |
| `RETURN_HOME`, house 3 | 124.64 | 124.68 | 42.73 (1,086) | 39.58 | 41.43 | 0.04 | 35.4 MiB | 124.68 |
| `RETURN_HOME`, house 15 | none in 120 | none | 49.24 (1,207) | 37.78 | 42.47 | | 39.8 MiB | none in 120 |

| Six players entering `MEETING` together, cold | First route | First draw | Pages | Search | Pickup | Draw wait | Download |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| House 0 | 3.98 | 4.06 | 2.95 (24) | 0.14 | 0.82 | 0.07 | 1.0 MiB |
| House 14 | 11.25 | 11.29 | 7.32 (118) | 0.47 | 3.33 | 0.04 | 4.6 MiB |
| House 17 | 14.72 | 14.77 | 11.13 (111) | 0.42 | 3.03 | 0.04 | 4.5 MiB |
| House 3 | 17.62 | 17.68 | 11.55 (191) | 0.72 | 5.19 | 0.06 | 8.2 MiB |
| House 15 | 26.10 | 26.14 | 18.52 (235) | 0.88 | 6.50 | 0.04 | 9.7 MiB |
| House 9 | none in 180 | none | 106.39 (1,194) | 17.76 | 65.08 | | 39.3 MiB |

Waiting for pages takes most of the time whenever a route appears within the map's 30-second positioning limit: 64 to 76 percent of the time to first route. Searching takes 3 to 10 percent and pickup accounts for almost all of the rest. On the one-player trips that ran for two minutes, search and pickup together took longer than page waits. With six players, page waits stayed ahead. Some warm trips downloaded pages again.

| Other measurement | Result |
| --- | --- |
| New path after moving a player along the shown one | First draw in 0.18 to 0.41 s, four samples |
| Rejoining after walking off the path | Drawn in 9 to 24 ms. Three of eight walks triggered it, and one of those also needed a new route, accepted after 0.44 s |
| Client frame interval, one player | 8.3 ms median with and without guidance. 99th percentile up to 12.9 ms with it and 11.8 ms without, longest 50 ms |
| Client frame interval, six players | 16.6 ms median with and without guidance. 99th percentile 19.2 and 19.0 ms, longest 70 and 26 ms |
| Server tick, one player | Mean 2.7 to 5.7 ms with guidance and 2.6 to 6.2 ms without. Longest 101 ms with it and 123 ms without |
| Server tick, six players | Mean 5.5 ms with guidance and 6.4 ms without. Longest 51 and 11 ms |
| Navigation file | 445,489,490 bytes in the current format. The file published with revision 65 is 17,230,217 bytes |
| Publish time | 582 s first, 592 s repeated. Navigation compilation took 553 and 563 s of that |
| Match loading, start command to match world | 160 to 196 s |

Still to record: six players entering `RETURN_HOME` together, solo runs from houses 17 and 9 with a longer limit, repeats of each cold trip, and a map with authored roads. The machine went offline during the six-player run.

## Verification

```bash
nix develop -c bash ./gradlew verifyVeiled
```

On a headless Linux host, provide a virtual display for the client suite:

```bash
, xvfb-run -a nix develop -c bash ./gradlew verifyVeiled
```

## Cartography and boundary rendering

Historical cartography wire v2 transfers a complete admitted snapshot. The sender encodes it into temporary storage. The receiver verifies the hash and the document semantics, then keeps frame offsets, stable IDs, and tile coordinates for independent content reads. Each accepted document budgets an estimated 512 KiB for cached decoded records. Disk storage, decoded records, and uploaded textures have separate lifetimes.

File-store map and draft metadata reference a hashed cartography archive. Its stored offsets allow tile and overlay reads without initializing a second document. Position-based page selection reads spatial index nodes and resolves exact region footprints when needed. The connections sidebar requests bounded windows from the archive index. Final editor publication runs cartography validation on a worker and checks the captured revision again before accepting the result. File-store saves and immutable publications still rewrite the archive. H2 named-draft checkpoints store raster stripes of up to 16 tiles and overlay blocks of up to 32 records. They reuse unchanged block BLOBs. On reopen they verify and spool every referenced BLOB before decoding individual records.

The editor requests visible raster tiles by address and detail level. Native color sampling reads one addressed tile. Exact tools spool encoded tiles into a temporary indexed file under the existing 4 MiB read limit. A worker holds its file lease through cancellation. Fill bounds decoded tile residency, and crop and resize confirmation count pixels without constructing the transformed raster. Label and link drawing use viewport windows. Inspectors fetch selected objects by ID, and the links screen keeps a graph summary and one search window. The server keeps matching link ordinals in a bitmap and reads only the requested link rows after the first search. The Regions inspector loads one logical page on demand. A position query can test a proposed region edit against the existing indexes without rebuilding the document. Modern mutations validate the changed data and use bounded commands and checkpoint rows.

Match, public lobby, compiled preview, selected-upcoming, and published catalogue viewers receive page metadata first. They request raster detail and viewport overlays and reject replies from older view generations. Archive format 2 stores raster detail tiles and bounds for groups of 32 overlay rows. The overlay worker skips groups outside the query, examines up to 128 candidates per request, and returns a continuation in authored order. Older archives and resident drafts calculate detail samples when asked. Selected-upcoming and published-catalogue workers hold their installed package leases until they finish reading. For a streamed remote preview the game server verifies the relay blocks it needs for those reads. Older releases use the historical wire v2 preview.

The viewer limits each raster window to 2,048 candidates. It uses native tiles at scale 0.5 or higher when the window fits, and samples lower detail on the render worker otherwise. Raster reads are cached up to 16 MiB and 4,096 entries. Native and GPU texture retention share a 32 MiB limit and prepare at most 12 textures per frame. The label index supplies up to 512 candidates per frame. Width measurement caches include the font, language, and style, and the renderer caps both new measurements and final text work.

Boundary wire v2 still installs the admitted collision plan before the client can use it for movement. For drawing, the client indexes the source contours and clips nearby walls on a worker. It retains one padded viewport window for the current plan. A changed plan invalidates that window and any queued result.

## Navigation and template publication

Publication discovers support heights in detached section geometry. Each compilation window includes the neighboring sections required by its movement rules and emits bounded navigation pages. Primitive half-block column keys retain deduplicated heights. Exact destination columns remain separate, so off-lattice positions cannot alias ordinary samples. Shape queries use a snapshot-backed `BlockGetter`, never a live server world. The fixed movement profile is a standing 0.6 by 1.8 player. Unknown block-entity collision is treated as an obstruction and unsafe support. Nodes retain height, directed edges retain their passage waypoints and door references, and the compiler still validates standing positions and directed passages with `WalkabilityEvaluator`. Reports include publication wall time and the recorded navigation artifact size.

Native H2 publication writes sharded navigation format 13. Its v6 movement profile considers sparse directed jump candidates and validates their passages before emitting edges. Destination and approach lookups use the pinned object UUID and containment geometry, so overlapping objects keep independent entries in the index and compiled previews. Formats 10 through 13 compute reverse shortest road costs for networks of up to 1,024 markers, 8,192 roads, 8,192 approaches, and 64 destinations. The client uses these costs and checks live access. Formats 11 through 13 store a 4 KiB directed physical routing summary. Cells start at 16 by 16 blocks horizontally and 4 blocks vertically, then coarsen to fit the summary. Zero movement cost within each cell and minimum crossing costs keep its coarse estimates optimistic. Earlier navigation formats retain their encoded movement profile and compatibility rules. Paged acoustic publication writes format 12. Dense acoustic format 11 remains readable. Live navigation contexts retain metadata and a lease on the published source. Encoding, reads, and validation run on owned workers.

Primary lobby release format 8 resolves the exact H2 publication and stages its files on disk. Its manifest references an authenticated inventory with checked 64-bit counts. The retained copy streams those pages and checks sealed hashes before adopting terrain. Runtime navigation uses the portable source and receipt. Cartography sends page metadata first and reads raster and detail on demand from the retained archive. Artifact reads and transfer workers hold bundle leases until they finish. Interrupted copies resume against the release recorded in their copy journal. Historical releases keep their original manifest and inventory formats.

Paged acoustic and navigation jobs can compile the same frozen capture concurrently. Each keeps the existing page order and validators. The owner collects both results after the workers finish, then rechecks the editor revision before transfer to publication. The save log records one operation ID with dependency spans for capture, compile, publication, receipt verification, and metadata adoption. Capture summaries include owner time, inspected sections, palette reuse, encoded bytes, and capture writer wait. Compare terminal save elapsed time between cold and warm runs, since compile spans can overlap.

A local Minecraft 26.3 server GameTest on a Ryzen 7 5700X, Nix JDK 25, and ext4 published the same H2 source revision and editor world three times. The map was a 15 × 15 platform with one enclosed house and a door, four destinations, two path points, and one bidirectional link. The first save began after source setup and a draft checkpoint, with an empty section cache.

| Measurement | First publication | Repeat 1 | Repeat 2 |
| --- | ---: | ---: | ---: |
| Total publication | 8.29 s | 3.07 s | 2.93 s |
| Section palettes copied / reused | 4 / 0 | 0 / 4 | 0 / 4 |
| Owner capture | 36.25 ms | 0.37 ms | 0.11 ms |
| Navigation compile wall time | 4.57 s | 2.36 s | 2.37 s |
| World publication wall time | 2.71 s | 0.54 s | 0.40 s |
| Sampled peak JVM RSS / used heap | 1,234 / 729 MiB | 1,252 / 725 MiB | 1,252 / 722 MiB |

The compiled topology cache stayed empty. Each save encoded 65,568 capture bytes and merged four acoustic pages. Acoustic ordered output peaked at 13,072 pending bytes. All 12 blobs reopened and matched their receipt lengths and digests. This is one in-process sequence with uncontrolled filesystem cache state and host contention. Separate JDBC timings and peak source-page residency remain unmeasured.

The same fixture compared persisted point lookup and point moves in legacy JSON and H2. Each store ran in three fresh JVMs, with one first lookup and move plus 20 repetitions per JVM. Median repeated lookups ranged from 4.69 to 11.19 ms for JSON and from 1.03 to 2.45 ms for H2. Median repeated moves ranged from 10.76 to 23.62 ms for JSON and from 5.95 to 15.39 ms for H2. The legacy read includes reloading and decoding the draft.

Each JSON move durably wrote the complete draft, between 13,334 and 13,336 bytes. The H2 transaction updated one current point and its link coverage and appended a point version, a source revision, and a receipt. Reopening found no new link or destination versions. The 20-repeat batch wrote 327,680 filesystem bytes in the legacy process and 380,928 in H2. Sampled peak RSS ranged from 150 to 163 MiB for JSON and from 153 to 157 MiB for H2. The stores were seeded before timing. A matched whole-publication comparison remains open because the legacy path can reuse previously published artifacts.

Chunk load stalls use the last completed chunk. Accepted compilation has no total deadline. Client readiness, transport connection and read idle, and shutdown settlement use separate timeouts.

The publication transaction writes the editor template, always builds a separate marker-free match template for new published revisions, writes acoustics and any successful navigation artifact, and only then commits map metadata. The clean variant is required even with disabled or failed optional navigation. Recovery removes abandoned variants and graph files and independently validates required committed artifacts. Normally published matches clone the match variant and perform no room-border mutations at startup. Old compatible published maps retain bounded runtime cleanup.

The H2 publication path stages both template variants on the world I/O worker. On the artifact worker it writes a version 1 world snapshot with ordered paths and streamed file bytes, then reopens it and verifies both template inventories before installation. H2 package export streams the selected manifest's blobs into the portable package layout. Export reopens the generated package archive and verifies its inventory before promotion. These passes use disk scratch and bounded memory.

The pinned v3 playable profile also streams canonical source in 128-row pages. The installer and runtime reopen build temporary disk-backed indexes to verify destination and road identities with bounded pages. Package leases keep the verified receipt and source identity. The worker deletes its index after validation, while the runtime keeps the compiled navigation file open.

New streamed packages with schema-12 cartography carry a small preview root and an on-disk proof index for the cartography archive. The standalone host browser and the in-game catalogue server verify archive blocks of at most 64 KiB and cache 16 blocks per open preview. With a format-2 archive, a fitted view reads the stored detail tiles. A format-1 preview may read many native blocks to sample a fitted view of a dense page.

The offline `sourcePackage` command writes navigation authoring snapshots in `veiled-path-source-v1`. Export pins one revision and requests at most 128 rows per page. Import stages batches of up to 128 rows and reconciles current and historical reads after reopening H2. The package byte limit applies to the stream. The historical point and link limits apply to the legacy map definition readers.

The server sends a manifest for the published artifact. Set the client file `config/veiled/navigation-cache.json` to a nonnegative byte count to allow whole-map background downloads to the content-addressed disk cache. The default budget is zero. A completed download must pass file hash and manifest verification before the client switches to local authenticated reads. On-demand pages serve guidance during background downloads and for artifacts that exceed the cache budget. Formats 8 through 13 also serve keyed path marker, road, and approach pages. The send scheduler shares byte and packet limits across page and background transfers. A transfer from a retired context cannot install into its replacement.

Legacy whole-graph guidance waits for a temporarily busy cache or transfer reservation. Waiting for local memory does not consume a network attempt. Invalid data, unsupported formats, and graphs that exceed the configured limits produce an unavailable status.

Clients with graph sharing can inspect physical map connectivity. Set `navigationGraphSharing=false` when passages must remain private. The server still enforces position rules with sharing disabled.

Initial physical guidance runs forward A* over compiled outgoing passages. Once the route appears and the map is local, the client prepares reverse costs in small worker slices. A usable route stays in place while the player moves, and local A* can reconnect it. Larger changes in start position or door access reuse the reverse planner for the same destination. It recalculates the player connector and repairs costs for affected doors. The reverse planner also handles initial searches beyond 16,384 label admissions. Its cost pages, priority heap, dirty queue, and portal dependency index can spill to disk. The client installs completed transfers before advancing a search and captures local collision inputs before submitting work.

Authored-road reconstruction writes one 89-byte scratch record per directed passage or terminal approach. Road labels and frontier entries use a disk index with a bounded resident cache. On paged artifacts without compiled destination costs, the road search uses distance to the destination region as a lower bound. The planner releases the disk index before validating the selected passages and requests up to four needed assets per wait. Authored and ordinary routes use windows of up to 256 segments with four overlapping segments. The client can retain a displayed window, its prepared successor and a replacement search independently. Planner creation reserves a disposal slot before allocating scratch. Retirement waits for the final worker lease and retries failed cleanup on a separate worker. Accounting remains charged until disposal succeeds. `NAVIGATION_OBSTACLE_CAPTURE` times local collision sampling. `NAVIGATION_OBSTACLE_CACHE_HITS` counts observations reused without sampling.

A local JDK 25 probe measured CPU mesh construction for a straight 4,096-point route with approximate walking support. It produced 4,095 sections in 385 ms on the first build and 33 to 40 ms on three subsequent builds.

`NavigationAccessProjector` uses shared guidance eligibility and authoritative physical night locks. The overlay permits guidance only during return-home and meeting positioning, without adding free-day house-ownership restrictions. Effective permission changes increment the access revision; unrelated phase changes do not send another identical overlay. It includes no roles, room owners, or other participants' permissions. Directed access extensions remain unnecessary for current guidance phases. The old live-world navigation adapter remains available for validation GameTests but is no longer part of runtime routing.

## Conditional optimizations and validation status

The server defaults to asynchronous indexed acoustics. Two workers process a bounded queue of 32 tasks. Routing treats work awaiting admission as pending. Requests coalesce by source cell, medium, mode and portal revision. Owner-thread completion checks reject invalidated or released runtime results. Moving away does not discard otherwise valid source fields. Every tick evaluates current listener and speaker positions against available current fields; missing fields grant no outgoing permissions. Portal mutations clear voice permissions immediately and portal revision changes cancel obsolete tasks. Unloaded portal chunks fail closed rather than being synchronously loaded by polling. Queue wait, execution and completion latency, pending fields, incomplete snapshots and pending audio duration are exported. Microphone packet counters report how often a speaking participant lacks a valid field. Voice authorization still reads an immutable snapshot without waiting. Focused private-view updates remain a separate measured follow-up. No gameplay simulation settings change automatically.

The missing spyglass state and mixins in the shared checkout were completed as requested. The normal `verifyVeiled` task runs without source exclusions or special test-side overrides. The tests cover indexed acoustic parity, sparse capture coverage and fairness, incremental/full topology equivalence, publication fault recovery including navigation, marker-free template startup, stale route results, transport bounds, readiness-token validation, and delayed initial-night activation.

The timers record final-history projection, terminal traversal, acoustic field search, terminal mix publication, participant save, runtime level close and storage close separately. The automated tests exercise these paths. A populated Pueblo latency comparison remains pending.


## Catalogue paging and asset transfers

The relay keeps a handle to the active immutable H2 catalogue generation. Each current page reads at most 16 release records and may look ahead by one row. Family summaries hold one recommendation per family, and the host Versions screen holds one history page plus its two cursors. Direct lookups read one release. The encoded version-page maximum is 2,129,922 bytes. A family summary adds up to 32 bytes for its outer JSON object. Legacy listings use bounded query windows and an 8 MiB encoded response limit.

The relay admits up to `contentWorkers + contentQueue` content connections, with at most `contentWorkers` active request workers. A file download holds a 64 KiB read buffer and at most one copied 64 KiB write buffer per worker, settling that write before reading another chunk. JSON responses also hold their worker until the write settles, so queued connections hold no pre-encoded catalogue page. The Minecraft asset scheduler budgets 4 MiB of encoded charges globally and 256 KiB per connection through transport write completion and acknowledgement. These budgets account for different buffers. H2 uses a 2 MiB cache target per open database, and successive imports retain separate generation files on disk.
