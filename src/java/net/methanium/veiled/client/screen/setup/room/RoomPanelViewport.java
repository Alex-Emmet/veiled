package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.ChildDragCapture;
import net.methanium.veiled.client.screen.widgets.UiRect;

import net.minecraft.client.input.MouseButtonEvent;

final class RoomPanelViewport extends ReferencePanel {
    private final UiRect bounds;
    private final ReferencePanel panel;
    private final ChildDragCapture drag;

    RoomPanelViewport(UiRect bounds, ReferencePanel panel) {
        super(panel.getTitle());
        this.bounds = bounds;
        this.panel = panel;
        this.drag = new ChildDragCapture(panel, this::local);
    }
    @Override protected void init() {
        addWidget(panel);
        if (panel.getFocused() != null) setFocused(panel);
    }
    @Override public boolean isMouseOver(double x, double y) { return bounds.contains(x, y); }
    private MouseButtonEvent local(MouseButtonEvent event) {
        return new MouseButtonEvent(event.x() - bounds.left(), event.y() - bounds.top(), event.buttonInfo());
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!bounds.contains(event.x(), event.y())) return false;
        setFocused(panel);
        return drag.click(event, doubleClick);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return drag.drag(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        return drag.release(event);
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return bounds.contains(x, y) && panel.mouseScrolled(x - bounds.left(), y - bounds.top(), horizontal, vertical);
    }
    @Override public void mouseMoved(double x, double y) { panel.mouseMoved(x - bounds.left(), y - bounds.top()); }
}
