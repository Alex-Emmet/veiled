# Client diagnostics implementation

This chapter explains how to integrate the supplied diagnostics patch into the source from `Veiled(20261107-150141).zip`. The patch implements the recorder, selected error hooks, local storage, explicit upload permission, Sentry transport, commands, and local JFR profiling. It does not implement the later performance optimizations described in [ClientStutterInvestigation.md](ClientStutterInvestigation.md).

Use [ClientDiagnosticsSentrySetup.md](ClientDiagnosticsSentrySetup.md) for the receiving project, [ClientDiagnosticsValidation.md](ClientDiagnosticsValidation.md) for acceptance checks, and [ClientDiagnostics.md](ClientDiagnostics.md) for the complete field, command, and limit reference.

The Java snippets below are excerpts or insertion patterns. The patch and linked source files contain complete implementations, imports, cleanup paths, and tests. Do not combine these excerpts with another generic Sentry initializer.

## Apply the patch to the matching source

From the project root, first review existing changes and check the patch:

```bash
git status --short
git apply --check /path/to/Veiled-client-diagnostics/veiled-client-diagnostics.patch
```

If the check succeeds against the intended checkout, apply it:

```bash
git apply /path/to/Veiled-client-diagnostics/veiled-client-diagnostics.patch
```

The bundle's `changes/` directory mirrors every changed project file. Use it to inspect or manually merge a rejected hunk. Copying an entire file over a newer checkout would also replace unrelated changes in that file.

The complete patch includes its documentation. Applying it does not create a Sentry project, configure a destination, upload a report, or change the authoritative rules engine. The remaining project setup is an explicit operator action, and the local client's reporting mode controls uploads.

## Keep telemetry outside the rules engine

The existing Gradle configuration separates `net/methanium/veiled/client/**` and `mixin/client/**` into the client source set. Preserve that boundary. The portable recorder and serialization classes belong under `debug/client`; they contain no Minecraft, Fabric, or Sentry dependencies. [Source: build.gradle][build]

| Location | Responsibility |
| --- | --- |
| `debug/client/ClientFlightRecorder.java` | Bounded monotonic frame and operation history |
| `debug/client/DiagnosticStage.java` | Fixed operation identifiers |
| `debug/client/DiagnosticFailurePoint.java` | Fixed error-boundary identifiers |
| `debug/client/SanitizedFailure.java` | Detached exception type/stack representation |
| `debug/client/DiagnosticReport.java` | Allowlisted report data and stable grouping identity |
| `debug/client/DiagnosticJson.java` | Explicit JSON encoding |
| `debug/client/DiagnosticReportStore.java` | Bounded local incident publication |
| `debug/client/DiagnosticWorkQueue.java` | Bounded background work and priority cleanup |
| `client/diagnostics/ClientDiagnostics.java` | Minecraft adapter, context, permission, reporting policy and lifecycle |
| `client/diagnostics/ClientDiagnosticsSettings.java` | Local mode and destination persistence |
| `client/diagnostics/ClientDiagnosticsCommands.java` | Client-side user controls |
| `client/diagnostics/SentryDiagnosticTransport.java` | Explicit Sentry event conversion and sending |
| `client/diagnostics/LocalDiagnosticProfile.java` | Explicit local JFR recording |
| `mixin/client/ClientDiagnosticsMixin.java` | Frame boundary and vanilla crash-report hooks |

These paths are relative to `src/java/net/methanium/veiled/`. The report may contain the public match phase name, but it never serializes a `Match`, a player view, a role, an ability request, or a network payload. The rules engine remains authoritative; telemetry only observes adapter operations. [Sources: facade][facade], [report][report]

## Add the SDK and build identity

In [gradle.properties][properties], the patch pins the SDK used by the isolated integration tests:

```properties
sentry_version=8.62.0
```

Add these entries to the existing dependency block in [build.gradle][build]:

