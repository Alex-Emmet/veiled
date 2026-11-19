package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.cartography.*;

import net.methanium.veiled.client.cartography.ClientCartographyState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class MapLoadingScreen extends Screen {
    private Button retry;
    public MapLoadingScreen() { super(Component.translatable("screen.veiled.map.title")); }
    @Override protected void init() {
        retry = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.cartography.retry"), ignored -> ClientCartographyState.retry())
            .bounds(width / 2 - 75, height / 2 + 12, 150, 20).build());
        retry.visible = ClientCartographyState.state() == ClientCartographyState.CartographyState.FAILED;
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(width / 2 - 75, height / 2 + 36, 150, 20).build());
    }
    @Override public void tick() {
        if (minecraft.player == null || minecraft.level == null) { onClose(); return; }
        if (ClientCartographyState.viewable(minecraft.level.dimension().identifier().toString())) {
            minecraft.gui.setScreen(new MapViewerScreen()); return;
        }
        retry.visible = ClientCartographyState.state() == ClientCartographyState.CartographyState.FAILED;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        super.extractRenderState(graphics, x, y, delta);
        String key = switch (ClientCartographyState.state()) {
            case FAILED -> "screen.veiled.map.failed";
            case UNAVAILABLE -> "screen.veiled.map.no_map";
            default -> "screen.veiled.map.loading";
        };
        graphics.centeredText(font, Component.translatable(key), width / 2, height / 2 - 16, 0xFFFFFFFF);
    }
    @Override public boolean isPauseScreen() { return false; }
}
