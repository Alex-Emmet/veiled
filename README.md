# Veiled

Veiled is a Fabric social-deduction game inspired by Werewolf. Each server runs one authoritative match with hidden roles, abilities, meetings, ordered votes, executions and information effects.

## Service verification

Run `bash scripts/verify-services.sh` with Java 25, or inside `nix develop`.
This Java-only Gradle root does not configure Fabric. It checks the shared
hosting dependency boundary, runs service tests and builds the relay JAR at
`services/build/relay-server/libs/`. Dependency verification comes from
`gradle/verification-metadata.xml`; the script copies it before each run.

## Local multiplayer

Run `bash scripts/starteight.sh` inside `nix develop` to start a local server and seven clients. Use `-s` to skip the server or supply a different client count.

Dedicated servers advertise a local join route by default. Set `enabled=false` in `config/veiled-lan.properties` to disable it. Set `interface=<network interface name>` in the same file to restrict multicast announcements to one interface. A server bound to a specific address advertises only on that address's interface.
