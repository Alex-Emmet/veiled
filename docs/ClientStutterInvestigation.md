# Client stutter investigation and optimization guide

The source establishes several client operations that can produce uneven work while moving. It does not establish why the reported stutter occurs on NVIDIA hardware, and no affected GPU was available to reproduce it. Treat the driver-specific report as a condition to investigate, not a diagnosis. Faster movement can change the timing of chunk transitions, visibility checks, scene updates, and vanilla rendering work; which operation matters must come from an affected run.

The supplied diagnostics patch adds timing history, selected error capture, local exports, manual JFR recording, and opt-in Sentry delivery. It does **not** implement the performance changes below. In particular, the geometry cache still scans all its entries for chunk invalidation, snapshot finalization still copies the outer cell list, and texture maintenance still sorts the cache on each call. [ClientDiagnostics.md](ClientDiagnostics.md) documents reporting modes, implementation, privacy, limits, and validation. [ClientDiagnosticsSentrySetup.md](ClientDiagnosticsSentrySetup.md) provides the operator setup and receiving-project verification procedure.

This guide names the current source files and methods. Java fragments marked **design sketch** describe proposed changes, require integration and tests, and are not compiled replacement files. Existing behavior excerpts are identified separately.

## Capture evidence before changing algorithms

Use a build with an identifiable `diagnosticsBuildId`. Start in `/veiled-diagnostics mode local`; remote collection is optional. Immediately after a visible hitch, run `/veiled-diagnostics export` and preserve the resulting incident JSON outside its retention directory. If sampled execution, allocation, or waiting evidence is needed, start `/veiled-diagnostics profile start` before reproducing the problem and save it with `profile stop` before changing modes. Raw JFR has a broader privacy surface than the sanitized incident JSON; review it before sharing. The operational details are in [ClientDiagnostics.md](ClientDiagnostics.md).

The automatic stall threshold is an initial reporting policy, not a definition of every visible hitch. It requires at least 50 ms and at least 3 times the prior baseline, after warmup; cooldown and allowance limits suppress some reports. Smaller eligible intervals remain in the bounded manual-export history until overwritten. Automatic detection also excludes menus, loading overlays, unfocused/minimized windows, and paused play. Use manual exports and JFR for map-screen tests. Constants and eligibility are in [ClientDiagnostics][diagnostics] and [ClientFlightRecorder][recorder].

Keep the build, installed mods, scene, render distance, framebuffer resolution, shaders, frame limit, VSync, and relevant graphics settings recorded for each comparison. The current report does not populate the `frame_limit` or `transparency` context fields; record those separately. A different whole computer is a confounded GPU comparison because its CPU, memory, OS, and software environment can also differ.

Use controlled comparisons, changing the named condition while keeping the others fixed:

| Comparison | What it distinguishes | Evidence to retain |
| --- | --- | --- |
| Walk and sprint over the same already loaded route | Movement-related work or presentation changes without intentionally introducing new terrain | Frame intervals, movement flags, stage timelines, and route notes kept outside uploaded telemetry |
| Repeat that route, then traverse an area not yet visited in the current run | Warm geometry and terrain versus chunk loading, cache growth, and initial construction | `VOICE_CHUNK_INVALIDATION`, `VOICE_CAPTURE`, work counts, and JFR |
| No active voice channels, then an active directly visible speaker, then an occluded speaker | Voice routing eligibility and the additional scene-capture/solver path | `VOICE_TICK`, capture/finalization spans, and active-speaker work counts |
| Spatial voice enabled and disabled with otherwise identical voice traffic | The custom spatial presentation path | Frame intervals and voice spans; restart after changing `voice-spatial.json`, because settings load at startup |
| Guidance inactive, then an outstanding meeting or return-home destination | Navigation work admitted by the actual phase/target policy | Phase, `NAVIGATION_OBSTACLES`, and route correctness |
| No map interaction, then map viewing/editing, then closing the screen and continuing movement | Map cache population and later maintenance | Manual exports/JFR, texture-cache counters, and elapsed time since map use |
| No shutter request, then an actual camera exposure | Screenshot readback and preparation | `PHOTO_PREPARE`, photograph failure points, and capture timing |
| Same investigation on an affected NVIDIA client and an unaffected comparison client | Whether the same measured operation correlates with the hardware report | Build, backend, GPU/driver identity, settings, and the differences between machines |

