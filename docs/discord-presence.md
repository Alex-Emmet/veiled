# Discord Rich Presence

Veiled uses Discord application `1562612559297646663`. Presence starts with the
Minecraft client and connects to the running Discord desktop app over local IPC.
It needs no bot token.

## Discord application setup

Open the application in the [Discord Developer Portal](https://discord.com/developers/applications/1562612559297646663).
Set the application name to `Veiled`, then upload the following Rich Presence art asset:

| Asset key | Image | Used for |
| --- | --- | --- |
| `veiled_logo` | Square Veiled logo, preferably a 1024 by 1024 PNG | Main menu, lobby, and matches |

Use the exact asset key above. Separate lobby and gameplay images are not required.
The image tooltip is `Veiled`. Every activity includes a `Get the game` button
linking to <https://methanium.net>.

## Displayed activity

| Situation | Details | State |
| --- | --- | --- |
| Main menu | `Idling...` | `In the main menu` |
| Lobby | `Waiting for a game` | `Players waiting: N` |
| Lobby after a match | `Last: Role (Team)` | `Winner: Team - N waiting` |
| Match starting | `Starting - X/Y alive` | `They are alive` or `They are dead` |
| Active match | `Night N - X/Y alive` | `They are alive` or `They are dead` |

Role and team names use the client's language. The last role is the player's final
role, including transformations. Veiled captures it only when a completed match
result arrives. A new match or a disconnect clears the previous match summary.
The summary is not saved across client restarts.

Alive counts use the player view's public life states, so presence does not reveal
concealed deaths of other players. The lobby count includes only online players
included in the waiting roster. Night selection and resolution display `round + 1`;
daytime displays the last completed night.

Veiled sends only changed activity values, at most once every five seconds. If
Discord is unavailable, retries back off from five seconds to one minute. On
reconnection, Veiled sends the latest activity. Playing on a server without Veiled
clears the activity once its world loads.

## Packaging and manual verification

The mod bundles pure-Java jDRPC `v1.0.0`. Its Gson, SLF4J API, and Commons Lang
dependencies come from Minecraft's runtime libraries. All Discord integration
classes belong to the client source set.

With Discord desktop running, launch Veiled and check the menu, lobby, match, match
result, and disconnect transitions. Restart Discord while Minecraft remains open
to check reconnection. View the activity from another Discord account to check
the website button, since Discord hides custom presence buttons from their owner.
