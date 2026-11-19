package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A container-independent content host that can also be embedded as a narrated input child. */
public abstract class ReferencePanel extends Screen implements NarratableEntry {
    private int inputBottom = Integer.MAX_VALUE;
    protected ReferencePanel(Component title) { super(title); }
    public void inputBottom(int bottom) { inputBottom = bottom; }
    @Override public boolean isMouseOver(double x, double y) { return x >= 0 && x < width && y >= 0 && y < Math.min(height, inputBottom); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public NarrationPriority narrationPriority() { return isFocused() ? NarrationPriority.FOCUSED : NarrationPriority.NONE; }
    @Override public void updateNarration(NarrationElementOutput output) { updateNarrationState(output); }
}
