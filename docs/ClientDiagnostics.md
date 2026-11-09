# Client diagnostics

Reports now use schema 2. Each application-frame sample includes a finite workload category, and admitted reports can include up to 64 typed navigation marks. Open, stable private-room screens have separate continuity from gameplay; joining, loading, preparation, focus loss and content transitions do not train their stall baseline. UI anomalies have fixed signal fingerprints and share a process budget of 12 reports with a per-signal one-minute cooldown. ERRORS keeps anomalies local; DIAGNOSTICS permits their upload. No room identifiers, screen titles, letter text or image bytes enter navigation history.

Panorama extraction, Java-side draw submission, texture upload, book extraction and paper extraction use the existing timing recorder. These spans are not GPU timings or Sentry transactions. Asynchronous operations can capture a `WorkToken`; changing consent discards the token's later observations. Room options exposes diagnostics status, local export, destination testing and local profiling without changing consent automatically.

`CLIENT_MAP_*_WAIT` spans measure time between progress phases observed by the client, including delivery delays. They are not server CPU durations. Repeated byte-progress packets do not create spans. Presentation context accepts only fixed room, map-operation, panorama, launch and voice states, never their content or identities.

Veiled records a bounded client timing history and selected recoverable errors to investigate problems such as intermittent stutters during sprinting. The default mode is `local`: reports stay on the player's computer. A configured Sentry destination does not enable uploads. Remote reporting requires the player's explicit choice of `errors` or `diagnostics` mode.

This feature observes the Minecraft client adapter. It does not change authoritative match rules, movement policy, voice routing, navigation decisions, or rendering algorithms. It is separate from the aggregate performance commands documented in [Performance.md](Performance.md).

For implementation order and Java snippets, read [ClientDiagnosticsImplementation.md](ClientDiagnosticsImplementation.md). Configure the receiving project with [ClientDiagnosticsSentrySetup.md](ClientDiagnosticsSentrySetup.md), validate the integration with [ClientDiagnosticsValidation.md](ClientDiagnosticsValidation.md), and use [ClientStutterInvestigation.md](ClientStutterInvestigation.md) for interpreting captures and planning the later performance changes. This page remains the command, field, and policy reference.

## Commands and reporting modes

These are Fabric client commands. They run on the client on which they are entered.

| Command | Result |
| --- | --- |
| `/veiled-diagnostics` | Show the current mode, destination hostname, and the counter for failed/dropped operations and suppressed errors. |
| `/veiled-diagnostics status` | Show the same status explicitly. |
| `/veiled-diagnostics mode off` | Stop collection and uploads, revoke pending reporting permission, and discard any unsaved local profile. |
| `/veiled-diagnostics mode local` | Collect bounded local reports without uploading them. |
| `/veiled-diagnostics mode errors` | Keep local reports and upload admitted error reports to the configured destination. |
| `/veiled-diagnostics mode diagnostics` | Keep local reports and upload admitted errors and automatically detected frame stalls. |
| `/veiled-diagnostics test-upload` | Save and attempt to upload a separately tagged destination test. Requires an existing `errors` or `diagnostics` choice and a configured DSN. |
| `/veiled-diagnostics export` | Save a manual JSON snapshot of the current timing history and context. This command never uploads its report. |
| `/veiled-diagnostics clear` | Clear retained incident JSON, reset timing history, and discard an unsaved profile. Saved JFR files remain. The selected mode does not change. |
| `/veiled-diagnostics profile start` | Start an explicit local JFR recording. Diagnostics must be enabled. |
| `/veiled-diagnostics profile stop` | Stop and save the local JFR recording, including a recording that already reached its automatic duration limit. |

Every accepted mode command persists the choice, starts fresh timing history, revokes the previous reporting permission, and discards an unsaved profile. Save a wanted profile with `profile stop` before changing modes. Mode choices survive a restart. A remote mode cannot be selected through the command until a destination is configured.

`clear` is a deletion and reset operation, not a reporting-mode change. Use `mode off` before `clear` if no further observations should be collected. Existing JSON files are not deleted by a mode command.

Implementation: [commands][commands], [settings][settings], and [client facade][facade].

## Configuration and Sentry setup

The file is `veiled/client-diagnostics.properties` inside Fabric's configuration directory. With the standard directory layout:

```text
config/veiled/client-diagnostics.properties
```

