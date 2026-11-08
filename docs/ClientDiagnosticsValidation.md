# Client diagnostics validation

This checklist separates the checks already completed during implementation from the build, Minecraft, receiving-project, and hardware checks still required before distribution. Use it alongside the configuration and data-format guide in [ClientDiagnostics.md][guide]. The added code records selected client failures and timings; confirming the cause of the reported NVIDIA stutter still requires a reproducible runtime investigation.

## Checkout integration results

The cumulative patch was integrated on 2026-11-07. The photograph hooks were merged into the newer capture implementation without replacing its upload/cancel operations. Existing local acoustic and cartography edits were preserved.

Validation used the Nix Java 25 development shell. The assembled investigation JAR uses build ID `investigation-20261107-diagnostics-01`, not a committed release identity.

| Check | Observed result |
| --- | --- |
| Main and client compilation | Passed |
| Standalone recorder, boundary, and queue checks | 12, 12, and 11 passed; Node JSON verification passed |
| Pinned Sentry SDK transport tests | 6 passed against a loopback receiver |
| Engine/infrastructure boundaries and source sizes | Passed |
| JAR assembly and inspection | Passed; expanded build identity, required client mixin, SDK 8.62.0 nested JAR reference, and SDK license present |
| Full unit suite | 1337 tests ran, one failed: `NightMovementTest.nightCorrectionIsImmediateAndIndependentOfHearing` |
| Server GameTests | 76 ran, two failed: `hard_room_lock_restores_last_position_and_uses_anchor_after_assignment_change` and `same_room_boundary_crossing_restores_position` |
| Client GameTests under Xvfb | Client initialized and entered a world with the diagnostics mixin loaded. The suite then failed at `CartographyClientGameTest.java:142`, painting coordinates after zoom and pan |
| Hosted Sentry setup | Active DSN for `nonanium/java` verified and configured in the ignored development profile at `run/config/veiled/client-diagnostics.properties`. The actual settings loader accepted it as LOCAL with remote reporting disabled. Project IP scrubbing and geographic-data removal enabled and read back. The compiled transport delivered event `4d16cf71a0b24047b89d058374a77230`; its 490-byte JSON attachment downloaded successfully and matched the local bytes exactly. No schubkarre services changed |

The failing movement and cartography checks are not successful release gates. Their causes were not established by this integration. No production packaged-client smoke test, diagnostics command/permission exercise in Minecraft, full-modpack SDK coexistence check, or NVIDIA reproduction is claimed. Hosted receipt was verified through the compiled transport in JShell, not through a running Minecraft client's command. See [the receiving-project record](ClientDiagnosticsSentrySetup.md#receiving-project-verification).

The initial client launch without a display failed to initialize SDL. The subsequent Xvfb launch used Mesa llvmpipe and reached the client tests. This is startup evidence, not affected-GPU performance evidence.

## Bundle verification history

The following are previously recorded implementation results. Writing this document did not rerun these checks. Rerun the relevant checks after subsequent source changes, and record the tested source identity with the results.

| Check | Recorded result | What it establishes |
| --- | --- | --- |
| Standalone flight recorder | 12 checks passed | Bounded histories, warmup, both stall thresholds, cooldown, incident limits, inactive intervals, signed-clock behavior, and concurrent snapshots. [Test source][recorder-test]. |
| Standalone sanitization, storage, settings, and JSON boundary | 12 checks passed, followed by independent Node JSON parsing and assertions | Message/path exclusion, bounded cause/stack capture, grouping, context allowlisting, retention, publication bytes, settings, DSN validation, and JSON escaping. [Java checks][boundary-test] and [Node checks][json-test]. |
| Standalone work queue | 11 checks passed | Queue bounds, control priority, discarded-future completion, callback reentry, shutdown, accounting failures, and fatal-error propagation. [Test source][queue-test]. |
| Real Sentry SDK adapter | 6 tests passed against the pinned SDK | Actual serialized event/attachment contents, a connection-test event, queued revocation, non-resumption of a revoked transport, attachment ownership, and rejected sends. The endpoint was an in-process loopback test server, not a receiving Sentry project. [Test source][transport-test]. |
| Java syntax parse | 28 modified Java files parsed | Syntax acceptance only. This does not establish dependency resolution, type checking against Minecraft, mixin application, or runtime behavior. |
| Original implementation patch | Application check against the supplied original source passed | Compatibility of that patch with that baseline. A regenerated patch containing later changes and documentation needs its own application check. |
| Full Java 25 Gradle build | Blocked before project configuration | Gradle reached its temporary-file setup, where `Files.getFileStore` failed with `java.io.IOException: Mount point not found`. Disabling native services and file watching did not resolve the workspace limitation. No successful full compile is claimed. |
| Minecraft and NVIDIA runtime | Not performed | Client startup, dedicated-server startup, packaged-mod loading, receiving-project delivery, observer overhead, and reproduction on affected hardware remain open gates. |

