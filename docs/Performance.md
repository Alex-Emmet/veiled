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

For guidance, `NAVIGATION_FIRST_ROUTE` measures the time from a new target until the first route reaches the renderer, including any wait for downloads. `NAVIGATION_FIRST_DRAW` ends at the first submitted draw of the line. `NAVIGATION_LOOKUP` measures the per-tick lookup, tracing and obstacle check. `NAVIGATION_DISPLAY_ROUTE` measures building the straightened line.

`NAVIGATION_ROUTE_DRAW_WAIT` measures the interval from accepting a route to its first submitted draw. It includes render preparation and the wait for a frame. A route retired before its first draw contributes no draw sample.

`SERVER_TICK` measures the interval between Veiled's Fabric start-tick and end-tick callbacks, including Minecraft simulation and Veiled's tick work. It excludes inter-tick sleep and callbacks outside that interval. Use spark/JFR for complete server MSPT attribution. `SERVER_VEILED_TICK` measures Veiled's end-tick callback only. `SERVER_QUEUED_TASKS` measures Veiled's start-tick task queue. `NETWORK_PAYLOAD_SEND` measures packet enqueue calls, not delivery latency.

`NETWORK_PAYLOAD_ENCODE` measures public/private view serialization. The corresponding byte counters measure the codec's uncompressed payload bytes, excluding packet framing and transport compression.

Detailed tracing defaults to false. Cheap aggregate recording remains enabled. At most 32 completed startup traces are retained, with at most 256 spans each, and at most 32 compilation reports. Reports exclude participant identities and roles. Publication reports include administrator-facing optional compiler diagnostics. Match IDs identify traces without identifying participants.

## Configuration

The following settings live in `config/veiled/world.properties`:

| Property | Default | Meaning |
| --- | --- | --- |
| `performanceDetailedTracing` | `false` | Retain individual startup spans |
| `navigationGraphSharing` | `true` | Let match participants download directions. When `false`, players get no guidance line |
| `navigationPublicationMode` | `REQUIRED` | `REQUIRED` blocks publication on graph failures. `OPTIONAL` reports classified graph failures and publishes valid acoustics without guidance. `DISABLED` skips graph compilation. Cancellation and infrastructure failures always fail publication. |
| `geometryCacheSections` | `1024` | Maximum detached palettes retained per editor, including maps larger than the limit. This bounds entries, not heap bytes. |
| `acousticSearchMode` | `ASYNCHRONOUS_INDEXED` | Run field searches on bounded workers. Set `SYNCHRONOUS_INDEXED` to search on the server thread. |
| `preparationOutstandingChunks` | `8` | Maximum outstanding requests per preparation lease |
| `preparationCaptureColumns` | `32` | Maximum chunk columns one editor capture holds until their storage has settled |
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

### Navigation guidance

Recorded on 30 December 2026. "Before" is commit `945da04d`, which downloaded graph pages and searched on the client. "After" uses [direction maps](navigation-directions.md). The scripts measure guidance with a dedicated server and real clients on one machine: Ryzen 7 5700X, RX 9070 XT, Mesa 26.3.2, 31 GiB RAM, Nix JDK 25. Clients render at 1280 × 720 in headless Weston, with shaders off and both distances at 10. One-player runs are capped at 120 fps and runs with several players at 60 fps.

The map is Pueblo, cloned to `pueblo-baseline` and published twice. Before used metadata revision 69 (artifact revision 65) and after used revision 82, so the two maps differ slightly. Matches use revision 2 of the clone. `scripts/navigation-baseline/plans.json` pins each player's start and house. The meeting area is centred on (-1.67, 74, -2.00) with radius 15. Players start inside their assigned house, and `RETURN_HOME` leads from the centre of the meeting area back to it.

| `--starts` | House | Position | Straight-line distance |
| ---: | ---: | --- | ---: |
| 0 | 9 | 11.98, 65, -131.06 | 130 blocks |
| 1 | 15 | 27.96, 64, 83.51 | 91 blocks |
| 2 | 3 | 40.16, 91, 48.41 | 68 blocks |
| 3 | 17 | -31.85, 83, 48.13 | 59 blocks |
| 4 | 14 | 8.64, 82, -62.72 | 62 blocks |
| 5 | 0 | 28.42, 81, -10.19 | 32 blocks |

