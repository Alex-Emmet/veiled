package net.methanium.veiled.client.screen;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

final class LetterRenderer {
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/spritesheets/letter.png");
    private static final Identifier CLOSE_CORNER = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/spritesheets/letter_close_corner.png");
    private final Map<String, Long> seeds = new HashMap<>();

    void extract(GuiGraphicsExtractor graphics, LetterModel model, UiRect paper, boolean hoveredClose) {
        int size = LetterPatches.SIZE;
        if (paper.width() < size * 2 || paper.height() < size * 2) return;
        long seed = seeds.computeIfAbsent(model.id(), id -> ThreadLocalRandom.current().nextLong());
        for (int y = paper.top() + size; y < paper.bottom() - size; y += size) {
            for (int x = paper.left() + size; x < paper.right() - size; x += size) {
                drawRotated(graphics, LetterPatches.FILL, x, y, 0,
                    Math.min(size, paper.right() - size - x), Math.min(size, paper.bottom() - size - y));
            }
        }
        var random = new Random(seed);
        edge(graphics, random.nextLong(), 0, paper.left(), paper.top() + size, paper.height() - size * 2, false);
        edge(graphics, random.nextLong(), 1, paper.left() + size, paper.top(), paper.width() - size * 2, true);
        edge(graphics, random.nextLong(), 2, paper.right() - size, paper.top() + size, paper.height() - size * 2, false);
        edge(graphics, random.nextLong(), 3, paper.left() + size, paper.bottom() - size, paper.width() - size * 2, true);
        int[] xs = { paper.left(), paper.right() - size, paper.right() - size, paper.left() };
        int[] ys = { paper.top(), paper.top(), paper.bottom() - size, paper.bottom() - size };
        for (int corner = 0; corner < 4; corner++) {
            if (corner == 1) {
                graphics.blit(RenderPipelines.GUI_TEXTURED, CLOSE_CORNER, xs[corner], ys[corner], 0, hoveredClose ? 16 : 0,
                    16, 16, 16, 16, 16, 32, 0xFFFFFFFF);
                continue;
            }
            drawRotated(graphics, LetterPatches.CORNERS[random.nextInt(LetterPatches.CORNERS.length)], xs[corner], ys[corner], corner, size, size);
        }
    }

    private static void edge(GuiGraphicsExtractor graphics, long seed, int edge, int x, int y, int length, boolean horizontal) {
        int size = LetterPatches.SIZE;
        var random = new Random(seed);
        for (int offset = 0; offset < length; offset += size) {
            int tileX = x + (horizontal ? offset : 0);
            int tileY = y + (horizontal ? 0 : offset);
            int visible = Math.min(size, length - offset);
            drawRotated(graphics, LetterPatches.BORDERS[random.nextInt(LetterPatches.BORDERS.length)], tileX, tileY, edge,
                horizontal ? visible : size, horizontal ? size : visible);
        }
    }

    private static void drawRotated(GuiGraphicsExtractor graphics, LetterPatch patch, int x, int y, int quarterTurns, int width, int height) {
        int size = LetterPatches.SIZE;
        // Crop in texture coordinates so partial tiles rotate with the paper without axis-aligned scissors.
        int cropX = switch (quarterTurns) {
            case 2 -> size - width;
            case 3 -> size - height;
            default -> 0;
        };
        int cropY = switch (quarterTurns) {
            case 1 -> size - width;
            case 2 -> size - height;
            default -> 0;
        };
        int cropWidth = quarterTurns % 2 == 0 ? width : height;
        int cropHeight = quarterTurns % 2 == 0 ? height : width;
        graphics.pose().pushMatrix();
        graphics.pose().translate(x + size / 2f, y + size / 2f);
        graphics.pose().rotate(quarterTurns * (float) (Math.PI / 2));
        graphics.pose().translate(-size / 2f, -size / 2f);
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, cropX, cropY, patch.u() + cropX, patch.v() + cropY,
            cropWidth, cropHeight, cropWidth, cropHeight, 64, 64, 0xFFFFFFFF);
        graphics.pose().popMatrix();
    }
}