The full project targets Java 25 and Minecraft 26.3. Its wrapper selects Gradle 9.6.0; the adapter dependency is `io.sentry:sentry:8.62.0`. These are declared in [build.gradle][build], [gradle.properties][properties], [the wrapper properties][wrapper], and [fabric.mod.json][mod-metadata]. The standalone checks deliberately compile their independent Java subset with `--release 17`.

## Source identity and patch acceptance

Use a disposable branch or checkout based on the intended original source. With the delivered patch path substituted below, first check its applicability:

```bash
diagnostics_patch=/absolute/path/to/the-delivered.patch
git status --short
git apply --check "$diagnostics_patch"
git apply "$diagnostics_patch"
git diff --check
```

Accept this gate when the applicability check succeeds, the resulting diff contains the intended implementation and documentation, and whitespace validation succeeds. Review overlapping local changes before applying a patch to a different base. The bundle's `changes/` directory is a review and merge aid, not a complete checkout. If the earlier implementation patch is already applied, use the supplied documentation-update patch instead of applying the cumulative patch again.

For a shared validation build, commit the reviewed changes and build from a clean checkout. Check that `git status --short` is empty before using `git rev-parse HEAD` as the build ID. An unchanged `HEAD` with an uncommitted diagnostics patch identifies the wrong source.

```bash
git status --short
diagnostics_build_id=$(git rev-parse HEAD)
bash ./gradlew build "-PdiagnosticsBuildId=$diagnostics_build_id"
```

For an uncommitted local experiment, choose a distinct explicit build ID and retain the exact source diff with the results. Do not reuse an existing release's identifier. The current adapter uses the Sentry environment `development` only when the build ID is exactly `development`; every other build ID selects `production`, including a label chosen for a local experiment. Use a separate receiving test project when validating such a build. See the constructor and transport creation in [ClientDiagnostics][facade] and [the generated build resource][build-resource].

Before assembling a source ZIP or patch, exclude generated diagnostic fixtures, report JSON, saved profiles, client configuration, runtime worlds, and build output. The standalone scripts create temporary directories under `scripts/` when `TMPDIR` is unset and clean them on normal exit; check for leftovers after an interrupted run. Include the source tests and their runners. Inspect the archive contents and rerun `git apply --check` against a clean original checkout after producing the final patch.

## Reproducible local checks

Run from the project root with a full JDK and Node available. The project's [Nix development shell][nix] supplies Java 25 and Git; Node is an additional prerequisite for the JSON boundary runner. The scripts use the JDK compiler module directly and do not launch Minecraft or contact a reporting service.

```bash
java --version
node --version
bash scripts/verify-client-flight-recorder.sh
bash scripts/verify-diagnostic-boundaries.sh
bash scripts/verify-diagnostic-work-queue.sh
```

The current expected completion lines are:

```text
ClientFlightRecorder checks passed: 12
Diagnostic boundary checks passed: 12
Diagnostic JSON parsed and verified with Node
DiagnosticWorkQueue checks passed: 11
```

The runners accept `VEILED_DIAGNOSTIC_JAVA` as an explicit Java executable. The boundary runner also accepts `VEILED_DIAGNOSTIC_NODE`. Their compilation uses `--release 17 -Xlint:all -Werror`. Keep compiler failures and failed assertions as failures of this gate; the completion lines are produced only after their checks finish. Sources: [recorder runner][recorder-runner], [boundary runner][boundary-runner], and [queue runner][queue-runner].

In an environment where Gradle can configure the project, run the full-source and adapter checks:

