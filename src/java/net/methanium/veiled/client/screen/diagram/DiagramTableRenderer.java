package net.methanium.veiled.client.screen.diagram;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import net.methanium.veiled.client.screen.cartography.render.MapTileRenderer;
import net.methanium.veiled.client.screen.widgets.GuiTextureLease;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;

/** Paints the oval table once per size from the active resource pack's dark oak planks. */
final class DiagramTableRenderer {
    private static final Identifier PLANKS = Identifier.withDefaultNamespace("textures/block/dark_oak_planks.png");
    private static final int EDGE_HEIGHT = 6;
    static final int RIM_WIDTH = 6;
    private static final int OUTLINE = 0xFF0C0703, SIDE = 0xFF2E1D0E, RIM = 0xFF704C2A, RIM_SHADE = 0xFF462D17, INNER_LINE = 0xFF140C06;
    private static final int MARK = 0xFFF3D9A0;
    // Calmer planks keep the text on them readable.
    private static final double GRAIN = 0.45, SHADE = 0.62;

    private DynamicTexture texture;
    private GuiTextureLease lease;
    private int width, height;
    private final java.util.Map<RimArc, java.util.List<RimSpan>> arcs = new java.util.HashMap<>();

    /** A lit stretch of the rim, clockwise between two angles from the top. */
    record RimArc(double from, double to, int light, int shade) {}
    private record RimSpan(int left, int right, int y, int color) {}

    void extract(GuiGraphicsExtractor graphics, UiRect table, java.util.List<RimArc> lit) {
        if (table.width() < 40 || table.height() < 24) return;
        if (texture == null || width != table.width() || height != table.height()) paint(table.width(), table.height());

        lease.retainFor(graphics.guiRenderState);
        int bottom = table.bottom() + EDGE_HEIGHT;
        graphics.guiRenderState.addGuiElement(new MapTileRenderer.TextureState(texture, new MapPoint(table.left(), table.top()),
            new MapPoint(table.right(), bottom), null, new Matrix3x2f(graphics.pose()), graphics.scissorStack.peek(),
            new ScreenRectangle(table.left(), table.top(), table.width(), bottom - table.top())));

        if (arcs.size() > 32) arcs.clear();
        for (var arc : lit) for (var span : arcs.computeIfAbsent(arc, this::spans))
            graphics.fill(table.left() + span.left(), table.top() + span.y(), table.left() + span.right(), table.top() + span.y() + 1, span.color());

        // Marks carved into the rim point clockwise.
        int centerX = (table.left() + table.right()) / 2, centerY = (table.top() + table.bottom()) / 2;
        for (int offset = -10; offset <= 10; offset += 5) for (int side = -1; side <= 1; side++) {
            int tip = side == 0 ? 1 : 0;
            mark(graphics, centerX + offset + tip, table.top() + 2 + side);
            mark(graphics, centerX + offset - tip, table.bottom() - 4 + side);
            mark(graphics, table.left() + 2 + side, centerY + offset - tip);
            mark(graphics, table.right() - 4 + side, centerY + offset + tip);
        }
    }
    private java.util.List<RimSpan> spans(RimArc arc) {
        var spans = new java.util.ArrayList<RimSpan>();
        double sweep = turn(arc.to() - arc.from());
        for (int y = 0; y < height; y++) for (int x = 0, start = 0, last = 0; x <= width; x++) {
            boolean lit = x < width && inside(x, y, width, height, 1) && !inside(x, y, width, height, 5)
                && turn(Math.atan2(x + 0.5 - width / 2.0, height / 2.0 - y - 0.5) - arc.from()) <= sweep;
            int color = !lit ? 0 : inside(x, y, width, height, 3) ? arc.shade() : arc.light();
            if (color == last) continue;
            if (last != 0) spans.add(new RimSpan(start, x, y, last));
            start = x;
            last = color;
        }
        return java.util.List.copyOf(spans);
    }
    private static double turn(double angle) { return (angle % (2 * Math.PI) + 2 * Math.PI) % (2 * Math.PI); }

    private static void mark(GuiGraphicsExtractor graphics, int x, int y) { graphics.fill(x, y, x + 1, y + 1, MARK); }

    private void paint(int nextWidth, int nextHeight) {
        var image = new NativeImage(nextWidth, nextHeight + EDGE_HEIGHT, true);
        DynamicTexture next;
        try (var input = Minecraft.getInstance().getResourceManager().open(PLANKS); var planks = NativeImage.read(input)) {
            int average = average(planks);
            for (int y = 0; y < nextHeight + EDGE_HEIGHT; y++) for (int x = 0; x < nextWidth; x++) {
                int color = color(planks, average, x, y, nextWidth, nextHeight);
                if (color != 0) image.setPixel(x, y, color);
            }
            next = new DynamicTexture(() -> "Veiled seating table", image);
        } catch (IOException missing) {
            image.close();
            throw new java.io.UncheckedIOException(missing);
        } catch (RuntimeException | Error failure) {
            image.close();
            throw failure;
        }

        close();
        texture = next;
        lease = new GuiTextureLease(next::close);
        width = nextWidth;
        height = nextHeight;
    }

    private static int average(NativeImage image) {
        int color = 0;
        for (int shift = 0; shift < 24; shift += 8) {
            long sum = 0;
            for (int y = 0; y < image.getWidth(); y++) for (int x = 0; x < image.getWidth(); x++) sum += image.getPixel(x, y) >> shift & 255;
            color |= (int) (sum / ((long) image.getWidth() * image.getWidth())) << shift;
        }
        return color;
    }

    private static int color(NativeImage planks, int average, int x, int y, int width, int height) {
        if (inside(x, y, width, height, RIM_WIDTH)) {
            int plank = planks.getPixel(x % 16 * planks.getWidth() / 16, y % 16 * planks.getWidth() / 16);
            int color = 0xFF000000;
            for (int shift = 0; shift < 24; shift += 8) color |= (int) (((plank >> shift & 255) * GRAIN + (average >> shift & 255) * (1 - GRAIN)) * SHADE) << shift;
            return color;
        }
        if (inside(x, y, width, height, 5)) return INNER_LINE;
        if (inside(x, y, width, height, 3)) return RIM_SHADE;
        if (inside(x, y, width, height, 1)) return RIM;
        if (inside(x, y, width, height, 0)) return OUTLINE;
        if (inside(x, y - EDGE_HEIGHT + 1, width, height, 1)) return SIDE;
        return inside(x, y - EDGE_HEIGHT, width, height, 0) ? OUTLINE : 0;
    }

    // Slightly squarer than an ellipse, which leaves more room for text.
    private static boolean inside(int x, int y, int width, int height, int inset) {
        double dx = (x + 0.5 - width / 2.0) / (width / 2.0 - inset), dy = (y + 0.5 - height / 2.0) / (height / 2.0 - inset);
        double x2 = dx * dx, y2 = dy * dy;
        return x2 * x2 * 0.55 + x2 * 0.45 + y2 * y2 * 0.35 + y2 * 0.65 <= 1;
    }

    void close() {
        if (lease != null) lease.release();
        texture = null;
        lease = null;
        arcs.clear();
    }
}