The voice settings and restart behavior are in [VoiceSpatialSettings][voice-settings]. The navigation and photograph eligibility rules are described below. Cold and warm are experiment conditions, not claims that a restart empties an OS or driver cache. Define which cache or route history was reset in the test notes. An empty active-speaker set and a disabled spatial presentation setting are also different conditions: chunk hooks and retained cache state must be checked rather than assumed absent.

Repeat comparable trials and alternate their order to expose warmup and order effects. Keep the raw interval distributions and observation duration. Sentry event counts alone cannot estimate the stutter rate because report quotas, queues, and delivery affect those counts. Exclude `veiled.kind:test_upload` events from this analysis.

## Interpret the measured boundaries

The application interval is measured between successive entries to `Minecraft.runTick(boolean)` by [ClientDiagnosticsMixin][frame-mixin]. It includes work and waits between those entries, including presentation and frame limiting. It is not a GPU timestamp, a monitor presentation timestamp, or an isolated CPU duration.

All work spans use elapsed wall time. Scheduling delays, GC, and waits inside an operation increase its span. `CLIENT_TICK` contains subsystem tick work, and `VOICE_TICK` contains capture and finalization. **Do not sum nested spans as if they were independent costs.** Compare their start/end ranges against the long application interval. Completed spans appear in the history; an operation still running at report time does not yet contribute a completed span. See [ClientDiagnostics][diagnostics] and [ClientFlightRecorder][recorder].

The report has a context snapshot, not a movement/phase record for every historical frame. An automatic stall uses the preceding interval's coarse context. A manual export uses the context available when it is requested, so its sprinting flag must not be assigned to every earlier frame in the ring. Preserve controlled-run notes and compare the time ranges of the specific incident. [Source: frameBoundary and exportLocal in ClientDiagnostics][diagnostics].

| Observation | Supported interpretation | Next discrimination |
| --- | --- | --- |
| `VOICE_CHUNK_INVALIDATION` overlaps the hitch and inspects a large retained cache | The current chunk-change path performed a full geometry-cache scan | Compare chunk-indexed invalidation while preserving scene invalidation and eviction |
| `VOICE_CAPTURE` dominates the voice span | Incremental world sampling consumed that wall-time interval | Compare cold/warm cells and JFR stacks; distinguish collision-shape work, allocation, and waiting |
| `VOICE_FINALIZE` spikes when a scene completes | Snapshot construction ran during the interval | Inspect outer-list copying/allocation and compare a tested ownership-transfer design |
| `VOICE_TICK` is long while capture/finalization are short | Other voice-tick work or a pause inside it remains | Inspect visibility, endpoint validation, channel pruning, and sampled stacks |
| `MAP_TEXTURE_MAINTENANCE` is long | Cache copying/sorting and any texture closures consumed that wall time | Distinguish sorting from resource closure before changing scheduling or retirement |
| `NAVIGATION_OBSTACLES` is long during eligible guidance | Local sampling plus candidate-edge revalidation consumed that wall time | Measure edge/collision work and world changes before adding reuse |
| `PHOTO_PREPARE` is long near an exposure | Screenshot callback processing, including copying, resize, flash, and image closure, was expensive | Profile those CPU operations separately; this span excludes the earlier readback wait |
| The application interval is long but these spans are short | These selected Veiled boundaries do not explain the missing time | Inspect JFR, uninstrumented client work, vanilla rendering, presentation waits, and a platform GPU trace when needed |

Work counts have different units: geometry cells inspected, capture cells appended, finalized input cells, loaded navigation block states read, texture-cache entries copied, or source photograph pixels copied. They are not GPU commands or universal cost weights. Navigation edge evaluation and texture closure can vary even with equal respective work counts. Their exact boundaries are in [VoiceRenderCoordinator][voice-coordinator], [ClientNavigationObstacleTracker][nav-obstacles], [MapTileRenderer][map-tiles], and [ClientPhotographCapture][photographs].

Short instrumented spans do **not** prove an NVIDIA driver defect. JFR can expose Java execution or waits without establishing GPU execution time. A graphics diagnosis needs evidence from the actual backend/device path and, where necessary, a compatible GPU/system trace correlated with the affected interval. Do not add raw OpenGL synchronization calls to this Minecraft renderer based on the GPU vendor alone.

