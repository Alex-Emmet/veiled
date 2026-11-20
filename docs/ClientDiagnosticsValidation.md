# Client diagnostics validation

Run the pinned-SDK telemetry tests and both game compilation source sets in the development shell.

```sh
nix develop -c ./gradlew :telemetry:test :relay-server:test compileJava compileClientJava test
```

Run the standalone boundary checks with Java 25 and Node available. They verify failure sanitization, attachment JSON, operation correlation, and local report retention without opening a telemetry connection.

```sh
scripts/verify-diagnostic-boundaries.sh
```

On a packaged client, open room diagnostics and confirm that policy and destination status match the build. Confirm a local export saves the JSON without admitting a telemetry issue. Use a controlled receiving project for a destination check and confirm the specific test event arrives. Record whether the client reported admission, confirmed local persistence, and observed HTTP acceptance.

For shutdown verification, stop the game while an optional profile summarization is active and confirm the exporter can persist an admitted actionable incident first. Stop an integrated server while the client remains running and confirm the client still admits reports. Check a final client failure through Minecraft's existing crash report boundary and confirm Minecraft preserves its own crash behavior.

For frame diagnostics, reproduce a pacing change and check that the old graphics revision labels the prior completed window. Exercise a slow active workload followed by minimized or unknown-budget frames. Verify that those later frames do not produce sustained-degradation issues by themselves.
