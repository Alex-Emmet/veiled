# Sentry setup for Veiled client diagnostics

This guide configures a receiving Sentry project for the client diagnostics implementation in this patch. The result to verify is a received `Veiled diagnostics connection test` event with its `veiled-client-report.json` attachment. A command response on the Minecraft client confirms local processing; only inspection in the receiving project confirms receipt.

The code already includes the pinned `io.sentry:sentry:8.62.0` dependency and an owned `SentryClient`. Use the configuration and commands below instead of adding the generic `Sentry.init(...)`, logging integration, Java agent, or source-upload Gradle plugin shown in Sentry's general onboarding. This adapter disables external SDK configuration. `SENTRY_DSN`, `sentry.properties`, and a process-wide Sentry initialization are not its activation path. Its configuration file is `config/veiled/client-diagnostics.properties` under the standard Minecraft directory layout. See [the transport][transport], [settings][settings], and [build.gradle][build].

For the instrumentation and reporting limits, read [ClientDiagnostics.md](ClientDiagnostics.md). [ClientDiagnosticsImplementation.md](ClientDiagnosticsImplementation.md) explains the integration. [ClientDiagnosticsValidation.md](ClientDiagnosticsValidation.md) describes verification. This guide covers the receiving service, operator configuration, and delivery checks. It does not create an external project, invite members, configure notification recipients, or send an event on your behalf.

Local-only and remote-delivery telemetry outboxes use the same configured age limit. Expiry runs on the telemetry worker even without a DSN, during delivery backoff, and while another request is active. An empty DSN starts no HTTP requests. Retention visits and deletes a bounded number of directory entries per step; persistence admission still reconciles the full directory. Accepted or permanently rejected envelopes remain excluded from retry while terminal storage cleanup is pending. Outcome counters are best effort across process death. Ordinary captures retain the existing crash-capacity reserve.

## Choose the organization and project

Use a project dedicated to Veiled client diagnostics. `veiled-client` is a suggested project name, not a required identifier. Keeping this destination separate from future dedicated-server diagnostics makes its access rules, filters, and event volume independently reviewable. The current code reports client adapter behavior; it does not instrument the authoritative match rules engine.

Before creating a new organization, decide where its event data should be stored. Sentry currently offers US and EU storage regions when creating an organization. Its documentation states that an existing organization's region cannot be changed in place. Selecting a region governs specified data at rest; it does not guarantee that every account record, support interaction, or processing step stays in that region. Check the documented exceptions and the organization's actual settings before choosing. Copy the project's generated ingest DSN later; do not derive an ingest hostname from the region name. Source: [Sentry data storage location][region].

Create or select the project in the intended Sentry organization:

1. Open the organization's project creation flow. Select **Java** as the platform. This is the standalone Java SDK integration; the Veiled client is not an Android or Spring Boot application.
2. Give the project a recognizable name and associate it with the team responsible for client diagnostics. Confirm that you are operating in the intended organization before accepting the generated DSN.
3. Review any default notification rule and any existing organization-wide alert that includes new projects. Do this before the connection test. Sentry's project creation API documents an enabled-by-default rule for new issues; the actual alert configuration is the source of truth for your organization.
4. Open the project's **Client Keys (DSN)** settings and copy the public HTTPS DSN. Keep the generated project ID, key, hostname, and any path prefix together.

The primary references for these steps are [Sentry for Java][java], [project creation][project-create], and [the DSN explanation][dsn]. Onboarding may display optional tracing, profiling, logging, or source-upload steps. Those features are outside this adapter's configuration and are not prerequisites for receiving its events.

### Separate the DSN from management credentials

| Value | Purpose | Where it belongs |
| --- | --- | --- |
| Public project DSN | Tells the SDK where to submit events for this project. It does not grant event read access. | The participating client's `sentryDsn` property. A modpack may distribute this destination while keeping `mode=local`. |
| Sentry account credentials | Sign in to inspect and manage the receiving project. | The operator's normal account authentication, never the mod or its configuration. |
| API authentication token | Performs the specific management or release API operations authorized by its scopes. It is not needed for client event submission. | An operator's credential store or protected CI secret, only if that separate workflow is implemented. |
| Deprecated secret component of a DSN | Legacy DSN credential form. | Do not use it here. Veiled's validator accepts the public-key form and rejects password-style credentials. |