```bash
bash ./gradlew --version
bash ./gradlew compileJava compileClientJava
bash ./gradlew test --tests net.methanium.veiled.client.diagnostics.SentryDiagnosticTransportTest
```

Accept the compile gate only after both environment source sets compile. Accept the adapter gate after the actual SDK tests complete successfully; replacing the SDK with stubs would not validate its event serialization or sender behavior. The loopback tests deliberately use a local HTTP endpoint through the transport's test seam. Player configuration still requires an HTTPS DSN through [ClientDiagnosticsSettings][settings].

Run the project's existing integration gates in their disposable test directories as part of release validation:

```bash
bash ./gradlew runGameTest
bash ./gradlew runClientGameTest
```

Record their actual results separately from the standalone tests. `runClientGameTest` disables Simple Voice Chat and uses the null OpenAL driver in [build.gradle][build]. A successful client GameTest run therefore does not validate live voice capture, audio integration, or the chunk-invalidation workload during a real voice session.

## Packaged JAR checks

After a successful build, inspect the actual distribution JAR, not a source archive or the development classpath. Set `built_jar` to its absolute path:

```bash
built_jar=/absolute/path/to/the-built-veiled.jar
jar --list --file "$built_jar" | rg 'fabric\.mod\.json|veiled\.mixins\.json|veiled-diagnostics-build\.properties|ClientDiagnostics|DiagnosticWorkQueue|META-INF/jars/.*sentry'
```

Inspect the listed metadata and build resource with an archive viewer. Acceptance requires:

- `veiled-diagnostics-build.properties` contains the intended expanded version and build ID, with no `${version}` or `${diagnosticsBuildId}` placeholder left behind.
- The client entry point remains `net.methanium.veiled.client.VeiledClient` in `fabric.mod.json`.
- `client.ClientDiagnosticsMixin` is in the client list of `veiled.mixins.json`, with the required-injection configuration preserved.
- The diagnostics facade, its transport, and the standard-library recorder/queue classes are present.
- The nested Sentry dependency and its Fabric metadata reference are present and agree with the pinned version. A dependency available only to the Gradle development classpath is insufficient for deployment.
- The JAR contains no local diagnostic configuration, incident JSON, JFR recordings, test fixture outputs, or player runtime data.

The source declarations to compare are [build.gradle][build], [fabric.mod.json][mod-metadata], [veiled.mixins.json][mixins], and [the build resource][build-resource]. Record the distribution JAR's digest with the release evidence:

```bash
sha256sum "$built_jar"
```

## Client and dedicated-server startup

Use isolated development/run directories and disposable worlds for these checks. Complete the normal Minecraft and Fabric prerequisites before attributing a startup failure to diagnostics.

| Environment | Procedure | Accepted result |
| --- | --- | --- |
| Development client | Run `bash ./gradlew runClient`, enter a world, close gameplay menus, then use `/veiled-diagnostics status` and `/veiled-diagnostics export`. | Client startup succeeds; the client command exists; the exported report contains recent frame intervals after eligible gameplay. No required mixin-injection or diagnostics class-loading failure appears. |
| Packaged client | Install the built JAR and the dependencies declared in `fabric.mod.json` into an isolated Fabric client profile for the declared Minecraft version. Repeat status/export. | The packaged installation works without Gradle supplying the SDK. The report's release/build identifies the actual packaged source. Device metadata is populated after graphics initialization when a device is available. |
| Development dedicated server | Run `bash ./gradlew runServer --args="nogui"` from the disposable checkout/run environment. | Server startup reaches its normal ready state without loading Minecraft client-only diagnostics classes. `veiled-diagnostics` is not registered as a server-console command. |
| Packaged dedicated server | Install the same distribution JAR with the declared server dependencies into a disposable dedicated-server installation. Start it normally and connect a client. | The server remains compatible with the combined mod JAR. It does not create a Veiled client diagnostics session or initialize this client's reporting transport. Client commands still operate on the connected client. |

The class-loading boundary is defined by the source-set split in [build.gradle][build], the client entry point in [fabric.mod.json][mod-metadata], and initialization in [VeiledClient][client-entry]. The frame hook targets `Minecraft.runTick(Z)V`; the crash hook targets `Minecraft.saveReport(Ljava/io/File;Lnet/minecraft/CrashReport;I)I`. Verify these required injections at runtime on the target Minecraft version. A compiler syntax parse cannot establish that the transformed targets exist. See [ClientDiagnosticsMixin][mixin] and [veiled.mixins.json][mixins].

