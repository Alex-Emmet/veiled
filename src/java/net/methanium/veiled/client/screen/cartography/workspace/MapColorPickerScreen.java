package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Opaque HSV picker. The hex field also provides a keyboard-only path to every color. */
final class MapColorPickerScreen extends Screen {
    private static final int[] PALETTE = {0xFF493426, 0xFF80766A, 0xFFC9B58B, 0xFFEEE3C5,
        0xFF367FA0, 0xFF45683E, 0xFFB35424, 0xFF1C211D};
    private static final List<Integer> recent = new ArrayList<>();
    private final Screen back;
    private final IntConsumer apply;
    private float hue, saturation, value;
    private int selected, left, top, size;
    private EditBox hex;
    private Button accept;
    private boolean squareDrag, hueDrag, updating, applied;

    MapColorPickerScreen(Screen back, int color, IntConsumer apply) {
        this(back, color, apply, null);
    }
    MapColorPickerScreen(Screen back, int color, IntConsumer apply, CartographyPaintSettings.Slot slot) {
        super(Component.translatable(slot == null ? "screen.veiled.cartography.pick_color"
            : slot == CartographyPaintSettings.Slot.PRIMARY ? "screen.veiled.cartography.primary_color" : "screen.veiled.cartography.secondary_color"));
        this.back = back; this.apply = apply; setColor(color);
    }
    static boolean valid(String text) { return text != null && text.matches("#?[0-9a-fA-F]{6}|#?[fF]{2}[0-9a-fA-F]{6}"); }
    static int parse(String text) {
        if (!valid(text)) throw new IllegalArgumentException("Use #RRGGBB or FFRRGGBB");
        return (int) Long.parseLong(text.replace("#", ""), 16) | 0xFF000000;
    }
    private void setColor(int color) {
        selected = color | 0xFF000000;
        float r = (color >> 16 & 255) / 255f, g = (color >> 8 & 255) / 255f, b = (color & 255) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), delta = max - min;
        value = max; saturation = max == 0 ? 0 : delta / max;
        hue = delta == 0 ? 0 : max == r ? ((g - b) / delta + 6) % 6 / 6 : max == g ? ((b - r) / delta + 2) / 6 : ((r - g) / delta + 4) / 6;
    }
    private static int hsv(float h, float s, float v) {
        float sector = h * 6;
        float c = v * s, x = c * (1 - Math.abs(sector % 2 - 1)), m = v - c;
        float r = 0, g = 0, b = 0;
        switch ((int) sector % 6) {
            case 0 -> { r = c; g = x; } case 1 -> { r = x; g = c; }
            case 2 -> { g = c; b = x; } case 3 -> { g = x; b = c; }
            case 4 -> { r = x; b = c; } case 5 -> { r = c; b = x; }
        }
        return 0xFF000000 | Math.round((r + m) * 255) << 16 | Math.round((g + m) * 255) << 8 | Math.round((b + m) * 255);
    }
    @Override protected void init() {
        size = Math.max(24, Math.min(144, height - 176)); left = width / 2 - size / 2 - 12; top = 38;
        hex = addRenderableWidget(new EditBox(font, left, top + size + 8, size + 24, 18, Component.literal("#RRGGBB")));
        hex.setMaxLength(9); hex.setValue("#%06X".formatted(selected & 0xFFFFFF));
        hex.setResponder(text -> {
            boolean valid = valid(text); hex.setTextColor(valid ? 0xFFFFFFFF : 0xFFFF8888);
            if (accept != null) accept.active = valid && !applied;
            if (valid && !updating) setColor(parse(text));
        });
        var colors = new ArrayList<Integer>(); for (int color : PALETTE) colors.add(color);
        colors.addAll(recent);
        int start = width / 2 - 96;
        int firstRow = top + size + 46;
        int rowCapacity = Math.max(0, (height - 34 - firstRow) / 22);
        int visibleColors = Math.min(colors.size(), rowCapacity * 8);
        for (int i = 0; i < visibleColors; i++) {
            int color = colors.get(i), x = start + i % 8 * 24, y = firstRow + i / 8 * 22;
            addRenderableWidget(Button.builder(Component.literal("■").withColor(color & 0xFFFFFF), ignored -> selectColor(color))
                .bounds(x, y, 22, 20).build()).setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("#%06X".formatted(color & 0xFFFFFF))));
        }
        accept = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.cartography.apply"), ignored -> applySelection())
            .bounds(width / 2 - 96, height - 26, 94, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> onClose()).bounds(width / 2 + 2, height - 26, 94, 20).build());
    }
    private void selectColor(int color) {
        setColor(color);
        if (hex == null) return;
        updating = true;
        try { hex.setValue("#%06X".formatted(selected & 0xFFFFFF)); }
        finally { updating = false; }
        if (accept != null) accept.active = true;
    }
    private void applySelection() {
        if (applied || !valid(hex.getValue())) return;
        applied = true;
        try {
            apply.accept(selected);
            recent.remove(Integer.valueOf(selected));
            recent.addFirst(selected);
            if (recent.size() > 8) recent.removeLast();
            minecraft.gui.setScreen(back);
        } catch (RuntimeException failure) {
            applied = false;
            throw failure;
        }
    }
    private void syncHex() {
        updating = true;
        try { hex.setValue("#%06X".formatted(selected & 0xFFFFFF)); }
        finally { updating = false; }
    }
    private void pick(double x, double y) {
        if (squareDrag) { saturation = (float) Math.clamp((x - left) / size, 0, 1); value = 1 - (float) Math.clamp((y - top) / size, 0, 1); }
        if (hueDrag) hue = (float) Math.clamp((y - top) / size, 0, 0.999999);
        selected = hsv(hue, saturation, value);
        syncHex();
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && event.y() >= top && event.y() <= top + size) {
            squareDrag = event.x() >= left && event.x() <= left + size;
            hueDrag = event.x() >= left + size + 8 && event.x() <= left + size + 24;
            if (squareDrag || hueDrag) { pick(event.x(), event.y()); return true; }
        }
        return super.mouseClicked(event, doubleClick);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (squareDrag || hueDrag) { pick(event.x(), event.y()); return true; }
        return super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) { squareDrag = hueDrag = false; return super.mouseReleased(event); }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 12, 0xFFDCCDA7);
        graphics.text(font, Component.translatable("screen.veiled.cartography.color_hue"), left + size + 8, top - 11, 0xFFDCCDA7, false);
        graphics.text(font, Component.translatable("screen.veiled.cartography.color_picker_color"), left, top - 11, 0xFFDCCDA7, false);
        for (int y = 0; y < size; y += 2) {
            for (int x = 0; x < size; x += 2) graphics.fill(left + x, top + y, left + x + 2, top + y + 2, hsv(hue, x / (float) size, 1 - y / (float) size));
            graphics.fill(left + size + 8, top + y, left + size + 24, top + y + 2, hsv(y / (float) size, 1, 1));
        }
        int x = left + Math.round(saturation * size), y = top + Math.round((1 - value) * size);
        graphics.outline(x - 4, y - 4, 9, 9, 0xFF000000);
        graphics.fill(x - 2, y - 2, x + 3, y + 3, 0xFFFFFFFF);
        graphics.outline(x - 2, y - 2, 5, 5, 0xFF000000);
        int hueY = top + Math.round(hue * size);
        graphics.fill(left + size + 6, hueY, left + size + 26, hueY + 2, 0xFFFFFFFF);
        graphics.fill(left - 16, top, left - 6, top + size, selected);
        graphics.text(font, Component.translatable("screen.veiled.cartography.color_hex"), left, top + size + 27, 0xFFDCCDA7, false);
    }
    @Override public void onClose() { minecraft.gui.setScreen(back); }
    @Override public boolean isPauseScreen() { return false; }
}
