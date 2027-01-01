# Private hosting

The guest cartography catalogue uses `published_cartography_catalogue_v2` for family identities, version labels, publication order, and preferences. Use matching client and hosted-server builds.

Private games run on the host's managed Minecraft server. The relay forwards game streams and encrypted voice datagrams. It does not decide match outcomes or voice recipients. Guests need verified Minecraft accounts, even when connecting through a loopback relay bridge, unless the host allows unverified accounts.

## Client setup

The first launch creates `config/veiled/hosting.properties`. Set the service addresses before launching Minecraft again:

```properties
publicServerAddress=veiled.methanium.net
relayHost=relay.example.org
relayControlPort=24460
relayDataPort=24461
relayVoicePort=24462
catalogueBaseUri=https://catalogue.example.org/
relayTransport=tls
allowInsecureCatalogue=false
```

The catalogue URL must be an origin with a trailing slash. Remote origins require HTTPS. Existing remote HTTP settings fail with a migration error rather than changing their port or downgrading transport. HTTP loopback origins are permitted for development. `allowInsecureCatalogue=true` and `relayTransport=trusted_network` are explicit exceptions for a trusted network or encrypted tunnel. The bundled HTTP catalogue still needs a TLS reverse proxy. Leave `relayHost` and `catalogueBaseUri` empty for installed packages and LAN hosting without internet services.

Relay control and data connections default to TLS with platform certificate validation and hostname verification. The relay listener supports `tls=true` and the JVM's configured key store. Client connection and handshake work has a ten-second absolute deadline, and the owning attempt can close its in-flight sockets. TLS does not protect UDP voice by itself. Existing voice envelopes, tickets, replay checks, and routing restrictions remain required.

Enable Simple Voice Chat for local servers. Private hosting requires a positive server `mtu_size` no greater than 1024. This setting limits Opus data, not the complete SVC packet. Group voice is denied for managed hosts; proximity routing remains server-authoritative.

Choose **Host game** to open your lobby. Each account has one lobby. It opens with the last map, roles, rules and guest settings. A map choice comes first only when there is no usable last map: the first time, or when the saved map is missing, damaged or made for another version. The server cannot start without a map.

The lobby is an open book. The left page lists players and join requests. The right page holds **Invite**, **Map**, **Roles**, **Rules** and **Start**. Changes save as you make them. A rule that is not valid yet shows the reason in red, and the server keeps the last valid setup. Escape goes one step back, then opens a small menu. It never stops hosting.

**Map** changes the map without replacing the server or room code. Click a map to select it. The server resolves the exact release through the configured catalogue, downloads and verifies it on a room-owned worker, then commits it. Your rule changes stay unless you turn off **Keep my rule changes** on the map's details page. Everyone sees the phase and download progress. Start is blocked while selection or its durable commit is pending. A setup edit committed during preparation causes a revision conflict instead of applying the old override decision to newer settings. Leaving the page does not cancel selection. **Cancel** stops pending network, extraction and validation work and preserves the committed release. An already-started cache promotion completes safely without selecting it; durable room commitment cannot be cancelled. The details page also holds versions, file checks, previews and technical identifiers.

An empty title-screen code joins the configured public server. A nonempty code never falls back to that server. Codes use four ambiguity-tolerant characters. LAN games appear only after discovery and a reachability probe. Multiple games or addresses open a chooser.

**Invite** shows the room code and who may join. Requests appear on the left page after compatibility checking, in arrival order. **Let in** grants access until the lobby closes. With **Remember who I let in** on, it also saves the UUID, so that account joins next time without asking. Unverified accounts are never remembered and need approval in each new lobby. A failed save leaves the admission intact and offers a retry. A guest who has to wait sees a letter with **Stop waiting**. During a match, **Your lobby** in the pause menu opens the same page.

These settings can change while the lobby runs and are saved for next time:

- **Who may come in?** applies to new logins and to waiting requests. **Anyone with the code** admits people who are already waiting. **Only people I know** turns them away.
- **Friends can join online** connects or disconnects the relay. LAN stays published either way. Turning it off disconnects relay guests and revokes their bindings; LAN guests stay. It is unavailable when no relay is configured. If the relay fails, the lobby stays open on LAN.
- **Allow unverified accounts** skips Microsoft account verification for new logins. Turning it off rejects unverified accounts that are still waiting.

Only the local owner can change them. The server rejects a change based on an outdated revision. The door is not saved: every lobby opens with it open.

