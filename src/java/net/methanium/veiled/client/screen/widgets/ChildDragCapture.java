package net.methanium.veiled.client.screen.widgets;

import java.util.function.Function;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.input.MouseButtonEvent;

public final class ChildDragCapture {
    private final GuiEventListener child;
    private final Function<MouseButtonEvent, MouseButtonEvent> local;
    private boolean dragging;

    public ChildDragCapture(GuiEventListener child, Function<MouseButtonEvent, MouseButtonEvent> local) {
        this.child = child;
        this.local = local;
    }

    public boolean click(MouseButtonEvent event, boolean doubleClick) {
        dragging = child.mouseClicked(local.apply(event), doubleClick);
        return dragging;
    }
    public boolean drag(MouseButtonEvent event, double dx, double dy) {
        return dragging && child.mouseDragged(local.apply(event), dx, dy);
    }
    public boolean release(MouseButtonEvent event) {
        if (!dragging) return false;
        dragging = false;
        return child.mouseReleased(local.apply(event));
    }
}