The initial settings are:

```properties
mode=local
sentryDsn=
```

For an operator setting up a destination:

1. Create a Sentry project for Veiled client reports and obtain its public HTTPS DSN. Use the public DSN, not an account API token or a secret key.
2. Configure the project's privacy settings before inviting players to opt in. Enable IP-address scrubbing. Sentry exposes this as `scrubIPAddresses` in its [project API][sentry-project]. The HTTP endpoint still sees the connection's source address; excluding an IP field from Veiled's JSON does not make the network connection anonymous.
3. Review who can read events and download attachments in that project, and set the project's retention policy. The local retention limit below does not configure retention on Sentry.
4. Distribute the DSN with `mode=local`, explain the available modes, and let each participating player select a remote mode. The configuration file's `mode` value is read directly on startup.

On the participating client, paste the public DSN into `sentryDsn`, leave `mode=local`, and restart Minecraft. Check `/veiled-diagnostics status`, then explicitly select either `mode errors` or `mode diagnostics`. The destination validator requires HTTPS, a public-key user-info component, and a numeric project identifier; query strings, fragments, and password-style credentials are rejected. An invalid configuration falls back to local collection with no remote destination. See [ClientDiagnosticsSettings][settings].

The adapter owns a separate `SentryClient` and does not call `Sentry.init()` or replace the process-wide uncaught-exception handler. Its integrations and automatic event processors are removed. Automatic sessions, logs, metrics, thread attachments, module lists, hostname enrichment, and the SDK's disk replay cache are disabled. Events are constructed from the sanitized report, not from a raw `Throwable`. The implementation pins `io.sentry:sentry:8.62.0`; it does not include Sentry's native profiler or a Java agent. See [the adapter][transport], [the dependency declaration][build], and the [pinned SDK release][sentry-release].

### Verify an upload

After configuring the DSN and explicitly selecting `errors` or `diagnostics`, run:

```text
/veiled-diagnostics test-upload
```

The command creates a `TEST_UPLOAD` report using only the available build/device environment as context, with no exception and empty frame and work-span histories. It does not simulate a game fault or change the selected mode. The local completion message confirms the saved JSON path and instructs the user to check the receiving project; it does not confirm receipt.

In the receiving Sentry project, find the event with `veiled.kind:test_upload` and inspect its `veiled-client-report.json` attachment. Receipt there verifies activation without reproducing a crash. Exclude `test_upload` events from error-frequency and performance analysis. See `testUpload()` in [ClientDiagnostics][facade] and [the event conversion][transport].

### Build and release identity

Give distributed investigation builds an identifiable build ID. Commit the intended diagnostics source first and build from that clean revision. An actual commit can then be used:

```bash
bash ./gradlew build -PdiagnosticsBuildId="$(git rev-parse HEAD)"
```

Do not use the previous `HEAD` as the sole identity of an uncommitted patch. Use a distinct explicit investigation ID for an uncommitted experiment and retain its source diff, or commit the changes before building. Any non-default ID still selects the implementation's `production` environment; it does not create a separate staging label.

The resource [veiled-diagnostics-build.properties][build-resource] receives the build ID during resource processing. Events use `veiled@<mod-version>+<build-id>` as their release. The default build ID is `development`; that selects Sentry's `development` environment. A non-default build ID selects `production`. The constructor seeds the immutable release identity before `CLIENT_STARTED`, so early errors do not depend on a later device-context refresh. Use the release to distinguish experiments instead of changing the error fingerprint to include a build number. Implementation: [build.gradle][build] and the constructor of [ClientDiagnostics][facade].

The SDK is included under its original `io.sentry` package. A private client instance separates Veiled's capture configuration from the global Sentry API, but it does not relocate SDK classes or remove every SDK static registry. Another mod carrying a conflicting Sentry version remains an integration risk. Test the intended mod set; shading and relocation would be a separate build change.

## Local storage and permission changes

Paths below are relative to the client's game directory:

| Path | Contents |
| --- | --- |
| `debug/veiled/client-diagnostics/incident-<report-id>.json` | Sanitized error, frame-stall, manual snapshot, or upload test. |
| `debug/veiled/client-diagnostics/profiles/profile-<id>.jfr` | A manually saved local JVM recording. |

