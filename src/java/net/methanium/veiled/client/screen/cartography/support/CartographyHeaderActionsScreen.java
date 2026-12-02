package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class CartographyHeaderActionsScreen extends Screen {
    private final Screen parent;
    private final Runnable fit;
    private final Runnable localDrafts;

    public CartographyHeaderActionsScreen(Screen parent, Runnable fit, Runnable localDrafts) {
        super(Component.translatable("screen.veiled.cartography.more_actions"));
        this.parent = parent;
        this.fit = fit;
        this.localDrafts = localDrafts;
    }

    @Override
    protected void init() {
        int x = width / 2 - 90;
        int y = height / 2 - 34;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map.fit"), ignored -> fit.run())
            .bounds(x, y, 180, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.cartography.local_drafts"), ignored -> localDrafts.run())
            .bounds(x, y + 24, 180, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), ignored -> minecraft.gui.setScreen(parent))
            .bounds(x, y + 48, 180, 20).build());
    }

    @Override public boolean isPauseScreen() { return false; }
}