A public DSN is not an account secret, but another party who knows it can submit unwanted events. Keep control of its distribution, review the project's incoming-data controls, and rotate or revoke a compromised client key when needed. Rotation also requires updating participating clients' configuration. Sentry documents the submission-only nature of DSNs and client-key rotation in [its DSN guide][dsn].

If you later automate release metadata, create a separately scoped organizational token through the documented [internal integration workflow][auth-token]. Select permissions for the actual endpoints used. Do not put a token in `sentryDsn`, a Gradle resource, a shipped JAR, a diagnostics attachment, or a support ZIP.

## Configure privacy, storage, and access before collecting reports

The client schema and receiving-project settings solve different parts of data handling. Review both before distributing the DSN.

| Boundary | Current behavior | Operator verification |
| --- | --- | --- |
| Veiled report construction | Builds an allowlisted DTO. Error messages, raw logs, player identifiers, server addresses, coordinates, hidden roles, packets, screenshots, and voice content are outside the schema. | Inspect a local JSON export and the corresponding received attachment. Check the current [report][report], [JSON encoder][json], and [failure sanitizer][failure] when changing collection. |
| Sentry event construction | Adds fixed messages, selected tags, sanitized exception frames, and a byte attachment. Automatic integrations and event processors are removed. | Inspect event fields as well as the attachment. The two representations must remain within the intended schema. |
| HTTP transport and ingestion | The receiving endpoint handles a network connection and therefore sees its source address. Client-side omission of an IP field does not conceal that connection. | Configure receiving-side IP storage rules and inspect processed events. |
| Sentry storage and readers | Project and organization settings control service-side access and storage. | Verify event access, attachment access, retention, and available quota in the actual organization. Local JSON retention settings do not configure Sentry. |

### Event scrubbing and IP-derived information

In the Sentry project's **Security & Privacy** settings, review **Data Scrubbing** and enable the setting that prevents storing client IP addresses. The corresponding project API field is `scrubIPAddresses`. Review organization settings as well: organization-wide scrubbing settings can override project settings. Keep the built-in sensitive-field scrubbing enabled. Sources: [server-side data scrubbing][server-scrub] and [project settings API][project-settings].

Do not equate IP removal with removal of derived geographic data. Sentry documents that geographic information can be derived even when IP storage is disabled. If the project's intended policy excludes that information, its documented advanced rule is **Remove / Anything / `$user.geo.**`**. Inspect a newly received connection test to confirm the resulting fields. A new rule does not demonstrate that previously stored data has been removed. Sources: [server-side scrubbing][server-scrub] and [organization scrubbing settings][org-settings].

