# Veiled

Veiled is a Fabric social-deduction game inspired by Werewolf. Each server runs one authoritative match with hidden roles, abilities, meetings, ordered votes, executions and information effects.

## Service verification

Run `bash scripts/verify-services.sh` with Java 25, or inside `nix develop`.
This Java-only Gradle root does not configure Fabric. It checks the shared
hosting dependency boundary, runs service tests and builds the relay JAR at
`services/build/relay-server/libs/`. Dependency verification comes from
`gradle/verification-metadata.xml`; the script copies it before each run.