## Local collection and consent transitions

Use the test client's own reports and an operator-controlled receiving test project. Observe requests to that reporting destination when checking absence of uploads; unrelated Minecraft, voice, or other-mod traffic does not establish Veiled reporting behavior.

| State or transition | Action | Accepted result |
| --- | --- | --- |
| Fresh configuration | Start without an existing diagnostics configuration, then run `status`. | The saved settings are `mode=local` and an empty DSN. No remote reporting is enabled. |
| Configured destination, local mode | Save a valid public HTTPS DSN with `mode=local`, restart, run `status`, then `test-upload`. | Status identifies the destination hostname. The test command requests explicit remote enablement and creates no send attempt. A DSN alone is not consent. |
| Local export | Reproduce ordinary gameplay and run `export`. | A `MANUAL` JSON report is written under the client's game directory. It is not uploaded, including when the selected mode is later changed to a remote mode. |
| Errors mode | Explicitly run `mode errors`. Exercise the destination test and, in a development harness, a selected recoverable error boundary. | The choice is persisted. Admitted error reports and explicit `TEST_UPLOAD` events are eligible for upload; automatic frame-stall reports remain local. |
| Diagnostics mode | Explicitly run `mode diagnostics` and collect an eligible admitted stall. | Error and admitted frame-stall reports are eligible for upload. The old mode's recorder history is replaced. |
| Return to local | Run `mode local` while reports are pending. | Old permission is revoked before transport cleanup. Waiting reports are discarded or refused by their captured token. An HTTP request already started can still finish. |
| Off | Run `mode off`, then `export`, `profile start`, and `test-upload`. | New collection and sending stop; these operations report that diagnostics or remote permission are unavailable. An unsaved profile is discarded when cleanup runs. Previously saved JSON is retained. |
| Clear | In off mode, run `clear`; separately verify it in local mode. | Incident JSON and in-memory timing history are cleared. The selected mode is unchanged. Saved JFR files remain. In local mode, later observations can repopulate history and reports. |
| Restart | Restart after each deliberately saved choice. | The saved mode is restored. Existing JSON files are not replayed to the destination after startup or a later opt-in. |
| Invalid configuration | In a disposable profile, test an invalid mode or rejected DSN and restart. | The facade falls back to LOCAL with no destination. The log warning does not print the raw configuration value. |

Review [ClientDiagnosticsSettings][settings], `mode()`, `clearLocal()`, `enqueue()`, and `collecting()` in [ClientDiagnostics][facade] when a result differs. Reports retain the observation's mode, revocable token, and recorder. The SDK checks permission again before sending; the [real SDK tests][transport-test] cover revocation of an already queued event.

A failed settings save disables uploads for that session and returns a persistence-failure message; cleanup is still submitted through the control path. The old file can retain its earlier mode for the next launch. Treat that message as a failed persistence test, repair the file/location, and verify the on-disk setting before restarting. Changing modes also discards an unsaved JFR profile, so stop and save a wanted recording first.

## Receiving-project connection test

Configure a receiving test project as described in [ClientDiagnostics.md][guide], leave the distributed client configuration in local mode, and have the participating tester choose a remote mode explicitly. Then run:

```text
/veiled-diagnostics mode errors
/veiled-diagnostics test-upload
```

Validate both ends of the test:

1. Open the local JSON path returned by the command. Its `kind` must be `TEST_UPLOAD`, `failure` must be `null`, and `application_frames` and `work_spans` must be empty. Its context comes from the available build/device environment, not gameplay history.
2. Find the corresponding event in the receiving project using the tag filter `veiled.kind:test_upload`, its release, and its report/event ID. The fixed title is `Veiled diagnostics connection test`.
3. Download that event's `veiled-client-report.json` attachment. Verify that its report ID and content match the selected local test report. Check the attachment itself as well as the event fields.
4. Verify the intended release/build, graphics metadata, and project destination. Confirm that no exception message, user identity, raw log, screenshot, audio, or JFR file was added.
5. Switch the client back to local or off as appropriate after the test. Exclude `test_upload` events from error-frequency and stutter analysis.

