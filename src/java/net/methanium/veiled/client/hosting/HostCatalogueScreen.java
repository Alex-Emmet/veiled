package net.methanium.veiled.client.hosting;

import net.methanium.veiled.client.screen.setup.room.RoomPageHost;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

public final class HostCatalogueScreen extends Screen {
    private final Screen parent;
    private final boolean roomSelection;
    private final HostCataloguePage page;

    public HostCatalogueScreen(Screen parent) { this(parent, false); }
    public HostCatalogueScreen(Screen parent, boolean roomSelection) {
        this(parent, roomSelection, null);
    }
    HostCatalogueScreen(Screen parent, java.util.function.Consumer<net.methanium.veiled.hosting.catalogue.release.MapRelease> choose) {
        this(parent, false, choose);
    }
    private HostCatalogueScreen(Screen parent, boolean roomSelection, java.util.function.Consumer<net.methanium.veiled.hosting.catalogue.release.MapRelease> choose) {
        super(Component.translatable("screen.veiled.host.select_map"));
        this.parent = parent;
        this.roomSelection = roomSelection;
        page = roomSelection ? new HostCataloguePage() : new HostCataloguePage(release -> {
            closePage();
            if (choose == null) minecraft.gui.setScreen(new HostLaunchReviewScreen(parent, release));
            else { choose.accept(release); minecraft.gui.setScreen(parent); }
        });
    }
    private void closePage() { page.close(); }
    public boolean roomSelection() { return roomSelection; }
    @Override public boolean isPauseScreen() { return false; }
    @Override protected void init() {
        int x = Math.max(8, width / 2 - 170), w = Math.min(340, width - 16);
        page.mount(new RoomPageHost(this, this::addRenderableWidget, this::removeWidget, new UiRect(x, 28, x + w, height - 36)));
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose()).bounds(x, height - 28, w, 20).build());
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return page.scroll(vertical) || super.mouseScrolled(x, y, horizontal, vertical);
    }
    @Override public void tick() { page.tick(); }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        super.extractRenderState(graphics, x, y, delta);
        graphics.centeredText(font, title, width / 2, 8, 0xFFFFFFFF);
        page.extractContent(graphics, x, y);
    }
    @Override public void removed() { page.unmount(); }
    @Override public void onClose() { page.close(); minecraft.gui.setScreen(parent); }
}
