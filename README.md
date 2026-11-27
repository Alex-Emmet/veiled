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

### Low-light shader

`./gradlew runClient` loads Sodium and Iris and installs the Veiled Low Light shader pack in the development client. Select **Veiled Low Light.zip** under **Options → Video Settings → Shader Packs**.

For a separate Fabric 26.3 client, install Sodium 0.9.2 and Iris 1.11.7 in its `mods` directory. Run `./gradlew veiledShaderpack` and put `build/distributions/Veiled Low Light.zip` in that client's `shaderpacks` directory.

Veiled Low Light uses Minecraft's block and sky light levels with time, moon phase and weather to estimate scene lighting. Dark adaptation recovers over tens of seconds and fades quickly in bright light. The shader reduces colour and fine detail in dim areas while lantern-lit areas retain colour. The peripheral response is centered on the crosshair.