The adapter sends random per-report and per-process diagnostic IDs plus device and build metadata. These are not Minecraft player UUIDs, but device metadata and session correlation must still be included in the explanation given to participating players. The exact permitted fields are documented in [ClientDiagnostics.md](ClientDiagnostics.md#collected-data).

### Attachment handling

The only automatically uploaded attachment is the sanitized JSON named `veiled-client-report.json`. The adapter does not attach the vanilla crash report, `latest.log`, arbitrary files, local JFR recordings, or source bundles. A separately shared JFR file requires its own review because it is outside this JSON sanitizer.

Do not assume ordinary event-field scrubbing also sanitizes arbitrary attachment bytes. Sentry's current attachment documentation describes separate advanced scrubbing rules and limits for attachments that are not minidumps. It requires an explicit filename selector for those files, such as `$attachments.'veiled-client-report.json'`. It also describes length-preserving replacements that can affect the file's contents. If you add such a rule, test the downloaded attachment for valid JSON and useful fields. The primary protection in this implementation is constructing the attachment from [DiagnosticJson][json] before the SDK receives it. Source: [attachment scrubbing][attachment-scrub].

Check whether attachments are available and stored in your organization, what retention applies, and what happens when its current attachment allowance is exhausted. Sentry's [attachment API][attachment-api] explicitly requires the organization's `event-attachments` feature. Do not infer availability or allowance from the local report count or from an old pricing table. Sentry documents attachment viewing and storage behavior in [its Java attachment guide][attachments].

### Reader permissions

Review project team membership and organization membership. Sentry's membership documentation describes how project access follows team membership and how **Open Membership** affects joining teams. Have the organization owner verify that those rules match the intended diagnostics readership. Avoid adding organization-wide administrators merely to let someone inspect client reports. Source: [Sentry membership][membership].

Also review **Organization Settings > General Settings > Attachments Access**. Sentry documents attachment access separately from project access, and a user without project access cannot download that project's attachments. Check the effective permissions using the account of an intended reviewer, not only the organization owner's account. Invitations and changes to notification recipients are separate operator actions; this setup does not send either. Source: [attachment access][attachments].

## Configure a participating Minecraft client

Start the patched client once to create the default configuration. Then close Minecraft before editing it. Under the normal directory layout, open:

```text
config/veiled/client-diagnostics.properties
```

Its initial contents are equivalent to:

```properties
mode=local
sentryDsn=
```

Paste the public HTTPS DSN after `sentryDsn=` and leave `mode=local`. Do not include quotation marks, an API token, a secret component, or a query string. Restart the client after changing the destination. Fabric's configured directory is authoritative if your launcher uses a different game directory. Implementation: [ClientDiagnosticsSettings][settings] and [ClientDiagnostics][facade].

The current validator accepts an HTTPS host, an alphanumeric public key, an optional supported path prefix, and a numeric project ID. Prefix segments accept letters, digits, underscores, and hyphens. It rejects encoded keys or paths, empty or invalid ports, password-style credentials, fragments, and query parameters. This covers ordinary hosted DSNs and supported HTTPS self-hosted prefixes. If your infrastructure requires another form, review and test the validator and SDK parser together instead of disabling validation. Invalid configuration falls back to local collection without a destination. See [settings][settings] and [the boundary checks][boundary-tests].

After entering a world, use the Fabric client command:

```text
/veiled-diagnostics status
```

Check that the mode is `local` and the displayed destination hostname matches your copied DSN. These commands run on the participating client. A dedicated-server console command does not configure a player's reporting permission.

| Mode | What it permits |
| --- | --- |
| `off` | No collection or uploads. |
| `local` | Bounded local diagnostic reports and manual exports. No upload. This is the default. |
| `errors` | Local collection plus upload of admitted error reports and explicit connection tests. |
| `diagnostics` | The `errors` behavior plus upload of automatically detected, admitted frame-stall reports. |

Explain those choices before the player opts in. To enable error reporting, the participating player runs:

```text
/veiled-diagnostics mode errors
```

For an agreed performance investigation that needs automatic frame-stall reports, use:

```text
/veiled-diagnostics mode diagnostics
```

Choices persist across restart. The properties file's `mode` is also read directly at startup, so shipping a configuration already set to a remote mode would bypass this command-based choice. Distribute `mode=local`. A destination alone never authorizes uploading. See [commands][commands] and [the mode transition][facade].

## Verify an event and its attachment

Before testing, review notification rules for the destination so a test event does not trigger an unintended message. With a configured DSN and an already selected `errors` or `diagnostics` mode, run:

```text
/veiled-diagnostics test-upload
```

This command creates a report using the available build and device environment. It does not throw a synthetic game exception, copy the gameplay timeline, or change permission. The event level is `INFO`, its fixed message is `Veiled diagnostics connection test`, and its kind tag is `veiled.kind:test_upload`. Implementation: [`testUpload()`][facade] and [event conversion][transport].

Verify receipt in the receiving project:

1. Select the intended project and a time range covering the command. Clear any environment selection that excludes this build. The default build ID uses `development`; a non-default ID uses `production`.
2. Search for `veiled.kind:test_upload`. Remove an `is:unresolved` filter if an earlier connection-test issue was already resolved. Include informational events when using a view that filters by level.
3. Open the matching event. Repeated tests use the same kind-based fingerprint, so inspect the event timestamp or event list rather than expecting a separate issue for every test.
4. Check the release, environment, `veiled.build`, and available graphics device tags. Match its event ID to the local JSON `report_id` after removing the UUID's hyphens.
5. Download that event's `veiled-client-report.json` attachment from the issue's event details or attachment view. Check that `kind` is `TEST_UPLOAD`, `failure` is `null`, and `application_frames` and `work_spans` are empty. No exception should appear on the event itself.

Project, environment, and date filters persist across Sentry pages, so a filter left from another investigation can hide the test. Attachment selection is event-specific. Sources: [Sentry search][search] and [viewing attachments][attachments].

The local command response and `/veiled-diagnostics status` are not delivery acknowledgements. The SDK sends asynchronously after the local JSON write. A rejection, unavailable endpoint, full queue, process exit, or SDK linkage failure can leave a local report without a received event. The status counter does not expose all HTTP outcomes from the SDK. If the event is absent, use the troubleshooting table rather than treating a successful local save as a successful upload.

After the test, select the player's intended continuing mode. To stop sharing while retaining local collection:

```text
/veiled-diagnostics mode local
```

To stop collection as well:

```text
/veiled-diagnostics mode off
```

Mode changes revoke queued permission and start a fresh timing history. A network request that has already started cannot be recalled. Stored JSON is never automatically replayed after connectivity returns or remote permission is reenabled. `/veiled-diagnostics clear` removes retained local incident JSON and resets history; it does not change permission or delete received Sentry events. See [local storage and permission changes](ClientDiagnostics.md#local-storage-and-permission-changes).

## Search client reports

The adapter supplies an explicit set of tags. Use the received event's values when building filters, especially for the GPU vendor and driver. A vendor string need not be exactly `NVIDIA`, and missing context is not evidence of a default setting.

| Investigation | Search expression |
| --- | --- |
| Destination tests | `veiled.kind:test_upload` |
| Admitted client errors | `veiled.kind:error` |
| Captured frame stalls | `veiled.kind:frame_stall` |
| Captured stalls while sprinting | `veiled.kind:frame_stall veiled.sprinting:true` |
| A particular device vendor | `veiled.kind:frame_stall veiled.gpu_vendor:"<exact value from event>"` |
| A driver within the same investigation | `veiled.kind:frame_stall veiled.gpu_driver:"<exact value from event>"` |
| An identifiable build | `veiled.build:"<build ID from event>"` |
| A release | `release:"<complete release from event>"` |
| Exclude explicit connection tests | `!veiled.kind:test_upload` |

Replace angle-bracket placeholders with actual received values. Spaces in values require quotes. Sentry documents `key:value`, negation, custom tags, and page filters in [its search guide][search]. Use the interface's suggestions if a particular view does not support a property. Avoid assuming that nested JSON attachment fields become searchable event tags.

For the sprinting investigation, compare the same build, map, settings, and reproduction path across runs, then inspect timing evidence inside each attachment. The sampled and cooldown-limited reports do not provide a population denominator, an FPS distribution, a GPU execution duration, or proof that a driver caused a stall. Automatic frame intervals and work spans measure application elapsed time. A local JFR recording is a separate investigation tool and is not uploaded by this adapter. See [the instrumentation and validation guide](ClientDiagnosticsValidation.md).

An error's fingerprint is based on the permitted failure point and sanitized exception/stack identities. The release and device tags let you filter that issue across builds without embedding those values in its fingerprint. Connection tests have their own fingerprint. This prevents them from becoming fabricated game errors in the same group. Implementation: [DiagnosticReport][report], [SanitizedFailure][failure], and [SentryDiagnosticTransport][transport].

## Build and release identity

The build resource contains the mod version and `diagnosticsBuildId`. The runtime constructs:

```text
release = veiled@<mod-version>+<build-id>
```

The Gradle property's default is `development`, which selects the Sentry environment `development`. Every other build ID selects `production` in the current code. An investigation ID does not create a separate staging environment. There is no `environment=` property in the current client configuration. Sources: [resource processing][build], [the resource template][build-resource], and [runtime identity][facade].

### Build committed source

Commit the intended implementation and documentation first. A bare `git rev-parse HEAD` immediately after applying an uncommitted patch would label modified code with the old revision. In a clean release or CI checkout, this script refuses a dirty working tree before assigning the commit ID:

```bash
if [ -n "$(git status --porcelain)" ]; then
    printf '%s\n' 'Commit the intended source, or choose a distinct experiment build ID.'
    exit 1
fi
VEILED_DIAGNOSTICS_BUILD_ID="$(git rev-parse HEAD)"
bash ./gradlew build "-PdiagnosticsBuildId=$VEILED_DIAGNOSTICS_BUILD_ID"
```

Use the project's required Java toolchain and normal release gates. The isolated Java and SDK checks shipped with this patch are not a substitute for a full Fabric build and a client/dedicated-server smoke test. After building, inspect the final mod JAR's `veiled-diagnostics-build.properties` resource and confirm that its `version` and `build` are the intended values. The connection test provides a second check of the identity actually running on a tester's machine.

### Build an uncommitted investigation

If the source must remain uncommitted, assign a distinct investigator-chosen ID and record the base revision plus the exact patch or source archive alongside the resulting JAR. Replace the value below with your own unique investigation identifier:

```bash
VEILED_DIAGNOSTICS_BUILD_ID='investigation-replace-with-unique-id'
bash ./gradlew build "-PdiagnosticsBuildId=$VEILED_DIAGNOSTICS_BUILD_ID"
```

Do not reuse that ID for changed source. Remember that this build still receives the `production` environment under the current mapping. Separate an experiment using its release/build filters, or use a separately configured receiving project if that is the chosen operating policy.

### Optional release metadata in CI

Receiving the adapter's events does not require the Sentry CLI. The event already carries the release name. Sentry documents automatic release creation from incoming events, while the project API also exposes an `enableAutoReleaseCreation` setting. If an event has the expected release but no separate release entity appears, check the project's policy. Sources: [Java release configuration][releases] and [project settings][project-settings].

Repository associations, commit metadata, or deployment records can be added later through a separately authorized CI integration. Use the same release string as the packaged artifact, and keep the management token in protected CI secrets with permissions limited to the chosen API workflow. The current patch does not upload source context or bundle that token. See [authentication tokens][auth-token] and [API permissions][permissions].

Do not infer release health from the presence of a release label. This adapter disables automatic sessions and does not send Sentry transactions, tracing spans, application metrics, or profiler recordings. It therefore does not establish crash-free-session rates, user adoption, APM latency, or GPU utilization. Sentry's release-health documentation requires session data; the current adapter deliberately sends explicit error/message events and its JSON evidence. Sources: [release health][releases] and [transport options][transport].

## Configure alerts after confirming receipt

Choose recipients and notification channels before enabling an alert. The connection test is an ordinary informational event, so an existing catch-all rule can notify people even though the command creates no exception. Review inherited or organization-wide rules as well as rules scoped to this project.

For an initial error-only alert, the current Sentry documentation describes **Monitors > Alerts > Create Alert** with source, environment, **When**, **If**, **Then**, and throttling controls. Configure the source to the Veiled client project, choose **A new issue is created**, and add a **Tagged event** filter with `veiled.kind` equal to `error`. Select the agreed recipient/action and a throttle appropriate to observed volume. That tag excludes both connection tests and frame-stall events. Check the builder's compatibility warnings: event/tag filters are not available with every trigger. Source: [creating an alert][alerts].

Keep stall analysis separate until reproduction runs show which reports deserve a notification. There is no measured baseline in this patch from which to choose an incident-rate threshold. Session- or affected-user-based rules would also imply data this adapter does not provide. Creating an alert or selecting a test-notification action can send messages; do those operations only with the intended recipients' agreement.

## Troubleshoot missing or unexpected data

| Observation | Check and corrective action |
| --- | --- |
| `/veiled-diagnostics` is unavailable | Verify that the patched mod is installed on this client and that the client initialized. Run the command in a client world, not the dedicated-server console. |
| Status says the destination is not configured | Confirm the active launcher's configuration directory, property spelling `sentryDsn`, public HTTPS DSN form, and restart after the edit. An invalid file falls back to local mode without a destination. |
| The test refuses to run | Read status. It requires an existing `errors` or `diagnostics` mode and a configured destination. It never enables permission for you. |
| No local JSON was saved | Resolve local file access, worker shutdown, or queue failures first. The normal send path follows a successful local write. The status counter can indicate local failures or suppressed work, but does not identify every SDK delivery failure. |
| JSON exists but no event is visible | Check the exact project, time range, environment, issue state, and event level filters. Confirm that the DSN's key is active, the receiving project accepts events, and the client can reach its HTTPS endpoint. Review receiving-side quota, filtering, and ingestion information available in the actual organization. Do not put credentials or raw logs in a diagnostic upload to investigate this. |
| The event exists but its attachment is absent | Inspect the exact event, not just another event in the same issue. Check the organization's `event-attachments` feature, attachment permissions and settings, storage availability, applicable quota, and retention. Compare the local JSON to the attachment expected for that event. |
| Another test did not create another issue | Connection tests intentionally share their kind fingerprint. Inspect the issue's events and compare the event ID or timestamp. |
| `errors` mode produces no automatic stall uploads | This is the configured behavior. Automatic frame-stall upload requires `diagnostics`; local manual export never uploads. Detection thresholds, eligibility, cooldown, and bounded queues can also suppress an observation. |
| A restored connection does not upload older files | The SDK disk cache is disabled and local JSON is not an upload queue. Run a fresh authorized connection test after fixing connectivity. |
| Status does not confirm receipt | It has no remote delivery receipt. Inspect the receiving project. SDK asynchronous transport failures are not all included in Veiled's status counter. |
| A release or environment is unexpected | Inspect the packaged build resource and actual mod JAR. `development` is the default build ID; all other IDs map to `production`. Check for a stale or duplicate installation. |
| A stack contains names but no message or source text | This is the sanitizer boundary. Exception messages, source contents, variables, and absolute paths are excluded. The line number and permitted Java filename can still support source lookup in the matching checkout. |
| Nothing appears in Sentry tracing, profiling, or release-health views | This adapter does not send those data types or sessions. Use its explicit events, attachments, local recordings, and separate external graphics investigation tools. |
| A native graphics crash, JVM termination, or hard hang produces no event | The explicit Java hooks do not provide universal crash interception. The bounded fatal-path flush is best effort and cannot make a dead or blocked process send. Preserve relevant local evidence through the separate investigation procedure. |

### Check the complete modpack for SDK collisions

The SDK is bundled under its original `io.sentry` package. An owned client separates Veiled's capture configuration from a global Sentry client; it does not isolate Java class names. Fabric Loader resolves nested dependencies and allows a single version of a given mod ID. Another mod carrying Sentry can therefore affect which SDK classes Veiled uses. Sources: [Fabric Loader][fabric-loader], [Loom dependency handling][fabric-loom], and [this build][build].

A local classpath probe placed Sentry `8.0.0` before this adapter, which is compiled against `8.62.0`, and produced a `NoSuchMethodError` for `SentryOptions.getDataCollection()`. That is evidence of a concrete binary compatibility hazard, not a reproduction inside the target Fabric modpack. The facade contains a `LinkageError` from optional transport work after saving the local report. A contained failure still means the remote report did not establish receipt. See [the worker send path][facade] and [the validation guide](ClientDiagnosticsValidation.md).

Validate the actual distributed mod set, including another mod's Sentry integration if present, before relying on remote reporting. Confirm the selected SDK and received connection test with that complete set. Shading and relocating the library would be a separate packaging change requiring tests; it is not implemented by this patch.

## Self-hosted Sentry or Relay

The same public HTTPS DSN and explicit consent mechanism can target a compatible self-hosted Sentry deployment. The infrastructure owner must provide the TLS endpoint, project key, routing, storage policy, and service operation. Sentry's self-hosted distribution requires operating and upgrading its component services; this guide does not deploy those services or prescribe a capacity estimate. Use the maintained [self-hosted documentation][self-hosted] for that separate project.

[Sentry Relay][relay] is an alternative ingest intermediary for an organization that needs an endpoint under its own domain or preprocessing before forwarding. A Relay that forwards to Sentry still sends accepted data to its configured upstream; its presence does not make reports local-only. Verify authentication, project configuration, forwarding, attachment behavior, and IP handling on that route using the same connection-test checks. Relay modes and infrastructure setup are separate from the Veiled adapter.

The current validator requires HTTPS even for a self-hosted deployment. The HTTP loopback transport used by automated tests does not authorize shipping an HTTP endpoint in client settings. Copy a valid public DSN supplied for the deployed route instead of changing hosts or path prefixes by trial and error.

## Receiving-project acceptance record

Before inviting players into a remote-reporting investigation, record the following results with the release artifact:

- The intended organization, project, ingest hostname, and storage region, without API credentials.
- The packaged build ID, source revision or archived experiment patch, and actual Sentry release/environment.
- The selected project and attachment readers, IP and geographic-data handling, and current retention/attachment availability.
- A received connection-test event ID and inspection of its empty gameplay history, absent exception, and matching JSON attachment.
- The participating client's chosen mode and the procedure for returning to local or off.
- A connection-test result using the actual distributed mod set, including the outcome of checking SDK version conflicts.
- Any configured alert recipients and filters, with test events excluded from error alerts.

The local SDK tests validate serialized envelopes and permission behavior against a loopback receiver. They do not prove delivery to your account, its attachment permissions, its filters, or the target Fabric runtime. Fill in this acceptance record from the receiving project and the real client before marking remote reporting operational.

## Receiving-project verification

The hosted route was configured and checked on 2026-11-07. No Sentry or Relay service was installed on schubkarre.

| Item | Verified state |
| --- | --- |
| Destination | Organization `nonanium`, existing Java project `java`, project ID `4512392564637776` |
| Ingest host | `o4512392517713920.ingest.de.sentry.io`; active client key matches the supplied public DSN |
| Development configuration | `run/config/veiled/client-diagnostics.properties`, ignored by Git; mode remains `local` |
| Project privacy | Default sensitive-field scrubbing enabled; `scrubIPAddresses=true`; advanced remove-anything rule on `$user.geo` and `$user.geo.**` |
| Existing access | Private project assigned to team `nonanium`; organization attachment role `member`. Membership and organization-wide open membership were not changed |
| Alerts reviewed | The project workflow list contained one enabled Seer pull-request-ready email notification, not an incoming-event notification. No alert or recipient was added or changed |
| Received event | [`4d16cf71a0b24047b89d058374a77230`](https://nonanium.sentry.io/issues/159396904/events/4d16cf71a0b24047b89d058374a77230/), tagged `veiled.kind:test_upload` |
| Release/environment | `veiled@1.0.0+investigation-20261107-diagnostics-01`, `production` |
| Attachment | `veiled-client-report.json`, attachment ID `995422678`, 490 bytes. Downloaded bytes matched the local encoded report exactly |
| Payload checks | `kind=TEST_UPLOAD`, `failure=null`, empty `application_frames` and `work_spans`, matching report/event IDs, no exception on the event, null user IP and empty geographic object |

This connection test used the compiled `SentryDiagnosticTransport` and pinned SDK in JShell with a newly constructed sanitized report. It did not change the Minecraft client's persisted consent or exercise `/veiled-diagnostics test-upload` in-game. It proves this transport can deliver to the hosted project, not that the packaged mod and full runtime mod set have passed their remaining gates.

Attachment download was verified with an administrative account. Intended-reviewer access, retention duration, and ongoing attachment quota still need operator confirmation. No management credential was stored in the repository, mod resources, or client configuration. Source upload, automatic logs, tracing, profiling, and generic Java-agent initialization were not enabled.

## References

Sentry documentation was checked on 2026-11-07. The implementation links below define the behavior of this patch; general SDK onboarding can describe optional features that are deliberately disabled here.

[transport]: ../src/java/net/methanium/veiled/client/diagnostics/SentryDiagnosticTransport.java
[settings]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnosticsSettings.java
[facade]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnostics.java
[commands]: ../src/java/net/methanium/veiled/client/diagnostics/ClientDiagnosticsCommands.java
[report]: ../src/java/net/methanium/veiled/debug/client/DiagnosticReport.java
[json]: ../src/java/net/methanium/veiled/debug/client/DiagnosticJson.java
[failure]: ../src/java/net/methanium/veiled/debug/client/SanitizedFailure.java
[build]: ../build.gradle
[build-resource]: ../src/resources/veiled-diagnostics-build.properties
[boundary-tests]: ../scripts/DiagnosticBoundaryCheck.java
[java]: https://docs.sentry.io/platforms/java/
[dsn]: https://docs.sentry.io/concepts/key-terms/dsn-explainer/
[project-create]: https://docs.sentry.io/api/projects/create-a-new-project/
[region]: https://docs.sentry.io/organization/data-storage-location/
[membership]: https://docs.sentry.io/organization/membership/
[server-scrub]: https://docs.sentry.io/security-legal-pii/scrubbing/server-side-scrubbing/
[attachment-scrub]: https://docs.sentry.io/security-legal-pii/scrubbing/attachment-scrubbing/
[attachments]: https://docs.sentry.io/platforms/java/enriching-events/attachments/
[attachment-api]: https://docs.sentry.io/api/events/list-an-events-attachments/
[project-settings]: https://docs.sentry.io/api/projects/update-a-project/
[org-settings]: https://docs.sentry.io/api/organizations/update-an-organization/
[search]: https://docs.sentry.io/concepts/search/
[releases]: https://docs.sentry.io/platforms/java/configuration/releases/
[auth-token]: https://docs.sentry.io/api/guides/create-auth-token/
[permissions]: https://docs.sentry.io/api/permissions/
[alerts]: https://docs.sentry.io/product/monitors-and-alerts/alerts/create-alerts/
[self-hosted]: https://develop.sentry.dev/self-hosted/
[relay]: https://docs.sentry.io/product/relay/
[fabric-loader]: https://docs.fabricmc.net/develop/loader/
[fabric-loom]: https://docs.fabricmc.net/develop/loom/