Copy `config/veiled/maps/<map>`, the map's `veiled-worlds` entries, and the `media` directory if the map has a panorama into `build/navigation-baseline/run/server`, then run from the dev shell. The first command compiles what the probe needs. `weston` must be on the path. Pass `--java` a JDK built against the host's glibc if the pinned one cannot load the graphics driver.

```bash
bash ./gradlew classes clientClasses
for task in runServer runClient; do
  bash ./gradlew --init-script scripts/navigation-baseline/launch.gradle $task
done
node scripts/navigation-baseline.mjs publish --map pueblo
node scripts/navigation-baseline.mjs run --map pueblo-baseline --starts 5,4,2,1 --fps 120
node scripts/navigation-baseline.mjs run --map pueblo-baseline --players 6 --wait 180 --fps 60
```

Cold means the first guidance in a new match. Warm repeats the same trip in the next round of that match. "First route" is the time until the first directions are traced, and "first draw" is the time until the line is visible. Times are in seconds, from one trip each.

| One player | First route before | First draw before | First route after | First draw after | Warm first draw before | Warm first draw after |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `MEETING`, house 0 | 1.73 | 1.79 | 0.013 | 0.15 | 0.17 | 0.06 |
| `MEETING`, house 14 | 6.04 | 6.06 | 0.003 | 0.20 | 3.24 | 0.16 |
| `MEETING`, house 3 | 9.54 | 9.56 | 0.001 | 0.05 | 1.40 | 0.06 |
| `MEETING`, house 15 | 11.24 | 11.25 | 0.001 | 0.15 | 9.25 | 0.15 |
| `MEETING`, house 9 | none in 120 | none | 0.001 | 0.06 | not run | 0.05 |
| `MEETING`, house 17 | not run | not run | 0.001 | 0.06 | not run | 0.10 |
| `RETURN_HOME`, house 0 | 4.68 | 4.72 | 0.002 | 0.11 | 0.67 | 0.06 |
| `RETURN_HOME`, house 14 | 14.74 | 14.76 | 0.001 | 0.11 | 1.95 | 0.11 |
| `RETURN_HOME`, house 3 | 124.64 | 124.68 | 0.001 | 0.15 | 124.68 | 0.15 |
| `RETURN_HOME`, house 15 | none in 120 | none | 0.001 | 0.21 | none in 120 | 0.15 |
| `RETURN_HOME`, house 9 | not run | not run | 0.001 | 0.20 | not run | 0.15 |
| `RETURN_HOME`, house 17 | not run | not run | 0.002 | 0.10 | not run | 0.10 |

The first trace after starting the game takes 10 to 14 ms while Java warms up, and later ones 1 to 3 ms. The rest of the first draw is straightening the line within the per-tick budget and waiting for a frame. Before, waiting for graph pages took most of the time.

| Several players entering `MEETING` together, cold | First route | First draw | Download per player |
| --- | ---: | ---: | ---: |
| Before, six players | 3.98 to 26.10 s, house 9 none in 180 s | 4.06 to 26.14 s | 1.0 to 39.3 MiB |
| After, six players | 0.020 to 0.027 s | 0.27 to 0.87 s | 1.2 MiB, before guidance started |

| Other measurement | Before | After |
| --- | --- | --- |
| Download, first match on a map | 1.1 to 47.5 MiB for each trip | 1.2 MiB for all destinations a player needs |
| Download, next match with another house | Not measured | 34 to 64 KiB |
| Download, next round or the same house again | Some pages again | None |
| New path after leaving the line | New search, one took 0.44 s | Part of the same tick's lookup |
| Lookup, tracing and obstacle check per tick | | Mean below 0.11 ms, longest 9.6 ms for the first and 3.0 ms after it |
| Client frame interval, one player | 8.3 ms median, 99th percentile up to 12.9 ms with guidance and 11.8 ms without | 8.3 ms median, 99th percentile up to 10.1 ms with guidance and 9.8 ms without |
| Client frame interval, six players | 16.6 ms median, 99th percentile up to 19.2 ms | 16.7 ms median, 99th percentile up to 32.0 ms cold and 20.0 ms warm with guidance, 19.8 ms cold and 18.2 ms warm without |
| Server tick, one player, with guidance | Mean 2.7 to 5.7 ms, longest 101 ms | Mean 2.5 to 3.7 ms, longest 12.6 ms |
| Navigation file | 445,489,490 bytes | 2,901,537 bytes |
| Publish time | 582 s first, 592 s repeated | 56.1 s first, 53.1 s repeated |
| Navigation part of publishing | 553 and 563 s | 28.2 and 25.6 s |
| Match loading, start command to match world | 160 to 196 s | 3.5 to 4.7 s |

