# Performance optimization

## Roster analysis

`GameManager` owns one planner and one `RosterAnalysisService` for its immutable content catalog. Validation, role-book guarantees, minimum Hitman capacity and session creation reuse the same cached analysis. The service retains up to 32 configuration and player-count pairs. Public scenarios are computed lazily and retain their modifier identities.

Witness rosters prove both presence and absence for every pool role. The analysis asks inclusion or exclusion questions only when those observations have not already settled the answer. Synergy findings have a separate bounded cache keyed by configuration, player count and effective role-rule values.

The planner compiles sorted role indexes and archetype candidate arrays once per configuration scope. Selection counts update incrementally. Required and excluded sets restrict selection without narrowing the public role pool used for Drunk identities, safe claims and apparent-role validation. Player-specific queries still use assignment matching.

Modifier count bounds apply only to modifiers declaring an exact additive delta. Unknown transformations fall back to ordinary enumeration. Absent-good-Villager bounds and optimistic setup-constraint checks reject incomplete branches without applying final absent-role constraints to the optimistic roster.

Public Hitman contract search shares the planner and rejects infeasible partial contracts. It does not require Hitman to be selected. Allocation still uses first-success randomized traversal, not uniform sampling.

## Configuration and runtime caches

- Timer edits retain roster analysis, synergy, roster setup and role-book results. Role-rule changes refresh the relevant setup revision even if their warning list happens to be unchanged.
- Unchanged roster, map and override submissions do not write the waiting configuration again. Single-role edits remain immediate. Bulk operations still commit once.
- Map compatibility uses the map definition, effective settings, player count and world availability. Acoustic artifact availability remains a live check.
- Acoustic routing reuses its immutable snapshot when audience, resolved locations, medium, mode and topology are unchanged and no sources are pending. Geometry and portal mutations still revoke old permissions before world writes. Completed asynchronous fields dirty routing, and external observer-routing changes prevent reuse.
- Editor validation uses draft and world revisions, runtime identity and compilation diagnostics. A 200-tick integrity check catches untracked world or chunk-availability changes. Explicit validation and publication force a fresh check.
- Command-tree synchronization resolves administrator permission and administration availability once per player instead of once per capability. It still checks every tick so external permission changes are not delayed.
- Seating layout, model, knowledge-derived archetypes and markers are cached. Hover, selection and pending interaction changes invalidate markers independently. Editor marker lists and geometry reuse the current editor snapshot, overlay settings, focus and selection. The play-area ring also tracks player height.

## Public state and clocks

Public snapshots advance their revision when non-timing public content changes. Clock-only updates reference that revision and carry sampled server ticks, phase time remaining and discussion time remaining. New clients and explicit resynchronization still receive a full public snapshot.

Private snapshots remain per recipient and continue to carry their own revision and sampled tick. The client rejects mismatched match IDs and public revisions. It waits for a private sample at least as recent as the public clock before combining them. Observers receive only public state and clocks.

Public action projection is cached by the append-only ledger's public-action revision. Public rule projection is cached by effective role rules and public contract targets. No private ability, prompt or knowledge list is shared between viewers.

## Reproducible roster benchmark

Run from the repository's Nix shell:

```sh
nix develop --command ./gradlew --init-script scripts/roster-benchmark.gradle \
  -ProsterBaselineRef=HEAD benchmarkRoster
```

Choose a baseline Git revision containing the original planner. The task generates a renamed copy under the build directory, without changing tracked sources. Omit `rosterBaselineRef` to measure only the current implementation.

`build/reports/roster-benchmark.csv` records the exact role pool and counts, wall time, current-thread CPU time, allocated bytes, queries, cache hits, fill calls and search nodes. The matrix covers all shipped presets at selected supported counts, all roles at 5, 8, 12 and 15 players, interacting setup constraints and an infeasible configuration. Cold means a new planner and analysis cache, not a fresh JVM. Each cold analysis has a subsequent warm lookup. Allocation uses seeds 0 through 9 and validates every generated roster.

The baseline workload includes original inclusion/exclusion validation, public scenarios and the role book's separate guarantee search. The current workload shares those answers. Feasibility, impossible roles, guaranteed roles and complete public scenario sets must match exactly, or the task fails. This benchmark does not measure synergy, world startup or setup-screen network latency.

An exploratory run on 2026-10-27, using JDK 25 and the planner from `f03405f2d36fb3a5860ac8730126ff4145e0b1c2` against the current role definitions, compared 20 configurations:

| Workload | Original | Current |
| --- | ---: | ---: |
| Cold analysis, total wall time | 618.7 ms | 336.1 ms |
| Cold analysis, current-thread CPU | 597.1 ms | 318.7 ms |
| Cold analysis, allocated bytes | 545.9 MiB | 260.2 MiB |
| Cold analysis, search nodes | 74,737 | 46,542 |
| Warm analysis, total wall time | 96.0 ms | 0.93 ms |
| Warm analysis, search nodes | 13,890 | 0 |
| Allocation, 19 feasible cases and 10 seeds each | 64.9 ms | 46.6 ms |

All deterministic findings matched. These are single-run development measurements, not a server tick or frame-rate claim. Repeat without other builds or Minecraft instances before drawing conclusions from small timing differences.

## Runtime measurement

Performance JSON reports include `ROSTER_COMPILE`, `ROSTER_FEASIBILITY`, `ROSTER_PUBLIC_ANALYSIS`, `ROSTER_SYNERGY`, `ROSTER_CONTRACT_SEARCH` and `ROSTER_VIEW_PROJECT`. Scenario enumeration also records wall time in `ROSTER_PUBLIC_ANALYSIS`. Counters expose planner queries, cache hits, fill calls, search nodes, analysis lookups, scope changes and evictions. `ROSTER_ANALYSIS_INVALIDATIONS` counts configuration-scope changes, including returns to retained entries. Cache-entry gauges describe the most recently measured planner or analysis service, not a process-wide sum.

`ACOUSTIC_ROUTING_REUSES`, `MAP_EDITOR_VALIDATE`, `COMMAND_CAPABILITIES`, `CLIENT_DIAGRAM_BUILD` and `NETWORK_CLOCK_BYTES` identify skipped routing work, editor checks, capability evaluation, model rebuilds and clock traffic. Client metrics belong to the client process.

For a live comparison, use the same map revision, player count, role pool and actions. Record setup-edit latency separately from solver time. Check that a timer edit leaves roster query and node counts unchanged. Compare stationary acoustic ticks with movement, portal mutations and asynchronous completion. Check full-public versus clock bytes while action history grows.

Use `scripts/performance-benchmark.py record` to attach environment and workload metadata to exported JSON reports, and its `compare` command to compare repeated equivalent runs.

Keep the existing startup stages and staged chunk readiness. Compare `TEMPLATE_COPY`, `DIMENSION_ATTACH`, `CHUNK_INITIAL_READINESS`, `PARTICIPANT_INITIALIZE` and `CLIENT_READINESS` on real maps before changing world-copy formats or chunk prerequisites. No new all-chunks activation gate or asynchronous roster publication was introduced.
