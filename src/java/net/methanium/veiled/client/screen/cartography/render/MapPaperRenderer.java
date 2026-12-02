package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.book.workspace.LetterPaperRenderer;
import net.methanium.veiled.client.screen.book.workspace.LetterPatch;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

/** Paper and paint mask share the same patch selection, rotation, and cropping. */
public final class MapPaperRenderer {
    public MapPaperRenderer() {}
    private static final Identifier AREA = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/spritesheets/map-area.png");
    private final LetterPaperRenderer paper = new LetterPaperRenderer(
        Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/spritesheets/map.png"), true);
    private ResourceManager resources;
    private final BitSet white = new BitSet(64 * 64);
    private UiRect bounds;
    private long seed;
    private List<UiRect> mask = List.of();

    public List<UiRect> extract(GuiGraphicsExtractor graphics, UiRect bounds, long seed) {
        var currentResources = Minecraft.getInstance().getResourceManager();
        boolean reload = resources != currentResources;
        if (reload) {
            white.clear();
            try (var stream = currentResources.open(AREA); var image = NativeImage.read(stream)) {
                for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++)
                    if (image.getPixel(x, y) == 0xFFFFFFFF) white.set(y * 64 + x);
            } catch (IOException failure) { throw new UncheckedIOException("Cannot load map paint mask", failure); }
            resources = currentResources;
        }
        if (reload || !bounds.equals(this.bounds) || seed != this.seed) {
            this.bounds = bounds; this.seed = seed;
            var rectangles = new ArrayList<UiRect>();
            LetterPaperRenderer.patches(bounds, seed, false, true, (patch, x, y, turns, width, height) -> {
                int firstRow = 0;
                List<UiRect> previous = List.of();
                for (int row = 0; row < height; row++) {
                    var runs = new ArrayList<UiRect>();
                    for (int column = 0; column < width;) {
                        if (!visible(patch, turns, column, row)) { column++; continue; }
                        int start = column++;
                        while (column < width && visible(patch, turns, column, row)) column++;
                        runs.add(new UiRect(x + start, 0, x + column, 0));
                    }
                    if (!runs.equals(previous)) {
                        for (var run : previous) rectangles.add(new UiRect(run.left(), y + firstRow, run.right(), y + row));
                        previous = runs; firstRow = row;
                    }
                }
                for (var run : previous) rectangles.add(new UiRect(run.left(), y + firstRow, run.right(), y + height));
            });
            mask = List.copyOf(rectangles);
        }
        paper.extract(graphics, bounds, seed, false, false);
        return mask;
    }

    private boolean visible(LetterPatch patch, int turns, int x, int y) {
        int u = switch (turns) { case 1 -> y; case 2 -> 15 - x; case 3 -> 15 - y; default -> x; };
        int v = switch (turns) { case 1 -> 15 - x; case 2 -> 15 - y; case 3 -> x; default -> y; };
        return white.get((patch.v() + v) * 64 + patch.u() + u);
    }
}
