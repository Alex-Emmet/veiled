package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class GameSettingsHubScreen extends VeiledSubScreen implements MatchSetupOwnedScreen {
    public GameSettingsHubScreen(Screen back) { super(back, Component.translatable("screen.veiled.game_settings")); }
    @Override public void refreshFromView() { clearWidgets(); init(); }
    @Override protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.settings.timing"),
            ignored -> minecraft.gui.setScreen(GameSettingListScreen.timing(this)))
            .bounds(width / 2 - 150, 54, 300, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.settings.rules"),
            ignored -> minecraft.gui.setScreen(GameSettingListScreen.rules(this)))
            .bounds(width / 2 - 150, 82, 300, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.settings.advanced"),
            ignored -> minecraft.gui.setScreen(new AdvancedSettingsScreen(this)))
            .bounds(width / 2 - 150, 110, 300, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds(width / 2 - 100, height - 34, 200, 20).build());
    }
}
