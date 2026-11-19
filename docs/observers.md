# Observers

`/veiled observe` enters the active match as an ordinary observer. `/veiled observe admin` enters administrative observation and requires Veiled administrator permission. Running either command again switches modes without moving the observer. `/veiled observe leave` returns to the permanent lobby.

Participants cannot enter either observer mode, including operators and dead participants. These commands do not change the waiting roster. A disconnected observer loses membership and returns to the lobby on reconnect.

## Ordinary observation

Ordinary observers use Adventure movement. They cannot fly, pass through solid walls, edit blocks, use items or world objects, attack, ride vehicles, collect or drop items, push other players, activate pressure plates or tripwires, or intercept projectiles. Sneaking removes collision with doors, trapdoors and fence gates. Releasing sneak inside a portal retains the exemption until the observer exits. Teleports clear that transient exemption.

Participants and lobby players do not track ordinary observer entities. Other observers receive those entities and render them opaque. Observers remain in the tab list, colored gray. Ordinary and administrative observers can talk to each other in observer chat. Prefix a message with `!` to send it publicly.

Ordinary observer voice reaches ordinary and administrative observers, subject to moderator mute state. It does not reach participants. Listening uses a 50-point acoustic cost limit. Closed portals muffle sound. Observer listening is not restricted to the same night room. Walking through a closed door does not open it, merge rooms or change participant access.

## Administrative observation

Admin observers are visible, blue in the tab list, and use Creative mode. Their speech can reach participants and uses the same spatial acoustics as participant speech. They can interact with and edit the disposable runtime, but cannot attack participants through ordinary attacks or use participant abilities and voting controls.

The server checks permission for interactions and edits. Losing permission demotes an admin observer to ordinary observation. Changing Minecraft game mode does not change observer membership, and the server restores the registered mode each tick.

Administrative block changes are recorded as `observer_world_change` audit entries. Acoustic routes fail closed during changes, then day propagation rebuilds against runtime geometry. Published night rooms and boundaries remain unchanged. Match portal locks can reconcile an administrator's temporary door-state changes. Night entry restores deleted or incompatible maintained entrances to their published physical boundary. Editing never publishes changes to the permanent template.

## Public information and cleanup

The observer overview opens with the book/letter key, R by default, or with the ordinary observer's inventory key. It displays public player states, phase and timer information, the current nominee, execution board and public actions, and provides a leave button. Public match notifications also reach observers. The observer toolkit includes a public role book and an inventory Grimoire with the live canonical match state. A role's delivered Grimoire reading remains a separate recorded report. No private participant view is sent.

Tab categories are living, publicly dead, ordinary observer, admin observer and lobby, with alphabetical ordering inside each category. Secret deaths do not change tab presentation before their public reveal.

Match shutdown revokes observer privileges and evacuates observers before releasing the runtime dimension. Failed teleports remain queued for retry. The world host's occupied-world release guard remains in force.

Existing ghost rules are unchanged. In the current rules engine ghosts can spend permitted dead votes and be revived, but cannot nominate because `ParticipationService.canNominate()` requires a living player.
