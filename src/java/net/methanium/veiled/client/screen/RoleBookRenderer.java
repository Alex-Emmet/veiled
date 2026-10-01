package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.Random;

final class RoleBookRenderer {
    static final int PATCH_SIZE = 16;
    private static final int TEXTURE_SIZE = 48;
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/spritesheets/role_book.png");
    private final long pageRotationSeed = new Random().nextLong();

    void extract(GuiGraphicsExtractor graphics, UiRect book) {
        if (book.width() <= PATCH_SIZE * 2 || book.height() <= PATCH_SIZE * 2) return;

        int left = book.left();
        int top = book.top();
        int right = book.right();
        int bottom = book.bottom();
        int innerLeft = left + PATCH_SIZE;
        int innerRight = right - PATCH_SIZE;
        int innerTop = top + PATCH_SIZE;
        int innerBottom = bottom - PATCH_SIZE;
        int spineX = left + book.width() / 2 - PATCH_SIZE / 2;
        int centerY = top + (book.height() - PATCH_SIZE) / 2;

        // Fill both pages before covering their shared background with the spine.
        tileArea(graphics, RoleBookPatch.PAGE, innerLeft, innerTop, innerRight, innerBottom);
        tileHorizontal(graphics, RoleBookPatch.UPPER_BORDER,
            innerLeft, top, innerRight - innerLeft, false);
        tileHorizontal(graphics, RoleBookPatch.UPPER_BORDER,
            innerLeft, bottom - PATCH_SIZE, innerRight - innerLeft, true);
        tileVertical(graphics, RoleBookPatch.LEFT_BORDER,
            left, innerTop, innerBottom - innerTop, false);
        tileVertical(graphics, RoleBookPatch.LEFT_BORDER,
            right - PATCH_SIZE, innerTop, innerBottom - innerTop, true);

        drawPatch(graphics, RoleBookPatch.UPPER_LEFT_CORNER, left, top, false, false);
        drawPatch(graphics, RoleBookPatch.UPPER_LEFT_CORNER, right - PATCH_SIZE, top, true, false);
        drawPatch(graphics, RoleBookPatch.UPPER_LEFT_CORNER, left, bottom - PATCH_SIZE, false, true);
        drawPatch(graphics, RoleBookPatch.UPPER_LEFT_CORNER,
            right - PATCH_SIZE, bottom - PATCH_SIZE, true, true);

        tileVertical(graphics, RoleBookPatch.CENTER_BORDER,
            spineX, innerTop, innerBottom - innerTop, false);

        // Supplied ornaments cover the repeating borders.
        drawPatch(graphics, RoleBookPatch.UPPER_CENTER, spineX, top, false, false);
        drawPatch(graphics, RoleBookPatch.UPPER_CENTER, spineX, bottom - PATCH_SIZE, false, true);
        drawPatch(graphics, RoleBookPatch.LEFT_BORDER_CENTER, left, centerY, false, false);
        drawPatch(graphics, RoleBookPatch.RIGHT_BORDER_CENTER, right - PATCH_SIZE, centerY, false, false);
        int[] spineOrnamentY = {
            top + Math.round(book.height() * 0.20f) - PATCH_SIZE / 2,
            top + Math.round(book.height() * 0.25f) - PATCH_SIZE / 2,
            top + Math.round(book.height() * 0.75f) - PATCH_SIZE / 2,
            top + Math.round(book.height() * 0.80f) - PATCH_SIZE / 2
        };
        boolean overlap = false;
        for (int i = 1; i < spineOrnamentY.length; i++) {
            if (spineOrnamentY[i] - spineOrnamentY[i - 1] < PATCH_SIZE) {
                overlap = true;
                break;
            }
        }
        for (int i = 0; i < spineOrnamentY.length; i++) {
            if (overlap && (i == 0 || i == 3)) continue;
            drawPatch(graphics, RoleBookPatch.CENTER_ELEMENT, spineX, spineOrnamentY[i], false, false);
        }
    }

    private static void drawPatch(GuiGraphicsExtractor graphics, RoleBookPatch patch,
            int x, int y, boolean flipX, boolean flipY) {
        // Mirror texture coordinates, keeping quad winding unchanged for face culling.
        int u = patch.u() + (flipX ? PATCH_SIZE : 0);
        int v = patch.v() + (flipY ? PATCH_SIZE : 0);
        int sourceWidth = flipX ? -PATCH_SIZE : PATCH_SIZE;
        int sourceHeight = flipY ? -PATCH_SIZE : PATCH_SIZE;
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, x, y, u, v,
            PATCH_SIZE, PATCH_SIZE, sourceWidth, sourceHeight, TEXTURE_SIZE, TEXTURE_SIZE, 0xFFFFFFFF);
    }

    private static void tileHorizontal(GuiGraphicsExtractor graphics, RoleBookPatch patch,
            int x, int y, int width, boolean flipY) {
        for (int offset = 0; offset < width; offset += PATCH_SIZE) {
            int visibleWidth = Math.min(PATCH_SIZE, width - offset);
            int tileX = x + offset;
            // Crop partial tiles at native pixel density instead of stretching them.
            graphics.enableScissor(tileX, y, tileX + visibleWidth, y + PATCH_SIZE);
            drawPatch(graphics, patch, tileX, y, false, flipY);
            graphics.disableScissor();
        }
    }

    private static void tileVertical(GuiGraphicsExtractor graphics, RoleBookPatch patch,
            int x, int y, int height, boolean flipX) {
        for (int offset = 0; offset < height; offset += PATCH_SIZE) {
            int visibleHeight = Math.min(PATCH_SIZE, height - offset);
            int tileY = y + offset;
            graphics.enableScissor(x, tileY, x + PATCH_SIZE, tileY + visibleHeight);
            drawPatch(graphics, patch, x, tileY, flipX, false);
            graphics.disableScissor();
        }
    }

    private void tileArea(GuiGraphicsExtractor graphics, RoleBookPatch patch,
            int left, int top, int right, int bottom) {
        Random rotations = patch == RoleBookPatch.PAGE ? new Random(pageRotationSeed) : null;
        for (int y = top; y < bottom; y += PATCH_SIZE) {
            int visibleHeight = Math.min(PATCH_SIZE, bottom - y);
            for (int x = left; x < right; x += PATCH_SIZE) {
                int visibleWidth = Math.min(PATCH_SIZE, right - x);
                graphics.enableScissor(x, y, x + visibleWidth, y + visibleHeight);
                int rotation = rotations == null ? 0 : rotations.nextInt(4);
                graphics.pose().pushMatrix();
                graphics.pose().translate(x + PATCH_SIZE / 2f, y + PATCH_SIZE / 2f);
                graphics.pose().rotate(rotation * (float) (Math.PI / 2));
                graphics.pose().translate(-PATCH_SIZE / 2f, -PATCH_SIZE / 2f);
                drawPatch(graphics, patch, 0, 0, false, false);
                graphics.pose().popMatrix();
                graphics.disableScissor();
            }
        }
    }
}
