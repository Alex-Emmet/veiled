package net.methanium.veiled.client.screen.setup.roster;

import net.methanium.veiled.client.screen.setup.dashboard.SetupLayout;
import net.methanium.veiled.client.screen.setup.dashboard.SetupScreen;
import net.methanium.veiled.client.screen.setup.room.RoomPageHost;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

public final class RosterSetupScreen extends SetupScreen {
    private final RosterSetupPage page = new RosterSetupPage();
    private UiRect body;

    public RosterSetupScreen() { this(null); }
    public RosterSetupScreen(Screen back) { super(back, Component.translatable("screen.veiled.roster_setup")); }

    @Override protected void init() {
        body = new UiRect(0, 18, width, SetupLayout.footerY(height) - 4);
        page.mount(new RoomPageHost(this, this::addRenderableWidget, this::removeWidget, body));
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(SetupLayout.left(width), SetupLayout.footerY(height), SetupLayout.contentWidth(width), 20).build());
    }

    @Override public void refreshFromView() { refresh(); }
    public void refresh() { page.refresh(); }
    @Override public void tick() { super.tick(); page.tick(); }

    @Override public boolean keyPressed(KeyEvent event) {
        if (page.search() != null && getFocused() == page.search() && minecraft.options.keyInventory.matches(event))
            return page.search().keyPressed(event);
        return super.keyPressed(event);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return body != null && body.contains(x, y) && page.scroll(vertical)
            || super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (body != null) page.extractContent(graphics, mouseX, mouseY);
    }

}
