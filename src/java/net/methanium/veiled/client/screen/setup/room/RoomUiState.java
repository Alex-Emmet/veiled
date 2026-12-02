package net.methanium.veiled.client.screen.setup.room;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.gui.components.EditBox;

final class RoomUiState {
    record Owner(ClientRoomSession.Token token, UUID epoch) {}
    record Anchor(String rowKey, int offsetInRow) {}

    final Owner owner;
    RoomRoute route = new RoomRoute.Page(RoomRoute.Section.LOBBY);
    Anchor lobbyAnchor;
    int rosterOffset;
    private final Map<RoomRoute, EditBox> focus = new HashMap<>();

    RoomUiState(Owner owner) { this.owner = owner; }
    RoomRoute.Section section() { return route.section(); }
    boolean options() { return route instanceof RoomRoute.Options; }
    boolean presets() { return route instanceof RoomRoute.Presets; }
    void remember(EditBox field) { focus.put(route, field); }
    EditBox focusedField() { return focus.get(route); }
}
