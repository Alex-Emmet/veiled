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
| `acousticSearchMode` | `SYNCHRONOUS_INDEXED` | Opt into `ASYNCHRONOUS_INDEXED` only after measuring populated-match latency and voice gaps. |
| `preparationOutstandingChunks` | `8` | Maximum outstanding requests per preparation lease |
| `preparationParticipantsPerTick` | `2` | Maximum participant initialization operations started per tick |
| `preparationParticipantNanosPerTick` | `2000000` | Stop starting further participants after this execution budget |
| `preparationBorderBlocksPerTick` | `128` | Maximum room-border positions examined per cleanup tick |
| `preparationBorderNanosPerTick` | `2000000` | Room-border cleanup execution budget |
| `geometryWorkers` | `2` | Detached compilation workers |
| `geometryQueueCapacity` | `16` | Queued detached compilation limit |
| `preparationCreateWorldMillis` | `120000` | Runtime creation stage deadline |
| `preparationChunkLoadMillis` | `120000` | Chunk preparation stage deadline |
| `preparationAcousticMillis` | `600000` | Artifact loading/validation stage deadline |
| `preparationSessionMillis` | `60000` | Session creation, participant initialization, or client readiness stage deadline |

Legacy `preparation*Ticks` properties are read as milliseconds at 50 ms per configured tick if the corresponding `Millis` property is absent. Runtime deadline accounting uses elapsed wall time regardless of current TPS. Gameplay phase deadlines remain tick-based.

The acoustic capture allowance is shared across all publications owned by the world host. `acousticScanCellsPerTick` rounds up to whole 4096-cell sections. The first job rotates each tick, and worker completion polling runs independently of the capture allowance. `FAST_BLOCKING` is an explicit development benchmark mode.

An editor's prior palette capture retains a deterministic subset up to `geometryCacheSections`, favoring retained sections and recording explicit reuse accesses. A large capture no longer discards the entire cache. Block and block-entity writes invalidate neighboring sections; unlocated writes invalidate the full capture. Bounds changes prevent reuse. Datapack reload invalidates editor compilation caches. A complete physical capture remains reusable even if compilation fails. Partial/cancelled captures never replace it. Editor release clears retained palettes. Capture progress includes both copied and reused sections. Classification and room construction still run in full on detached input. Disk-backed geometry caching remains a measured follow-up, not a publication dependency.

The published topology cache retains four revisions. Runtime acoustic fields use an access-ordered cache with a conservative estimated 32 MiB limit. Portal changes discard obsolete fields. Dirty portal callbacks fail closed before a block mutation, and a full portal-state reconciliation runs every 20 runtime ticks.

## Startup policy

The initial-position barrier allows runtime component preparation and participant initialization. Activation waits for phase destinations, owned entrance chunks derived from the artifact, and connected-client acknowledgements. Background play-area chunks may still be loading. A runtime-owned registry takes over their preparation at activation and releases tickets on completion or shutdown. Cancellation stops new queue requests before releasing tickets; late callbacks cannot acquire more. Background failures after activation are logged and counted without rolling back the active match. Legacy templates may still need bounded whole-area marker cleanup before initialization.

Rules and seat assignments prepare once, in deterministic order. Minecraft participant initialization runs in batches. Each connected participant must acknowledge its expected runtime dimension and house chunk using the current server-issued token. Duplicate and stale acknowledgements do not advance readiness. Disconnected roster members keep their assigned roles and can rejoin; they do not prevent activation while offline. Reconnection invalidates their previous acknowledgement and reinitializes their Minecraft state.

The pending session is not exposed as the active match. Its simulation and ordinary match voice routing remain closed. The initial-night clock starts during activation, after readiness. Timeout and cancellation use the existing failed-start cleanup path.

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

## Verification

```bash
nix develop -c bash ./gradlew verifyVeiled
```

On a headless Linux host, provide a virtual display for the client suite:

```bash
, xvfb-run -a nix develop -c bash ./gradlew verifyVeiled
```

## Navigation and template publication

Publication discovers potential support heights once from detached section geometry instead of scanning full-height columns across empty space. Primitive half-block column keys retain deduplicated heights. Exact destination columns remain separate, so off-lattice positions cannot alias ordinary samples. Shape queries use a snapshot-backed `BlockGetter`, never a live server world. The fixed movement profile is a standing 0.6 by 1.8 player. Unknown block-entity collision is treated as an obstruction and unsafe support. Nodes retain height, directed edges retain their passage waypoints and door references, and the compiler still validates standing positions and directed passages with `WalkabilityEvaluator`. Reports retain candidate columns/landings/edges, accepted/rejected edges, collision cache entries and encoded graph bytes for each revision.