## Index voice-cache invalidation by chunk

### Current implementation

[VeiledSpatialVoice.initialize][voice] registers chunk-load and chunk-unload hooks. When the event belongs to the active client level, `chunksChanged` forwards it to [VoiceRenderCoordinator.chunksChanged][voice-coordinator]. The coordinator stores shared cells in an access-order `LinkedHashMap<BlockPos, VoiceSceneCapture.CachedCell>`, bounded at 262144 entries. Each chunk event currently visits every key to remove cells in that chunk. The diagnostics patch uses an explicit iterator so it can count visits; it preserves the full-scan algorithm.

That is an avoidable scan, but it becomes a stutter-fix candidate only when its timing or sampled stacks correlate with the affected runs. Traversing unrelated cached chunks has no role in deciding which cached cells belong to the changed chunk. The access-order behavior does matter: `VoiceSceneCapture.capture` touches entries through `get`, and the eldest entries are evicted at the cap.

### Proposed cache abstraction

Add a chunk-to-position index beside the access-order map. Route every mutation through a small cache API. Do not expose a mutable `entrySet`, `keySet`, or backing map that can bypass index maintenance.

**Design sketch:** a proposed `IndexedVoiceCellCache` in `client.voice.geometry`, using existing `BlockPos` and `VoiceSceneCapture.CachedCell` types. Imports are shown so the types are explicit. It is not present in the diagnostics patch.

```java
package net.methanium.veiled.client.voice.geometry;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;

public final class IndexedVoiceCellCache {
    private record Chunk(int x, int z) {}

    private final int maximumEntries;
    private final LinkedHashMap<BlockPos, VoiceSceneCapture.CachedCell> cells =
        new LinkedHashMap<>(16, 0.75f, true);
    private final Map<Chunk, Set<BlockPos>> byChunk = new HashMap<>();

    public IndexedVoiceCellCache(int maximumEntries) {
        if (maximumEntries <= 0) throw new IllegalArgumentException("maximumEntries");
        this.maximumEntries = maximumEntries;
    }

    public VoiceSceneCapture.CachedCell get(BlockPos position) {
        return cells.get(position); // Preserve access-order promotion.
    }

    public void put(BlockPos position, VoiceSceneCapture.CachedCell cell) {
        BlockPos key = position.immutable();
        if (cells.put(key, Objects.requireNonNull(cell)) == null) {
            byChunk.computeIfAbsent(chunk(key), ignored -> new HashSet<>()).add(key);
        }
        while (cells.size() > maximumEntries) {
            var iterator = cells.entrySet().iterator();
            BlockPos eldest = iterator.next().getKey();
            iterator.remove();
            unindex(eldest);
        }
    }

    public void remove(BlockPos position) {
        if (cells.remove(position) != null) unindex(position);
    }

    public int invalidateChunk(int x, int z) {
        Set<BlockPos> positions = byChunk.remove(new Chunk(x, z));
        if (positions == null) return 0;
        for (BlockPos position : positions) cells.remove(position);
        return positions.size();
    }

    public void clear() {
        cells.clear();
        byChunk.clear();
    }

    private void unindex(BlockPos position) {
        Chunk key = chunk(position);
        Set<BlockPos> positions = byChunk.get(key);
        if (positions == null) throw new IllegalStateException("Missing chunk index");
        positions.remove(position);
        if (positions.isEmpty()) byChunk.remove(key);
    }

    private static Chunk chunk(BlockPos position) {
        return new Chunk(position.getX() >> 4, position.getZ() >> 4);
    }
}
```

Integrate it at `VoiceRenderCoordinator.sharedGeometry` with the existing entry cap. Change the shared-cache argument of [VoiceSceneCapture][voice-capture] to a small `get`/`put` abstraction, or explicitly change its constructors to the dedicated type. Preserve the independent constructor's intended behavior; a map-backed adapter can retain that constructor without exposing the indexed implementation's mutation paths. All access remains on the client thread, as required by `VoiceSceneCapture`.

In `VoiceRenderCoordinator.chunksChanged`, replace only the geometry-entry scan with `invalidateChunk(x, z)`. Continue the existing checks for `pendingRequest`, each speaker's accepted scene, the active capture, and the revision increment. **An empty index bucket must not return from the whole method.** A scene can overlap an unloaded chunk whose cells were recorded as unknown and never added to the cache. A later chunk load still invalidates that scene.

