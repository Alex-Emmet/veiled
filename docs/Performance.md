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

Exports run on `Veiled-Artifact-IO` and appear in `debug/veiled/performance/`. They contain separate execution, queue-wait, and wall-clock histograms, bounded startup traces, and fixed-category work counters. Aggregate totals from overlapping operations must not be added together as an overall elapsed duration. A zero count means that timing domain has no observations.

`SERVER_VEILED_TICK` measures the end-tick callback only. `SERVER_QUEUED_TASKS` measures Veiled's start-tick task queue. Neither measures Minecraft's complete MSPT. `NETWORK_PAYLOAD_SEND` measures packet enqueue calls, not delivery latency.

`NETWORK_PAYLOAD_ENCODE` measures public/private view serialization. The corresponding byte counters measure the codec's uncompressed payload bytes, excluding packet framing and transport compression.

Detailed tracing defaults to false. Cheap aggregate recording remains enabled. At most 32 completed startup traces are retained, with at most 256 spans each. Reports exclude participant identities, roles, failure messages, and other private game state. Match IDs identify traces without identifying participants.

## Configuration

The following settings live in `config/veiled/world.properties`:

| Property | Default | Meaning |
| --- | --- | --- |
| `performanceDetailedTracing` | `false` | Retain individual startup spans |
| `navigationGraphSharing` | `true` | Transfer the published physical navigation graph to match participants |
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

One editor's prior palette capture retains at most 1024 sections. Block and block-entity writes invalidate neighboring sections; unlocated writes invalidate the full capture. Bounds changes prevent reuse. Datapack reload invalidates editor compilation caches. Classification and room construction still run in full on detached input.

The published topology cache retains four revisions. Runtime acoustic fields use an access-ordered cache with a conservative estimated 32 MiB limit. Portal changes discard obsolete fields. Dirty portal callbacks fail closed before a block mutation, and a full portal-state reconciliation runs every 20 runtime ticks.

## Startup policy

All planned chunks finish preparation before activation. Houses are requested before phase destinations and background play-area chunks. Preparation owns its tickets through border cleanup and participant initialization.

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

Record publication, small-edit publication, cold and warm startup, populated free day, return home, voting, and shutdown separately. The utility compares repeated run totals; JFR is still needed to attribute CPU and allocations to call stacks.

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

Publication compiles a navigation graph from the same detached palettes used for acoustics. Shape queries use a snapshot-backed `BlockGetter`, never a live server world. The fixed movement profile is a standing 0.6 by 1.8 player. Unknown block-entity collision is treated as an obstruction and unsafe support. Nodes retain height, directed edges retain their passage waypoints and door references, and the compiler reuses `WalkabilityEvaluator` for stairs, slabs, jumps, headroom, support, and hazards.

Graph artifacts have a version, movement profile, revision, bounded counts, and SHA-256 checksum. Encoding and decoding run on artifact workers. New acoustic artifacts record whether navigation is required. Version 2 acoustic artifacts remain readable; older revisions without a graph use their existing gameplay topology and have no navigation guidance until republished.

The publication transaction now writes the editor template, builds a separate marker-free match template in a disposable world, writes acoustics and navigation, and only then commits map metadata. Recovery removes abandoned variants and graph files and validates required committed artifacts. Normally published matches clone the match variant and perform no room-border mutations at startup. Old published maps retain bounded runtime cleanup as a compatibility path.

The server sends a content-addressed manifest. Clients request missing graphs, accept bounded 16 KiB fragments, verify and decode them on an artifact worker, and install immutable graphs on the client thread. Delivery is limited to four fragments per participant and sixteen fragments in total per server tick. Clients retain at most four disk revisions and a memory-budgeted graph cache. Incomplete transfers never get a final cache filename.

A complete graph discloses physical map connectivity. Set `navigationGraphSharing=false` for maps whose passages must remain secret. Sector-based disclosure is not implemented. Disabling sharing removes guidance, not authoritative position enforcement.

Client routing uses a bounded, interruption-aware worker. Destination identity excludes changing countdown values. Graph or access changes cancel old searches; generation checks reject stale completions. Normal progress advances the remaining waypoint cursor. Deviation and locally observed obstructions invalidate routes. Local collision inputs are detached on the client thread before a search. The existing particle renderer remains independent of the search algorithm.

The access overlay permits guidance only during return-home and meeting positioning, matching the server's portal policy in those phases. It includes no roles, room owners, or other participants' permissions. Server rules and portal interaction checks remain authoritative. The old live-world navigation adapter remains available for validation GameTests but is no longer part of runtime routing.

## Conditional optimizations and validation status

Acoustic searches are indexed and cached but still synchronous. Offloading them requires profiling evidence plus detached portal snapshots and immediate fail-closed invalidation. Focused private-view updates also require measurements beyond the new build/enqueue timers. No gameplay simulation settings change automatically.

The missing spyglass state and mixins in the shared checkout were completed as requested. The normal `verifyVeiled` task runs without source exclusions or special test-side overrides. The tests cover indexed acoustic parity, sparse capture coverage and fairness, incremental/full topology equivalence, publication fault recovery including navigation, marker-free template startup, stale route results, transport bounds, readiness-token validation, and delayed initial-night activation.

No populated Pueblo latency result is claimed here. Use the benchmark utility with repeated representative workloads before choosing larger queue capacities or adding asynchronous acoustic batches or view deltas.
