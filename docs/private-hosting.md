# Private hosting

Private games run on the host's managed Minecraft server. The relay forwards game streams and encrypted voice datagrams. It does not decide match outcomes or voice recipients. Guests need verified Minecraft accounts even when connecting through a loopback relay bridge.

## Client setup

The first launch creates `config/veiled/hosting.properties`. Set the service addresses before launching Minecraft again:

```properties
publicServerAddress=veiled.methanium.net
relayHost=relay.example.org
relayControlPort=24460
relayDataPort=24461
relayVoicePort=24462
catalogueBaseUri=http://relay.example.org:24459/
```

The catalogue URL must be an HTTP or HTTPS origin with a trailing slash. The bundled catalogue serves HTTP; HTTPS requires an external TLS proxy. Leave `relayHost` and `catalogueBaseUri` empty to use installed packages and LAN hosting without internet services.

Relay control and data connections use plain TCP, with no certificates required. Use a trusted network or an encrypted tunnel when confidentiality is needed. Control tickets and voice keys travel in plaintext, so observers can compromise relay sessions and voice encryption. HTTP catalogue downloads do not authenticate the publisher; hashes detect corruption but do not protect against an attacker replacing both a descriptor and its archive.

Enable Simple Voice Chat for local servers. Private hosting requires a positive server `mtu_size` no greater than 1024. This setting limits Opus data, not the complete SVC packet. Group voice is denied for managed hosts; proximity routing remains server-authoritative.

Choose **Host game**, select a compatible published map, and optionally preview its cartography. Choose LAN, internet, or both, then choose an admission policy. The existing match setup opens after the managed world, game listener, and voice endpoint are ready. Internet codes become joinable only after relay activation.

An empty title-screen code joins the configured public server. A nonempty code never falls back to that server. Codes use four ambiguity-tolerant characters. LAN games appear only after discovery and a reachability probe. Multiple games or addresses open a chooser.

Open **Private host** in the pause menu, room, or setup dashboard to review admission requests, lock admissions, copy or regenerate the code, or stop hosting. Requests appear in arrival order after compatibility checking. **Approve for this room** grants temporary access until this room closes. **Approve and remember** also saves the verified UUID in the current host profile. A failed save leaves room admission intact and offers a save retry. No policy permits unverified accounts.

Locking rejects new transports, including reconnects, without removing admitted players. Pending requests keep their deadline. Approval is unavailable until the room is unlocked, but rejection remains available.

Code regeneration uses a correlated, idempotent request. Rate-limit rejection leaves the owner control and existing game streams connected. The button observes the returned cooldown. If the result times out, retry checks the same operation rather than generating another code. Internet-sharing loss appears in the room and setup overview while the local room remains open.

## Storage and recovery

Client storage lives under `veiled-hosting/` in the game directory:

- `packages/` contains immutable payloads indexed by archive SHA-256.
- `packages-receipts/` contains verified release descriptors. Malformed receipts move to its `quarantine/` directory.
- `packages-locks/` protects active package sources against removal across registries and processes.
- `profiles/<owner UUID>/<map ID>/` contains local host settings and approved accounts.
- `runtime/<owner UUID>/` contains runtime world clones, separate from package sources.
- `editable/` keeps authoring content separate from installed packages.

Use **Verify or redownload the pinned map** to validate an installed release and redownload it if damaged. The action requires the same pinned catalogue release. Active source leases prevent removal. Interrupted staging directories are cleaned at the next installation under an exclusive installer lock.

An internet-only host publishes its game and voice listeners on loopback. LAN hosting publishes locally and advertises with multicast group `239.255.86.31`, UDP port `24463`. Network isolation or blocked multicast can prevent discovery.

Control loss closes remote peers and revokes their transport grants. A healthy LAN host continues. Resume is not supported; stop and host again for a new internet room. Stopping the managed world closes discovery, transports, voice sockets, and package leases.