Keep `geometryChanged` removing an individual cell, and keep `reset` clearing both structures. [VeiledSpatialVoice.geometryChanged][voice] invalidates neighboring positions as well as the changed block; preserve that behavior across chunk boundaries for connected/context-dependent shapes. The new index adds memory and maintenance work to insertion, eviction, and removal, which must be included in the comparison.

If the diagnostic work count changes from all retained cells visited to indexed cells visited, keep that meaning explicit and compare build IDs. Do not compare the counts across implementations as though they measured equal operations.

### Acceptance criteria

Use operation-sequence tests against the original access-order cache as an oracle: insert, hit, replace, individual remove, chunk invalidate, capacity eviction, and clear. Verify equal surviving entries and eviction order, bounded size, no stale positions in the chunk index, and correct handling of negative coordinates and mutable `BlockPos` inputs.

Exercise block changes at chunk boundaries, chunk load after an unknown-cell capture, chunk unload during capture, world reset, and completion of a stale worker request. Accepted voice paths and invalidation/revision behavior must remain equivalent. Compare frame intervals and `VOICE_CHUNK_INVALIDATION` on the same populated-cache route; also check that extra index allocation has not moved the pause into capture or GC. Existing [VoiceRenderCoordinatorTest][voice-tests] covers speaker scheduling, not these new cache invariants.

## Budget capture time and reduce finalization work

### Current capture slices

[VoiceSpatialSettings.defaults][voice-settings] sets `captureCellsPerTick` to 8192. [VoiceSceneCapture.capture][voice-capture] stops after that cell count or scene completion. A cached cell, an unloaded cell, and a cell whose collision shape needs construction all consume a count, but they do not have a fixed time cost. The count limit bounds iterations, not elapsed time.

[VoiceRenderCoordinator.advanceCapture][voice-coordinator] already advances a scene across ticks and submits detached solver work only after completion. `VoiceRenderCoordinator.tick` also reuses a previous scene when its bounds and invalidation rules allow. The proposed change is an additional time budget; world sampling stays on the client thread.

**Design sketch:** a new method inside `VoiceSceneCapture` can use the existing `capture(ClientLevel, int)` operation while retaining the existing cell ceiling:

```java
public boolean captureWithinBudget(ClientLevel level, int maximumCells, long maximumNanos) {
    if (maximumCells <= 0 || maximumNanos <= 0) {
        throw new IllegalArgumentException("Capture budgets must be positive");
    }
    long started = System.nanoTime();
    int before = capturedCells();
    do {
        if (capture(level, 1)) return true;
    } while (capturedCells() - before < maximumCells
        && System.nanoTime() - started < maximumNanos);
    return false;
}
```

The sketch uses the existing cell sampler to show the stopping rule. For production, refactor its body into a private single-cell append operation if profiling shows repeated calls/checks matter. Add and validate the time-budget setting, pass it from `advanceCapture`, and retain the `try/finally` timing and actual cell delta. Select the time allocation from measured frame/tick requirements; no value has been benchmarked here.

This is a soft bound. A collision-shape call cannot be interrupted midway, so a single cell can overrun it. A game frame can also execute multiple client ticks. If those combined ticks remain the problem, account against a shared frame budget with an explicit lifecycle rather than claiming that a per-tick budget caps the whole frame.

When the time budget stops slices earlier, completing the same scene requires more ticks. Preserve least-recently-scheduled speaker fairness, cancellation when geometry changes, generation/revision checks, and existing accepted-path behavior while replacements are pending. Measure time until a replacement path becomes usable as well as the maximum slice duration, and define the acceptable update-latency tradeoff before selecting the budget.

### Snapshot ownership

`VoiceSceneCapture.finish` calls the [VoiceGeometrySnapshot constructor][voice-snapshot]. That constructor always traverses the full outer cell list, creates another outer list, and wraps it. Each non-null inner list is passed through `List.copyOf`; because `CachedCell` already makes its box lists immutable, it is incorrect to assume every inner call allocates another list. The guaranteed work is the outer traversal and outer allocation. Unknown cells are represented by `null`; known air uses an empty list.