**Door closed to new people** rejects new transports, including reconnects, without removing admitted players. Pending requests keep their deadline. Approval is unavailable until the door is open, but **Deny** remains available.

Code regeneration uses a correlated, idempotent request. Rate-limit rejection leaves the owner control and existing game streams connected. The button observes the returned cooldown. After 12 seconds the invite page shows that confirmation is pending. The owner control keeps checking the same operation and hides the code until it receives the result. After internet-sharing loss, **Try again** replaces the relay association. The hosted server, match, LAN identity, and account approval decisions remain in place. The candidate code stays hidden until the server installs its relay binding and confirms game and voice readiness.

Guests use the newly confirmed code for a fresh lookup and join. The new relay association issues fresh attach tickets and voice credentials. Old TCP streams do not survive relay loss. Lookup cancellation closes owned sockets and removes queued work; it does not forcibly terminate an operating-system DNS lookup. Lookup, guest join, and host-control queues have separate limits.

Readiness acknowledges the current waiting cycle, exact selected release, public rules, and included roster. An accepted start consumes those acknowledgements. The guest page lists the map and rule values that changed since the guest was last ready. Returning from a failed start or match requires a fresh acknowledgement even when the map and roster are unchanged. Only an included, connected player safely waiting can acknowledge readiness; a stale request receives an explicit result.

**Start** lists what is fine, what is worth knowing and what blocks the match. Unready players and reserved offline accounts allow **Start anyway**. The server checks the displayed list against its current configuration, readiness context, and online/offline sets before accepting the start. A changed roster or disconnected player requires another look. Once a start is accepted, the existing frozen roster and reconnect rules apply.

## Storage and recovery

Client storage lives under `veiled-hosting/` in the game directory:

- `packages/` contains immutable payloads indexed by archive SHA-256.
- `packages-receipts/` contains verified release descriptors. Malformed receipts move to its `quarantine/` directory.
- `packages-locks/` protects active package sources against removal across registries and processes.
- `profiles/<owner UUID>/room-profiles.mv.db` indexes stable room identities. The first profile operation imports `profiles.json` and discovers legacy room directories containing `room.json`. It preserves existing IDs and directory names. New lobbies use UUID directories. Create reports success after the H2 commit with `WRITE_DELAY=0`. A separate room lock covers bootstrap and the server lifetime.
- `profiles/<owner UUID>/lobby.json` records which profile is the lobby. Without it, the profile whose `room.json` was modified last becomes the lobby, including its approved accounts. Other profiles stay on disk.
- `profiles/<owner UUID>/<directory>/guest-access.json` stores online joining, the admission policy, remembering and unverified accounts. If it cannot be read, the lobby opens on LAN with approval required.
- `transport-saves/` records ownership of disposable vanilla saves. Cleanup requires a matching save marker and vanilla's exclusive level-storage lock. Locked saves remain for the next startup; profiles and packages are not cleanup targets.
- `runtime/<owner UUID>/` contains runtime world clones, separate from package sources.
- `editable/` keeps authoring content separate from installed packages.

Private selection and waiting settings share `room.json` in the profile directory. Opening the lobby resolves its exact saved release before world creation. An unavailable, damaged or incompatible saved release opens the map choice instead of selecting a different release. If `room.json` itself cannot be read, choosing a map keeps it as `room.json.damaged-<time>` and starts from default roles and rules. Atomic replacement and directory durability are required; there is no non-atomic fallback. `room.json.previous` retains the previous readable snapshot for explicit recovery. An uncertain write disables Start and further writes until reconciliation succeeds or the room reopens.

The server stores advisory participant names and last-seen times in `known-players.mv.db` beside the roster preferences. It imports `known-players.json` on first use. Joins update the server's in-memory directory immediately. A worker commits changed rows in order and retries a failed write without blocking match play. The worker settles its final attempt before shutdown closes the database. Keep the H2 files with their corresponding hidden `.active` markers. Legacy JSON is retained as import input and becomes stale after new commits. Restore the matching database if it goes missing after activation.

To move an H2 profile index whose schema or engine the new build cannot open, stop the host and read the old database with its matching engine. Export the rows in `list_order` order:

- For rooms, read `room_profile` and write `profiles.json` with `schema` set to 1 and a `profiles` array. Map `profile_id`, `directory`, and `display_name` to `id`, `directory`, and `displayName`. Keep each room directory, including its `room.json` and approval data, under the same name.
- For known players, read `participant_profile` and write `known-players.json` with an `identities` array. Map `player_id`, `last_known_name`, and `last_seen_millis` to `playerId`, `name`, and `lastSeenMillis`.

