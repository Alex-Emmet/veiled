package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.screens.Screen;

final class RoomEditorPanel extends ReferencePanel {
    private final Screen editor;
    private int initializedWidth = -1;
    private int initializedHeight = -1;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private int editorHeight;
    private boolean dragging;

    RoomEditorPanel(Screen editor) {
        super(editor.getTitle());
        this.editor = editor;
        if (editor instanceof SetupScreen setup) setup.embedded = true;
    }
    void initInBody(int width, int height) { init(width, height); }
    @Override protected void init() {
        editorHeight = Math.max(300, height);
        scroll.clamp(editorHeight, height);
        if (initializedWidth != width || initializedHeight != editorHeight) {
            editor.init(width, editorHeight);
            initializedWidth = width;
            initializedHeight = editorHeight;
        }
        addWidget((net.minecraft.client.gui.components.events.GuiEventListener & net.minecraft.client.gui.narration.NarratableEntry) editor);
        if (editor.getFocused() != null) setFocused(editor);
    }
    @Override public void tick() { editor.tick(); }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        g.enableScissor(0, 0, width, height);
        g.pose().pushMatrix();
        g.pose().translate(0, -scroll.offset());
        editor.extractRenderState(g, x, y + scroll.offset(), delta);
        g.pose().popMatrix();
        g.disableScissor();
    }
    private MouseButtonEvent local(MouseButtonEvent event) {
        return new MouseButtonEvent(event.x(), event.y() + scroll.offset(), event.buttonInfo());
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        setFocused(editor);
        dragging = editor.mouseClicked(local(event), doubleClick);
        return dragging;
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) { return dragging && editor.mouseDragged(local(event), dx, dy); }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (!dragging) return false;
        dragging = false;
        return editor.mouseReleased(local(event));
    }
    @Override public boolean mouseScrolled(double x, double y, double h, double v) {
        return editor.mouseScrolled(x, y + scroll.offset(), h, v) || scroll.scroll(v, editorHeight, height);
    }
    @Override public void mouseMoved(double x, double y) { editor.mouseMoved(x, y + scroll.offset()); }
}
