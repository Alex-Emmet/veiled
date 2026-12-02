package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;

import com.mojang.blaze3d.platform.InputConstants;

final class CartographyPaintSettings {
    enum Slot { PRIMARY, SECONDARY }

    private int primary = 0xFF493426;
    private int secondary = 0xFF367FA0;
    private Slot active = Slot.PRIMARY;
    private int diameter = 1;
    private net.methanium.veiled.map.cartography.editing.CartographyPaintSource source = net.methanium.veiled.map.cartography.editing.CartographyPaintSource.MANUAL;

    int primary() { return primary; }
    int secondary() { return secondary; }
    int color() { return color(active); }
    int color(Slot slot) { return slot == Slot.PRIMARY ? primary : secondary; }

    void setColor(Slot slot, int color) {
        if ((color >>> 24) != 0xFF) throw new IllegalArgumentException("Painting colors must be opaque");
        if (slot == Slot.PRIMARY) primary = color;
        else secondary = color;
    }

    void setColor(int color) { setColor(active, color); }
    void swap() { int previous = primary; primary = secondary; secondary = previous; }
    Slot active() { return active; }
    void setActive(Slot slot) { active = java.util.Objects.requireNonNull(slot); }
    void selectButton(int button) {
        switch (button) {
            case InputConstants.MOUSE_BUTTON_LEFT -> setActive(Slot.PRIMARY);
            case InputConstants.MOUSE_BUTTON_RIGHT -> setActive(Slot.SECONDARY);
            default -> throw new IllegalArgumentException("Unsupported painting button: " + button);
        }
    }
    int diameter() { return diameter; }
    net.methanium.veiled.map.cartography.editing.CartographyPaintSource source() { return source; }
    void setSource(net.methanium.veiled.map.cartography.editing.CartographyPaintSource source) { this.source = java.util.Objects.requireNonNull(source); }
    void setDiameter(int value) {
        if (value < 1 || value > 16) throw new IllegalArgumentException("Brush diameter must be between 1 and 16");
        diameter = value;
    }
}