The local saved-path message confirms only local publication and an attempted enqueue. Receiver-side presence of the matching event and attachment is the connection-test acceptance criterion. A missing event requires checking the selected mode, destination, project filtering, connectivity, and server-side rejection; a generated event ID is not a delivery acknowledgement. Implementation: `testUpload()` and `enqueue()` in [ClientDiagnostics][facade], [DiagnosticJson][json], and [SentryDiagnosticTransport][transport].

## Frame and work-span coverage

Automatic detection observes application loop intervals, including frame pacing and presentation-related waiting. It requires eligible focused, unpaused world gameplay with no screen or loading overlay. The current policy requires at least 50 ms and at least three times the prior baseline after eight eligible warmup intervals. Cooldown and recorder limits then sample admitted incidents. These values come from [ClientDiagnostics][facade] and [ClientFlightRecorder][recorder]; they are diagnostic policy, not a measured overhead or frame-rate target.

Check pause, focus loss, minimized-window, menu, loading, disconnect, and level-change transitions. Acceptance means those gaps do not become automatic gameplay stall reports, and resumed gameplay builds a fresh baseline. Existing ring history can remain available for a manual export until overwritten. A loop that never reaches another frame boundary cannot emit a completed interval for a permanent hang.

Exercise the following code paths and export promptly enough to retain their completed spans:

| Coverage | Activation | Evidence to inspect |
| --- | --- | --- |
| Client tick | Eligible gameplay | `CLIENT_TICK` entries with completed tick work units. |
| Voice tick and geometry | A real enabled spatial voice session with an active/recent speaker and geometry capture work | `VOICE_TICK`, `VOICE_CAPTURE`, and a completed capture's `VOICE_FINALIZE`, with their documented speaker/cell counts. An idle voice session alone need not capture a scene. |
| Voice invalidation | Stream relevant chunks after voice geometry has populated its shared cache | `VOICE_CHUNK_INVALIDATION` and inspected-cell counts. This path can outlive active speech; match the test's voice/cache history. |
| Navigation obstacle update | Active permitted guidance with a graph and an unmet destination | `NAVIGATION_OBSTACLES`; ordinary free movement without that state is not a coverage test. |
| Map texture maintenance | Use the cartography UI with tile textures, allowing its maintenance path to run | `MAP_TEXTURE_MAINTENANCE`; this does not measure every texture allocation or upload. |
| Photograph preparation | Complete a permitted photograph capture | `PHOTO_PREPARE` and copied-pixel work units. Neither image pixels nor photograph content should appear in the report. |

Compare these cases to [the instrumented-operation table][guide] and the actual [voice coordinator][voice-coordinator], [navigation obstacle tracker][nav-obstacles], [map tile renderer][map-tiles], and [photograph capture][photo-capture]. GUI map/photo activity can produce work spans while automatic world-stall detection is ineligible.

All `wall_duration_nanos` values are elapsed wall time. Outer spans contain inner spans, so summing every span double-counts work. A zero work-unit count does not mean zero duration. A missing span can mean an inactive path, an unfinished operation, an overwritten ring entry, or disabled collection. `frame_limit` and `transparency` are currently reserved schema keys without adapter values; record those settings separately. The `window_width` and `window_height` fields are framebuffer dimensions. See [DiagnosticJson][json] and `refreshEnvironment()` in [ClientDiagnostics][facade].

## Local JFR checks

Use local mode for the profiling check:

```text
/veiled-diagnostics mode local
/veiled-diagnostics profile start
```

After reproducing the workload, save the recording and export the timing context:

```text
/veiled-diagnostics profile stop
/veiled-diagnostics export
```

Accept the save check when the reported `.jfr` file exists and the JDK can inspect it:

```bash
jfr summary /absolute/path/to/the-saved-profile.jfr
```

[LocalDiagnosticProfile][profile] requests the JDK `profile` configuration, a duration/age limit of two minutes, and a size-retention limit of 16 MiB. The size policy is not an exact final-file-size promise. Reaching the duration stops the recording; `profile stop` is still needed to save a named file. Verify that a second start while a recording is retained is rejected, that mode changes and clear discard an unsaved recording, and that saved profiles survive JSON retention and clear.

