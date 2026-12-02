# Locator bar

`locatorBarMode` is a match setting with three choices: `OFF`, `DOTS`, and `HEADS`. New and existing maps without a saved value default to `DOTS`. Match overrides do not change map defaults. Administrators can select the mode in match setup, presentation settings, or the map defaults editor.

Veiled replaces only vanilla waypoint marker drawing. Minecraft still decides visibility, horizontal placement, height direction, ordering, and whether the contextual bar yields to experience. Heads use the loaded player skin and hat layer with a waypoint-colored border. Missing player information or an unloaded skin falls back to a colored dot.

Marker size follows distance divided by the map diameter, with an exponent of 0.45. Dots range from 11 to 3 pixels; heads range from 15 to 8 pixels. These are rendering constants, not administrator settings.

The server sends the mode and diameter to participants and authorized observers. Reconnection resends the snapshot. Session end, leaving observation, and disconnect clear client presentation state. Outside a match, rendering remains vanilla.

Minecraft 26.3 shares gamerules across all server levels. Veiled therefore temporarily changes the server's effective `minecraft:locator_bar` rule before initializing participants, rather than pretending the runtime world has an independent rule. `OFF` disconnects vanilla waypoints and prevents further broadcasting. Cleanup restores the captured value, including after a failed startup. This temporary rule also affects players outside the match. Shutdown restores it even if other cleanup fails.
