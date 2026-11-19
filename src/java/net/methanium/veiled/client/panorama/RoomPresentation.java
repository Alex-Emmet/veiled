package net.methanium.veiled.client.panorama;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

/** Runs at Gui's screen dispatch, including subclasses that override extractBackground. */
public final class RoomPresentation {
    private RoomPresentation() {}
    public static void extract(Screen screen, GuiGraphicsExtractor graphics) {
        if (!RoomNavigation.required() || screen instanceof PanoramaPreviewScreen) return;
        var client = Minecraft.getInstance();
        var state = client.gameRenderer.gameRenderState().guiRenderState;
        int width = client.getWindow().getGuiScaledWidth(), height = client.getWindow().getGuiScaledHeight();
        var snapshot = ClientPanoramaPresentation.room();
        try {
            PanoramaBackgroundRenderer.extract(graphics, width, height, snapshot);
            if (state.panoramaRenderState == null) throw new IllegalStateException("No complete panorama frame");
            if (snapshot.veilAlpha() > 0) graphics.fill(0, 0, width, height, snapshot.veilAlpha() << 24);
        } catch (RuntimeException unavailable) {
            PanoramaBackgroundRenderer.discard(state.panoramaRenderState);
            state.panoramaRenderState = null;
            graphics.fill(0, 0, width, height, 0xFF161B22);
        }
    }
}
