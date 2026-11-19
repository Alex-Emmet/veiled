package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.widgets.UiRect;

public final class InventoryGameTestAccess {
    private InventoryGameTestAccess() {}
    public static UiRect bookButton(Object layout) { return ((VeiledScreenLayout) layout).bookAndLettersButton(); }
}