Use those JSON files as first-use inputs in a separate target installation with no existing database or activation marker for the index. Open the target with the new build, verify the room IDs and directories or the known-player IDs and timestamps, then restart once and check them again before switching the host. Keep the old database and marker together for use with the old build.

Each match captures separate source ownership, template stores, and artifact stores. Artifact cache keys include the archive digest. Runtime cleanup retains that ownership on failure; source-reading jobs hold separate pins while they finish.

Use **Check files** on a map's details page to validate an installed release and redownload it if damaged. In-room repair runs as a server-owned selection operation. Active source leases reject repair, so select another verified release and finish matches using the damaged version first. A durable repair journal records staging and quarantine ownership before promotion. Acquisition reconciles an interrupted repair and validates the promoted content before returning a source lease. Failed selections preserve the previous room source.

The host browser reads family recommendations from `/v6/map-families` and opens publication history through `/v6/map-family-versions`. Family identity includes the catalogue UUID, publisher and stable map ID. Both endpoints return at most 16 rows, with `Veiled-Next-Cursor` and `Veiled-Previous-Cursor` where applicable. A generation change returns HTTP 409 for an old cursor. Older HTTP indexes retain their response format and limits. If a listing exceeds a legacy response limit, the relay returns HTTP 406 with `catalogue_response_limit`.

The host always publishes its game and voice listeners for LAN and advertises with multicast group `239.255.86.31`, UDP port `24463`. Network isolation or blocked multicast can prevent discovery.

Control loss closes remote peers and revokes their transport grants. A healthy LAN host continues. A relay session cannot resume; reconnecting creates a new one with a new code. Stopping the managed world closes discovery, transports, voice sockets, and package leases.

## Publish a map

Compile and validate the map in the authoring environment first. World-local datapacks cannot be exported for managed hosting. Configure `config/veiled/package-export.properties`:

```properties
outputDirectory=/absolute/path/to/published-releases
```

Run `/veiled map export-package <id>` with administrative permission. The exporter produces a release directory with its descriptor and immutable archive. Import that directory on the catalogue machine using the relay command below. The catalogue never compiles maps.

When a map has a selected H2 source, export reads its committed manifest. The export includes the map definition, both world templates, required compiled files, and any declared preview or panorama. Native publications use the streamed v3 archive with the `veiled-precompiled-match-pinned-v1` readiness profile. It carries the pinned source stream and exact navigation receipt. Use a relay and host that support this profile. A missing or damaged publication prevents export.

