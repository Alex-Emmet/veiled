package net.methanium.veiled.client.hotbar;

import java.util.UUID;

public sealed interface HotbarAction {
    record ToggleHand() implements HotbarAction {}
    record Ability(UUID instanceId) implements HotbarAction {}
}
