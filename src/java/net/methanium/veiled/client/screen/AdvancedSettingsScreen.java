package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.config.GameSettingSection;
import net.methanium.veiled.network.payload.ClearAllGameSettingOverridesPayload;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class AdvancedSettingsScreen extends VeiledSubScreen implements MatchSetupOwnedScreen {
    public AdvancedSettingsScreen(Screen back) { super(back, Component.translatable("screen.veiled.settings.advanced")); }
    @Override public void refreshFromView() { clearWidgets(); init(); }
    @Override protected void init() {
        var sections = new GameSettingSection[] { GameSettingSection.MOVEMENT, GameSettingSection.PRESENTATION,
            GameSettingSection.PROMPTS, GameSettingSection.VOICE };
        for (int i = 0; i < sections.length; i++) {
            var section = sections[i];
            String name = section.name().toLowerCase(java.util.Locale.ROOT);
            long count = java.util.Arrays.stream(net.methanium.veiled.config.GameSettingKey.values())
                .filter(key -> key.section() == section && key.globalSetting()).count();
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.settings.category",
                Component.translatable("screen.veiled.settings." + name), count),
                ignored -> minecraft.gui.setScreen(GameSettingListScreen.section(this, section, name)))
                .bounds(width / 2 - 150, 44 + i * 28, 300, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.settings.use_all_defaults"),
            ignored -> ClientPlayNetworking.send(new ClearAllGameSettingOverridesPayload()))
            .bounds(width / 2 - 150, height - 62, 300, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds(width / 2 - 100, height - 34, 200, 20).build());
    }
}