If `VOICE_FINALIZE` and allocation evidence identify this work, introduce a narrowly scoped transfer of a completed capture's owned outer list. Keep the public snapshot constructor defensive for other callers. The capture builder must be sealed before transfer and reject subsequent `capture` or repeat `finish` calls. Its lists must not escape before sealing. The worker receives a detached snapshot, never `ClientLevel` or the mutable shared geometry cache.

**Design sketch:** the list assignment inside a proposed trusted snapshot construction path, after validating dimensions and exclusive ownership:

```java
// Only a sealed, completed VoiceSceneCapture may supply ownedCells.
// Every non-null inner list is already immutable through CachedCell.
this.cells = java.util.Collections.unmodifiableList(ownedCells);
this.openings = List.copyOf(ownedOpenings);
```

`Collections.unmodifiableList` is only a view. Its safety here depends on exclusive ownership and sealing; wrapping a list that another object can still mutate is insufficient. `List.copyOf(ownedCells)` is not an alternative because the outer list permits null entries. Preserve immutable captured opening positions and the snapshot's existing coordinate/indexing rules.

An alternative is to build the final outer representation incrementally and freeze it at completion. Preallocating the entire volume moves allocation to capture startup and can waste work for canceled scenes; measure that tradeoff. Moving a copy onto the worker requires a detached, sealed input and does not remove the copy's allocation or total work. Do not submit a live `VoiceSceneCapture` object that retains its mutable shared-cache reference as a shortcut.

Validate cell-by-cell equivalence for air, unknown chunks, collision shapes, and open doors; verify equal solver outcomes and that external mutation cannot alter a published scene. Test cancellation and world changes at completion. Add coverage beyond the bounds-only [VoiceSceneCaptureTest][capture-tests]. Retain the optimization only when finalization/tail intervals improve without slower or stale audible route updates.

## Schedule map maintenance and bound texture retirement

### Current rendering and maintenance

[MapTileRenderer.render][map-tiles] caches `DynamicTexture` objects in an `IdentityHashMap<PixelTile, Cached>`. A miss decodes the tile, fills a `NativeImage`, and creates a texture on the rendering path. [MapCanvasRenderer.beginFrame][map-renderer] resets the creation allowance to 12 per invocation, and production viewer/editor screens call it before rendering. That allowance limits new preparations; it does not limit cache-maintenance work.

[VeiledKeyMappings.register][key-mappings] calls `MapCanvasRenderer.trimTextures` from its client tick listener. `MapTileRenderer.trim` copies and sorts all cached entries by `lastUsed`, then closes textures until the cache is within its 32 MiB estimated pixel-payload limit and no remaining oldest entry exceeds the 120-second age limit. Those values come from `RETAINED_BYTES`, `TILE_BYTES`, and the cutoff in `MapTileRenderer`; they are not measurements of total driver memory. The loop has no disposal-count or elapsed-time limit.

The map screen need not still be open for this maintenance to run. A populated cache requires prior map rendering, however. Start by comparing a fresh run without map interaction against the same run after viewing or editing a map. A long maintenance span alone does not separate Java sorting, API resource destruction, driver waits, or GC.

### Maintenance cadence

If repeated sorting is the measured cost, a maintenance cadence can skip age-only passes while still checking memory pressure each tick.

**Design sketch:** add a gate inside `MapTileRenderer` and call it from `MapCanvasRenderer.trimTextures` instead of calling `trim` directly. The existing instrumented `trim` remains the actual maintenance pass:

```java
private boolean maintenanceStarted;
private long lastMaintenanceNanos;

void trimIfDue(long now, long minimumIntervalNanos) {
    if (minimumIntervalNanos <= 0) throw new IllegalArgumentException("minimumIntervalNanos");
    boolean overBudget = estimatedBytes() > RETAINED_BYTES;
    if (maintenanceStarted && !overBudget
            && now - lastMaintenanceNanos < minimumIntervalNanos) return;
    maintenanceStarted = true;
    lastMaintenanceNanos = now;
    trim();
}
```

Reset the gate when the cache is cleared, and select the cadence from measured results. This change intentionally permits expired entries to remain until a scheduled pass. It reduces pass frequency but **does not bound the longest pass**. A burst of expirations or an over-budget cache can still cause a full sort and many closes. Keep the texture policy tradeoff explicit.

### LRU maintenance and retirement