Offline navigation source exports use `veiled-path-source-v1`. Use `sourcePackage` to capture and verify a source revision for authoring or migration. Map releases use their versioned playable archive. [Portable navigation source](h2-source-repository.md#portable-navigation-source)

New streamed releases with schema-12 cartography use `veiled-cartography-preview-pages-v1`. The relay serves the release-bound root at `/v1/map-previews/<sha256>` and its authenticated 64 KiB blocks at `/v1/map-preview-pages/<sha256>?page=<index>`. The standalone host browser loads blocks as it reads the viewport. Use a relay and client that support the paged format. Older previews keep their original objects and release identities. To get a paged preview for an existing map, export it again with `archiveFormat=v3` and import the new release.

Panorama metadata is optional in schema-9 map definitions and follows draft copies, history, metadata saves, and journals without changing geometry or artifact revision. Immutable assets live under `media/panoramas/<digest>/` beneath the configured storage root, or the game directory without an override. Saves and exports validate all six canonical PNG faces. No media garbage collection runs, so undo and recovery references remain retained.

A panorama-bearing export uses package and release v2 unless the export uses the streamed v3 archive. New catalogue clients use `/v2/maps`; `/v1/maps` excludes v2 releases. `/v2/map-media/<sha256>` serves immutable manifests and faces, which the importer publishes before the release descriptor. V1 reads preserve existing archive identities.

The editor's cartography tab includes **Take panorama here**, **Retake panorama**, preview, and removal. Capture renders six fixed world-axis faces at one camera origin without rotating or teleporting the player. It includes terrain and block entities but omits players, other entities, particles, weather, HUD, and editor markers. Room-border blocks keep their authoring data and targeting shape; their visible outlines come from a loaded-chunk index rather than the terrain mesh. The item still uses a visible cube model. Marker outlines are limited to 64 blocks and 8,192 markers per frame.

Capture permission is scoped to the live editor attachment, workspace, draft revision, and world mutation revision. Sequential upload credits limit in-flight bytes. The server durably validates media before attaching it through normal draft history, so Undo/Redo work and failed or stale captures retain the previous default. **Draft preview updated** is not publication. Save or Publish persists the reference. Preview drag controls inspect the panorama, **Use this starting direction** changes only its metadata yaw, and rotation uses Minecraft's existing panorama-speed preference.

Selected-map media is served to admitted play connections, including LAN guests without a catalogue or playable package. Per-request identity, offsets, byte limits, hashes, and PNG validation guard assembly. A changed selection, disconnect, cancellation, or resource reload invalidates obsolete work. Textures publish as complete cubemaps. GUI states retain their texture handles, and the engine's fenced-task queue defers final retirement until queued GPU work completes. Capture targets use the same retirement mechanism. Missing or failed media uses the viewer's active resource-pack panorama, independently of admission and Start. Catalogue panorama preview remains independent of cartography.

Current policy permits two upload spools, four server media transfers, sixteen queued transfer starts, one outstanding fragment per upload/transfer, and four media requests per player per tick. Deferred credits have separate slots so queued newcomers cannot stall active transfers. Uploads have a two-minute idle limit. Client media requests have a two-minute total deadline. The client retains at most two 24 MiB cubemaps, separate from one capture target/readback and sequential encoder/decoder buffers. Locked, marked spool directories allow abandoned uploads and client temporary media to be reclaimed after restart without deleting accepted immutable media.

Compatibility includes Minecraft version, map schema, acoustic and navigation formats, movement profile, required dimension stems, generated host-build fingerprint, and a versioned world-content profile. The installed mod-list fingerprint is diagnostic provenance only. Renderer, UI, transport, and editor-tool mods that register no persisted content do not enter the content profile simply because they are installed.

The `veiled-world-content-v1` profile includes sorted identifiers from the block, block-entity, entity, fluid, item, data-component, mob-effect, and attribute registries; block-state property names and serialized values; and the identities and versions of the mods providing those namespaces. Fabric `provides` aliases identify namespace providers. Registry iteration order and numeric registry IDs are not profile inputs. Extra registered content or a different content-provider version still requires a matching profile. This first profile describes the registered content set, not a per-map subset.

Mods that change vanilla collision, movement, or serialization without registering content must declare a string `veiled:map-content` custom value in their Fabric metadata. That string identifies their behavior contract and enters the profile. A change to that behavior requires a new contract. Arbitrary third-party behavior changes cannot be inferred from mod names or assumed safe; use a reviewed authoring and hosting combination. The Veiled build and artifact-format checks remain independent.

Old releases containing an unversioned whole-mod-list hash need republishing to record the content profile. Reading them never rewrites their descriptor or archive identity. Fingerprints come from project and runtime content inputs, not the displayed `1.0.0` version label. A changed Veiled build can still require republishing packages.

## Relay operation

Build with Java 25:

```sh
nix develop -c bash gradlew build :relay-server:shadowJar
```

Create a properties file outside the catalogue root:

```properties
bindAddress=0.0.0.0
port=24459
managementAddress=127.0.0.1
managementPort=24463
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

Set `tls=true` for authenticated relay listeners and configure the JVM key store through the service's protected configuration. The client and relay must agree on transport. Open the catalogue, control, and data TCP ports and the voice UDP port. Use a persistent writable catalogue directory and an unprivileged service account under the machine's declarative service configuration.

These clients require relay frame major version `3`, relay contract `veiled-relay-v5`, and room wire contract `veiled-private-wire-v15`. Deploy matching relay and client builds together. The correlated `UPDATE_ROOM_MAP` operation advertises only committed selections and rejects conflicting equal revisions. LAN advertisements read the same committed projection. Each control retains bounded mutation outcomes. At capacity, the client resolves its outstanding operation and rotates the ledger on the same relay connection. Server/shared changes alter the host-build fingerprint, so reexport compatible maps rather than editing existing descriptors.

The relay reports its per-room peer limit at reservation and limits online guests to it. The configured external player slots limit online and LAN guests together. Global relay load can reduce availability.

```sh
java -jar relay-server/build/libs/veiled-relay-1.0.0.jar catalogue import --release-dir /path/to/release --config /path/to/relay.properties
java -jar relay-server/build/libs/veiled-relay-1.0.0.jar serve --config /path/to/relay.properties
```

Use the filename matching your build version. Import runs as an administrator filesystem operation. It prepares immutable package objects and a closed, indexed H2 database, then atomically replaces `active-generation`. The relay verifies the database digest before activation and keeps serving its last validated generation when a reload fails. Each indexed generation has its own `generations/<digest>.mv.db`. The standalone relay packages the same source-pinned H2 engine as the game. Keep the active database with `active-generation` and the original package, preview and media objects.

Stop the relay, including any older binaries using the same catalogue root, before planning or applying offline retention. The relay holds `.catalogue-use.lock` until its workers exit and admits one serving process per root. Retention uses this gate and `.publisher.lock`, and returns a busy error if either is held. Import continues to use the publisher lock and can run while the relay serves.

Set `rollback_digest` to the 64-character digest of a generation you want to keep.

```sh
java -jar relay-server/build/libs/veiled-relay-1.0.0.jar catalogue retention --config /path/to/relay.properties --retain "$rollback_digest"
java -jar relay-server/build/libs/veiled-relay-1.0.0.jar catalogue retention --config /path/to/relay.properties --retain "$rollback_digest" --apply
```

The first command reports the active generation, retained digests, verified candidates, and ignored entries as JSON. Omit `--retain` to keep only the active generation or repeat it for more rollback digests. Apply builds a fresh plan under both locks and reports each removal that succeeded. If apply fails partway through, rerun the plan to see what remains. This command collects database generations only. Package, preview, media, release, and legacy catalogue objects keep their existing lifetimes.

Add `--online` to plan or apply while the relay is serving. Use this option only when every serving binary sharing the catalogue root supports generation leases and the filesystem coordinates shared and exclusive file locks across processes. Use the offline commands if you cannot establish both conditions.

```sh
java -jar relay-server/build/libs/veiled-relay-1.0.0.jar catalogue retention --config /path/to/relay.properties --online --retain "$rollback_digest" --apply
```

Online retention holds the publisher lock and skips generations listed in the report's `leased` field. The relay holds a generation lease while validating it, serving it as the last valid generation, or processing a request admitted against it. Rerun retention after those readers finish. Keep the `.generation-leases` directory and its lock files in place so every process locks the same files. Run retention and import as the relay account or give all participating accounts a shared group that can write to the catalogue root, gate files, and `.generation-leases`. Use a umask that preserves group write access on new entries.

For a catalogue created before indexed storage, run the one-time migration before serving it with the new relay:

```sh
java -jar relay-server/build/libs/veiled-relay-1.0.0.jar catalogue migrate --config /path/to/relay.properties
```

Migration uses the active legacy generation if present, otherwise it uses `families.json` and the release descriptors. It checks membership against the immutable descriptors and preserves family IDs, publication sequence, version labels and preferences. Run it again safely if interrupted. Releases listed in the legacy catalogue without a family stay available through direct lookup. Reimport their original release directories to add them to a family. A reimport of an already indexed release preserves its sequence, and conflicting bytes for the same release ID fail.

Check `http://127.0.0.1:24463/ready` with the example configuration. The management listener has its own connection limit and reports `catalogueGeneration` and `catalogueReloadFailed`. A failed reload can report ready while the previous generation remains available. Without a validated generation, readiness returns HTTP 503. The loopback-only `/ready` on the catalogue port shares its connection limit with downloads.

The policy values after `maxPeers` are optional and show their defaults. Request rates apply per source IP, with an additional per-IP, canonical-code lookup limit. Adjust these limits for the deployment's expected traffic. The host renews its lease every 10 seconds. Its Minecraft admission gate has a separate 90-second timeout.

The protocol bounds frames at 8192 bytes, peers per room at no more than 16, control queues at 32 frames, stream buffers at 32 KiB per direction, and voice queues at 64 packets with a 150 ms age limit. Voice envelopes use independent directional AES-256-GCM keys, authenticated headers, replay windows, and endpoint challenge/proof. The maximum inner SVC datagram is 1199 bytes. Stream reads expire after 60 seconds without data and blocked writes after 30 seconds.

## Verification limits

Automated checks exercise protocol framing, replay protection, ticket scope, immutable source locking, real TCP stream pairing, UDP forwarding and entitlement, and Minecraft adapter transformation. These checks do not replace a multiplayer acceptance run with separate authenticated accounts and working microphones. Verify LAN discovery on each target network and test Windows/macOS filesystem behavior before distributing those builds.