```groovy
clientImplementation("io.sentry:sentry:${project.sentry_version}") {
    transitive = false
}
include("io.sentry:sentry:${project.sentry_version}") {
    transitive = false
}
testImplementation("io.sentry:sentry:${project.sentry_version}") {
    transitive = false
}
```

`clientImplementation` supplies client compilation. Loom's `include` supplies the library in the distributed mod. The test dependency lets the SDK integration tests construct and inspect real envelopes. This selects the core Java SDK; no Log4j appender, Java agent, Android integration, or native profiling component is added. The SDK license is included at `src/resources/META-INF/licenses/sentry-LICENSE.txt`. [Sources: build][build], [adapter test][transport-test]

The nested library remains in the original `io.sentry` namespace. A separate client instance does not provide classloader isolation. Another mod can affect the runtime SDK version, so validate the actual modpack. If coexistence testing finds a conflict, relocation requires a separate build change with jar and runtime validation; silently weakening the SDK privacy configuration is not a compatibility fix. [Sources: transport][transport], [validation guide](ClientDiagnosticsValidation.md)

Create [src/resources/veiled-diagnostics-build.properties][build-resource]:

```properties
version=${version}
build=${diagnosticsBuildId}
```

Merge the following into the existing `processResources` block, retaining the existing `fabric.mod.json` processing:

```groovy
def diagnosticsBuildId = providers.gradleProperty("diagnosticsBuildId")
    .orElse("development").get()
inputs.property "diagnosticsBuildId", diagnosticsBuildId

filesMatching("veiled-diagnostics-build.properties") {
    expand version: version, diagnosticsBuildId: diagnosticsBuildId
}
```

`version` is already declared in that block in the supplied project. Registering the build ID as a task input prevents a changed ID from reusing the previous processed resource. The facade reads these values in its constructor, before graphics metadata is available, and keeps an immutable release string. A startup report therefore does not depend on the later device-information refresh. [Sources: build][build], [facade constructor][facade]

For a shared build, commit the intended changes first, then build from that revision:

```bash
bash ./gradlew build -PdiagnosticsBuildId="$(git rev-parse HEAD)"
```

The existing [flake.nix](../flake.nix) supplies `jdk25` and Git. On a development machine using that environment, enter it with `nix develop` before the Gradle command. Node is an additional prerequisite for the standalone JSON boundary check; it is not currently included in that flake.

Do not label an uncommitted patched checkout only with its previous `HEAD`. Supply a distinct investigation build ID for such an experiment, or commit it before building. Keep a record linking that identifier to its exact source diff. The facade selects `development` for the default ID and `production` for any other ID; an arbitrary non-default investigation ID is not automatically a staging environment. [Source: enqueue in the facade][facade]

## Record frame intervals without an event per frame

[ClientFlightRecorder][recorder] stores primitive arrays for frame starts/durations and span stage/start/duration/work counts. Normal writes do not construct a JSON object, a stack trace, or an SDK event. A snapshot copies bounded primitive arrays under the recorder monitor and builds detached records after releasing it.

The facade supplies these initial policy values:

```java
private static final int FRAME_CAPACITY = 2048;
private static final int SPAN_CAPACITY = 2048;
private static final long SLOW_FRAME_NANOS = 50_000_000L;
private static final long REPORT_COOLDOWN_NANOS = 60_000_000_000L;
private static final int MAX_STALL_REPORTS = 12;

private static ClientFlightRecorder newRecorder() {
    return new ClientFlightRecorder(
        FRAME_CAPACITY, SPAN_CAPACITY, SLOW_FRAME_NANOS,
        3.0, REPORT_COOLDOWN_NANOS, MAX_STALL_REPORTS);
}
```

These are chosen initial bounds. The constructor validates its inputs. The automatic detector requires both the absolute and relative thresholds after baseline warmup. It uses `System.nanoTime()` differences for elapsed time and a separate wall-clock timestamp for report correlation. Do not replace elapsed time with `currentTimeMillis()`, and do not assume a valid `nanoTime()` value must be positive. The standalone tests cover signed origins and wrap. [Sources: recorder][recorder], [recorder checks][recorder-check]