Graph artifacts have a version, movement profile, revision, bounded counts, and SHA-256 checksum. Encoding and decoding run on artifact workers. Acoustic format 5 records independent navigation and clean-template requirements. Format 4 remains readable with its historical navigation/template relationship. Older incompatible acoustic formats require republication. Compatible revisions without a graph retain gameplay topology and have no navigation guidance. Runtime transfer objects accept validated artifact bytes and have no graph-encoding constructor. Warm startup reuses the cached transfer object; packets receive copied fragments.

The publication transaction writes the editor template, always builds a separate marker-free match template for new published revisions, writes acoustics and any successful navigation artifact, and only then commits map metadata. The clean variant is required even with disabled or failed optional navigation. Recovery removes abandoned variants and graph files and independently validates required committed artifacts. Normally published matches clone the match variant and perform no room-border mutations at startup. Old compatible published maps retain bounded runtime cleanup.

The server sends a content-addressed manifest. Clients request missing graphs, accept bounded 16 KiB fragments, verify and decode them on an artifact worker, and install immutable graphs on the client thread. Delivery is limited to four fragments per participant and sixteen fragments in total per server tick. Clients retain at most four disk revisions and a memory-budgeted graph cache. Incomplete transfers never get a final cache filename.

A complete graph discloses physical map connectivity. Set `navigationGraphSharing=false` for maps whose passages must remain secret. Sector-based disclosure is not implemented. Disabling sharing removes guidance, not authoritative position enforcement.

Client routing uses a bounded, interruption-aware worker. A chunk index is built once alongside graph decoding on the artifact worker. Nearest-node lookup preserves vertical separation, distance limits, local collision checks and deterministic node-ID ties. Unreachable searches are cached by match, graph/access revisions, destination, nearest-node neighbourhood and local obstruction snapshot. Missing starting nodes recover after meaningful movement instead of being treated as unreachable destinations. Exceptions are never cached as unreachable. The HUD reports "No route available" only after a concluded unreachable search. Graph, access or destination changes clear recovery state and cancel old searches; generation checks reject stale completions. Normal progress advances the remaining waypoint cursor. Local collision inputs are detached on the client thread before a search.

`NavigationAccessProjector` uses shared guidance eligibility and authoritative physical night locks. The overlay permits guidance only during return-home and meeting positioning, without adding free-day house-ownership restrictions. Effective permission changes increment the access revision; unrelated phase changes do not send another identical overlay. It includes no roles, room owners, or other participants' permissions. Directed access extensions remain unnecessary for current guidance phases. The old live-world navigation adapter remains available for validation GameTests but is no longer part of runtime routing.

## Conditional optimizations and validation status

Synchronous indexed acoustics remain the default. The asynchronous mode uses two bounded workers and a queue of 32 tasks with explicit rejection, never caller-runs execution. Requests coalesce by source cell, medium, mode and portal revision. Owner-thread completion checks reject invalidated or released runtime results. Moving away does not discard otherwise valid source fields. Every tick evaluates current listener and speaker positions against available current fields; missing fields grant no outgoing permissions. Portal mutations clear voice permissions immediately and portal revision changes cancel obsolete tasks. Unloaded portal chunks fail closed rather than being synchronously loaded by polling. Queue wait, execution and completion latency, pending fields, incomplete snapshots and pending audio duration are exported. Microphone packet counters report how often a speaking participant lacks a valid field. Voice authorization still reads an immutable snapshot without waiting. Focused private-view updates remain a separate measured follow-up. No gameplay simulation settings change automatically.

The missing spyglass state and mixins in the shared checkout were completed as requested. The normal `verifyVeiled` task runs without source exclusions or special test-side overrides. The tests cover indexed acoustic parity, sparse capture coverage and fairness, incremental/full topology equivalence, publication fault recovery including navigation, marker-free template startup, stale route results, transport bounds, readiness-token validation, and delayed initial-night activation.

No populated Pueblo latency result is claimed here. Use repeated representative clients and JFR/spark recordings to compare publication, client acknowledgements, server tick intervals and speaking-source availability before enabling asynchronous acoustics in production or changing queue capacities.
