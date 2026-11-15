package net.methanium.veiled.client.screen;

import net.minecraft.client.input.MouseButtonEvent;

final class RoomPanelViewport extends ReferencePanel {
    private final UiRect bounds;
    private final ReferencePanel panel;
    private boolean dragging;

    RoomPanelViewport(UiRect bounds, ReferencePanel panel) {
        super(panel.getTitle());
        this.bounds = bounds;
        this.panel = panel;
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
        dragging = panel.mouseClicked(local(event), doubleClick);
        return dragging;
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return dragging && panel.mouseDragged(local(event), dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (!dragging) return false;
        dragging = false;
        return panel.mouseReleased(local(event));
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return bounds.contains(x, y) && panel.mouseScrolled(x - bounds.left(), y - bounds.top(), horizontal, vertical);
    }
    @Override public void mouseMoved(double x, double y) { panel.mouseMoved(x - bounds.left(), y - bounds.top()); }
}