Add [ClientDiagnosticsMixin][mixin] to the `client` list in [veiled.mixins.json][mixins]. Its frame injection is:

```java
@Inject(method = "runTick(Z)V", at = @At("HEAD"))
private void veiled$recordFrameBoundary(
        boolean advanceGameTime, CallbackInfo callback) {
    try {
        ClientDiagnostics.frameBoundary((Minecraft) (Object) this);
    } catch (RuntimeException | LinkageError ignored) {
        // Diagnostic failures must not prevent the next frame.
    }
}
```

Successive entries measure an application interval that includes the preceding render, submission/presentation, limiter and intervening loop work. They are not GPU timestamp queries and do not measure when the display showed a frame. Runtime verification of this target is still required on the actual Minecraft build. [Source: mixin][mixin]

In the facade, eligibility is based on the active client state:

```java
boolean eligible = client.level != null && client.player != null
    && client.getWindow().isFocused()
    && !client.getWindow().isIconified()
    && !client.isPaused()
    && client.gui.screen() == null
    && client.gui.overlay() == null;
```

The recorder requires eligible continuity across the interval. Menus, loading, refocusing and level changes reset that continuity and warmup. A baseline exists before reporting a relative spike. Stalls suppressed by cooldown or allowance do not train the baseline. The baseline is intentionally an incident detector, not a full statistical distribution of normal frame times. [Sources: frameBoundary][facade], [frame][recorder]

Attribute a detected interval to the previous sprinting/phase values. Reading only the new state at the end of an interval can label a hitch with an action that began after it. The facade preserves `previousSprinting`, `previousMoving`, `previousPhase` and `previousScreen` for this purpose. It does not collect a per-frame position or player identifier. [Source: frameBoundary][facade]

## Register lifecycle hooks in the client initializer

In [VeiledClient.onInitializeClient][client], initialize diagnostics before Veiled registers its other client tick work:

```java
net.methanium.veiled.client.diagnostics.ClientDiagnostics.initialize();
```

At the end of that method, after the other tick listeners:

```java
net.methanium.veiled.client.diagnostics.ClientDiagnostics.registerTickEnd();
```

`initialize()` registers commands, the start tick boundary, graphics-environment refresh after client startup, disconnect reset, and shutdown. `registerTickEnd()` finishes the `CLIENT_TICK` span after Veiled's other end listeners. This measures the interval between those callbacks; it does not claim to instrument every task performed by every mod. [Source: lifecycle callbacks][facade]

The graphics context is refreshed periodically on the client thread through `RenderSystem.tryGetDevice().getDeviceInfo()`. The diagnostic worker receives detached strings and numeric values, not a renderer or a `ClientLevel`. No raw OpenGL query or forced GPU synchronization is added. The fields named `window_width` and `window_height` are framebuffer dimensions. The reserved `frame_limit` and `transparency` keys are not populated by this patch. [Source: refreshEnvironment][facade]

## Instrument work with fixed stages and actual units

Use a `try/finally` around the existing operation. Do not build event names from positions, player names, request IDs, or role data. The implemented capture span in [VoiceRenderCoordinator][voice-coordinator] follows this pattern:

```java
int cellsBefore = capture.capturedCells();
long captureStarted = ClientDiagnostics.start();
boolean complete;
try {
    complete = capture.capture(level, settings.captureCellsPerTick());
    captureNanos = System.nanoTime() - started;
} finally {
    ClientDiagnostics.finish(
        DiagnosticStage.VOICE_CAPTURE,
        captureStarted,
        capture.capturedCells() - cellsBefore);
}
```

Here `started`, `captureNanos`, `level`, `settings`, and `capture` are the existing locals/fields in the enclosing method. The complete patch preserves its control flow. The `capturedCells()` accessor added to [VoiceSceneCapture][voice-capture] returns the number of cells already added, including unloaded cells represented as unknown.