Inspect execution samples, waiting, GC, and I/O locally to complement the bounded timing spans. JFR is not passed through the JSON sanitizer and can contain additional process information. It is never automatically attached by the transport. Record and compare a run without JFR when measuring the observer's contribution; no measured JFR or diagnostics overhead is supplied by this implementation record. See [the profiling section of the guide][guide] and [the transport attachment construction][transport].

## Queue, shutdown, and crash checks

The deterministic [queue tests][queue-test] are the primary saturation check. They hold a running task behind a latch, fill the pending queue, and verify control admission, completion of every discarded future, callback reentry, and rejection after shutdown. Use those controlled tests rather than relying on command timing to happen to saturate a real client.

In the integrated client, verify that mode, clear, and profile commands receive completion or discard feedback and that exiting does not wait indefinitely for network delivery. A newer control job can supersede one still pending; all control jobs carry profile and transport cleanup. A running job is not interrupted. The facade and the SDK each have their own bounded queue, so a successfully enqueued local operation does not establish SDK delivery. Sources: [DiagnosticWorkQueue][queue], [ClientDiagnostics][facade], and [SentryDiagnosticTransport][transport].

For crash integration, use a disposable developer session and synthetic data. A test harness calling `ClientDiagnostics.error(...)` validates the facade's error path; exercising the vanilla report-writing path is additionally required to validate [ClientDiagnosticsMixin][mixin]. Confirm that the vanilla crash report behavior remains intact and that the diagnostic report, when saved, contains sanitized exception data rather than the full vanilla report.

The fatal report has a separate per-process allowance and uses the control queue path, so ordinary pending reports cannot occupy all of its queue space. The caller waits at most one second for its queued attempt; the adapter's crash flush is separately bounded at 500 ms. These source limits are not a delivery guarantee. Native failures, forced termination, permanent hangs, early loader failures, `VirtualMachineError`, and `ThreadDeath` are outside the normal capture promise. A missing final report under such conditions is not evidence that no fault occurred. See `admitError()`, `error()`, and `enqueue()` in [ClientDiagnostics][facade].

## Sentry SDK coexistence

The isolated [adapter tests][transport-test] verify that constructing, using, and closing Veiled's transport leave the observed global Sentry capture scope and default uncaught-exception handler unchanged. They also inspect actual envelope bytes for unwanted enrichment and the exact JSON attachment. This is narrower than testing every other mod's Sentry integration.

The SDK is included under its original `io.sentry` package. Validate the intended mod set on both the development and packaged client, especially when another mod bundles or initializes Sentry. Record the SDK versions actually resolved, confirm that Veiled's test event reaches only its chosen destination, and verify the other mod's reporting behavior separately with its own test procedure. Treat a linkage failure or changed capture destination as a failed coexistence gate. Package relocation is not implemented by this patch. Sources: [the dependency declarations][build] and [SentryDiagnosticTransport][transport].

## Hardware investigation and rollout record

Proceed from local collection to a receiving-project test, then to an opt-in hardware investigation after the build, packaging, consent, and startup gates pass. Keep the configured destination with `mode=local` in distributed defaults; do not distribute a previous tester's saved remote choice.

For the NVIDIA investigation, follow [the reproduction procedure][guide]. Preserve the tested build, driver/backend, mod set, route, render distance, framebuffer dimensions, frame cap, VSync, transparency, shader/resource configuration, and voice/editor/navigation conditions. Distinguish warm terrain from newly streamed terrain and voice silence before or after geometry capture. Compare diagnostics off, local collection, and an explicitly started local JFR recording under comparable conditions. Record the observed differences rather than assigning an invented overhead budget or assuming a vendor cause from the GPU name.

A report can associate a long frame interval with an instrumented operation. It does not separate all Minecraft chunk work, other mods, native driver waits, and GPU execution. If the relevant spans do not explain the interval, retain that uncertainty and obtain the additional JVM, operating-system, or GPU trace needed for the remaining hypothesis. No affected NVIDIA runtime result has been recorded in this implementation's validation evidence.

Keep a release validation record with the actual outcomes:

```text
Source commit or explicit source/build identity:
Distribution JAR SHA-256:
Reported release/build and receiving environment:
Java, Minecraft, Fabric Loader, and SDK versions:
Standalone check results:
Full compilation and integration-test results:
Development and packaged client startup:
Development and packaged dedicated-server startup:
Local/off and consent-transition checks:
Receiving-project test event ID and attachment verification:
Intended-mod-set coexistence result:
GPU, driver, backend, and workload conditions:
Observed timing/JFR results and remaining limitations:
Final patch application and archive-content checks:
```