If sorting remains material, maintain eviction order as entries are used rather than reconstructing it each pass. Preserve identity-based lookup for `PixelTile`: replacing the `IdentityHashMap` with an ordinary equality-based map changes its contract. An identity lookup plus an explicit doubly linked usage list is an option. Every hit, creation, removal, and clear must update both structures; its maintenance cost also needs measurement.

If resource closure itself clusters into the hitch, a bounded retirement queue needs all of these properties:

- Live resource accounting includes textures removed from lookup but still waiting to be closed. Removing a cache entry is not equivalent to releasing its resource.
- New texture admission respects that live-resource accounting. A close budget alone permits allocation to outrun retirement. Reserve capacity before allocating/preparing a new texture, and release the reservation on failure.
- Under capacity pressure, retire eligible least-recently-used entries even when they are not old enough for age-based expiry. Otherwise a full cache can prevent new visible tiles from appearing until old entries expire.
- Bound the pending retirement queue and drain it at a verified safe client/render lifecycle boundary. `TileState` retains the `DynamicTexture` for later GUI rendering; do not close a texture still referenced by an extracted state. Verify Minecraft's resource lifetime contract before selecting that boundary.
- Keep `DynamicTexture` lifecycle operations on the supported thread/API. Moving `close` to a generic executor is not a resource-lifetime fix. No raw GPU fence or driver-specific API is prescribed here.
- Make clear, disconnect, reload, and shutdown close each owned texture exactly once, including retired entries. A closed resource must never return to lookup or a future GUI state.

**Design sketch:** the accounting invariant if a proposed `retiredTextures` collection owns resources no longer in `textures`:

```java
long accountedTextureBytes() {
    return ((long) textures.size() + retiredTextures.size()) * TILE_BYTES;
}

boolean canAdmitTexture() {
    return accountedTextureBytes() + TILE_BYTES <= RETAINED_BYTES;
}
```

This fragment is not the retirement algorithm. It assumes no resource appears in both collections and that synchronous admission has no outstanding reservations; add reservation accounting if preparation is made asynchronous. Its byte count remains an estimate of pixel payload. If the visible working set exceeds the chosen resource allowance, define a fallback representation or visual policy; a queue cannot make that working set fit.

### Validation and benchmark repair

Test cold and warm rendering, repeated immutable drawing revisions, zoom, panning, closing/reopening, resize, and cache clearing. Verify eventual visible-tile coverage when the working set fits, stable fractional-zoom edges, identity-based reuse, and no use after close. Track admissions, live/retired resources, and closes, including exception cleanup. Compare frame-interval tails and memory retention as well as maintenance time.

Before using [CartographyRenderPerformanceGameTest][map-benchmark] as performance evidence, repair its fixture: `BenchmarkScreen.extractRenderState` calls `MapCanvasRenderer.render` without `MapCanvasRenderer.beginFrame`. The shared preparation allowance can be exhausted instead of renewing for each extraction. Add that call and verify all intended visible tiles become prepared before labeling a measurement warm. The same test's `benchmarkVertices` exercises `MapCanvasRenderer.RasterState`; production raster rendering uses `MapTileRenderer.TileState`. A span-raster vertex result is not a benchmark of current texture uploads, maintenance, or GPU rendering. These fixture changes are proposed, not included in the diagnostics patch.

## Restrict navigation conclusions to eligible guidance

[ClientNavigationService.tick][nav-service] already exits before obstacle work if there is no matching graph/world/required target, if the destination is reached, or if the phase/position kind is ineligible. Server-provided access must also permit guidance. [NavigationGuidancePolicy.active][nav-policy] is the existing policy:

```java
return switch (kind) {
    case HOUSE -> phase == MatchPhase.RETURN_HOME;
    case MEETING_SEAT, EXECUTION_SLOT -> phase == MatchPhase.MEETING;
    case FREE -> false;
};
```

Do not add a second phase policy or introduce client role rules as a performance shortcut. Ordinary movement outside eligible guidance does not reach `ClientNavigationObstacleTracker.update` through this service. During eligible guidance, periodic validation occurs on the `tick % 10 == 0` branch, but planning can also call `update` when it has no obstacle snapshot. It is incorrect to describe all obstacle work as limited to that periodic branch.