Use work completed or inspected by the operation, not its configured maximum. An early-returning capture should report the cells it actually visited. Record `VOICE_FINALIZE` separately around `capture.finish(revision)` so a snapshot-copy cost is not hidden inside the incremental budget. [Sources: coordinator][voice-coordinator], [capture][voice-capture]

For chunk invalidation, the patch replaces the equivalent `removeIf` traversal with an iterator so it can count inspected cache entries. This is instrumentation, not the chunk-indexed optimization. For textures, it records the entries copied into the trimming pass, not only the textures removed. The investigation chapter explains why those distinctions matter. [Sources: chunksChanged][voice-coordinator], [MapTileRenderer.trim][map-tiles]

Add a new stage only when it corresponds to an operation whose duration or work count can answer a concrete question. Extend `DiagnosticStage`, place the span around that operation, and document its units. A fixed enum makes the exported schema reviewable and prevents labels from becoming an accidental game-data channel. [Source: DiagnosticStage][stages]

## Capture faults at existing recovery boundaries

At a boundary that already catches an unexpected failure, add a report without changing the original recovery. For the voice worker, the existing branches remain separate:

```java
} catch (InterruptedException exception) {
    Thread.currentThread().interrupt();
} catch (java.util.concurrent.ExecutionException exception) {
    ClientDiagnostics.error(
        DiagnosticFailurePoint.VOICE_SOLVER,
        exception.getCause());
    // Continue the existing pending-request and cache recovery.
}
```

This is an excerpt, not a replacement for the enclosing method. Keep the complete recovery logic in [VoiceRenderCoordinator][voice-coordinator]. The same reporting pattern is added to navigation search/artifact failures and photograph submission/processing/encoding/viewer failures. The full mapping is in [ClientDiagnostics.md](ClientDiagnostics.md).

Do not convert every rejected interaction into an error. The existing photograph byte-limit rejection remains a normal user-facing outcome. Supported interruption/cancellation wrappers are excluded. The facade also avoids constructing a normal report for a directly supplied `VirtualMachineError` or `ThreadDeath`. [Sources: error][facade], [expected][failure], [ClientPhotographCapture][photo-capture]

The vanilla crash hook captures only `report.getException()` from `Minecraft.saveReport`, not the full crash report. A final crash has its own bounded allowance and priority queue admission so previously admitted recoverable faults do not consume that allowance. The attempt still depends on the JVM and worker making progress. It cannot guarantee receipt after native failure, forced termination or permanent deadlock. [Sources: crash mixin][mixin], [error and admitError][facade]

## Sanitize before queueing or invoking the SDK

The report is a detached record. Its payload boundary includes only these categories:

```java
public enum Kind { ERROR, FRAME_STALL, MANUAL, TEST_UPLOAD }

public record Frame(
    String declaringClass, String method, String sourceFile, int line) { }

public record Cause(String type, List<Frame> frames) { }
```

The two stack records above belong to `SanitizedFailure`; `Kind` belongs to `DiagnosticReport`. Their full implementations defensively copy lists. The report constructor filters context keys against its explicit allowlist and bounds their values. [Sources: report][report], [failure][failure]

`SanitizedFailure.capture` retains exception type and bounded stack frames without reading `getMessage()`, `getLocalizedMessage()`, or `toString()`. It excludes suppressed exceptions and strips source paths to permitted Java basenames. Cause traversal is bounded and detects cycles. The boundary tests include a throwable whose message/string methods throw, proving capture does not call those methods. [Sources: sanitizer][failure], [boundary checks][boundary-check]

The error fingerprint includes the fixed failure point, cause types and selected class/method frames. It excludes messages, line offsets, player identity, driver and release. This keeps grouping independent of a line-number change while preserving device and release as filterable context. A different failure can still share that sanitized shape; inspect the actual frames and boundary before deciding two reports have the same cause. [Source: fingerprint][failure]

