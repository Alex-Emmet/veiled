# Agent instructions

## Running Gradle

Agent sandboxes have 4 GB of memory. Run Gradle through `scripts/sandbox-gradle.sh` instead of `gradlew`. It limits Gradle to a 1 GB heap and one worker, and passes all arguments through.

| Purpose | Command |
| --- | --- |
| Compile everything | `bash scripts/sandbox-gradle.sh testClasses gametestClasses` |
| One test class | `bash scripts/sandbox-gradle.sh :fastTest --tests '*ClassName'` |
| Focused test suite | `bash scripts/sandbox-gradle.sh :fastTest` |
| Full checks, including server GameTests | `bash scripts/sandbox-gradle.sh build --continue` |

- Use a single test class or `:fastTest` for everyday changes. Run the full checks only for broad or risky changes.
- `:fastTest` skips tests tagged `exhaustive`, `recovery-process` or `large-fixture`. Run those with `:test --tests '*ClassName'`.
- Run one Gradle command at a time. Parallel builds exceed the sandbox's memory.
- `build`, `check` and `runGameTest` compile first and restart this checkout's daemon to free memory for the GameTest server. Daemons of other checkouts keep running.
- Do not lower the GameTest server's heap. It stalls in garbage collection at 768 MB.
- `runClient` and `runClientGameTest` have not been checked at 4 GB and may need a larger sandbox.
