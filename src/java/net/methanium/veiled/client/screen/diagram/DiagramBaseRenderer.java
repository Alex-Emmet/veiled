package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Seat and face drawing shared by participant and public-only diagrams. */
final class DiagramBaseRenderer {
    private final DiagramSkinCache skins = new DiagramSkinCache();

    void seat(GuiGraphicsExtractor graphics, Identifier texture, int x, int y, int size) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, 0, 0, size, size, 16, 16, 16, 16, 0xFFFFFFFF);
    }

    void face(GuiGraphicsExtractor graphics, Minecraft minecraft, DiagramPlayer occupant, int x, int y, DiagramLayout layout) {
        int face = layout.faceSize();
        PlayerFaceExtractor.extractRenderState(graphics, skins.skin(minecraft, occupant.player().id()),
            x + (layout.nodeSize() - face) / 2, y + (layout.nodeSize() - face) / 2, face,
            occupant.player().alive() ? 0xFFFFFFFF : 0x80FFFFFF);
    }
}