JSON is written explicitly by [DiagnosticJson][json]. Avoid replacing it with serialization of an arbitrary Minecraft view or domain object: a future field added to that object would then become a telemetry field without a deliberate schema change. Add safe diagnostic facts by extending the allowlist, providing them in `context` or `refreshEnvironment`, and extending the privacy tests.

The JSON `kind` uses the uppercase enum name, for example `FRAME_STALL`. The Sentry tag uses lowercase, for example `veiled.kind:frame_stall`. Timeline timestamps are offsets relative to the report trigger. The top-level wall-clock timestamp is `unix_millis`; it is not a replacement for monotonic interval arithmetic. [Sources: JSON][json], [Sentry event conversion][transport]

## Preserve the permission that existed when an event was observed

Reading the current mode only when sending is insufficient. A background failure can begin under `LOCAL`, finish after the player enables uploads, and otherwise inherit that later permission. A queued SDK event can also outlive the client setting that admitted it. The facade handles these as separate boundaries. [Source: Observation and enqueue][facade]

The observation owns an immutable tuple, published through a volatile reference:

```java
private record Observation(
    Authorization token,
    ClientDiagnosticsSettings settings,
    ClientFlightRecorder recorder) { }

private volatile Observation observation;
```

At entry to error capture, frame capture, or a manual command, retain the current observation and pass that same value through enqueue. A validity check compares its token with the current one and tests whether the token was revoked. The captured mode determines which report kind was authorized. Never replace that captured mode with a new setting while a report is being prepared. [Source: collecting and enqueue][facade]

An accepted mode command revokes the old token, creates a new recorder and publishes the next state. Remote permission is withheld until the explicit choice has been saved. Starting a new recorder prevents a new remote incident from attaching the preceding local history. Clearing diagnostics also publishes a new token and recorder, even though it preserves the selected mode. [Source: mode and clearLocal][facade]

Settings persistence is performed by the explicit command, not by a normal frame callback. If saving fails, remote reporting remains disabled for that session and the command warns that the on-disk setting still needs repair before restart. Do not suppress that warning: an unwritable file cannot durably record the player's new choice. Cleanup is queued even when persistence fails. [Sources: settings.save][settings], [mode][facade]

Do not let the worker keep a mutable `Throwable`, game state object, or global Sentry scope while waiting. Its inputs are the detached report and observed permission. The transport has its own permission check because Veiled's worker and the SDK sender are different queues. [Sources: enqueue][facade], [transport][transport]

## Bound background work and reserve cleanup capacity

The worker in [DiagnosticWorkQueue][work-queue] has a bounded queue, a single daemon worker, and `AbortPolicy`. It never runs rejected work on the submitting game thread. Each job owns its `CompletableFuture` so removing a queued job can also complete its result.

The important control pattern is:

```java
synchronized (submissionLock) {
    executor.getQueue().drainTo(discarded);
    accepted = execute(work);
}
completeDiscarded(discarded);
```

This excerpt omits the stopping checks and shutdown branch; keep the complete class from the patch. The replacement control is admitted before discarded futures are completed. Completing them outside the lock matters because callbacks can submit another job or mode command. Tests exercise that reentry instead of relying on timing sleeps. [Sources: replacePending][work-queue], [queue checks][queue-check]

Use ordinary submission for reports, exports and profile commands. Use the control path for mode cleanup, clearing, final crash admission and shutdown. A newer control can supersede an older queued control, so each must carry the full profile/transport cleanup intent. A job already claimed by the worker is allowed to finish; permission gates still control whether it can submit remotely. [Source: facade control calls][facade]

[DiagnosticReportStore][store] writes an incident to a temporary file and then publishes it with an atomic move when the filesystem supports that operation. It prunes only recognized incident JSON files. A newly published report always keeps its retention slot, even if filesystem modification times tie or an older file has a future timestamp. JFR files live in a separate subdirectory and are not part of JSON retention.

