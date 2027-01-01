package net.methanium.veiled.client.screen;

import net.methanium.veiled.client.screen.widgets.UiRect;

public final class BookScreenTestAccess {
    private BookScreenTestAccess() {}
    public static UiRect bookButton(Object layout) { return net.methanium.veiled.client.screen.inventory.InventoryGameTestAccess.bookButton(layout); }
}
