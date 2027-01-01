package net.methanium.veiled.client.screen.book.render;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.TileCrop;
import net.methanium.veiled.client.screen.widgets.UiRect;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.Random;

public final class RoleBookRenderer {
    public static final int PATCH_SIZE = 16;
    private static final int TEXTURE_SIZE = 48;
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/spritesheets/role_book.png");
    private final long pageRotationSeed = new Random().nextLong();
    private long submitted;
    private int rotationColumns,rotationRows;
    private int[] pageRotations=new int[0];

    public void extract(GuiGraphicsExtractor graphics, UiRect book) {
        long started=net.methanium.veiled.client.diagnostics.ClientDiagnostics.start();submitted=0;
        try {extractBook(graphics, book, true);}
        finally {net.methanium.veiled.client.diagnostics.ClientDiagnostics.finish(net.methanium.veiled.debug.client.DiagnosticStage.BOOK_EXTRACT,started,submitted);}
    }
    public void extractNotebook(GuiGraphicsExtractor graphics, UiRect book) {
        extractBook(graphics, book, false);
    }

    public void extractPaper(GuiGraphicsExtractor graphics, UiRect paper) {
        tileArea(graphics, RoleBookPatch.PAGE, paper.left(), paper.top(), paper.right(), paper.bottom());
    }

    private void extractBook(GuiGraphicsExtractor graphics, UiRect book, boolean spread) {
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

        if (!spread) {
            drawPatch(graphics, RoleBookPatch.LEFT_BORDER_CENTER, left, centerY, false, false);
            drawPatch(graphics, RoleBookPatch.RIGHT_BORDER_CENTER, right - PATCH_SIZE, centerY, false, false);
            return;
        }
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

    private void drawPatch(GuiGraphicsExtractor graphics, RoleBookPatch patch,
            int x, int y, boolean flipX, boolean flipY) {
        drawPatch(graphics,patch,x,y,flipX,flipY,PATCH_SIZE,PATCH_SIZE);
    }
    private void drawPatch(GuiGraphicsExtractor graphics, RoleBookPatch patch,
            int x, int y, boolean flipX, boolean flipY,int width,int height) {
        // Mirror texture coordinates, keeping quad winding unchanged for face culling.
        int u = patch.u() + (flipX ? PATCH_SIZE : 0);
        int v = patch.v() + (flipY ? PATCH_SIZE : 0);
        int sourceWidth = flipX ? -width : width;
        int sourceHeight = flipY ? -height : height;
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, x, y, u, v,
            width, height, sourceWidth, sourceHeight, TEXTURE_SIZE, TEXTURE_SIZE, 0xFFFFFFFF);
        submitted++;
    }

    private void tileHorizontal(GuiGraphicsExtractor graphics, RoleBookPatch patch,
            int x, int y, int width, boolean flipY) {
        for (int offset = 0; offset < width; offset += PATCH_SIZE) {
            int visibleWidth = Math.min(PATCH_SIZE, width - offset);
            int tileX = x + offset;
            // Crop partial tiles at native pixel density instead of stretching them.
            drawPatch(graphics, patch, tileX, y, false, flipY,visibleWidth,PATCH_SIZE);
        }
    }

    private void tileVertical(GuiGraphicsExtractor graphics, RoleBookPatch patch,
            int x, int y, int height, boolean flipX) {
        for (int offset = 0; offset < height; offset += PATCH_SIZE) {
            int visibleHeight = Math.min(PATCH_SIZE, height - offset);
            int tileY = y + offset;
            drawPatch(graphics, patch, x, tileY, flipX, false,PATCH_SIZE,visibleHeight);
        }
    }

    private void tileArea(GuiGraphicsExtractor graphics, RoleBookPatch patch,
            int left, int top, int right, int bottom) {
        int columns=(right-left+PATCH_SIZE-1)/PATCH_SIZE;
        int rows=(bottom-top+PATCH_SIZE-1)/PATCH_SIZE;
        if(columns!=rotationColumns || rows!=rotationRows) {
            rotationColumns=columns;rotationRows=rows;
            pageRotations=new int[columns*rows];
            var random=new Random(pageRotationSeed);
            for(int i=0;i<pageRotations.length;i++)pageRotations[i]=random.nextInt(4);
        }
        int tile=0;
        for (int y = top; y < bottom; y += PATCH_SIZE) {
            int visibleHeight = Math.min(PATCH_SIZE, bottom - y);
            for (int x = left; x < right; x += PATCH_SIZE) {
                int visibleWidth = Math.min(PATCH_SIZE, right - x);
                int rotation = patch==RoleBookPatch.PAGE?pageRotations[tile]:0;
                tile++;
                var crop=TileCrop.rotated(PATCH_SIZE,visibleWidth,visibleHeight,rotation);
                graphics.pose().pushMatrix();
                graphics.pose().translate(x + PATCH_SIZE / 2f, y + PATCH_SIZE / 2f);
                graphics.pose().rotate(rotation * (float) (Math.PI / 2));
                graphics.pose().translate(-PATCH_SIZE / 2f, -PATCH_SIZE / 2f);
                graphics.blit(RenderPipelines.GUI_TEXTURED,TEXTURE,crop.x(),crop.y(),patch.u()+crop.x(),patch.v()+crop.y(),
                    crop.width(),crop.height(),crop.width(),crop.height(),TEXTURE_SIZE,TEXTURE_SIZE,0xFFFFFFFF);
                submitted++;
                graphics.pose().popMatrix();
            }
        }
    }
}