Local publication happens before remote submission. If writing the local report fails, the remote send is not attempted. This policy keeps the local artifact as the first diagnostic record and avoids an automatic replay queue. The cost is that a client with an unwritable report directory cannot send these reports until that local failure is corrected. [Source: enqueue][facade]

## Construct an owned Sentry client

The receiving project is configured separately in [the setup chapter](ClientDiagnosticsSentrySetup.md). In the mod, [SentryDiagnosticTransport][transport] creates `new SentryClient(options)` and does not initialize the global Sentry API.

The following excerpt shows the policy decisions in its constructor:

```java
SentryOptions options = new SentryOptions();
options.setDsn(dsn);
options.getIntegrations().clear();
options.getEventProcessors().clear();
options.setEnableUncaughtExceptionHandler(false);
options.setEnableShutdownHook(false);
options.setEnableExternalConfiguration(false);
options.setEnableAutoSessionTracking(false);
options.setSendDefaultPii(false);
options.getDataCollection().setUserInfo(false);
options.getDataCollection().setFilePaths(false);
options.setAttachStacktrace(false);
options.setAttachThreads(false);
options.setAttachServerName(false);
options.setSendModules(false);
options.setSendClientReports(false);
options.getLogs().setEnabled(false);
options.getMetrics().setEnabled(false);
options.setCacheDirPath(null);
options.setEnvelopeDiskCache(null);
options.setSdkVersion(null);
```

