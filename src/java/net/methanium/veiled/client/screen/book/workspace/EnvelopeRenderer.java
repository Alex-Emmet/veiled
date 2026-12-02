package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.methanium.veiled.client.screen.widgets.UiRect;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

final class EnvelopeRenderer {
    static final int WIDTH = 64;
    static final int HEIGHT = 48;
    static final int SEAL_SIZE = 32;
    static final int SEAL_SOURCE_SIZE = 32;
    static final int SEAL_X = 16;
    static final int SEAL_Y = 4;
    private static final Identifier NORMAL = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/envelope.png");
    private static final Identifier HIGHLIGHTED = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/highlighted_envelope.png");

    void extract(GuiGraphicsExtractor graphics, LetterModel model, UiRect bounds, boolean highlighted, boolean unread) {
        int outline = highlighted ? 1 : 0;
        int textureWidth = WIDTH + outline * 2;
        int textureHeight = HEIGHT + outline * 2;
        graphics.blit(RenderPipelines.GUI_TEXTURED, highlighted ? HIGHLIGHTED : NORMAL,
            bounds.left() - outline, bounds.top() - outline, 0, 0,
            textureWidth, textureHeight, textureWidth, textureHeight, textureWidth, textureHeight, 0xFFFFFFFF);
        graphics.blit(RenderPipelines.GUI_TEXTURED, model.sealTexture(),
            bounds.left() + SEAL_X, bounds.top() + SEAL_Y, 0, 0,
            SEAL_SIZE, SEAL_SIZE, SEAL_SOURCE_SIZE, SEAL_SOURCE_SIZE, SEAL_SOURCE_SIZE, SEAL_SOURCE_SIZE, 0xFFFFFFFF);
        if (unread) {
            int x = bounds.right() - 14;
            int y = bounds.top() + 6;
            graphics.fill(x - 2, y - 2, x + 10, y + 10, 0xFF493321);
            graphics.fill(x, y, x + 8, y + 8, 0xFFE7BD62);
        }
    }
}
