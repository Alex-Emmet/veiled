package net.methanium.veiled.client.screen.setup.settings;

import net.methanium.veiled.config.settings.GameSettingSection;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class SetupGameSettingsScreen extends GameSettingListScreen {
    public SetupGameSettingsScreen(Screen back) { this(back, GameSettingSection.TIMING, null); }
    public SetupGameSettingsScreen(Screen back, GameSettingSection section, String highlightedSettingId) {
        super(back, Component.translatable("screen.veiled.setup.game_settings"), new GameSettingsPage(section, highlightedSettingId));
    }
}