Reports are serialized and written on Veiled's diagnostic worker. An automatic remote send follows a successful local JSON write. A full worker queue rejects ordinary work instead of running it on the submitting game thread. The Sentry transport has its own bounded sender queue; there is not a single thread for all diagnostic activity. Report construction and bounded history snapshots still have a cost on the observation thread.

A report retains the mode and revocable permission under which it was observed. An observation captured under local permission cannot acquire a later remote permission. Mode commands start a fresh timing history, so a new remote report does not carry a previous mode's ring-buffer samples. Saved JSON files are never automatically replayed after enabling uploads or restoring connectivity.

Mode changes, clearing, and shutdown supersede work still waiting in the worker queue. Every discarded command future is completed with a discard result. A job already claimed by the worker is not interrupted, so a local write already underway can finish. Reporting permission is revoked before closing the old transport. Requests that have already started cannot be recalled. A newer control operation performs the complete profile and transport cleanup even if it supersedes an earlier cleanup request. See [DiagnosticWorkQueue][work-queue], [ClientDiagnostics][facade], and [SentryDiagnosticTransport][transport].

A status message or returned Sentry event ID is not a delivery acknowledgement. Server-side rejection, an unavailable destination, shutdown, or process termination can prevent receipt. The fatal path makes a bounded best-effort attempt; normal frame processing does not wait for network delivery.

## Collected data

The same explicit [DiagnosticReport][report] and [DiagnosticJson][json] boundary supplies local JSON and remote attachments. Current context includes:

- Veiled release/build, Minecraft and Fabric Loader versions, Java version/vendor, OS name, and architecture.
- Graphics device vendor/name, driver information, and backend name from `RenderSystem.tryGetDevice().getDeviceInfo()`.
- Framebuffer width and height, effective render distance, and VSync setting.
- Match phase name, a coarse screen category, and sprinting, movement, and focus flags.
- Heap-used/max values, cumulative JVM garbage-collection counts and time, and diagnostic observation/drop counters.

The fields named `window_width` and `window_height` contain framebuffer pixel dimensions. `frame_limit` and `transparency` are reserved by the schema but are not populated by the current adapter; record those settings in investigation notes. An absent field does not establish a default value.

Each report has a random report ID and a diagnostic-session ID generated for that client process. These are not Minecraft player UUIDs or persistent installation IDs. Do not treat device metadata and session correlation as a guarantee of anonymity.

Error reports contain exception types and bounded stacks: declaring class, method, a permitted Java source basename, and line number. Exception messages, suppressed exceptions, absolute source paths, local variables, and source text are excluded. Grouping uses a hash of the fixed failure point and sanitized exception/stack identities, excluding message text and line numbers. See [SanitizedFailure][failure].

