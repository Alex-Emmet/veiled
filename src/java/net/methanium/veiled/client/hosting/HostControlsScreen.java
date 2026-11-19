package net.methanium.veiled.client.hosting;

import net.methanium.veiled.client.hosting.admission.HostAccessModel;
import net.methanium.veiled.client.hosting.admission.HostAdmissionPresenter;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.client.screen.setup.room.RoomPageHost;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class HostControlsScreen extends Screen {
    private final Screen parent;
    private final HostController host;
    private final HostInvitePanel invite;
    private final HostAccessModel access;
    private final HostAccessPage page;

    public HostControlsScreen(Screen parent, HostController host) {
        super(Component.translatable("hosting.veiled.controls"));
        this.parent = parent;
        this.host = host;
        invite = new HostInvitePanel(host);
        access = new HostAccessModel(host, () -> {});
        page = new HostAccessPage(access);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override protected void init() {
        int x = Math.max(8, width / 2 - 150), w = Math.min(300, width - 16);
        int panelTop = 12 + font.lineHeight + 4;
        int panelHeight = invite.measure(font, w, HostInvitePanel.COMPACT_HEIGHT);
        invite.init(font, x, panelTop, this::addRenderableWidget);
        page.mount(new RoomPageHost(this, this::addRenderableWidget, this::removeWidget, new UiRect(x, panelTop + panelHeight + 4, x + w, Math.max(panelTop + panelHeight + 4, height - 34))));
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), ignored -> onClose())
            .bounds(x, height - 26, (w - 4) / 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.host.stop"), ignored ->
            minecraft.gui.setScreen(RoomNavigation.child(new ConfirmScreen(yes -> {
                if (yes && HostAdmissionPresenter.current(host) != null) host.close();
                else minecraft.gui.setScreen(this);
            }, Component.translatable("screen.veiled.host.stop"), Component.translatable("hosting.veiled.stop_warning")))))
            .bounds(x + (w + 4) / 2, height - 26, (w - 4) / 2, 20).build());
    }
    @Override public void tick() {
        if (HostAdmissionPresenter.current(host) == null || HostInvitePanel.forLocalOwner(invite) != invite) {
            onClose();
            return;
        }
        invite.tick(font);
        page.tick();
    }
    @Override public void onClose() {
        page.unmount();
        access.dispose();
        RoomNavigation.back(parent);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        invite.extract(graphics, font);
        page.extractContent(graphics, mouseX, mouseY);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return page.scroll(vertical) || super.mouseScrolled(x, y, horizontal, vertical);
    }
}
