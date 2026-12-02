package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.PaperGeometryCache;
import net.methanium.veiled.client.screen.widgets.TileCrop;
import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.Random;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

public final class LetterPaperRenderer {
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/spritesheets/letter.png");
    private static final Identifier CLOSE_CORNER = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/spritesheets/letter_close_corner.png");
    private final Identifier texture;
    private final boolean rotateFill;
    private long submitted;
    // Retain at most sixteen paper layouts. These pixel coordinates do not depend on resource textures.
    private record Patch(LetterPatch texture, int x, int y, int turns, int width, int height) {}
    private final PaperGeometryCache<Patch> geometry = new PaperGeometryCache<>(16, key -> {
        var result = new java.util.ArrayList<Patch>();
        patches(new UiRect(0, 0, key.width(), key.height()), key.seed(), key.closeCorner(), key.rotateFill(),
            (texture, x, y, turns, width, height) -> result.add(new Patch(texture, x, y, turns, width, height)));
        return result;
    });

    LetterPaperRenderer() { this(TEXTURE, false); }
    public LetterPaperRenderer(Identifier texture, boolean rotateFill) { this.texture = texture; this.rotateFill = rotateFill; }

    @FunctionalInterface
    public interface PatchConsumer {
        void accept(LetterPatch patch, int x, int y, int quarterTurns, int width, int height);
    }

    public void extract(GuiGraphicsExtractor graphics, UiRect paper, long seed, boolean closeCorner, boolean hoveredClose) {
        long started=net.methanium.veiled.client.diagnostics.ClientDiagnostics.start();
        submitted=0;
        graphics.pose().pushMatrix();
        graphics.pose().translate(paper.left(),paper.top());
        try {for(var patch:geometry.geometry(new PaperGeometryCache.Key(paper.width(),paper.height(),seed,closeCorner,rotateFill))) {
            int x=patch.x(),y=patch.y();
            if (closeCorner && x == paper.width() - LetterPatches.SIZE && y == 0 && patch.turns() == 1) {
                graphics.blit(RenderPipelines.GUI_TEXTURED, CLOSE_CORNER, x, y, 0, hoveredClose ? 16 : 0,
                    16, 16, 16, 16, 16, 32, 0xFFFFFFFF);
            } else drawRotated(graphics, patch.texture(), x, y, patch.turns(), patch.width(), patch.height());
            submitted++;
        }}finally{graphics.pose().popMatrix();net.methanium.veiled.client.diagnostics.ClientDiagnostics.finish(net.methanium.veiled.debug.client.DiagnosticStage.LETTERS_EXTRACT,started,submitted);}
    }

    public static void patches(UiRect paper, long seed, boolean closeCorner, boolean rotateFill, PatchConsumer consumer) {
        int size = LetterPatches.SIZE;
        if (paper.width() < size * 2 || paper.height() < size * 2) return;
        var rotations = new Random(seed);
        for (int y = paper.top() + size; y < paper.bottom() - size; y += size) {
            for (int x = paper.left() + size; x < paper.right() - size; x += size) {
                consumer.accept(LetterPatches.FILL, x, y, rotateFill ? rotations.nextInt(4) : 0,
                    Math.min(size, paper.right() - size - x), Math.min(size, paper.bottom() - size - y));
            }
        }
        var random = new Random(seed);
        edge(consumer, random.nextLong(), 0, paper.left(), paper.top() + size, paper.height() - size * 2, false);
        edge(consumer, random.nextLong(), 1, paper.left() + size, paper.top(), paper.width() - size * 2, true);
        edge(consumer, random.nextLong(), 2, paper.right() - size, paper.top() + size, paper.height() - size * 2, false);
        edge(consumer, random.nextLong(), 3, paper.left() + size, paper.bottom() - size, paper.width() - size * 2, true);
        int[] xs = { paper.left(), paper.right() - size, paper.right() - size, paper.left() };
        int[] ys = { paper.top(), paper.top(), paper.bottom() - size, paper.bottom() - size };
        for (int corner = 0; corner < 4; corner++) {
            var patch = corner == 1 && closeCorner ? LetterPatches.CORNERS[0]
                : LetterPatches.CORNERS[random.nextInt(LetterPatches.CORNERS.length)];
            consumer.accept(patch, xs[corner], ys[corner], corner, size, size);
        }
    }

    private static void edge(PatchConsumer consumer, long seed, int edge, int x, int y, int length, boolean horizontal) {
        int size = LetterPatches.SIZE;
        var random = new Random(seed);
        for (int offset = 0; offset < length; offset += size) {
            int tileX = x + (horizontal ? offset : 0);
            int tileY = y + (horizontal ? 0 : offset);
            int visible = Math.min(size, length - offset);
            consumer.accept(LetterPatches.BORDERS[random.nextInt(LetterPatches.BORDERS.length)], tileX, tileY, edge,
                horizontal ? visible : size, horizontal ? size : visible);
        }
    }

    private void drawRotated(GuiGraphicsExtractor graphics, LetterPatch patch, int x, int y, int quarterTurns, int width, int height) {
        int size = LetterPatches.SIZE;
        // Crop in texture coordinates so partial tiles rotate with the paper without axis-aligned scissors.
        var crop=TileCrop.rotated(size,width,height,quarterTurns);
        graphics.pose().pushMatrix();
        graphics.pose().translate(x + size / 2f, y + size / 2f);
        graphics.pose().rotate(quarterTurns * (float) (Math.PI / 2));
        graphics.pose().translate(-size / 2f, -size / 2f);
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, crop.x(), crop.y(), patch.u() + crop.x(), patch.v() + crop.y(),
            crop.width(), crop.height(), crop.width(), crop.height(), 64, 64, 0xFFFFFFFF);
        graphics.pose().popMatrix();
    }
}
