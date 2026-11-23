package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.widgets.UiRect;

public final class InventoryGameTestAccess {
    private InventoryGameTestAccess() {}
    public static net.methanium.veiled.client.screen.diagram.DiagramViewport diagram(VeiledScreen screen) {
        return VeiledScreenLayout.calculate(screen.width, screen.height, false).diagram();
    }

    public static net.methanium.veiled.client.screen.diagram.DiagramInteractionSnapshot interaction(VeiledScreen screen) {
        try {
            var field = VeiledScreen.class.getDeclaredField("interaction");
            field.setAccessible(true);
            return ((net.methanium.veiled.client.screen.diagram.DiagramInteractionController) field.get(screen)).snapshot();
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    public static UiRect bookButton(Object layout) { return ((VeiledScreenLayout) layout).bookAndLettersButton(); }
}