The [tracker][nav-obstacles] samples the bounded neighborhood around the player, reconstructs collision obstacles, and revalidates nearby candidate edges. Its span covers that whole operation. The detached planner already runs on a worker. Completion-time route smoothing and `ClientNavigationShortcutValidator` world checks run on the client callback and are outside `NAVIGATION_OBSTACLES`; inspect them when navigation is implicated but that span is short.

Only add snapshot reuse if this stage is measured to matter and the invalidation sources are complete. A usable design needs the observed center, graph/world generation, and changes to the sampled geometry and its neighbors. Chunk load/unload and stationary block changes must invalidate it. A movement-only cache key is insufficient: a door or neighboring collision shape can change while the player stays still. Preserve the existing access revision, target, phase, climb/airborne rules, and rejection of stale search results. Keep live `ClientLevel` reads on the client thread and send only detached data to workers.

Validate equivalent obstacles and edge changes for repeated stationary updates, movement across the sampled volume, doors/trapdoors, hazards, climb transitions, unloaded chunks becoming loaded, world/graph replacement, destination changes, and revoked access. Compare guidance presentation and accepted routes, not merely update duration. Existing [navigation tests][nav-tests] and [NavigationSearchControllerTest][nav-search-tests] provide starting points; [ClientNavigationCacheTest][nav-cache-tests] tests artifact reuse and does not establish local-obstacle cache correctness.

## Optimize photography only when a shutter overlaps the hitch

[CameraCaptureMixin][camera-mixin] invokes `ClientPhotographCapture.capturePendingFrame` from `GameRenderer.renderItemInHand`. That invocation alone does not perform a screenshot. [capturePendingFrame][photographs] immediately returns when `WAITING_FOR_FRAME` is empty. `captureAtShutter` queues a request, and only a queued request reaches `Screenshot.takeScreenshot`.

The screenshot callback currently copies the full source image into a `BufferedImage`, crops/resizes to the source-defined 640 by 360 output, optionally applies [CameraFlashEffect][flash], and stores a frame. JPEG encoding runs on the bounded encoder worker after the exposure grant is available. `PHOTO_PREPARE` measures callback work and image closure; it does not measure time between screenshot submission and callback invocation. An exposure near a hitch is a reason to inspect this path; ordinary sprinting without an exposure is not.

If callback CPU work is the measured problem, separate readback ownership from resize/flash processing. Keep the screenshot at the existing capture point so the photograph still corresponds to the intended world frame. Do not move the screenshot itself to a later worker task.

**Design sketch:** detach pixel data while the callback owns the `NativeImage`, then hand the detached object to a bounded preparation stage. This preserves the existing channel mask and does not claim to reduce full-frame copying:

```java
private record ReadbackPixels(int width, int height, int[] rgb) {}

private static ReadbackPixels detach(com.mojang.blaze3d.platform.NativeImage image) {
    int width = image.getWidth();
    int height = image.getHeight();
    int[] rgb = new int[Math.multiplyExact(width, height)];
    for (int y = 0; y < height; y++) {
        for (int x = 0; x < width; x++) {
            rgb[y * width + x] = image.getPixel(x, y) & 0x00FFFFFF;
        }
    }
    return new ReadbackPixels(width, height, rgb);
}
```

The array is mutable, so exclusive ownership is part of the handoff contract. The worker must not receive a `NativeImage` that the callback's `try (image)` closes. Reserve bounded queue/memory capacity before allocating the detached full-resolution frame; if admission fails, release resources and use the existing failure/cancel path. A queue bounded only by task count does not establish a fixed byte bound when framebuffer dimensions vary.

Rebuild the same full-size `BufferedImage` from the detached data on the worker and preserve the existing crop rectangle rounding, bicubic resize, output dimensions, flash calculation, and JPEG policy. Extend the preparation-to-grant state machine rather than uploading early: request cancellation, disconnect, rejected grants, and match changes must still discard work. Confirm the screenshot callback's execution context for the target Minecraft version; schedule client state/network interactions through the existing client executor.

Copying only the source crop is a further candidate if full-frame copying remains material. It needs pixel comparisons at crop borders: an image containing only the crop can change interpolation samples compared with resizing a subrectangle of the original full image. Preserve any required sampling neighborhood and the coordinate offsets, or retain the full image. Do not label a crop-only rewrite equivalent without testing it.