## Failure diagnosis

| Observed result | Next check |
| --- | --- |
| Gradle fails with the recorded `Mount point not found` error before configuration | Use a development filesystem on which Gradle's temporary-file setup works, then rerun compilation. Preserve the distinction between an environmental setup failure and a compiler result. |
| Client command is missing | Check the client entry point and packaged client classes. Enter the command on the client; it is not a dedicated-server console command. |
| Remote mode is refused or the destination disappears after restart | Check the file location, restart after a DSN edit, and validate the raw HTTPS key/path/port format in [ClientDiagnosticsSettings][settings]. |
| Local JSON exists but the receiving event is absent | Verify the destination, selected mode, receiver filters, connectivity, and ingestion response. The local saved-path message is not proof of delivery. |
| A hitch produces no automatic incident | Check eligibility, warmup, both thresholds, cooldown, recorder allowance, queue rejection, and local write success. Export promptly to inspect retained intervals below the automatic threshold. |
| GPU/driver/backend fields stay absent after graphics startup | Inspect `refreshEnvironment()` and the target runtime's device API. Preserve the available report instead of inventing missing device values. |
| A map/photo UI stall is absent from automatic frame reports | Automatic detection excludes active GUI screens. Inspect completed work spans and a separately recorded local profile for that UI workload. |
| Error counts differ between the game and Sentry | Account for per-failure-point cooldown, process limits, worker/SDK queue admission, and delivery loss. Sentry issue counts cover admitted received reports. |
| Profiling stops but no named file appears | Run `profile stop` while the retained recording still exists. Automatic duration expiry does not dump a named file. A subsequent mode change, clear, or shutdown discards an unsaved recording. |
| An older JSON file is missing | Check bounded incident retention and copy selected evidence out before further writes. Saved JFR files have separate handling. |

[guide]: ClientDiagnostics.md
[build]: ../build.gradle
[properties]: ../gradle.properties
[wrapper]: ../gradle/wrapper/gradle-wrapper.properties
[nix]: ../flake.nix
[mod-metadata]: ../src/resources/fabric.mod.json
[mixins]: ../src/resources/veiled.mixins.json
[build-resource]: ../src/resources/veiled-diagnostics-build.properties
[client-entry]: ../src/java/net/methanium/veiled/client/VeiledClient.java
[facade]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnostics.java
[settings]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnosticsSettings.java
[transport]: ../src/java/net/methanium/veiled/client/diagnostics/SentryDiagnosticTransport.java
[profile]: ../src/java/net/methanium/veiled/client/diagnostics/LocalDiagnosticProfile.java
[mixin]: ../src/java/net/methanium/veiled/mixin/client/ClientDiagnosticsMixin.java
[recorder]: ../src/java/net/methanium/veiled/debug/client/ClientFlightRecorder.java
[queue]: ../src/java/net/methanium/veiled/debug/client/DiagnosticWorkQueue.java
[json]: ../src/java/net/methanium/veiled/debug/client/DiagnosticJson.java
[voice-coordinator]: ../src/java/net/methanium/veiled/client/voice/VoiceRenderCoordinator.java
[nav-obstacles]: ../src/java/net/methanium/veiled/client/navigation/ClientNavigationObstacleTracker.java
[map-tiles]: ../src/java/net/methanium/veiled/client/screen/MapTileRenderer.java
[photo-capture]: ../src/java/net/methanium/veiled/client/ClientPhotographCapture.java
[recorder-test]: ../scripts/ClientFlightRecorderCheck.java
[boundary-test]: ../scripts/DiagnosticBoundaryCheck.java
[json-test]: ../scripts/check-diagnostic-json.mjs
[queue-test]: ../scripts/DiagnosticWorkQueueCheck.java
[transport-test]: ../src/test/java/net/methanium/veiled/client/diagnostics/SentryDiagnosticTransportTest.java
[recorder-runner]: ../scripts/verify-client-flight-recorder.sh
[boundary-runner]: ../scripts/verify-diagnostic-boundaries.sh
[queue-runner]: ../scripts/verify-diagnostic-work-queue.sh
