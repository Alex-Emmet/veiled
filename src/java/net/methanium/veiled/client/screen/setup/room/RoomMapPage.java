package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.screen.cartography.viewer.PublishedCartographyScreen;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** The selected map as guests see it. */
final class RoomMapPage implements RoomBookPage {
    private final PrivateRoomScreen screen;

    RoomMapPage(PrivateRoomScreen screen) { this.screen = screen; }

    @Override public void build(BookUi ui, UiRect area) {
        var lobby = ClientRoomState.view().privateRoom().orElse(null);
        String map = lobby == null ? "" : lobby.mapName();
        ui.text(area.left(), area.top(), area.width(), BookUi.bold(map.isEmpty() ? Component.translatable("hosting.veiled.local.no_map") : Component.literal(map)), BookUi.INK);
        int pictureHeight = Math.min(area.width() * 9 / 16, area.height() - 100), y = area.top() + 14;
        RoomWaitingPage.picture(ui, new UiRect(area.left(), y, area.right(), y + pictureHeight), map);
        y += pictureHeight + 6;
        if (lobby != null) {
            ui.text(area.left(), y, area.width(), Component.translatable("lobby.veiled.guest.holds", lobby.mapCapacity()), BookUi.INK);
            ui.wrapped(area.left(), y + 14, area.width(), 2, Component.translatable("lobby.veiled.guest.only_host", lobby.ownerName()), BookUi.FADE);
        }
        int button = BookLayout.footer(area) - 42;
        ui.button("explore", new UiRect(area.left(), button, area.right(), button + 20), Component.translatable("lobby.veiled.guest.explore"), !map.isEmpty(), null,
            () -> Minecraft.getInstance().gui.setScreen(RoomNavigation.referenceChild(screen, new PublishedCartographyScreen(screen))));
    }
}