Two thirds of the navigation part of publishing went into testing connections against the map border. `WalkGraphCompiler` now skips those tests where the border is out of reach. Compiling the walkable spots and connections of Pueblo with 8 threads, outside the game, took 30.6 s before and 6.0 s after, with identical pieces.
On 1 January 2027, `navigation-baseline.mjs publish` timed complete publishes of Pueblo with clients rendering on the CPU and the project on an NTFS volume:

| Part | First publish, before | First, after | Repeat, before | Repeat, after |
| --- | ---: | ---: | ---: | ---: |
| Complete publish | 77.5 s | 20.3 s | 71.5 s | 15.7 s |
| Section capture | 24.0 s | 4.8 s | 23.9 s | 4.6 s |
| Acoustic rooms | 44.4 s | 8.3 s | 41.7 s | 6.5 s |
| Navigation | 6.9 s | 7.1 s | 5.4 s | 5.5 s |

Both columns include the faster border checks. Capture used to copy at most 3 sections per tick, however little time that took. It now copies up to 16, and the time allowance per tick still applies. Merging acoustic rooms read and wrote a table on disk 8 bytes at a time. `AcousticPageValidation` now maps that table into memory, so it stays outside the Java heap without a system call for each entry.

Publishing the same map twice gave the same pieces. The six-player results after the change were recorded on 31 December 2026 with commit `acc55030`. All six clients and the server shared one machine that was also in desktop use, so the frame times include that load. The longest single lookup was 23.6 ms, in the first guidance after starting the game. In `RETURN_HOME`, the six players had their first route after 0.001 to 0.008 s and saw the line after 0.06 to 0.52 s. A second match on the same map with the same houses downloaded nothing. On that commit, Pueblo took 59.2 s to publish and 50.2 s to publish again, and its navigation file has 2,991,552 bytes.

On this revision, Pueblo has 318,270 walkable spots and 2.44 million connections in 34 regions. The core data takes 1.07 MB and each direction map about 90 KB. A client with the core data and both of its maps loaded holds about 10 MiB. Every house reached the meeting area except the vault behind an iron door. Iron doors still counted as walls when this was recorded, and count as open now.

#### A map with authored roads

`dev` has 84 path points, 96 links, seven houses and 10 destination bindings. It was recorded on the same day and commit, with the maps cloned to `dev-baseline`. There is no measurement from before the change.

| Measurement | One player | Six players |
| --- | ---: | ---: |
| First route, first guidance after starting the game | 0.017 s | 0.022 to 0.039 s |
| First route, later | 0.001 to 0.002 s | 0.001 to 0.002 s |
| First draw, cold `MEETING` | 0.005 to 0.063 s | 0.09 to 0.18 s |
| First draw, `RETURN_HOME` | 0.002 to 0.025 s | 0.002 to 0.084 s |
| Download, first match on the map | 55 KiB | 55 KiB each |
| Download, next match with another house | 5 to 6 KiB | Not measured |
| Download, next match with the same house | None | None |
| Client frame interval with guidance, 99th percentile | Up to 10.6 ms | Up to 22.8 ms cold, 18.5 ms warm |
| Client frame interval without guidance, 99th percentile | Up to 9.8 ms | Up to 18.6 ms |

| Publishing `dev` | First | Repeated |
| --- | ---: | ---: |
| Publish time | 6.7 s | 4.8 s |
| Navigation part | 2.1 s | 1.2 s |

The navigation file has 101,308 bytes: 41 KB of core data in 4 regions and about 6.5 KB for each of 9 direction maps.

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

Publication discovers support heights in detached section geometry. Each compilation window includes the neighboring sections required by its movement rules. Primitive half-block column keys retain deduplicated heights. Shape queries use a snapshot-backed `BlockGetter`, never a live server world. The fixed movement profile is a standing 0.6 by 1.8 player. Unknown block-entity collision is treated as an obstruction and unsafe support. The compiler validates standing positions and connections with `WalkabilityEvaluator`, then searches backwards from each destination. Reports include publication wall time and the recorded navigation artifact size. [Direction maps](navigation-directions.md)

