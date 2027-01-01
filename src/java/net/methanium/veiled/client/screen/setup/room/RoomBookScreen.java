package net.methanium.veiled.client.screen.setup.room;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.screen.book.render.RoleBookRenderer;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

public abstract class RoomBookScreen extends Screen {
    /** A tab on the top edge of the right page. A count of zero hides the badge. */
    public record Tab(String id, Component label, int color, boolean lightText, int count, int badgeColor, boolean dot) {}

    private final RoleBookRenderer book = new RoleBookRenderer();
    private final BookUi ui = new BookUi();
    private final List<AbstractWidget> mounted = new ArrayList<>();
    private BookLayout layout;

    protected RoomBookScreen(Component title) { super(title); }

    protected abstract void build(BookUi ui, BookLayout layout);
    protected abstract RoomBookPage page();
    protected boolean covered() { return false; }

    public BookLayout layout() { return layout; }

    public final void rebuild() {
        if (width == 0) return;
        layout = BookLayout.measure(width, height);
        ui.begin(covered());
        build(ui, layout);

        var next = ui.finish();
        var wanted = ui.takeFocus();
        if (next.equals(mounted)) return;
        var focused = wanted == null ? getFocused() : wanted;
        super.clearWidgets();
        next.forEach(this::addWidget);
        mounted.clear();
        mounted.addAll(next);
        setFocused(next.contains(focused) ? focused : null);
    }

    @Override protected void init() {
        mounted.clear();
        rebuild();
    }
    @Override protected void rebuildWidgets() { rebuild(); }
    @Override public void tick() { rebuild(); }

    protected final void tabs(List<Tab> tabs, String selected, java.util.function.Consumer<String> choose) {
        var area = layout.book();
        int widest = tabs.stream().mapToInt(tab -> font.width(tab.label())).max().orElse(0) + 11;
        int room = layout.compact() ? area.width() - 72 : area.width() / 2 - 14;
        // Equal tabs when they fit, otherwise each as wide as its label needs.
        boolean even = widest * tabs.size() <= room;
        int natural = tabs.stream().mapToInt(tab -> font.width(tab.label())).sum(), spare = Math.max(4, (room - natural) / Math.max(1, tabs.size()));
        int total = even ? widest * tabs.size() : natural + spare * tabs.size();
        int x = Math.min(area.left() + area.width() / 2 + 3, area.right() - 12 - total);

        ui.layer(BookUi.Layer.BEHIND);
        for (var tab : tabs) {
            boolean active = tab.id().equals(selected);
            int step = even ? widest : font.width(tab.label()) + spare;
            int left = x, right = x + step - 2, top = area.top() - (active ? 17 : 14);
            String label = ui.fit(tab.label(), right - left - 3);
            int ink = tab.lightText() ? BookUi.WHITE : 0xFF1C1410;
            ui.turn("tab/" + tab.id(), new UiRect(left, top, right, area.top()), tab.label(), () -> choose.accept(tab.id()), (graphics, hovered) -> {
                graphics.fill(left, top, right, area.top() + 12, 0xFF000000);
                graphics.fill(left + 1, top + 1, right - 1, area.top() + 12, tab.color());
                if (hovered) graphics.fill(left + 1, top + 1, right - 1, area.top() + 12, 0x28FFFFFF);
                int textX = left + (right - left - font.width(label)) / 2;
                graphics.text(font, label, textX, top + 3, ink, false);
                if (active) graphics.fill(textX, top + 12, textX + font.width(label) - 1, top + 13, ink);
                if (tab.dot() && !active) graphics.fill(right - 5, top - 2, right + 1, top + 4, BookUi.RED);
            });
            if (tab.count() > 0 && !active) {
                String count = Integer.toString(tab.count());
                int badge = right + font.width(count) + 6;
                ui.paint((graphics, hovered) -> {
                    graphics.fill(right, top, badge, top + 13, 0xFF000000);
                    graphics.fill(right, top + 1, badge - 1, top + 12, tab.badgeColor());
                    graphics.text(font, count, right + 3, top + 3, BookUi.WHITE, false);
                });
            }
            x += step;
        }
        ui.layer(BookUi.Layer.PAGE);
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0x99000000);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (layout == null) return;
        ui.draw(BookUi.Layer.BEHIND, graphics, mouseX, mouseY, delta);
        book.extract(graphics, layout.book());
        ui.draw(BookUi.Layer.PAGE, graphics, mouseX, mouseY, delta);
        ui.draw(BookUi.Layer.LETTER, graphics, mouseX, mouseY, delta);
    }

    /** Later controls are drawn on top, so they are hit first. */
    @Override public java.util.Optional<net.minecraft.client.gui.components.events.GuiEventListener> getChildAt(double x, double y) {
        return children().reversed().stream().filter(child -> child.isMouseOver(x, y)).findFirst()
            .map(net.minecraft.client.gui.components.events.GuiEventListener.class::cast);
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        boolean handled = super.mouseClicked(event, doubleClick);
        if (!handled && getFocused() != null) setFocused(null);
        rebuild();
        return handled;
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (layout == null || covered() || vertical == 0) return false;
        boolean left = x < layout.book().left() + layout.book().width() / 2.0;
        boolean turned = ui.pressArrow(left ? "players" : page().arrows(), vertical < 0);
        if (turned) rebuild();
        return turned;
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE) {
            onClose();
            rebuild();
            return true;
        }
        if ((event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) && !covered() && page().submit()) {
            rebuild();
            return true;
        }
        if (!covered() && !RoomNavigation.editingText(this)) {
            boolean next = event.key() == InputConstants.KEY_PAGEDOWN;
            if ((next || event.key() == InputConstants.KEY_PAGEUP) && ui.pressArrow(page().arrows(), next)) {
                rebuild();
                return true;
            }
        }
        boolean handled = super.keyPressed(event);
        if (handled) rebuild();
        return handled;
    }
    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override public boolean isPauseScreen() { return false; }
}