The report schema does not include player names/UUIDs, server addresses, chat, roles, ability choices, map coordinates, photographs, screenshots, audio, raw packets, raw logs, or full vanilla crash reports. Phase and coarse movement flags are the gameplay context. Sentry receives a fixed event title, permitted tags/context, sanitized exception frames when present, and a `veiled-client-report.json` byte attachment. Attachment construction is explicit; see [Sentry's Java attachment API][sentry-attachments].

Automatic stall reports do not collect a live Java stack or thread dump. Their evidence is timing history and context. Local JFR is the separate, explicitly started source of sampled execution, allocation, waiting, and GC evidence.

## Instrumented operations

All stage durations are elapsed wall time from `System.nanoTime()`. A duration can include descheduling, waiting, or GC during the operation; it is not isolated CPU execution time.

| Stage | Boundary | `work_units` |
| --- | --- | --- |
| `CLIENT_TICK` | Veiled's Fabric start-client-tick callback through its end-client-tick callback, registered after Veiled's other tick-end listeners. | Completed tick boundary. |
| `VOICE_TICK` | `VeiledSpatialVoice.tick`, including pruning, speaker filtering, and coordinator work. | Active speakers passed to the coordinator. |
| `VOICE_CAPTURE` | Incremental `VoiceSceneCapture.capture`. | Actual cells added, including unloaded cells recorded as unknown. |
| `VOICE_FINALIZE` | `VoiceSceneCapture.finish`. | Captured input cells in the scene being finalized. |
| `VOICE_CHUNK_INVALIDATION` | Entire `VoiceRenderCoordinator.chunksChanged`. | Cached geometry cells inspected. |
| `NAVIGATION_OBSTACLES` | Entire `ClientNavigationObstacleTracker.update`, including block scanning and edge revalidation. | Loaded block states successfully read. |
| `MAP_TEXTURE_MAINTENANCE` | Entire `MapTileRenderer.trim`. | Entries copied into the maintenance pass. |
| `PHOTO_PREPARE` | Screenshot callback processing, including pixel copying, resize/flash preparation, and image closure. | Source pixels copied, including progress before a failure. |

The source boundaries are [VeiledSpatialVoice][voice], [VoiceRenderCoordinator][voice-coordinator], [VoiceSceneCapture][voice-capture], [ClientNavigationObstacleTracker][nav-obstacles], [MapTileRenderer][map-tiles], and [ClientPhotographCapture][photo-capture]. The client tick callbacks are in [ClientDiagnostics][facade].

Spans overlap. `VOICE_TICK` contains capture/finalization work, and `CLIENT_TICK` contains tick work from these subsystems. Do not add all span durations to estimate a frame's cost. Compare their time ranges and use inner spans to explain an outer span. Only completed spans enter the history; an operation still running when an error is captured can be absent from that error's snapshot. A zero work count is not a zero-duration operation.

Recovered errors are observed at these existing boundaries:

| Failure point | Source and coverage |
| --- | --- |
| `VOICE_SOLVER` | Worker `ExecutionException` cause in [VoiceRenderCoordinator][voice-coordinator]. |
| `NAVIGATION_SEARCH` | Existing search failure callback in [ClientNavigationService][nav-service]. |
| `NAVIGATION_ARTIFACT` | Rejected artifact storage/decoding or malformed fragments in [NavigationGraphReceiver][nav-receiver]. |
| `PHOTO_READBACK_SUBMIT` | Existing screenshot submission catch in [ClientPhotographCapture][photo-capture]. |
| `PHOTO_READBACK_PROCESS` | Existing screenshot callback catch in [ClientPhotographCapture][photo-capture]. |
| `PHOTO_ENCODE` | Existing encoder submission and encoding catches in [ClientPhotographCapture][photo-capture]. |
| `PHOTO_VIEWER` | Existing viewer creation catch in [VeiledClientNetworking][networking]. |
| `CLIENT_CRASH` | Vanilla crash report writing through [ClientDiagnosticsMixin][mixin]. Only the exception is passed to diagnostics. |

Original recovery behavior remains at these boundaries. Expected interruption and cancellation are excluded, including the supported completion/execution wrappers. A photograph exceeding its encoded byte limit remains an ordinary user-facing rejected capture. Error rate limits are applied at the failure point, so a suppressed report does not mean a failure stopped occurring.

## Frame intervals and initial limits

The frame hook runs at the head of `Minecraft.runTick(boolean)`. Successive entries measure application frame intervals, including the preceding frame's updates, rendering, submission/presentation, frame limiter, and intervening loop work. This is not a GPU timestamp query or a display-latency measurement. A long interval alone cannot identify an NVIDIA driver fault.

Automatic stall detection requires an active level/player, focus, an unminimized window, no pause, and no GUI screen or loading overlay. Both ends must belong to eligible gameplay. Returning from menus, refocusing, disconnecting, or changing levels restarts continuity and warmup instead of reporting the inactive gap. Sprinting and phase context are associated with the preceding interval. The condition is independent of GPU vendor. See [the frame mixin][mixin] and [ClientFlightRecorder][recorder].

These values are a conservative initial diagnostic policy from the implementation, not measured performance targets or recommended frame rates. Eligible hitches below the automatic threshold remain in the recent timing history until overwritten and can be inspected through a manual export. Tune the constants against observed frame-interval distributions if those lesser hitches need automatic reporting.

| Policy | Configured value | Source |
| --- | --- | --- |
| Retained frame intervals | 2,048 | `FRAME_CAPACITY` in [ClientDiagnostics][facade] |
| Retained completed work spans | 2,048 | `SPAN_CAPACITY` in [ClientDiagnostics][facade] |
| Automatic stall threshold | At least 50 ms **and** at least 3 times the prior baseline | `SLOW_FRAME_NANOS` and `newRecorder()` in [ClientDiagnostics][facade] |
| Baseline warmup | 8 eligible intervals | `BASELINE_WARMUP_INTERVALS` in [ClientFlightRecorder][recorder] |
| Subsequent baseline adjustment | One sixteenth of the difference for ordinary samples | `BASELINE_SMOOTHING_DIVISOR` in [ClientFlightRecorder][recorder] |
| Automatic stall cooldown | 60 seconds | `REPORT_COOLDOWN_NANOS` in [ClientDiagnostics][facade] |
| Automatic stall allowance | 12 per recorder lifetime | `MAX_STALL_REPORTS` in [ClientDiagnostics][facade] |
| Recoverable-error cooldown | 60 seconds per failure point | `admitError()` in [ClientDiagnostics][facade] |
| Recoverable-error allowance | 24 per client process | `MAX_ERROR_REPORTS` in [ClientDiagnostics][facade] |
| Fatal crash allowance | 1 per client process, separate from recoverable errors | `crashReported` in [ClientDiagnostics][facade] |
| Retained incident JSON files | 16 | `RETAINED_REPORTS` and [DiagnosticReportStore][store] |
| Maximum accepted JSON/attachment size | 1,048,576 bytes | `MAX_BYTES` in [DiagnosticJson][json] |
| Exception capture bounds | 6 causes, with at most 48 frames per cause | [SanitizedFailure][failure] |
| Context value length | At most 180 characters | [DiagnosticReport][report] |
| Pending worker jobs | 4, with control operations superseding pending work | `MAX_PENDING_WORK` and [DiagnosticWorkQueue][work-queue] |
| Pending SDK reports | 4 | `MAX_QUEUED_REPORTS` in [SentryDiagnosticTransport][transport] |
| HTTP connect/read timeouts | 2,000 ms each | [SentryDiagnosticTransport][transport] |
| SDK close and fatal flush waits | 500 ms each | [SentryDiagnosticTransport][transport] |
| Fatal caller wait | At most 1 second for the queued attempt | `error()` in [ClientDiagnostics][facade] |

The stall allowance normally lasts for the process, but an accepted mode command or `clear` creates a new recorder and resets its stall allowance and cooldown. Recoverable-error and fatal allowances remain per process. Focus/menu suspension preserves the existing recorder's allowance. Samples classified as stalls do not train the baseline, including stalls suppressed by cooldown or quota.

The fatal report uses the control queue path so recoverable reports cannot consume its pending queue space. This still does not guarantee that a failing JVM will finish writing or uploading it.

## Inspecting JSON and Sentry attachments

For a local investigation, use `mode local`, reproduce the problem, and immediately run `export`. Open the returned JSON file. Automatic incidents are also saved in the same directory. Older reports are pruned when a new report is published, so copy a wanted report to a separate investigation directory before further testing.

Inspect `kind`, `context`, `frame_interval_nanos`, `baseline_nanos`, `application_frames`, and `work_spans`. Each timeline entry uses `start_offset_nanos` relative to the report trigger; negative offsets precede the trigger. Frame entries carry `interval_nanos`; spans carry `wall_duration_nanos` and `work_units`. These are monotonic timing differences, not wall-clock timestamps. `unix_millis` timestamps the report separately.

Optional local inspection with `jq`:

```bash
jq '{kind, context, frame_interval_nanos, baseline_nanos, failure}' \
  debug/veiled/client-diagnostics/incident-*.json

jq '.work_spans | sort_by(.wall_duration_nanos) | reverse' \
  debug/veiled/client-diagnostics/incident-*.json
```

In Sentry, open the individual event and download `veiled-client-report.json`. Inspect the attachment itself as well as the event fields. Sentry's issue grouping is a grouping of admitted reports, not a count of all stutters. Report cooldowns, process allowances, queue rejection, and delivery failures affect what reaches the project. Use `veiled.kind`, release, `veiled.build`, `veiled.gpu_vendor`, `veiled.gpu_name`, `veiled.gpu_driver`, and `veiled.graphics_backend` to separate observations. See [the event conversion][transport].

Review the client allowlist whenever adding fields. Project data-scrubbing rules are an additional control; do not substitute them for explicit client serialization or assume that event-field settings establish the contents of an attachment. Sentry documents [data scrubbing][sentry-scrubbing] separately from [attachment handling][sentry-attachments].

## Local JFR profiling

Start a recording shortly before reproducing the movement problem:

```text
/veiled-diagnostics profile start
```

After the observed stutter:

```text
/veiled-diagnostics profile stop
/veiled-diagnostics export
```

[LocalDiagnosticProfile][profile] uses the JDK's `profile` configuration. It requests a maximum duration/age of 2 minutes and a retention size of 16 MiB. The JDK implements size retention in recording chunks; this is a configured retention limit, not an exact promise about the final file size. Reaching the duration stops recording but does not save a named profile automatically; `profile stop` performs the dump. See the official [Recording API][jfr-recording].

JFR does not pass through the JSON sanitizer and is never attached to a Sentry event by this feature. Depending on the enabled JDK events it can contain thread names, system properties, environment variables, paths, and socket endpoints. Review it locally before sharing. Changing mode, clearing diagnostics, or stopping the client discards an unsaved profile. Saved profiles are not deleted by JSON retention or `clear`.

Use the JDK's tools or Java Mission Control to inspect execution samples, GC pauses, monitor contention, parks, and I/O around the incident. For a first local inventory:

```bash
jfr summary path/to/profile.jfr
jfr print path/to/profile.jfr
```

The official [`jfr` command reference][jfr-command] describes event filtering and `jfr scrub`. Removing selected event types is not a guarantee that all identifying content is gone. Profiling also has workload-dependent overhead; compare against a run without JFR when assessing the stutter. See Oracle's [JFR performance investigation guide][jfr-performance].

## NVIDIA investigation procedure

1. **Record the test conditions.** Keep the Veiled release, Minecraft version, mod set, map revision, route, render distance, framebuffer resolution, resource packs/shaders, and participant/voice activity comparable. Retain the reported driver/backend/settings and manually note frame cap and transparency.
2. **Start with local collection.** Select `mode local`. Mode selection resets the timing history. Save any desired earlier profile before doing so. Close menus and wait for eligible world-frame warmup before the measured movement.
3. **Compare walking and sprinting on the same route.** Separate revisiting loaded terrain from entering newly visible terrain. Keep camera direction and voice activity comparable. The hypothesis is that faster movement exposes more work or makes frame-time irregularity more visible; the reports must establish which workload coincides with the interval.
4. **Export after a hitch.** Inspect the slow frame and overlapping stages. A voice chunk-invalidation span with a large scanned-cell count points to that client operation. A finalization span identifies completion of a voice scene capture. A navigation obstacle span identifies the full local obstacle update. Texture maintenance and photograph preparation are separate measurements with their own work counts. None of these correlations alone establishes a driver defect.
5. **Use JFR for unexplained time.** If the application interval is long but the instrumented operations are short, inspect client execution, GC, waiting, and I/O in a separately recorded local profile. Minecraft chunk work, other mods, GPU submission/presentation, and operating-system scheduling are not comprehensively split by these stages. Cumulative GC counters in JSON cannot prove that a particular frame contained a GC pause.
6. **Test a specific change.** Change one suspected subsystem, setting, or code path at a time, identify the build, and repeat the same workload. Compare frame intervals and the implicated operation, including a run with diagnostics off to assess the observer's cost. Keep cold and warm runs distinct. Do not infer a vendor effect from a GPU name alone when driver, backend, mod set, or frame pacing also changed.
7. **Share only the chosen evidence.** Use `diagnostics` mode only with consent and a configured destination. A manually exported JSON or JFR file requires a separate deliberate sharing action. A GPU or operating-system trace is a separate follow-up if Java timing cannot distinguish native presentation waits from GPU execution.

## Validation and limits

The instrumentation was reviewed against the source, and the modified Java sources passed a compiler syntax parse. The recorder, sanitization/storage boundary, work-queue lifecycle, and Sentry adapter have isolated checks; see [ClientFlightRecorderCheck][recorder-check], [DiagnosticBoundaryCheck][boundary-check], [DiagnosticWorkQueueCheck][queue-check] with its [verification script][queue-check-script], and [SentryDiagnosticTransportTest][transport-test]. Isolated checks do not establish Minecraft runtime integration.

The attempted full Java 25 build reached Gradle 9.6.0 but stopped before project configuration. Gradle's temporary-file setup called `Files.getFileStore`, and the execution workspace returned `java.io.IOException: Mount point not found`. Disabling Gradle native services and file watching did not resolve that filesystem limitation. The complete mod has not been validated by a successful Gradle compile or a Minecraft launch in this environment, and no NVIDIA hardware reproduction was performed.

In a development environment with the required toolchain and filesystem support, run:

```bash
bash ./gradlew compileJava compileClientJava
bash ./gradlew test --tests net.methanium.veiled.client.diagnostics.SentryDiagnosticTransportTest
bash scripts/verify-diagnostic-work-queue.sh
```

Before distribution, also verify the frame/crash mixin targets on Minecraft 26.3, command behavior, mode revocation, local-only operation, report contents, and overhead with the intended runtime mods. A successful compile still does not reproduce the reported hardware problem.

Coverage is limited to the listed recovery boundaries and the vanilla crash-report hook. Early loader failures, uncaught failures handled elsewhere, native GPU/JVM crashes, forced process termination, and permanent hangs are not automatically covered. A frame-stall report needs the client loop to reach the next boundary; a loop that never resumes cannot emit that report. The facade excludes `VirtualMachineError` and `ThreadDeath` from normal report construction. A saturated or failing process can lose its final report.

Sentry supplies aggregation and grouping for these admitted observations. This implementation adds no GPU timer, driver tracing, continuous thread sampling, automatic heap dump, or native-profiler agent. A report can locate expensive instrumented client work or guide the next trace; it does not by itself prove the cause of an NVIDIA-only stall.

[commands]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnosticsCommands.java
[settings]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnosticsSettings.java
[facade]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnostics.java
[transport]: ../src/java/net/methanium/veiled/client/diagnostics/SentryDiagnosticTransport.java
[profile]: ../src/java/net/methanium/veiled/client/diagnostics/LocalDiagnosticProfile.java
[work-queue]: ../src/java/net/methanium/veiled/debug/client/DiagnosticWorkQueue.java
[report]: ../src/java/net/methanium/veiled/debug/client/DiagnosticReport.java
[json]: ../src/java/net/methanium/veiled/debug/client/DiagnosticJson.java
[failure]: ../src/java/net/methanium/veiled/debug/client/SanitizedFailure.java
[recorder]: ../src/java/net/methanium/veiled/debug/client/ClientFlightRecorder.java
[store]: ../src/java/net/methanium/veiled/debug/client/DiagnosticReportStore.java
[mixin]: ../src/java/net/methanium/veiled/mixin/client/ClientDiagnosticsMixin.java
[voice]: ../src/java/net/methanium/veiled/client/voice/VeiledSpatialVoice.java
[voice-coordinator]: ../src/java/net/methanium/veiled/client/voice/VoiceRenderCoordinator.java
[voice-capture]: ../src/java/net/methanium/veiled/client/voice/geometry/VoiceSceneCapture.java
[nav-obstacles]: ../src/java/net/methanium/veiled/client/navigation/ClientNavigationObstacleTracker.java
[nav-service]: ../src/java/net/methanium/veiled/client/navigation/ClientNavigationService.java
[nav-receiver]: ../src/java/net/methanium/veiled/client/navigation/NavigationGraphReceiver.java
[map-tiles]: ../src/java/net/methanium/veiled/client/screen/MapTileRenderer.java
[photo-capture]: ../src/java/net/methanium/veiled/client/ClientPhotographCapture.java
[networking]: ../src/java/net/methanium/veiled/client/VeiledClientNetworking.java
[build]: ../build.gradle
[build-resource]: ../src/resources/veiled-diagnostics-build.properties
[recorder-check]: ../scripts/ClientFlightRecorderCheck.java
[boundary-check]: ../scripts/DiagnosticBoundaryCheck.java
[queue-check]: ../scripts/DiagnosticWorkQueueCheck.java
[queue-check-script]: ../scripts/verify-diagnostic-work-queue.sh
[transport-test]: ../src/test/java/net/methanium/veiled/client/diagnostics/SentryDiagnosticTransportTest.java
[sentry-release]: https://github.com/getsentry/sentry-java/releases/tag/8.62.0
[sentry-project]: https://docs.sentry.io/api/projects/update-a-project/
[sentry-scrubbing]: https://docs.sentry.io/security-legal-pii/scrubbing/
[sentry-attachments]: https://docs.sentry.io/platforms/java/enriching-events/attachments/
[jfr-recording]: https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/Recording.html
[jfr-command]: https://docs.oracle.com/en/java/javase/25/docs/specs/man/jfr.html
[jfr-performance]: https://docs.oracle.com/en/java/javase/25/troubleshoot/troubleshoot-performance-issues-using-jfr.html