Use the complete constructor for its logger, queue, attachment and timeout bounds. The pinned SDK exposes the `dataCollection` controls used here; the adapter also leaves its deprecated `sendDefaultPii` flag false. This is source-level configuration, not an instruction to enable equivalent automatic integrations in a project wizard. The wire-level tests verify the result against the actual pinned SDK. [Sources: constructor][transport], [tests][transport-test], [pinned SDK source](https://github.com/getsentry/sentry-java/tree/8.62.0/sentry/src/main/java/io/sentry)

The adapter constructs protocol exceptions from `SanitizedFailure` instead of calling `captureException` with the original throwable. The exception list and frames are reversed into the order expected by the event protocol. The explicit event has a fixed title, a stable fingerprint, selected tags, detached context and a byte attachment. SDK enrichment of hostname, user information and thread stacks is not needed for those fields. [Source: event and exceptions][transport]

Attach bytes to that event's `Hint`, not a global scope:

```java
SentryEvent event = event(report);
Hint hint = new Hint();
hint.addAttachment(new Attachment(
    json.clone(),
    "veiled-client-report.json",
    "application/json"));
if (authorized()) {
    client.captureEvent(event, null, hint);
}
```

`event(report)` is the adapter's explicit converter. Cloning gives the queued event ownership of its bytes while the SDK serializes asynchronously. Event-specific hints prevent a later report from inheriting an earlier report's attachment. The test mutates the caller's byte array after submission and inspects the received envelope. [Sources: send][transport], [attachment test][transport-test]

Set permission checks at capture and transport time:

```java
options.setBeforeSend((event, hint) -> authorized() ? event : null);
options.setTransportGate(this::authorized);
```

`authorized()` permanently revokes that adapter instance after its supplied predicate becomes false. Closing it revokes first, then closes the SDK client. A later opt-in creates a new instance; toggling settings back on cannot reactivate an old sender with queued data. A request already started remains outside this revocation guarantee. [Source: authorized and close][transport]

Normal events do not flush on the game thread. The fatal path permits a bounded best-effort wait; the ordinary path returns after queueing. A returned event ID or successful local save is not an acknowledgement from the receiving project. The explicit connection-test command exists to verify that final step. [Sources: flushForCrash][transport], [testUpload][facade]

### Event fields and grouping

| Field | Producer | Intended use |
| --- | --- | --- |
| `release` | Immutable build identity | Compare exact source builds |
| `environment` | Default/non-default build-ID policy | Separate the implementation's development and production labels |
| `veiled.kind` | Lowercase report kind | Separate error, frame-stall and connection-test events |
| `veiled.failure_point` | Fixed error boundary | Locate a caught failure's subsystem |
| `veiled.gpu_vendor`, `veiled.gpu_name`, `veiled.gpu_driver` | Graphics device metadata | Compare observed device/driver configurations |
| `veiled.graphics_backend` | Device backend metadata | Separate backend observations |
| `veiled.sprinting`, `veiled.phase` | Coarse interval context | Filter the recorded movement/phase context |
| `veiled.context` | Allowlisted detached values | Inspect the remaining environment and process facts |
| `veiled.frame_interval_nanos`, `veiled.baseline_nanos` | Recorder | Inspect the admitted stall and its preceding baseline |
| `veiled-client-report.json` | Explicit JSON serializer | Inspect complete retained frame and work-span history |

The exact tag subset is in `TAG_CONTEXT_KEYS`. Reserved schema keys are not necessarily populated. Connection tests intentionally omit gameplay context and timing history. Manual exports never upload through the facade, even though the transport can format that report kind. [Sources: transport][transport], [report][report], [testUpload and enqueue][facade]

These are error/message events with attachments. They do not populate a per-frame transaction trace, automatic session count, or a continuous profiling stream. Do not interpret the sampled event count as an unbiased client failure rate. [Sources: event construction][transport], [admission policy][facade]

## Expose local commands and manual profiling

The command registration uses Fabric's client-command API. For example, the explicit destination test is registered as:

```java
root.then(ClientCommands.literal("test-upload").executes(context ->
    feedback(context.getSource(), ClientDiagnostics.testUpload())));
```

The feedback helper schedules the completed result onto the Minecraft client thread. These are client commands; no server operator permission or server payload is involved. The full command set is documented in [ClientDiagnostics.md](ClientDiagnostics.md). [Source: commands][commands]

The connection test requires a configured destination and an already selected remote mode. It creates `Kind.TEST_UPLOAD` using environment context and empty timeline lists. It does not raise a fake game error, attach a throwable, or use the automatic stall threshold. Check receipt under `veiled.kind:test_upload` and exclude that group from incident analysis. [Sources: testUpload][facade], [test event conversion][transport]

Local JFR uses the JDK `profile` configuration:

```java
Recording next = new Recording(Configuration.getConfiguration("profile"));
next.setName("Veiled local client investigation");
next.setMaxSize(MAX_BYTES);
next.setMaxAge(MAX_DURATION);
next.setDuration(MAX_DURATION);
next.start();
```

The complete [LocalDiagnosticProfile][profile] owns and closes the recording. Its initial duration/age is `Duration.ofMinutes(2)` and its configured retention size is `16L * 1024 * 1024`. JFR chunk retention is not an exact final-file size guarantee. Reaching the duration stops capture; `profile stop` performs the named-file dump. The JDK documents these controls in its [Recording API](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/Recording.html).

A JFR recording has a separate data boundary from sanitized JSON. It can contain thread, environment, file-path and endpoint information depending on the enabled JDK events. Keep it local, inspect it before sharing, and do not attach it to the automatic Sentry path. Changing mode, clearing or stopping the client discards the unsaved recording. Saved profiles are not automatically pruned by JSON retention. [Sources: profile][profile], [facade lifecycle][facade]

## Extend the implementation without losing its boundaries

For an additional operation, add a fixed stage, instrument its actual boundary, define the work units, and update the reference table. For an additional caught fault, add a fixed failure point and report once at the recovery boundary that owns it. Avoid reporting the same exception at every layer. [Sources: stages][stages], [failure points][failure-points]

For additional context, follow the existing boundary in order: add an allowlisted key, produce a bounded scalar, decide whether it should also be an indexed Sentry tag, and extend the boundary/envelope assertions. Never use a player identifier or private game value as a high-cardinality tag. A field being useful for debugging does not by itself authorize sending it. [Sources: report][report], [transport][transport], [boundary checks][boundary-check]

Changing the SDK version requires recompiling and rerunning the actual-envelope tests. Defaults and automatic processors are part of the transport's behavior, so an upgrade cannot be validated by dependency resolution alone. Changing a Minecraft version also requires checking both mixin descriptors and the graphics/window accessors in a launched client. [Sources: adapter tests][transport-test], [mixin][mixin]

Do not introduce a catch-all Log4j upload path to cover additional failures. Existing Veiled logs can include payload, item or world context that this schema deliberately excludes. Add an explicit sanitized boundary where a missing failure is handled. The same rule applies to full vanilla crash reports and automatic screenshots. [Sources: photograph viewer recovery][networking], [sanitizer][failure]

## Implementation acceptance

Before sharing the build, complete [ClientDiagnosticsValidation.md](ClientDiagnosticsValidation.md). The component checks establish recorder, serializer, worker and SDK-envelope behavior. They do not establish Minecraft startup, mixin compatibility, modpack coexistence or NVIDIA performance.

The original bundle environment could not compile or launch Minecraft because Gradle stopped on a filesystem mount lookup. The checkout integration subsequently compiled both source sets and launched the client under Xvfb. Existing test-suite failures and remaining runtime gates are recorded in [the validation guide](ClientDiagnosticsValidation.md#checkout-integration-results). The optional performance changes belong after an affected-client capture and their own correctness checks.

[build]: ../build.gradle
[properties]: ../gradle.properties
[build-resource]: ../src/resources/veiled-diagnostics-build.properties
[client]: ../src/java/net/methanium/veiled/client/VeiledClient.java
[facade]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnostics.java
[settings]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnosticsSettings.java
[commands]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnosticsCommands.java
[transport]: ../src/java/net/methanium/veiled/client/diagnostics/SentryDiagnosticTransport.java
[profile]: ../src/java/net/methanium/veiled/client/diagnostics/LocalDiagnosticProfile.java
[recorder]: ../src/java/net/methanium/veiled/debug/client/ClientFlightRecorder.java
[stages]: ../src/java/net/methanium/veiled/debug/client/DiagnosticStage.java
[failure-points]: ../src/java/net/methanium/veiled/debug/client/DiagnosticFailurePoint.java
[failure]: ../src/java/net/methanium/veiled/debug/client/SanitizedFailure.java
[report]: ../src/java/net/methanium/veiled/debug/client/DiagnosticReport.java
[json]: ../src/java/net/methanium/veiled/debug/client/DiagnosticJson.java
[store]: ../src/java/net/methanium/veiled/debug/client/DiagnosticReportStore.java
[work-queue]: ../src/java/net/methanium/veiled/debug/client/DiagnosticWorkQueue.java
[mixin]: ../src/java/net/methanium/veiled/mixin/client/ClientDiagnosticsMixin.java
[mixins]: ../src/resources/veiled.mixins.json
[voice-coordinator]: ../src/java/net/methanium/veiled/client/voice/VoiceRenderCoordinator.java
[voice-capture]: ../src/java/net/methanium/veiled/client/voice/geometry/VoiceSceneCapture.java
[map-tiles]: ../src/java/net/methanium/veiled/client/screen/MapTileRenderer.java
[photo-capture]: ../src/java/net/methanium/veiled/client/ClientPhotographCapture.java
[networking]: ../src/java/net/methanium/veiled/client/VeiledClientNetworking.java
[recorder-check]: ../scripts/ClientFlightRecorderCheck.java
[boundary-check]: ../scripts/DiagnosticBoundaryCheck.java
[queue-check]: ../scripts/DiagnosticWorkQueueCheck.java
[transport-test]: ../src/test/java/net/methanium/veiled/client/diagnostics/SentryDiagnosticTransportTest.java
