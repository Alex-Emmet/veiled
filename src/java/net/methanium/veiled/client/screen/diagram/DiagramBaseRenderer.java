package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.UUID;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;

/** Face drawing shared by participant and public-only diagrams. */
final class DiagramBaseRenderer {
    private final DiagramSkinCache skins = new DiagramSkinCache();

    void face(GuiGraphicsExtractor graphics, Minecraft minecraft, DiagramPlayer occupant, boolean alive, UiRect bounds, int color) {
        face(graphics, minecraft, occupant.player().id(), alive, bounds, color);
    }

    void face(GuiGraphicsExtractor graphics, Minecraft minecraft, UUID player, boolean alive, UiRect bounds, int color) {
        PlayerFaceExtractor.extractRenderState(graphics, skins.skin(minecraft, player), bounds.left(), bounds.top(), bounds.width(), color);
        // Dead players turn pale. Darkening means unavailable.
        if (!alive) graphics.fill(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), (color >>> 25) << 24 | 0xB0BCCE);
    }
}
