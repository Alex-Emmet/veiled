# Client diagnostics

Veiled collects bounded timing windows and technical incidents during private playtests. The build supplies the delivery policy. The room diagnostics screen shows the policy and destination, and provides actions to report an issue, export a local snapshot, test the destination, and record a local profile.

- **Report an issue.** Saves a technical snapshot and submits it when the build has a telemetry destination.
- **Export locally.** Saves a JSON snapshot under `debug/veiled/client-diagnostics` in the game directory.
- **Test the destination.** Submits a report with environment details and an empty gameplay timeline. Its result distinguishes admission and local persistence. HTTP acceptance can follow later.
- **Record a profile.** Starts a bounded local JFR recording. Stop it to save the file for inspection. Review the raw file before sharing it.

In a Fabric development environment with `-Dveiled.developmentControls=true`, use `/veiled-diagnostics` for status, local export, destination testing, clearing retained reports, and local profile controls. Clearing local reports resets the observation history and leaves the telemetry outbox and saved profiles intact.

Reports use fixed stages and reason codes, sanitized stack frames, and approved technical correlation. They exclude raw logs, free-text exception messages, credentials, and tutorial progress. The receiver can discover technical and device attributes included in the report. Review a local export to see the fields collected by the current build.

Build configuration and delivery behavior are described in [Sentry setup](ClientDiagnosticsSentrySetup.md) and [telemetry ownership](ClientDiagnosticsImplementation.md).