Validate output against the current implementation at supported focal lengths, aspect ratios, flash settings, and crop boundaries. Reuse [CameraProjectionTest][projection-tests] and [CameraFlashEffectTest][flash-tests], and add end-to-end pixel/output and cancellation/queue tests. Measure both shutter-to-ready latency and the affected frame interval; merely moving work to a worker does not prove that the screenshot wait or memory pressure is resolved.

## Implementation and release gates

Implement only the candidate supported by the captured evidence, in a distinct change with a new build ID. Retain the diagnostics boundaries so the same controlled route can compare work counts, operation durations, application intervals, and correctness before and after it. If the selected operation improves but the reported hitch does not, retain that distinction in the result.

The supplied implementation has isolated recorder/storage/queue/SDK checks documented in [ClientDiagnostics.md](ClientDiagnostics.md). A full project compilation was attempted but blocked before Gradle project configuration by the environment's filesystem mount lookup. No full Fabric client launch, NVIDIA reproduction, or production modpack compatibility result is claimed. Complete Java/Fabric compilation and run the targeted tests in the normal development environment before distributing the build. The unrelocated Sentry dependency also requires a target-modpack compatibility check. Use [ClientDiagnosticsSentrySetup.md](ClientDiagnosticsSentrySetup.md) to validate the actual destination, attachment access, and project privacy settings; a local test acknowledgment is not receipt by that project.

Acceptance of a stutter fix requires an affected-client reproduction and a comparable run with the change, preserved gameplay/presentation behavior, and no displaced pause or unbounded resource growth. An AMD or Intel comparison supplies additional evidence about the vendor-specific report, but it does not replace reproduction on the affected setup. Keep changes to client observation and presentation separate from Veiled's authoritative server rules.

[diagnostics]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnostics.java
[recorder]: ../src/java/net/methanium/veiled/debug/client/ClientFlightRecorder.java
[frame-mixin]: ../src/java/net/methanium/veiled/mixin/client/ClientDiagnosticsMixin.java
[voice]: ../src/java/net/methanium/veiled/client/voice/VeiledSpatialVoice.java
[voice-settings]: ../src/java/net/methanium/veiled/client/voice/VoiceSpatialSettings.java
[voice-coordinator]: ../src/java/net/methanium/veiled/client/voice/VoiceRenderCoordinator.java
[voice-capture]: ../src/java/net/methanium/veiled/client/voice/geometry/VoiceSceneCapture.java
[voice-snapshot]: ../src/java/net/methanium/veiled/client/voice/geometry/VoiceGeometrySnapshot.java
[voice-tests]: ../src/test/java/net/methanium/veiled/client/voice/VoiceRenderCoordinatorTest.java
[capture-tests]: ../src/test/java/net/methanium/veiled/client/voice/geometry/VoiceSceneCaptureTest.java
[map-tiles]: ../src/java/net/methanium/veiled/client/screen/MapTileRenderer.java
[map-renderer]: ../src/java/net/methanium/veiled/client/screen/MapCanvasRenderer.java
[key-mappings]: ../src/java/net/methanium/veiled/client/VeiledKeyMappings.java
[map-benchmark]: ../src/gametest/java/net/methanium/veiled/client/screen/CartographyRenderPerformanceGameTest.java
[nav-service]: ../src/java/net/methanium/veiled/client/navigation/ClientNavigationService.java
[nav-obstacles]: ../src/java/net/methanium/veiled/client/navigation/ClientNavigationObstacleTracker.java
[nav-policy]: ../src/java/net/methanium/veiled/navigation/NavigationGuidancePolicy.java
[nav-tests]: ../src/test/java/net/methanium/veiled/navigation/NavigationTest.java
[nav-search-tests]: ../src/test/java/net/methanium/veiled/navigation/NavigationSearchControllerTest.java
[nav-cache-tests]: ../src/test/java/net/methanium/veiled/client/navigation/ClientNavigationCacheTest.java
[camera-mixin]: ../src/java/net/methanium/veiled/mixin/client/CameraCaptureMixin.java
[photographs]: ../src/java/net/methanium/veiled/client/ClientPhotographCapture.java
[flash]: ../src/java/net/methanium/veiled/client/item/CameraFlashEffect.java
[projection-tests]: ../src/test/java/net/methanium/veiled/client/item/CameraProjectionTest.java
[flash-tests]: ../src/test/java/net/methanium/veiled/client/item/CameraFlashEffectTest.java
