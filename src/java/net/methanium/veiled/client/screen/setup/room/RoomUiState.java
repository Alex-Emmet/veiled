package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.screen.*;

import java.util.EnumMap;
import java.util.UUID;
import net.methanium.veiled.client.session.ClientRoomSession;

final class RoomUiState {
    enum Section { LOBBY, MAP, ROLES, RULES }
    record Owner(ClientRoomSession.Token token, UUID epoch) {}
    record Anchor(String rowKey, int offsetInRow) {}
    static final class Page {
        String query = "";
        String focusedControlId;
        Anchor anchor;
        net.minecraft.client.gui.components.EditBox focusedField;
        int cursor, selection;
    }
    final Owner owner;
    Section section = Section.LOBBY;
    boolean presets;
    private final EnumMap<Section, Page> pages = new EnumMap<>(Section.class);
    RoomUiState(Owner owner) { this.owner = owner; }
    Page page(Section section) { return pages.computeIfAbsent(section, ignored -> new Page()); }
}