Paged acoustic publication writes format 12. Dense acoustic format 11 remains readable. Live navigation contexts retain the piece table and a lease on the published source. Encoding, reads, and validation run on owned workers.

Primary lobby release format 8 resolves the exact H2 publication and stages its files on disk. Its manifest references an authenticated inventory with checked 64-bit counts. The retained copy streams those pages and checks sealed hashes before adopting terrain. Runtime navigation uses the portable source and receipt. Cartography sends page metadata first and reads raster and detail on demand from the retained archive. Artifact reads and transfer workers hold bundle leases until they finish. Interrupted copies resume against the release recorded in their copy journal. Historical releases keep their original manifest and inventory formats.

Navigation compiles from the same frozen capture once the acoustic rooms are ready. The owner rechecks the editor revision before transfer to publication. The save log records one operation ID with dependency spans for capture, compile, publication, receipt verification, and metadata adoption. Capture summaries include owner time, inspected sections, palette reuse, encoded bytes, and capture writer wait. Compare terminal save elapsed time between cold and warm runs, since compile spans can overlap.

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

The server sends a manifest for the published directions, and clients download and cache the pieces they lack. The send scheduler limits bytes and packets per tick. A transfer from a retired context cannot install into its replacement. [Downloads](navigation-directions.md#downloads)

A local JDK 25 probe measured CPU mesh construction for a straight 4,096-point route with approximate walking support. It produced 4,095 sections in 385 ms on the first build and 33 to 40 ms on three subsequent builds.

`NavigationGuidancePolicy` permits guidance only during return-home and meeting positioning.

## Conditional optimizations and validation status

The server defaults to asynchronous indexed acoustics. Two workers process a bounded queue of 32 tasks. Routing treats work awaiting admission as pending. Requests coalesce by source cell, medium, mode and portal revision. Owner-thread completion checks reject invalidated or released runtime results. Moving away does not discard otherwise valid source fields. Every tick evaluates current listener and speaker positions against available current fields; missing fields grant no outgoing permissions. Portal mutations clear voice permissions immediately and portal revision changes cancel obsolete tasks. Unloaded portal chunks fail closed rather than being synchronously loaded by polling. Queue wait, execution and completion latency, pending fields, incomplete snapshots and pending audio duration are exported. Microphone packet counters report how often a speaking participant lacks a valid field. Voice authorization still reads an immutable snapshot without waiting. Focused private-view updates remain a separate measured follow-up. No gameplay simulation settings change automatically.

The missing spyglass state and mixins in the shared checkout were completed as requested. The normal `verifyVeiled` task runs without source exclusions or special test-side overrides. The tests cover indexed acoustic parity, sparse capture coverage and fairness, incremental/full topology equivalence, publication fault recovery including navigation, marker-free template startup, stale route results, transport bounds, readiness-token validation, and delayed initial-night activation.

The timers record final-history projection, terminal traversal, acoustic field search, terminal mix publication, participant save, runtime level close and storage close separately. The automated tests exercise these paths. A populated Pueblo latency comparison remains pending.


## Catalogue paging and asset transfers

The relay keeps a handle to the active immutable H2 catalogue generation. Each current page reads at most 16 release records and may look ahead by one row. Family summaries hold one recommendation per family, and the host Versions screen holds one history page plus its two cursors. Direct lookups read one release. The encoded version-page maximum is 2,129,922 bytes. A family summary adds up to 32 bytes for its outer JSON object. Legacy listings use bounded query windows and an 8 MiB encoded response limit.

The relay admits up to `contentWorkers + contentQueue` content connections, with at most `contentWorkers` active request workers. A file download holds a 64 KiB read buffer and at most one copied 64 KiB write buffer per worker, settling that write before reading another chunk. JSON responses also hold their worker until the write settles, so queued connections hold no pre-encoded catalogue page. The Minecraft asset scheduler budgets 4 MiB of encoded charges globally and 256 KiB per connection through transport write completion and acknowledgement. These budgets account for different buffers. H2 uses a 2 MiB cache target per open database, and successive imports retain separate generation files on disk.
