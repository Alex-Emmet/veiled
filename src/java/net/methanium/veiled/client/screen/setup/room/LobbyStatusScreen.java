package net.methanium.veiled.client.screen.setup.room;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.Set;
import net.methanium.veiled.client.screen.VeiledSubScreen;
import net.methanium.veiled.client.screen.widgets.VerticalScrollState;
import net.methanium.veiled.client.session.UiDomain;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

public final class LobbyStatusScreen extends VeiledSubScreen {
    private final VerticalScrollState scroll = new VerticalScrollState();
    private final Runnable returned;
    private LobbyStatusPanel panel;
    private boolean restoreBrowserFocus;
    private LobbyReleaseBrowserScreen releaseBrowser;
    private java.util.UUID browserEpoch;

    public LobbyStatusScreen(Screen parent, Runnable returned) {
        super(parent, Component.translatable("screen.veiled.lobby.status"));
        this.returned = returned;
    }

    @Override protected void init() {
        int contentWidth = Math.max(1, Math.min(width - 16, 360));
        int left = (width - contentWidth) / 2;
        panel = new LobbyStatusPanel(minecraft, scroll, this::addRenderableWidget, left, 28, contentWidth, Math.max(1, height - 62), () -> {
            var room = ClientRoomState.view();
            if (room == null) return;
            if (!room.roomEpoch().equals(browserEpoch)) {
                browserEpoch = room.roomEpoch();
                releaseBrowser = new LobbyReleaseBrowserScreen(this, browserEpoch);
            }
            restoreBrowserFocus = true;
            minecraft.gui.setScreen(releaseBrowser);
        });
        addWidget(panel.details());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> onClose())
            .bounds(left, height - 26, contentWidth, 20).build());
        refreshFromView();
        if (restoreBrowserFocus && panel.releaseBrowserButton().visible) setFocused(panel.releaseBrowserButton());
        restoreBrowserFocus = false;
    }

    @Override public void refreshFromView() {
        if (panel == null) return;
        var room = ClientRoomState.view();
        if (room == null || !room.roomEpoch().equals(browserEpoch)
                || room.lobbyStatus().flatMap(status -> status.administration()).isEmpty()) {
            browserEpoch = null;
            releaseBrowser = null;
        }
        panel.update(room);
        if (getFocused() instanceof AbstractWidget widget && !widget.visible) setFocused(null);
    }

    @Override public void refreshFromView(Set<UiDomain> changes) {
        if (changes.contains(UiDomain.LOBBY_STATUS) || changes.contains(UiDomain.CONTEXT)) refreshFromView();
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return panel != null && y >= 28 && y < height - 34 && panel.scroll(vertical) || super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (minecraft.options.keyInventory.matches(event)) {
            onClose();
            return true;
        }
        if (panel != null) {
            if (event.key() == InputConstants.KEY_PAGEUP && panel.scroll(1)) return true;
            if (event.key() == InputConstants.KEY_PAGEDOWN && panel.scroll(-1)) return true;
        }
        return super.keyPressed(event);
    }

    @Override public void onClose() {
        goBack();
        returned.run();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (panel != null) panel.extract(graphics, mouseX, mouseY, delta);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override public boolean isPauseScreen() { return false; }
}