## Publish a map

Compile and validate the map in the authoring environment first. World-local datapacks cannot be exported for managed hosting. Configure `config/veiled/package-export.properties`:

```properties
outputDirectory=/absolute/path/to/published-releases
```

Run `/veiled map export-package <id>` with administrative permission. The exporter produces a release directory with its descriptor and immutable archive. Import that directory on the catalogue machine using the relay command below. The catalogue never compiles maps.

Compatibility includes Minecraft version, map schema, acoustic and navigation formats, movement profile, required dimension stems, generated host-build fingerprint, and installed mod-set fingerprint. Use matching builds and mods for authoring and hosting. Fingerprints are generated from project inputs, not manually supplied version labels. Changes to those inputs can require republishing packages.

## Relay operation

Build with Java 25:

```sh
nix develop -c bash gradlew build :relay-server:shadowJar
```

Create a properties file outside the catalogue root:

```properties
bindAddress=0.0.0.0
port=24459
catalogueRoot=/srv/veiled/catalogue
contentWorkers=4
contentQueue=32
controlPort=24460
dataPort=24461
voicePort=24462
maxRooms=128
maxPeers=512
leaseSeconds=35
attachSeconds=15
admissionSeconds=120
maxRoomPeers=16
voicePacketsPerSecond=128
globalVoicePacketsPerSecond=4096
createsPerMinute=5
lookupsPerMinute=120
codeLookupsPerMinute=60
joinsPerMinute=12
regenerationsPerMinute=12
controlMutationOutcomes=256
```

Remove `certificate`, `privateKey`, and `tlsSeconds` from older configuration files. Update clients and the relay together; TLS-only clients cannot connect to the plain TCP listeners. Open the catalogue, control, and data TCP ports and the voice UDP port. Use a persistent writable catalogue directory. Run the process as an unprivileged service account under the machine's declarative service configuration.

These clients require relay frame major version `2`, relay contract `veiled-relay-v2`, and room wire contract `veiled-private-wire-v3`. Deploy matching relay and client builds together. The new relay requires a side-effect-free host or guest hello before correlated requests and does not accept the previous uncorrelated protocol. Each control retains up to `controlMutationOutcomes` mutation outcomes without eviction, 256 by default. Further mutations return a refresh-required result; restart hosting to obtain a new control. This bounds retained outcomes without allowing an evicted retry to repeat a side effect. Lookup requests do not consume that ledger.

```sh
java -jar relay-server/build/libs/veiled-relay-1.0.0.jar catalogue import --release-dir /path/to/release --config /path/to/relay.properties
java -jar relay-server/build/libs/veiled-relay-1.0.0.jar serve --config /path/to/relay.properties
```

Use the filename matching your build version. Import is an administrator filesystem operation, not a public upload endpoint.

The policy values after `maxPeers` are optional and show their defaults. Request rates apply per source IP, with an additional per-IP, canonical-code lookup limit. Adjust these limits for the deployment's expected traffic. The host renews its lease every 10 seconds. Its Minecraft admission gate has a separate 90-second timeout.

The protocol bounds frames at 8192 bytes, peers per room at no more than 16, control queues at 32 frames, stream buffers at 32 KiB per direction, and voice queues at 64 packets with a 150 ms age limit. Voice envelopes use independent directional AES-256-GCM keys, authenticated headers, replay windows, and endpoint challenge/proof. The maximum inner SVC datagram is 1199 bytes. Stream reads expire after 60 seconds without data and blocked writes after 30 seconds.

## Verification limits

Automated checks exercise protocol framing, replay protection, ticket scope, immutable source locking, real TCP stream pairing, UDP forwarding and entitlement, and Minecraft adapter transformation. These checks do not replace a multiplayer acceptance run with separate authenticated accounts and working microphones. Verify LAN discovery on each target network and test Windows/macOS filesystem behavior before distributing those builds.
