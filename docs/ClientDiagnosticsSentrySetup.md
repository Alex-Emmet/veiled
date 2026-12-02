# Sentry setup for Veiled diagnostics

Create a receiving project and use its public HTTPS DSN. The project key belongs in the DSN user-info field, with the numeric project ID at the end of the path. Set project retention and access before distributing a build. Uploaded JSON attachments contain bounded diagnostic reports and may be subject to separate retention controls.

For the game distribution, set `VEILED_GAME_SENTRY_DSN` in the build environment or pass `-PtelemetryDsn` to Gradle. Build with `-PtelemetryProfile=private-playtest` and a non-development `-PdiagnosticsBuildId`. The build writes the policy into `veiled-diagnostics-build.properties` and the release includes the supplied build ID. Development builds default to local-only delivery when the destination is empty.

For the relay service, supply `VEILED_RELAY_SENTRY_DSN`, `VEILED_RELAY_RELEASE`, and `VEILED_RELAY_ENVIRONMENT` to the service process. Game and relay processes each use an isolated Sentry client using the pinned SDK and keep their own local outbox.

Use the room diagnostics destination check on a build that has the receiving project configured. Its immediate result reports admission and local durability. Check the receiving project for the corresponding `client.test_upload` event before confirming remote acceptance.

New outbox names begin with `v2-` and preserve priority and a bounded retry checkpoint. Current builds can replay legacy envelope names. Before downgrading, drain the current spool or move it aside intact. Older maintenance code cannot safely interpret the new filenames.
