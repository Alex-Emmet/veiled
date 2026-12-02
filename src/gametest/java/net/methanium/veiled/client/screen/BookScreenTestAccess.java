package net.methanium.veiled.client.screen;

import java.util.List;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.resources.Identifier;

public final class BookScreenTestAccess {
    private BookScreenTestAccess() {}
    public static List<Identifier> cartographerMarkers() {
        return net.methanium.veiled.client.screen.diagram.DiagramGameTestAccess.cartographerMarkers();
    }
    public static UiRect bookButton(Object layout) { return net.methanium.veiled.client.screen.inventory.InventoryGameTestAccess.bookButton(layout); }
}
